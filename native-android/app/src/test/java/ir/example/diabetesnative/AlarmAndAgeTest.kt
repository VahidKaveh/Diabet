package ir.example.diabetesnative

import ir.example.diabetesnative.domain.AlarmEngine
import ir.example.diabetesnative.domain.AlarmKind
import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.BedtimeCheck
import ir.example.diabetesnative.domain.BedtimeDecision
import ir.example.diabetesnative.domain.DomainEntry
import ir.example.diabetesnative.domain.GlucoseAge
import ir.example.diabetesnative.domain.HypoReading
import ir.example.diabetesnative.domain.KetoneGuidance
import ir.example.diabetesnative.domain.KetoneLevel
import ir.example.diabetesnative.domain.KetoneReadingLite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AlarmAndAgeTest {
    private val settings = AppSettings(
        basalUnits = 10.0,
        hypoThreshold = 70.0,
        hypoMinutes = 15,
        ketoneThreshold = 220,
        ketonePersistenceMinutes = 120
    )

    @Test
    fun exactMsStaleGlucoseBoundary30m00sVs30m15s() {
        val t0 = Instant.parse("2026-12-26T10:00:00Z")
        val at30m00 = GlucoseAge.assess(t0.toString(), t0.toEpochMilli() + 30 * 60_000L, foodUnits = 2.0)
        assertFalse(at30m00.stale)
        assertFalse(at30m00.needsNewTest)

        val at30m15 = GlucoseAge.assess(t0.toString(), t0.toEpochMilli() + 30 * 60_000L + 15_000L, foodUnits = 2.0)
        assertTrue(at30m15.stale)
        assertTrue(at30m15.needsNewTest)
    }

    @Test
    fun r2RecoveryInsideSameHypoEventStopsAlarmImmediately() {
        val start = Instant.parse("2026-12-26T10:00:00Z")
        val retest = Instant.parse("2026-12-26T10:12:00Z")
        val now = Instant.parse("2026-12-26T10:30:00Z")

        val entry = DomainEntry(
            id = "h-1",
            kind = "hypo",
            status = "done",
            occurredAt = start.toString(),
            glucose = 58.0,
            readings = listOf(
                HypoReading(58.0, start.toString()),
                HypoReading(96.0, retest.toString())
            ),
            finalGlucose = 96.0
        )
        val alarms = AlarmEngine.checkAlarms(now.toEpochMilli(), settings, listOf(entry))
        assertTrue(alarms.none { it.kind == AlarmKind.hypoRetest })
    }

    @Test
    fun alarmHorizonsMatchSpecification() {
        assertEquals(180, AlarmEngine.horizonMinutes(AlarmKind.hypoRetest))
        assertEquals(720, AlarmEngine.horizonMinutes(AlarmKind.highRecheck))
        assertEquals(240, AlarmEngine.horizonMinutes(AlarmKind.twoHour))
    }

    @Test
    fun r7BedtimeCheckUsesConfiguredKetoneThreshold() {
        val now = Instant.parse("2026-12-26T19:00:00Z")
        val readAt = Instant.parse("2026-12-26T18:40:00Z")
        val last = GlucoseAge.MeasuredReading(230.0, readAt.toString(), readAt.toEpochMilli(), "دو ساعت بعد غذا")

        val dec = BedtimeCheck.decide(
            nowMs = now.toEpochMilli(),
            entries = emptyList(),
            lastReading = last,
            twoHourMinutes = 120,
            hypoThreshold = 70.0,
            ketoneThreshold = 220.0
        )
        assertTrue(dec is BedtimeDecision.Test && dec.reason == "high")
    }

    @Test
    fun ketoneGuidanceIgnoresYesterdaysHighSeparatedByMoreThan6Hours() {
        val now = Instant.parse("2026-12-26T12:00:00Z").toEpochMilli()
        val oldHigh = KetoneReadingLite(glucose = 290.0, atMs = now - 10 * 3_600_000L)
        val decision = KetoneGuidance.decide(
            glucose = 265.0,
            nowMs = now,
            threshold = 250,
            persistenceMinutes = 120,
            priorReadings = listOf(oldHigh)
        )
        assertEquals(KetoneLevel.watch, decision.level)
        assertEquals("single_high", decision.reason)
    }
}
