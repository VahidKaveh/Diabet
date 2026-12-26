package ir.example.diabetesnative

import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.DoseContext
import ir.example.diabetesnative.domain.DoseEngine
import ir.example.diabetesnative.domain.DoseOutcome
import ir.example.diabetesnative.domain.FatProteinSettings
import ir.example.diabetesnative.domain.LearningSettings
import ir.example.diabetesnative.domain.MealCoefficients
import ir.example.diabetesnative.domain.MealKey
import ir.example.diabetesnative.domain.SnackRuleEngine
import ir.example.diabetesnative.domain.SnackRuleSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DoseEngineTest {
    private val settings = AppSettings(
        basalUnits = 10.0,
        coefficients = MealCoefficients(breakfast = 1.5, lunch = 1.2, dinner = 1.0, snack = 1.0),
        threshold = 150.0,
        correctionDivisor = 50.0,
        roundingStep = 0.5,
        hypoThreshold = 70.0,
        ketoneThreshold = 240
    )

    @Test
    fun hypoAlwaysOverridesMealDoseAndWarnsOnSickDay() {
        val res = DoseEngine.calculate(
            glucose = 62.0,
            foodUnits = 4.0,
            meal = MealKey.dinner,
            settings = settings,
            ctx = DoseContext(sickDay = true)
        )
        assertEquals(DoseOutcome.hypo, res.outcome)
        assertEquals(0.0, res.finalUnits, 0.001)
        assertNotNull(res.ketoneWarningFa)
    }

    @Test
    fun unknownCarbsNeverSilentlyBecomeZero() {
        val res = DoseEngine.calculate(
            glucose = 120.0,
            foodUnits = 0.0,
            meal = MealKey.snack,
            settings = settings,
            ctx = DoseContext(hasUnknownCarbs = true)
        )
        assertEquals(DoseOutcome.ask, res.outcome)
        assertEquals(0.0, res.finalUnits, 0.001)
    }

    @Test
    fun exactThresholdRoundsDownUnlessDoctorConfirmed() {
        // raw = 0.5 * 1.5 = 0.75 -> exact midpoint of 0.5 step
        val downRes = DoseEngine.calculate(120.0, 0.5, MealKey.breakfast, settings)
        assertEquals(0.5, downRes.finalUnits, 0.001)

        val upRes = DoseEngine.calculate(
            120.0, 0.5, MealKey.breakfast,
            settings.copy(exactThresholdBehavior = "up", exactThresholdDoctorConfirmed = true)
        )
        assertEquals(1.0, upRes.finalUnits, 0.001)
    }

    @Test
    fun fatProteinExtraAddedAfterMainRounding() {
        val res = DoseEngine.calculate(
            glucose = 120.0,
            foodUnits = 2.0,
            meal = MealKey.dinner,
            settings = settings,
            ctx = DoseContext(fatProteinExtraUnits = 0.3)
        )
        // base = 2.0 * 1.0 = 2.0, fatExtra = ceil(0.3 / 0.5) * 0.5 = 0.5 -> 2.5
        assertEquals(2.0, res.roundedBaseUnits, 0.001)
        assertEquals(0.5, res.fatExtraUnits, 0.001)
        assertEquals(2.5, res.finalUnits, 0.001)
    }

    @Test
    fun contextOnlyGlucoseSkipsCorrectionAndShowsNonContradictoryKetoneNote() {
        val res = DoseEngine.calculate(
            glucose = 280.0,
            foodUnits = 0.0,
            meal = MealKey.snack,
            settings = settings,
            ctx = DoseContext(glucoseContextOnly = true)
        )
        assertEquals(0.0, res.correctionUnits, 0.001)
        assertTrue(res.ketoneWarningFa?.contains("تازه") == true)
    }

    @Test
    fun snackRuleNeverReducesDoseWithoutDoctorConfirmation() {
        val nowMs = 1_700_000_000_000L
        val res = SnackRuleEngine.decide(
            glucose = 120.0,
            foodUnits = 1.0,
            rawDose = 1.0,
            nowMs = nowMs,
            injections = listOf(4.0 to (nowMs - 90 * 60_000L)),
            rule = SnackRuleSettings(enabled = true, doctorConfirmed = false),
            learningSettings = LearningSettings(enabled = true, applyToDose = false, doctorConfirmed = false)
        )
        assertFalse(res.applied)
        assertEquals(0.0, res.iobSubtracted, 0.001)
    }

    @Test
    fun randomizedMonotonicityAndNonNegativeInvariant() {
        val rng = Random(42)
        repeat(200) {
            val g = rng.nextDouble(75.0, 380.0)
            val fu1 = rng.nextDouble(0.0, 6.0)
            val fu2 = fu1 + rng.nextDouble(0.1, 2.0)
            val r1 = DoseEngine.calculate(g, fu1, MealKey.lunch, settings)
            val r2 = DoseEngine.calculate(g, fu2, MealKey.lunch, settings)
            assertTrue(r1.finalUnits >= 0.0)
            assertTrue(r2.finalUnits >= r1.finalUnits)
            assertTrue(r1.explanation.formulaFa.isNotBlank())
            assertTrue(r1.explanation.citationFa.contains("ISPAD"))
        }
    }
}
