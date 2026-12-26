package ir.example.diabetesnative.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import ir.example.diabetesnative.domain.DomainEntry
import ir.example.diabetesnative.domain.HypoReading
import ir.example.diabetesnative.domain.MealItemSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class EntryPayload(
    val label: String = "",
    val meal: String? = null,
    val glucose: Double? = null,
    val glucoseMeasuredAt: String? = null,
    val glucoseAgeMinutes: Double? = null,
    val glucoseContextOnly: Boolean = false,
    val foodUnits: Double? = null,
    val coefficient: Double? = null,
    val rawDose: Double? = null,
    val correctionUnits: Double? = null,
    val finalUnits: Double? = null,
    val actualUnits: Double? = null,
    val basalUnits: Double? = null,
    val hasUnknownCarbs: Boolean = false,
    val sickDay: Boolean = false,
    val symptoms: List<String> = emptyList(),
    val ketoneResult: String? = null,
    val ketoneCheckedAt: String? = null,
    val fatProteinHigh: Boolean = false,
    val fatProteinLevel: String = "unknown",
    val knownFatG: Double? = null,
    val knownProteinG: Double? = null,
    val fpUnknownCount: Int = 0,
    val fpTipDoneCount: Int = 0,
    val fpTipCount: Int = 0,
    val lateCheckMinutes: Int? = null,
    val activity: Boolean = false,
    val illness: Boolean = false,
    val highFatProteinContext: Boolean = false,
    val predictedEndGlucose: Double? = null,
    val predictedLateGlucose: Double? = null,
    val readings: List<HypoReading> = emptyList(),
    val finalGlucose: Double? = null,
    val items: List<MealItemSnapshot> = emptyList(),
    val note: String = "",
    val unverifiedImport: Boolean = false,
    val queueFailed: Boolean = false
)

@Entity(tableName = "entries")
data class EntryEntity(
    @PrimaryKey val id: String,
    val clientMutationId: String?,
    val kind: String,
    val status: String,
    val occurredAt: String,
    val payloadJson: String,
    val syncState: String = "synced", // local | pending_upload | synced | failed
    val updatedAtMs: Long,
    val deletedAt: String? = null
)

@Entity(tableName = "settings_history")
data class SettingsHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val settingsJson: String,
    val savedAtIso: String,
    val authorRole: String,
    val note: String = ""
)

@Entity(tableName = "processed_mutations")
data class ProcessedMutationEntity(
    @PrimaryKey val mutationId: String,
    val actionType: String,
    val requestFingerprint: String,
    val processedAtMs: Long
)

@Entity(tableName = "custom_foods")
data class CustomFoodEntity(
    @PrimaryKey val id: String,
    val nameFa: String,
    val categoryFa: String,
    val referenceLabelFa: String,
    val carbsG: Double?,
    val foodUnits: Double,
    val fatG: Double?,
    val proteinG: Double?,
    val explicitZeroConfirmed: Boolean = false,
    val createdAtIso: String
)

@Entity(tableName = "sync_queue")
data class SyncQueueEntity(
    @PrimaryKey val mutationId: String,
    val method: String,
    val path: String,
    val bodyJson: String,
    val requestFingerprint: String,
    val createdAtMs: Long,
    val attempts: Int = 0,
    val lastError: String? = null
)

@Dao
interface EntryDao {
    @Query("SELECT * FROM entries WHERE deletedAt IS NULL ORDER BY occurredAt DESC")
    fun observeAll(): Flow<List<EntryEntity>>

    @Query("SELECT * FROM entries WHERE deletedAt IS NULL ORDER BY occurredAt DESC")
    suspend fun getAllActive(): List<EntryEntity>

    @Query("SELECT * FROM entries ORDER BY occurredAt DESC")
    suspend fun getAllIncludingDeleted(): List<EntryEntity>

    @Query("SELECT * FROM entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EntryEntity?

    @Query("SELECT * FROM entries WHERE clientMutationId = :mutId LIMIT 1")
    suspend fun getByMutationId(mutId: String): EntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: EntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<EntryEntity>)

    @Query("UPDATE entries SET deletedAt = :deletedAt, updatedAtMs = :nowMs, syncState = 'pending_upload' WHERE id = :id")
    suspend fun softDelete(id: String, deletedAt: String, nowMs: Long)
}

@Dao
interface SettingsHistoryDao {
    @Query("SELECT * FROM settings_history ORDER BY id DESC LIMIT 1")
    suspend fun getLatest(): SettingsHistoryEntity?

    @Query("SELECT * FROM settings_history ORDER BY id DESC LIMIT 30")
    fun observeHistory(): Flow<List<SettingsHistoryEntity>>

    @Insert
    suspend fun insert(row: SettingsHistoryEntity)
}

@Dao
interface ProcessedMutationDao {
    @Query("SELECT * FROM processed_mutations WHERE mutationId = :id LIMIT 1")
    suspend fun find(id: String): ProcessedMutationEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(row: ProcessedMutationEntity)
}

@Dao
interface CustomFoodDao {
    @Query("SELECT * FROM custom_foods ORDER BY nameFa ASC")
    fun observeAll(): Flow<List<CustomFoodEntity>>

    @Query("SELECT * FROM custom_foods ORDER BY nameFa ASC")
    suspend fun getAll(): List<CustomFoodEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(food: CustomFoodEntity)

    @Query("DELETE FROM custom_foods WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface SyncQueueDao {
    @Query("SELECT * FROM sync_queue ORDER BY createdAtMs ASC")
    suspend fun getPending(): List<SyncQueueEntity>

    @Query("SELECT COUNT(*) FROM sync_queue")
    fun observePendingCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(item: SyncQueueEntity)

    @Query("DELETE FROM sync_queue WHERE mutationId = :id")
    suspend fun remove(id: String)

    @Query("UPDATE sync_queue SET attempts = attempts + 1, lastError = :err WHERE mutationId = :id")
    suspend fun recordFailure(id: String, err: String)
}

@Database(
    entities = [
        EntryEntity::class,
        SettingsHistoryEntity::class,
        ProcessedMutationEntity::class,
        CustomFoodEntity::class,
        SyncQueueEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun entryDao(): EntryDao
    abstract fun settingsHistoryDao(): SettingsHistoryDao
    abstract fun processedMutationDao(): ProcessedMutationDao
    abstract fun customFoodDao(): CustomFoodDao
    abstract fun syncQueueDao(): SyncQueueDao

    companion object {
        const val DB_NAME = "pediatric_diabetes_native.db"

        /**
         * Explicit non-destructive migration v1 -> v2:
         * adds requestFingerprint column to processed_mutations (R11/R13) and sync_queue table
         * so install-over updates preserve all family entries, settings, and alarms.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE processed_mutations ADD COLUMN requestFingerprint TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sync_queue (
                        mutationId TEXT NOT NULL PRIMARY KEY,
                        method TEXT NOT NULL,
                        path TEXT NOT NULL,
                        bodyJson TEXT NOT NULL,
                        requestFingerprint TEXT NOT NULL,
                        createdAtMs INTEGER NOT NULL,
                        attempts INTEGER NOT NULL DEFAULT 0,
                        lastError TEXT
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}

object EntryMapper {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun toDomain(entity: EntryEntity): DomainEntry {
        val p = try {
            json.decodeFromString(EntryPayload.serializer(), entity.payloadJson)
        } catch (_: Exception) {
            EntryPayload()
        }
        return DomainEntry(
            id = entity.id,
            clientMutationId = entity.clientMutationId,
            kind = entity.kind,
            status = entity.status,
            occurredAt = entity.occurredAt,
            label = p.label,
            meal = p.meal,
            glucose = p.glucose,
            glucoseMeasuredAt = p.glucoseMeasuredAt,
            glucoseAgeMinutes = p.glucoseAgeMinutes,
            glucoseContextOnly = p.glucoseContextOnly,
            foodUnits = p.foodUnits,
            coefficient = p.coefficient,
            rawDose = p.rawDose,
            correctionUnits = p.correctionUnits,
            finalUnits = p.finalUnits,
            actualUnits = p.actualUnits,
            basalUnits = p.basalUnits,
            hasUnknownCarbs = p.hasUnknownCarbs,
            sickDay = p.sickDay,
            symptoms = p.symptoms,
            ketoneResult = p.ketoneResult,
            ketoneCheckedAt = p.ketoneCheckedAt,
            fatProteinHigh = p.fatProteinHigh,
            fatProteinLevel = p.fatProteinLevel,
            knownFatG = p.knownFatG,
            knownProteinG = p.knownProteinG,
            fpUnknownCount = p.fpUnknownCount,
            fpTipDoneCount = p.fpTipDoneCount,
            fpTipCount = p.fpTipCount,
            lateCheckMinutes = p.lateCheckMinutes,
            activity = p.activity,
            illness = p.illness,
            highFatProteinContext = p.highFatProteinContext,
            predictedEndGlucose = p.predictedEndGlucose,
            predictedLateGlucose = p.predictedLateGlucose,
            readings = p.readings,
            finalGlucose = p.finalGlucose,
            items = p.items,
            note = p.note,
            unverifiedImport = p.unverifiedImport,
            queueFailed = p.queueFailed,
            deletedAt = entity.deletedAt
        )
    }

    fun toPayloadJson(payload: EntryPayload): String = json.encodeToString(payload)
}
