package ir.example.diabetesnative.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ir.example.diabetesnative.R
import ir.example.diabetesnative.data.AppDatabase
import ir.example.diabetesnative.data.BackupMigration
import ir.example.diabetesnative.data.CompanionPermissions
import ir.example.diabetesnative.data.CustomFoodEntity
import ir.example.diabetesnative.data.EntryEntity
import ir.example.diabetesnative.data.EntryMapper
import ir.example.diabetesnative.data.EntryPayload
import ir.example.diabetesnative.data.ImportResult
import ir.example.diabetesnative.data.PreferencesStore
import ir.example.diabetesnative.data.SecureTokenStore
import ir.example.diabetesnative.data.SyncOutcome
import ir.example.diabetesnative.data.SyncQueueEntity
import ir.example.diabetesnative.data.SyncRepository
import ir.example.diabetesnative.data.UiPreferences
import ir.example.diabetesnative.domain.AlarmEngine
import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.DomainEntry
import ir.example.diabetesnative.domain.FoodBankItem
import ir.example.diabetesnative.domain.FoodEngine
import ir.example.diabetesnative.domain.FoodFatProtein
import ir.example.diabetesnative.domain.FoodNutrientValue
import ir.example.diabetesnative.domain.FoodReference
import ir.example.diabetesnative.domain.FoodUnitsBlock
import ir.example.diabetesnative.domain.HypoReading
import ir.example.diabetesnative.domain.LearningEngine
import ir.example.diabetesnative.domain.LearningState
import ir.example.diabetesnative.domain.MealItemSnapshot
import ir.example.diabetesnative.domain.MealKey
import ir.example.diabetesnative.domain.SettingsFieldError
import ir.example.diabetesnative.domain.SettingsValidation
import ir.example.diabetesnative.platform.AlarmScheduler
import ir.example.diabetesnative.platform.SyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

data class MainUiState(
    val settings: AppSettings = AppSettings(),
    val entries: List<DomainEntry> = emptyList(),
    val rawEntries: List<EntryEntity> = emptyList(),
    val foodBank: List<FoodBankItem> = emptyList(),
    val prefs: UiPreferences = UiPreferences(),
    val pendingSyncCount: Int = 0,
    val role: String = "owner",
    val isPaired: Boolean = false,
    val statusBannerFa: String? = null
) {
    val learningState: LearningState
        get() = LearningEngine.compute(entries, settings, System.currentTimeMillis())
}

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val ctx: Context = application.applicationContext
    private val db = AppDatabase.getInstance(ctx)
    val tokenStore = SecureTokenStore(ctx)
    private val prefsStore = PreferencesStore(ctx)
    private val syncRepo = SyncRepository(db, tokenStore, prefsStore)

    private val _settings = MutableStateFlow(AppSettings())
    private val _baseFoods = MutableStateFlow<List<FoodBankItem>>(emptyList())
    private val _statusBanner = MutableStateFlow<String?>(null)

    val uiState: StateFlow<MainUiState> = combine(
        _settings,
        db.entryDao().observeAll(),
        db.customFoodDao().observeAll(),
        _baseFoods,
        prefsStore.preferences,
        db.syncQueueDao().observePendingCount(),
        _statusBanner
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val settings = values[0] as AppSettings
        @Suppress("UNCHECKED_CAST")
        val rawEntries = values[1] as List<EntryEntity>
        @Suppress("UNCHECKED_CAST")
        val customFoods = values[2] as List<CustomFoodEntity>
        @Suppress("UNCHECKED_CAST")
        val baseFoods = values[3] as List<FoodBankItem>
        val prefs = values[4] as UiPreferences
        val pendingCount = values[5] as Int
        val banner = values[6] as String?

        val mappedCustom = customFoods.map { cf ->
            FoodBankItem(
                id = cf.id,
                name_fa = cf.nameFa,
                category_fa = cf.categoryFa,
                reference = FoodReference(label_fa = cf.referenceLabelFa),
                carbs_g = FoodNutrientValue(typical = cf.carbsG, approximate = false),
                food_units = FoodUnitsBlock(typical = cf.foodUnits, basis_carbs_g = 15.0),
                fat_protein = FoodFatProtein(
                    fat_g = FoodNutrientValue(typical = cf.fatG),
                    protein_g = FoodNutrientValue(typical = cf.proteinG)
                ),
                isCustom = true
            )
        }
        MainUiState(
            settings = settings,
            entries = rawEntries.map { EntryMapper.toDomain(it) },
            rawEntries = rawEntries,
            foodBank = mappedCustom + baseFoods,
            prefs = prefs,
            pendingSyncCount = pendingCount,
            role = tokenStore.role,
            isPaired = tokenStore.isPaired(),
            statusBannerFa = banner
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MainUiState())

    init {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { syncRepo.loadLatestSettings() }
            if (saved != null) _settings.value = saved
            val foods = withContext(Dispatchers.IO) {
                try {
                    val raw = ctx.resources.openRawResource(R.raw.food_bank).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    FoodEngine.parseFoodBank(raw).items
                } catch (_: Exception) {
                    emptyList()
                }
            }
            _baseFoods.value = foods
            rescheduleAlarms()
        }
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    private fun newMutationId(): String = UUID.randomUUID().toString()

    private suspend fun persistEntry(entity: EntryEntity) {
        db.entryDao().upsert(entity)
        if (tokenStore.isPaired()) {
            val mutId = entity.clientMutationId ?: newMutationId()
            db.syncQueueDao().enqueue(
                SyncQueueEntity(
                    mutationId = mutId,
                    method = "POST",
                    path = "/api/entries",
                    bodyJson = entity.payloadJson,
                    requestFingerprint = SecureTokenStore.sha256Hex("${entity.kind}|${entity.status}|${entity.occurredAt}|${entity.payloadJson}"),
                    createdAtMs = System.currentTimeMillis()
                )
            )
            SyncWorker.enqueueNow(ctx)
        }
        rescheduleAlarms()
    }

    fun saveGlucose(
        glucose: Double,
        label: String,
        occurredAtIso: String,
        sickDay: Boolean,
        symptoms: List<String>,
        ketoneResult: String?,
        note: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val nowMs = System.currentTimeMillis()
            val mutId = newMutationId()
            val payload = EntryPayload(
                label = label,
                glucose = glucose,
                glucoseMeasuredAt = occurredAtIso,
                sickDay = sickDay,
                symptoms = symptoms,
                ketoneResult = ketoneResult?.takeIf { it.isNotBlank() },
                ketoneCheckedAt = if (!ketoneResult.isNullOrBlank()) occurredAtIso else null,
                note = note.trim()
            )
            val entity = EntryEntity(
                id = "g-$mutId",
                clientMutationId = mutId,
                kind = "glucose",
                status = "done",
                occurredAt = occurredAtIso,
                payloadJson = EntryMapper.toPayloadJson(payload),
                syncState = if (tokenStore.isPaired()) "pending_upload" else "local",
                updatedAtMs = nowMs
            )
            persistEntry(entity)
            if (glucose < _settings.value.hypoThreshold) {
                prefsStore.setActiveHypoStartedAt(occurredAtIso)
            } else {
                // R2: recovered reading immediately clears active hypo session alarm
                prefsStore.setActiveHypoStartedAt(null)
            }
            _statusBanner.value = "قند خون با موفقیت ثبت شد."
        }
    }

    fun saveBasal(units: Double, occurredAtIso: String = Instant.now().toString()) {
        viewModelScope.launch(Dispatchers.IO) {
            val mutId = newMutationId()
            val payload = EntryPayload(label = "انسولین پایه", basalUnits = units)
            persistEntry(
                EntryEntity(
                    id = "b-$mutId",
                    clientMutationId = mutId,
                    kind = "basal",
                    status = "done",
                    occurredAt = occurredAtIso,
                    payloadJson = EntryMapper.toPayloadJson(payload),
                    syncState = if (tokenStore.isPaired()) "pending_upload" else "local",
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            _statusBanner.value = "انسولین پایه ثبت شد."
        }
    }

    fun saveMeal(
        meal: MealKey,
        glucose: Double,
        glucoseMeasuredAtIso: String,
        glucoseContextOnly: Boolean,
        foodUnits: Double,
        rawDose: Double,
        correctionUnits: Double,
        finalUnits: Double,
        actualUnits: Double?,
        status: String, // pending | injected | no_insulin | not_injected
        items: List<MealItemSnapshot>,
        fatProteinHigh: Boolean,
        fatProteinLevel: String,
        knownFatG: Double?,
        knownProteinG: Double?,
        lateCheckMinutes: Int?,
        hasUnknownCarbs: Boolean,
        sickDay: Boolean,
        activity: Boolean,
        occurredAtIso: String = Instant.now().toString()
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val mutId = newMutationId()
            val s = _settings.value
            val coeff = if (s.useFixedCoefficient) s.fixedCoefficient else s.coefficients.forMeal(meal)
            val payload = EntryPayload(
                label = meal.fa,
                meal = meal.name,
                glucose = glucose,
                glucoseMeasuredAt = glucoseMeasuredAtIso,
                glucoseContextOnly = glucoseContextOnly,
                foodUnits = foodUnits,
                coefficient = coeff,
                rawDose = rawDose,
                correctionUnits = correctionUnits,
                finalUnits = finalUnits,
                actualUnits = actualUnits,
                hasUnknownCarbs = hasUnknownCarbs,
                sickDay = sickDay,
                fatProteinHigh = fatProteinHigh,
                fatProteinLevel = fatProteinLevel,
                knownFatG = knownFatG,
                knownProteinG = knownProteinG,
                lateCheckMinutes = lateCheckMinutes,
                activity = activity,
                illness = sickDay,
                highFatProteinContext = fatProteinHigh,
                items = items
            )
            persistEntry(
                EntryEntity(
                    id = "m-$mutId",
                    clientMutationId = mutId,
                    kind = "meal",
                    status = status,
                    occurredAt = occurredAtIso,
                    payloadJson = EntryMapper.toPayloadJson(payload),
                    syncState = if (tokenStore.isPaired()) "pending_upload" else "local",
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            _statusBanner.value = when (status) {
                "injected" -> "وعده و تزریق ثبت شد."
                "no_insulin" -> "وعده بدون انسولین ثبت شد."
                "pending" -> "وعده در انتظار تأیید تزریق ذخیره شد."
                else -> "وعده به‌عنوان تزریق‌نشده ثبت شد."
            }
        }
    }

    /** R1: companion roles (use, manager) CAN confirm pending meals with «زدم» / «نزدم». */
    fun confirmPendingMeal(entryId: String, injected: Boolean) {
        if (!CompanionPermissions.canConfirmPendingMeal(tokenStore.role)) {
            _statusBanner.value = "این گوشی اجازه تأیید این وعده را ندارد."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val row = db.entryDao().getById(entryId) ?: return@launch
            if (row.kind != "meal" || row.status != "pending") return@launch
            val updated = row.copy(
                status = if (injected) "injected" else "not_injected",
                syncState = if (tokenStore.isPaired()) "pending_upload" else "local",
                updatedAtMs = System.currentTimeMillis()
            )
            persistEntry(updated)
            _statusBanner.value = if (injected) "تزریق تأیید شد." else "عدم تزریق ثبت شد."
        }
    }

    fun deleteEntry(entry: DomainEntry) {
        if (!CompanionPermissions.canDeleteEntry(tokenStore.role, entry.status)) {
            _statusBanner.value = "حذف رکورد تأییدشده فقط برای مدیر مجاز است."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            db.entryDao().softDelete(entry.id, Instant.now().toString(), System.currentTimeMillis())
            rescheduleAlarms()
            _statusBanner.value = "مورد از دفتر حذف شد."
        }
    }

    fun saveHypoEpisode(startGlucose: Double, retestGlucose: Double?) {
        viewModelScope.launch(Dispatchers.IO) {
            val nowIso = Instant.now().toString()
            val mutId = newMutationId()
            val readings = buildList {
                add(HypoReading(startGlucose, nowIso))
                if (retestGlucose != null) add(HypoReading(retestGlucose, nowIso))
            }
            val payload = EntryPayload(
                label = "افت قند",
                glucose = startGlucose,
                readings = readings,
                finalGlucose = retestGlucose
            )
            persistEntry(
                EntryEntity(
                    id = "h-$mutId",
                    clientMutationId = mutId,
                    kind = "hypo",
                    status = "done",
                    occurredAt = nowIso,
                    payloadJson = EntryMapper.toPayloadJson(payload),
                    syncState = if (tokenStore.isPaired()) "pending_upload" else "local",
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            if (retestGlucose != null && retestGlucose >= _settings.value.hypoThreshold) {
                prefsStore.setActiveHypoStartedAt(null)
            } else {
                prefsStore.setActiveHypoStartedAt(nowIso)
            }
            _statusBanner.value = if (retestGlucose != null && retestGlucose >= _settings.value.hypoThreshold) {
                "افت قند ثبت و برطرف شد؛ هشدار تست دوباره خاموش شد."
            } else {
                "افت قند ثبت شد؛ هشدار تست دوباره فعال است."
            }
        }
    }

    fun addCustomLabelFood(nameFa: String, carbsG: Double, refLabelFa: String, fatG: Double?, proteinG: Double?, explicitZeroConfirmed: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val id = "custom-${UUID.randomUUID().toString().take(8)}"
            val units = kotlin.math.round((carbsG / 15.0) * 100.0) / 100.0
            db.customFoodDao().upsert(
                CustomFoodEntity(
                    id = id,
                    nameFa = nameFa.trim(),
                    categoryFa = "خوراکی برچسب‌دار من",
                    referenceLabelFa = refLabelFa.trim().ifEmpty { "هر سهم برچسب" },
                    carbsG = carbsG,
                    foodUnits = units,
                    fatG = fatG,
                    proteinG = proteinG,
                    explicitZeroConfirmed = explicitZeroConfirmed,
                    createdAtIso = Instant.now().toString()
                )
            )
            _statusBanner.value = "خوراکی برچسب‌دار ذخیره شد."
        }
    }

    fun saveSettings(next: AppSettings): List<SettingsFieldError> {
        if (!CompanionPermissions.canEditSettings(tokenStore.role)) {
            return listOf(SettingsFieldError("role", "دسترسی", "ویرایش تنظیمات فقط برای مالک یا مدیر مجاز است."))
        }
        val errors = SettingsValidation.validate(next)
        if (errors.isNotEmpty()) return errors
        val stamped = next.copy(settingsUpdatedAt = Instant.now().toString())
        _settings.value = stamped
        viewModelScope.launch(Dispatchers.IO) {
            syncRepo.recordSettingsSnapshot(stamped, stamped.settingsUpdatedAt!!, tokenStore.role)
            rescheduleAlarms()
            _statusBanner.value = "تنظیمات با موفقیت ذخیره شد."
        }
        return emptyList()
    }

    fun setNightMode(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setNightMode(enabled) }
    }

    fun setFontScale(scale: Float) {
        viewModelScope.launch { prefsStore.setFontScale(scale) }
    }

    fun snoozeAlarm(alarmId: String, minutes: Int = 15) {
        viewModelScope.launch {
            prefsStore.snoozeAlarm(alarmId, System.currentTimeMillis() + minutes * 60_000L)
        }
    }

    fun triggerSyncNow() {
        viewModelScope.launch {
            when (val res = syncRepo.flushQueue()) {
                is SyncOutcome.Ok -> _statusBanner.value = "همگام‌سازی انجام شد (${res.syncedCount} مورد)."
                SyncOutcome.NotPaired -> _statusBanner.value = "این گوشی جفت نشده است؛ همه اطلاعات روی همین گوشی امن است."
                is SyncOutcome.Error -> _statusBanner.value = res.maskedMessageFa
            }
        }
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val all = db.entryDao().getAllIncludingDeleted()
        prefsStore.recordBackup(System.currentTimeMillis())
        BackupMigration.exportBundle(_settings.value, all)
    }

    suspend fun importBackupJson(rawJson: String): ImportResult = withContext(Dispatchers.IO) {
        val existing = db.entryDao().getAllIncludingDeleted()
        val (result, data) = BackupMigration.parseAndPrepareImport(rawJson, existing)
        if (!result.ok) return@withContext result
        val (newSettings, toInsert) = data
        if (toInsert.isNotEmpty()) db.entryDao().upsertAll(toInsert)
        if (newSettings != null) {
            val stamped = newSettings.copy(settingsUpdatedAt = newSettings.settingsUpdatedAt ?: Instant.now().toString())
            _settings.value = stamped
            syncRepo.recordSettingsSnapshot(stamped, Instant.now().toString(), tokenStore.role, "import")
        }
        rescheduleAlarms()
        result
    }

    private suspend fun rescheduleAlarms() {
        val entries = db.entryDao().getAllActive().map { EntryMapper.toDomain(it) }
        AlarmScheduler.scheduleAll(ctx, _settings.value, entries, uiState.value.prefs.activeHypoStartedAtIso)
    }
}
