package ir.example.diabetesnative

import ir.example.diabetesnative.data.BackupMigration
import ir.example.diabetesnative.data.CompanionPermissions
import ir.example.diabetesnative.data.EntryEntity
import ir.example.diabetesnative.data.EntryMapper
import ir.example.diabetesnative.data.EntryPayload
import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.SettingsValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MigrationAndSecurityTest {
    @Test
    fun restoreTwiceProducesZeroDuplicates() {
        val settings = AppSettings(basalUnits = 12.0, basalTime = "21:00")
        val entry = EntryEntity(
            id = "m-1",
            clientMutationId = "mut-1",
            kind = "meal",
            status = "injected",
            occurredAt = "2026-12-26T12:00:00Z",
            payloadJson = EntryMapper.toPayloadJson(
                EntryPayload(meal = "lunch", glucose = 130.0, foodUnits = 3.0, actualUnits = 3.5)
            ),
            updatedAtMs = 1000L
        )
        val exported = BackupMigration.exportBundle(settings, listOf(entry), "2026-12-26T12:05:00Z")

        val (firstRes, firstData) = BackupMigration.parseAndPrepareImport(exported, emptyList())
        assertTrue(firstRes.ok)
        assertEquals(1, firstRes.importedEntries)
        assertEquals(0, firstRes.skippedDuplicates)

        val (secondRes, secondData) = BackupMigration.parseAndPrepareImport(exported, firstData.second)
        assertTrue(secondRes.ok)
        assertEquals(0, secondRes.importedEntries)
        assertEquals(1, secondRes.skippedDuplicates)
        assertTrue(secondData.second.isEmpty())
    }

    @Test
    fun backupRejectsForbiddenPrototypeKeys() {
        val malicious = """{"settings":{"__proto__":{"isAdmin":true}},"entries":[]}"""
        val (res, _) = BackupMigration.parseAndPrepareImport(malicious, emptyList())
        assertFalse(res.ok)
    }

    @Test
    fun r1CompanionRoleCanConfirmPendingMealButCannotEditSettingsOrInjectedMeal() {
        assertTrue(CompanionPermissions.canConfirmPendingMeal("use"))
        assertTrue(CompanionPermissions.canConfirmPendingMeal("manager"))
        assertFalse(CompanionPermissions.canEditInjectedMeal("use"))
        assertFalse(CompanionPermissions.canEditSettings("use"))
        assertTrue(CompanionPermissions.canDeleteEntry("use", "pending"))
        assertFalse(CompanionPermissions.canDeleteEntry("use", "injected"))
    }

    @Test
    fun r8NetworkErrorMaskingNeverLeaksTokensOrHeaders() {
        val masked = CompanionPermissions.maskNetworkError("HTTP 401 Authorization: Bearer secret-token-123")
        assertFalse(masked.contains("secret-token"))
        assertFalse(masked.contains("Bearer"))
    }

    @Test
    fun settingsValidationEnforcesNightConsistencyAndDoctorGates() {
        val badNight = AppSettings(
            basalUnits = 10.0,
            nightCheckEnabled = true,
            nightCheckTime = "03:00",
            reminders = ir.example.diabetesnative.domain.ReminderSettings(night = false)
        )
        assertTrue(SettingsValidation.validate(badNight).any { it.field == "nightCheckEnabled" })

        val badExact = AppSettings(
            basalUnits = 10.0,
            exactThresholdBehavior = "up",
            exactThresholdDoctorConfirmed = false
        )
        assertTrue(SettingsValidation.validate(badExact).any { it.field == "exactThresholdBehavior" })
    }
}
