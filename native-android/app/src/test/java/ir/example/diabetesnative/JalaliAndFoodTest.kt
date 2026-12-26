package ir.example.diabetesnative

import ir.example.diabetesnative.domain.FoodBankItem
import ir.example.diabetesnative.domain.FoodEngine
import ir.example.diabetesnative.domain.FoodNutrientValue
import ir.example.diabetesnative.domain.FoodReference
import ir.example.diabetesnative.domain.FoodUnitsBlock
import ir.example.diabetesnative.domain.JalaliCalendar
import ir.example.diabetesnative.domain.PersianDigits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JalaliAndFoodTest {
    @Test
    fun jalaliLeapYearAndNowruzConversion() {
        assertTrue(JalaliCalendar.isLeapJalaliYear(1403))
        assertFalse(JalaliCalendar.isLeapJalaliYear(1404))
        assertEquals(30, JalaliCalendar.daysInJalaliMonth(1403, 12))
        assertEquals(29, JalaliCalendar.daysInJalaliMonth(1404, 12))
        assertNotNull(JalaliCalendar.parseJalali("1403/12/30"))
        assertNull(JalaliCalendar.parseJalali("1404/12/30"))
        val nowruz = JalaliCalendar.toJalali(2025, 3, 21)
        assertEquals(1404, nowruz.jy)
        assertEquals(1, nowruz.jm)
        assertEquals(1, nowruz.jd)
    }

    @Test
    fun persianDigitsAndDecimalParsing() {
        assertEquals(1.5, PersianDigits.parseDecimalInput("۱٫۵")!!, 0.001)
        assertEquals(2.25, PersianDigits.parseDecimalInput("۲,۲۵")!!, 0.001)
        assertNull(PersianDigits.parseDecimalInput("۱٫"))
        assertEquals("۱۲٫۵", PersianDigits.faNumber(12.5))
    }

    @Test
    fun c27NaturalReferenceLabelsAvoidAwkwardPrefix() {
        assertEquals("هر کاسه کوچک", FoodEngine.perReferenceLabelFa("یک کاسه کوچک"))
        assertEquals("هر لیوان", FoodEngine.perReferenceLabelFa("۱ لیوان"))
        assertEquals("هر ۳۰ گرم", FoodEngine.perReferenceLabelFa("۳۰ گرم"))
    }

    @Test
    fun zeroUnitFoodsSumRealCarbsAndOverflowAbove7Grams() {
        val salad = FoodBankItem(
            id = "salad",
            name_fa = "سالاد شیرازی",
            reference = FoodReference("۱ کاسه"),
            carbs_g = FoodNutrientValue(typical = 5.0),
            food_units = FoodUnitsBlock(typical = 0.0)
        )
        val single = FoodEngine.combineSelectedFoods(listOf(salad to 1.0))
        assertEquals(0.0, single.totalFoodUnits, 0.001)

        // 2 bowls = 10 g real carbs -> 3 g overflow above 7 g allowance -> 0.2 units
        val doubleBowl = FoodEngine.combineSelectedFoods(listOf(salad to 2.0))
        assertEquals(0.2, doubleBowl.totalFoodUnits, 0.001)
        assertEquals(7.0, doubleBowl.freeZeroAllowanceUsedG, 0.001)
    }

    @Test
    fun unknownFoodCarbSetsHasUnknownCarbsFlag() {
        val mystery = FoodBankItem(
            id = "m1",
            name_fa = "غذای نامشخص",
            carbs_g = FoodNutrientValue(typical = null),
            food_units = FoodUnitsBlock(typical = 0.0)
        )
        val combined = FoodEngine.combineSelectedFoods(listOf(mystery to 1.0))
        assertTrue(combined.hasUnknownCarbs)
    }
}
