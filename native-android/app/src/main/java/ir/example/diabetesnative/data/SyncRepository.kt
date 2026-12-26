package ir.example.diabetesnative.data

import ir.example.diabetesnative.domain.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Companion permission checks (R1, R4, R5) + masked network error handling (R8).
 */
object CompanionPermissions {
    /** R1: companion roles (use, manager) CAN confirm pending meals with «زدم» / «نزدم». */
    fun canConfirmPendingMeal(role: String): Boolean = role in setOf("owner", "manager", "use")

    /** Only owner/manager may edit an already injected dose, its time, or its amount. */
    fun canEditInjectedMeal(role: String): Boolean = role in setOf("owner", "manager")

    /** R4/R5: companion use role cannot delete confirmed records or edit doctor regimen settings. */
    fun canEditSettings(role: String): Boolean = role in setOf("owner", "manager")
    fun canDeleteEntry(role: String, status: String): Boolean =
        role in setOf("owner", "manager") || status in setOf("pending", "ask", "recheck")

    /** R8: never leak tokens, raw headers, or internal stack traces in user-visible error messages. */
    fun maskNetworkError(rawError: String?): String {
        val text = rawError?.lowercase().orEmpty()
        return when {
            "401" in text || "403" in text || "unauthorized" in text ->
                "دسترسی تأیید نشد؛ جفت‌سازی گوشی را بررسی کن."
            "timeout" in text || "timed out" in text ->
                "سرور جواب نداد؛ تغییرات روی این گوشی ذخیره شد و بعداً فرستاده می‌شود."
            "unable to resolve" in text || "connect" in text || "network" in text ->
                "اتصال برقرار نیست؛ آفلاین کار می‌کنی و بعد از وصل شدن همگام می‌شود."
            else -> "همگام‌سازی انجام نشد؛ تغییرات روی این گوشی امن است و دوباره تلاش می‌شود."
        }
    }
}

sealed class SyncOutcome {
    data class Ok(val syncedCount: Int) : SyncOutcome()
    data object NotPaired : SyncOutcome()
    data class Error(val maskedMessageFa: String) : SyncOutcome()
}

/**
 * Offline-first HTTP sync repository (Bearer header only, HTTPS enforced by manifest).
 */
class SyncRepository(
    private val db: AppDatabase,
    private val tokenStore: SecureTokenStore,
    private val prefsStore: PreferencesStore
) {
    suspend fun flushQueue(nowMs: Long = System.currentTimeMillis()): SyncOutcome = withContext(Dispatchers.IO) {
        if (!tokenStore.isPaired()) return@withContext SyncOutcome.NotPaired
        val pending = db.syncQueueDao().getPending()
        if (pending.isEmpty()) {
            prefsStore.recordSync(nowMs)
            return@withContext SyncOutcome.Ok(0)
        }
        var sent = 0
        for (item in pending) {
            try {
                val url = URL("${tokenStore.serverUrl}${item.path}")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = item.method
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Authorization", "Bearer ${tokenStore.authToken}")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("X-Mutation-Id", item.mutationId)
                    setRequestProperty("X-Request-Fingerprint", item.requestFingerprint)
                    doOutput = true
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(item.bodyJson) }
                val code = conn.responseCode
                conn.disconnect()
                if (code in 200..299 || code == 409) {
                    db.syncQueueDao().remove(item.mutationId)
                    sent += 1
                } else {
                    val msg = CompanionPermissions.maskNetworkError("http $code")
                    db.syncQueueDao().recordFailure(item.mutationId, msg)
                    return@withContext SyncOutcome.Error(msg)
                }
            } catch (ex: Exception) {
                val msg = CompanionPermissions.maskNetworkError(ex.message)
                db.syncQueueDao().recordFailure(item.mutationId, msg)
                return@withContext SyncOutcome.Error(msg)
            }
        }
        prefsStore.recordSync(nowMs)
        SyncOutcome.Ok(sent)
    }

    suspend fun recordSettingsSnapshot(settings: AppSettings, nowIso: String, authorRole: String, note: String = "") {
        db.settingsHistoryDao().insert(
            SettingsHistoryEntity(
                settingsJson = BackupMigration.json.encodeToString(AppSettings.serializer(), settings),
                savedAtIso = nowIso,
                authorRole = authorRole,
                note = note
            )
        )
    }

    suspend fun loadLatestSettings(): AppSettings? {
        val row = db.settingsHistoryDao().getLatest() ?: return null
        return try {
            BackupMigration.json.decodeFromString(AppSettings.serializer(), row.settingsJson)
        } catch (_: Exception) {
            null
        }
    }
}
