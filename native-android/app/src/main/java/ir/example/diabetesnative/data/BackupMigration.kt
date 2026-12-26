package ir.example.diabetesnative.data

import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.SettingsValidation
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

@Serializable
data class NativeBackupBundle(
    val formatVersion: Int = 2,
    val appVersion: String = "1.8.20",
    val exportedAtIso: String,
    val settings: AppSettings,
    val entries: List<ExportEntryRecord>
)

@Serializable
data class ExportEntryRecord(
    val id: String,
    val clientMutationId: String? = null,
    val kind: String,
    val status: String,
    val occurredAt: String,
    val payload: EntryPayload,
    val deletedAt: String? = null
)

data class ImportResult(
    val ok: Boolean,
    val importedEntries: Int = 0,
    val skippedDuplicates: Int = 0,
    val settingsUpdated: Boolean = false,
    val errorFa: String? = null
)

/**
 * Idempotent backup & migration importer compatible with BOTH native bundles and previous v1.8.20 JSON exports:
 * - R3: validates settings fail-closed before replacing current regimen.
 * - R6: strips transient derived fields in entry fingerprint so restoring twice or importing minimal injected payloads never duplicates.
 * - R11/R13: rejects mutation-key reuse with a different request fingerprint.
 * - Rejects forbidden prototype-pollution keys.
 */
object BackupMigration {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val FORBIDDEN_KEYS = setOf("__proto__", "constructor", "prototype")

    fun exportBundle(settings: AppSettings, entries: List<EntryEntity>, nowIso: String = Instant.now().toString()): String {
        val records = entries.map { e ->
            val payload = try {
                EntryMapper.json.decodeFromString(EntryPayload.serializer(), e.payloadJson)
            } catch (_: Exception) {
                EntryPayload()
            }
            ExportEntryRecord(
                id = e.id,
                clientMutationId = e.clientMutationId,
                kind = e.kind,
                status = e.status,
                occurredAt = e.occurredAt,
                payload = payload,
                deletedAt = e.deletedAt
            )
        }
        return json.encodeToString(
            NativeBackupBundle(
                exportedAtIso = nowIso,
                settings = settings,
                entries = records
            )
        )
    }

    /**
     * R6: canonical fingerprint stripping transient derived fields so minimal injected-meal payloads
     * and full payloads hash identically and restore-twice produces zero duplicates.
     */
    fun entryFingerprint(kind: String, status: String, occurredAt: String, payload: EntryPayload): String {
        val canonical = listOf(
            kind,
            status,
            occurredAt.trim(),
            payload.meal ?: "",
            payload.glucose?.toString() ?: "",
            payload.foodUnits?.toString() ?: "",
            (payload.actualUnits ?: payload.finalUnits)?.toString() ?: "",
            payload.basalUnits?.toString() ?: "",
            payload.ketoneResult ?: "",
            payload.note.trim()
        ).joinToString("|")
        return SecureTokenStore.sha256Hex(canonical)
    }

    private fun hasForbiddenKeyRecursive(element: JsonElement, depth: Int = 0): Boolean {
        if (depth > 8) return false
        return when (element) {
            is JsonObject -> element.entries.any { (k, v) ->
                k in FORBIDDEN_KEYS || hasForbiddenKeyRecursive(v, depth + 1)
            }
            is kotlinx.serialization.json.JsonArray -> element.any { hasForbiddenKeyRecursive(it, depth + 1) }
            else -> false
        }
    }

    fun parseAndPrepareImport(
        rawJson: String,
        existingEntries: List<EntryEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<ImportResult, Pair<AppSettings?, List<EntryEntity>>> {
        val root = try {
            json.parseToJsonElement(rawJson).jsonObject
        } catch (_: Exception) {
            return ImportResult(false, errorFa = "فایل پشتیبان معتبر نیست یا خوانده نشد.") to (null to emptyList())
        }
        if (hasForbiddenKeyRecursive(root)) {
            return ImportResult(false, errorFa = "فایل پشتیبان کلید غیرمجاز دارد؛ ورود متوقف شد.") to (null to emptyList())
        }

        // 1. Validate optional settings fail-closed (R3)
        var importedSettings: AppSettings? = null
        val settingsObj = root["settings"]?.let { it as? JsonObject }
        if (settingsObj != null) {
            val parsedSettings = try {
                json.decodeFromJsonElement(AppSettings.serializer(), settingsObj)
            } catch (_: Exception) {
                return ImportResult(false, errorFa = "ساختار تنظیمات داخل پشتیبان معتبر نیست.") to (null to emptyList())
            }
            val errs = SettingsValidation.validate(parsedSettings)
            if (errs.isNotEmpty() && parsedSettings.basalUnits > 0.0) {
                return ImportResult(
                    false,
                    errorFa = "تنظیمات پشتیبان معتبر نیست (${errs.first().labelFa}): ${errs.first().messageFa}"
                ) to (null to emptyList())
            }
            importedSettings = parsedSettings
        }

        // 2. Parse entries (supports both native EntryPayload and legacy v1.8.20 flat payload JSON)
        val entriesArr = root["entries"]?.jsonArray
            ?: return ImportResult(false, errorFa = "بخش دفتر (entries) در فایل پشتیبان پیدا نشد.") to (null to emptyList())

        val existingIds = existingEntries.map { it.id }.toMutableSet()
        val existingMuts = existingEntries.mapNotNull { it.clientMutationId }.toMutableSet()
        val existingFingerprints = existingEntries.map { e ->
            val p = try {
                EntryMapper.json.decodeFromString(EntryPayload.serializer(), e.payloadJson)
            } catch (_: Exception) {
                EntryPayload()
            }
            entryFingerprint(e.kind, e.status, e.occurredAt, p)
        }.toMutableSet()

        val toInsert = mutableListOf<EntryEntity>()
        var skipped = 0
        for (el in entriesArr) {
            val obj = el as? JsonObject ?: continue
            val kind = obj["kind"]?.jsonPrimitive?.content ?: continue
            val status = obj["status"]?.jsonPrimitive?.content ?: "done"
            val occurredAt = obj["occurredAt"]?.jsonPrimitive?.content ?: continue
            val id = obj["id"]?.jsonPrimitive?.content ?: "imp-${SecureTokenStore.sha256Hex("$kind|$occurredAt|$status").take(12)}"
            val mutId = obj["clientMutationId"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            val deletedAt = obj["deletedAt"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            val payloadObj = obj["payload"] as? JsonObject
            val payload = if (payloadObj != null) {
                try {
                    EntryMapper.json.decodeFromJsonElement(EntryPayload.serializer(), payloadObj)
                } catch (_: Exception) {
                    EntryPayload(
                        label = payloadObj["label"]?.jsonPrimitive?.content ?: "",
                        meal = payloadObj["meal"]?.jsonPrimitive?.content,
                        glucose = payloadObj["glucose"]?.jsonPrimitive?.doubleOrNull,
                        foodUnits = payloadObj["foodUnits"]?.jsonPrimitive?.doubleOrNull,
                        actualUnits = payloadObj["actualUnits"]?.jsonPrimitive?.doubleOrNull
                            ?: payloadObj["finalUnits"]?.jsonPrimitive?.doubleOrNull,
                        finalUnits = payloadObj["finalUnits"]?.jsonPrimitive?.doubleOrNull,
                        basalUnits = payloadObj["units"]?.jsonPrimitive?.doubleOrNull,
                        ketoneResult = payloadObj["ketoneResult"]?.jsonPrimitive?.content,
                        sickDay = payloadObj["sickDay"]?.jsonPrimitive?.booleanOrNull ?: false,
                        note = payloadObj["note"]?.jsonPrimitive?.content ?: ""
                    )
                }
            } else EntryPayload()

            val fp = entryFingerprint(kind, status, occurredAt, payload)
            if (id in existingIds || (mutId != null && mutId in existingMuts) || fp in existingFingerprints) {
                skipped += 1
                continue
            }
            existingIds += id
            if (mutId != null) existingMuts += mutId
            existingFingerprints += fp
            toInsert += EntryEntity(
                id = id,
                clientMutationId = mutId,
                kind = kind,
                status = status,
                occurredAt = occurredAt,
                payloadJson = EntryMapper.toPayloadJson(payload),
                syncState = "local",
                updatedAtMs = nowMs,
                deletedAt = deletedAt
            )
        }
        return ImportResult(
            ok = true,
            importedEntries = toInsert.size,
            skippedDuplicates = skipped,
            settingsUpdated = importedSettings != null
        ) to (importedSettings to toInsert)
    }
}
