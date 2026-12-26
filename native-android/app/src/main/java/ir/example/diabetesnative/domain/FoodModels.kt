package ir.example.diabetesnative.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round

@Serializable
data class FoodBankFile(
    val schema_version: Int = 1,
    val title_fa: String = "",
    val food_unit_carbs_g: Double = 15.0,
    val family_rules_fa: List<String> = emptyList(),
    val notes_fa: List<String> = emptyList(),
    val categories_fa: List<String> = emptyList(),
    val item_count: Int = 0,
    val items: List<FoodBankItem> = emptyList()
)

@Serializable
data class FoodReference(
    val label_fa: String = "",
    val grams: Double? = null,
    val milliliters: Double? = null
)

@Serializable
data class FoodNutrientValue(
    val typical: Double? = null,
    val min: Double? = null,
    val max: Double? = null,
    val approximate: Boolean = true,
    val level: String? = null
)

@Serializable
data class FoodUnitsBlock(
    val typical: Double = 0.0,
    val basis_carbs_g: Double = 15.0
)

@Serializable
data class FoodFatProtein(
    val fat_g: FoodNutrientValue? = null,
    val protein_g: FoodNutrientValue? = null,
    val late_effect_level: String = "unknown",
    val tip_fa: String? = null,
    val tip_fat_reduction: Double = 0.0,
    val tip_protein_reduction: Double = 0.0,
    val note_fa: String? = null
)

@Serializable
data class FoodBankItem(
    val id: String,
    val name_fa: String,
    val category_fa: String = "",
    val reference: FoodReference = FoodReference(),
    val carbs_g: FoodNutrientValue = FoodNutrientValue(),
    val food_units: FoodUnitsBlock = FoodUnitsBlock(),
    val confidence_fa: String = "",
    val uncertainty_note_fa: String = "",
    val family_rule: Boolean = false,
    val fat_protein: FoodFatProtein? = null,
    val isCustom: Boolean = false
)

data class CombinedFoodTotals(
    val totalFoodUnits: Double,
    val totalCarbsG: Double,
    val freeZeroAllowanceUsedG: Double,
    val zeroOverflowUnits: Double,
    val hasUnknownCarbs: Boolean
)

/**
 * Food bank loader, Persian normalizer/search ranking, C27 natural unit labels,
 * combined zero-unit allowance guard (7 g free), and family-rounded scaling.
 */
object FoodEngine {
    const val FOOD_PAGE_SIZE = 5
    const val ZERO_FOOD_FREE_CARBS_G = 7.0

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parseFoodBank(jsonText: String): FoodBankFile =
        jsonParser.decodeFromString(FoodBankFile.serializer(), jsonText)

    private val SEARCH_SYNONYMS: Map<String, List<String>> = mapOf(
        "اوریو" to listOf("بیسکویت کرم دار"),
        "کوکا" to listOf("نوشابه"),
        "کوکاکولا" to listOf("نوشابه"),
        "پپسی" to listOf("نوشابه"),
        "ابمیوه" to listOf("اب پرتقال", "اب سیب", "اب انگور"),
        "اب میوه" to listOf("اب پرتقال", "اب سیب", "اب انگور"),
        "مویز" to listOf("کشمش"),
        "قیسی" to listOf("برگه زردالو"),
        "پاستیل" to listOf("ابنبات"),
        "نیمرو" to listOf("تخم مرغ"),
        "سوپ" to listOf("اش"),
        "نودل" to listOf("ماکارونی"),
        "اسپاگتی" to listOf("ماکارونی"),
        "لاته" to listOf("قهوه"),
        "هات چاکلت" to listOf("شیر کاکائو"),
        "لبو" to listOf("سیب زمینی اب پز"),
        "اناناس" to listOf("چیپس میوه خشک"),
        "البالو" to listOf("البالو خشک", "البالو پلو")
    )

    private val PREFERRED_FIRST: Map<String, String> = mapOf(
        "پنیر" to "plain-cheese",
        "ماست" to "yogurt-small",
        "چیپس" to "chips",
        "مرغ" to "chicken",
        "سبزی" to "sabzi-khordan",
        "سالاد" to "shirazi-salad",
        "کدو" to "zucchini",
        "جو" to "barley-bread",
        "بادام" to "almond",
        "شیر" to "milk",
        "نان" to "sangak",
        "برنج" to "cooked-rice",
        "تخم مرغ" to "egg",
        "اب" to "water",
        "چای" to "unsweetened-tea",
        "نوشابه" to "diet-soda"
    )

    private val DERIVATIVE_SUFFIXES = listOf("ینی", "ه", "مال", "ازی", "ین", "ک", "چه")

    val FREQUENT_SEED_IDS = listOf(
        "barley-bread", "cooked-rice", "estamboli", "chicken", "doogh",
        "cucumber", "mixed-nuts", "egg", "plain-cheese"
    )

    fun normalizeFa(s: String): String {
        return PersianDigits.normalizeDigits(s)
            .replace(Regex("[يى]"), "ی")
            .replace('ك', 'ک')
            .replace('ة', 'ه')
            .replace('ؤ', 'و')
            .replace(Regex("[إأآ]"), "ا")
            .replace('ۀ', 'ه')
            .replace(Regex("[\u064B-\u065F\u0670\u0640]"), "")
            .replace(Regex("[\u200C\u200D]"), " ")
            .replace(Regex("[/()،:؛\\-–—+]"), " ")
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * C27 natural unit label: avoids awkward «هر یک کاسه» / «هر ۱ ...» phrasing.
     */
    fun perReferenceLabelFa(referenceLabelFa: String): String {
        val clean = referenceLabelFa.trim()
        if (clean.isEmpty()) return "در هر مقدار مرجع"
        return when {
            clean.startsWith("هر ") -> clean
            clean.startsWith("یک ") -> "هر ${clean.removePrefix("یک ").trim()}"
            clean.startsWith("۱ ") -> "هر ${clean.removePrefix("۱ ").trim()}"
            clean.startsWith("1 ") -> "هر ${clean.removePrefix("1 ").trim()}"
            else -> "هر $clean"
        }
    }

    /**
     * Exact family-rounded scaling from client/src/food-list.ts.
     */
    fun scaledFoodUnits(item: FoodBankItem, factor: Double): Double {
        if (!factor.isFinite() || factor <= 0.0) return 0.0
        val carbs = item.carbs_g.typical ?: return 0.0
        val carbUnits = carbs / 15.0
        val typical = item.food_units.typical
        val unitBase = if (typical > carbUnits + 0.05 && factor > 1.0) carbUnits else typical
        return round(max(0.0, unitBase * factor) * 100.0) / 100.0
    }

    /**
     * Zero-unit foods are zero individually in normal portions, but their REAL carbohydrates sum together.
     * Above ZERO_FOOD_FREE_CARBS_G (7 g), the overflow counts as food units.
     */
    fun combineSelectedFoods(selections: List<Pair<FoodBankItem, Double>>): CombinedFoodTotals {
        var countedUnits = 0.0
        var totalCarbsG = 0.0
        var zeroFoodCarbsG = 0.0
        var hasUnknownCarbs = false

        for ((item, factor) in selections) {
            if (!factor.isFinite() || factor <= 0.0) continue
            val carbsTypical = item.carbs_g.typical
            if (carbsTypical == null || !carbsTypical.isFinite()) {
                hasUnknownCarbs = true
                continue
            }
            val carbs = carbsTypical * factor
            totalCarbsG += carbs
            if (item.food_units.typical <= 0.0) {
                zeroFoodCarbsG += carbs
            } else {
                countedUnits += scaledFoodUnits(item, factor)
            }
        }
        val overflowG = max(0.0, zeroFoodCarbsG - ZERO_FOOD_FREE_CARBS_G)
        val overflowUnits = overflowG / 15.0
        val totalUnits = round((countedUnits + overflowUnits) * 100.0) / 100.0
        return CombinedFoodTotals(
            totalFoodUnits = totalUnits,
            totalCarbsG = round(totalCarbsG * 10.0) / 10.0,
            freeZeroAllowanceUsedG = round(minOf(zeroFoodCarbsG, ZERO_FOOD_FREE_CARBS_G) * 10.0) / 10.0,
            zeroOverflowUnits = round(overflowUnits * 100.0) / 100.0,
            hasUnknownCarbs = hasUnknownCarbs
        )
    }

    private fun tokenScore(words: List<String>, segments: List<String>, token: String): Double {
        if (segments.any { it == token }) return 0.0
        val first = words.firstOrNull() ?: ""
        if (first == token) return 1.0
        if (first.startsWith(token)) {
            return if (DERIVATIVE_SUFFIXES.contains(first.removePrefix(token))) 4.5 else 2.0
        }
        var best = Double.POSITIVE_INFINITY
        for (w in words) {
            val inWithout = segments.any { it.startsWith("بدون ") && it.split(" ").contains(w) }
            val penalty = if (inWithout) 3.0 else 0.0
            when {
                w == token -> best = minOf(best, 3.0 + penalty)
                w.startsWith(token) -> {
                    val suffix = w.removePrefix(token)
                    best = minOf(best, (if (DERIVATIVE_SUFFIXES.contains(suffix)) 5.5 else 4.0) + penalty)
                }
                token.length > 2 && w.contains(token) -> best = minOf(best, 6.0 + penalty)
            }
        }
        return best
    }

    fun rank(food: FoodBankItem, queryNorm: String): Double {
        val nameNorm = normalizeFa(food.name_fa)
        val segments = food.name_fa.split(Regex("[/()]")).map { normalizeFa(it) }.filter { it.isNotEmpty() }
        val words = nameNorm.split(" ").filter { it.isNotEmpty() }
        val catWords = normalizeFa(food.category_fa).split(" ")

        fun scoreFor(q: String): Double {
            val tokens = q.split(" ").filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return Double.POSITIVE_INFINITY
            var total = 0.0
            for (token in tokens) {
                val sc = tokenScore(words, segments, token)
                if (!sc.isFinite()) {
                    if (catWords.contains(token)) {
                        total += 8.0
                        continue
                    }
                    return Double.POSITIVE_INFINITY
                }
                total += sc
            }
            when {
                nameNorm == q -> total -= 10.0
                segments.any { it == q } -> total -= 9.0
                nameNorm.startsWith("$q ") -> total -= 5.0
            }
            return total
        }

        var best = scoreFor(queryNorm)
        val qNoSpace = queryNorm.replace(" ", "")
        if (qNoSpace.length >= 3) {
            val nameNoSpace = nameNorm.replace(" ", "")
            when {
                nameNoSpace == qNoSpace -> best = minOf(best, -8.0)
                segments.any { it.replace(" ", "") == qNoSpace } -> best = minOf(best, -7.0)
                nameNoSpace.startsWith(qNoSpace) -> best = minOf(best, 0.5)
                nameNoSpace.contains(qNoSpace) -> best = minOf(best, 2.5)
            }
        }
        if (PREFERRED_FIRST[queryNorm] == food.id) best = minOf(best, -6.0)
        SEARCH_SYNONYMS[queryNorm]?.forEachIndexed { idx, alt ->
            val altNorm = normalizeFa(alt)
            val sc = scoreFor(altNorm)
            val direct = nameNorm == altNorm || nameNorm.startsWith("$altNorm ") ||
                segments.any { it == altNorm || it.startsWith("$altNorm ") }
            if (sc.isFinite() && direct) {
                best = minOf(best, -4.0 + idx + max(0.0, sc) * 0.01)
            }
        }
        return best
    }

    fun search(foods: List<FoodBankItem>, rawQuery: String): List<FoodBankItem> {
        val q = normalizeFa(rawQuery)
        if (q.isEmpty()) return emptyList()
        return foods
            .map { it to rank(it, q) }
            .filter { it.second.isFinite() }
            .sortedWith(compareBy({ it.second }, { it.first.name_fa.length }, { it.first.name_fa }))
            .map { it.first }
    }

    fun frequentFoods(entries: List<DomainEntry>, limit: Int = 8): List<Pair<String, Double>> {
        val countMap = linkedMapOf<String, Pair<Int, Double>>() // id -> (count, latestFactor)
        val sorted = entries.filter { it.deletedAt == null && it.kind == "meal" }
            .sortedByDescending { it.occurredAt }
        for (e in sorted) {
            for (item in e.items) {
                if (item.foodId.isBlank() || item.foodId.startsWith("unknown:")) continue
                val existing = countMap[item.foodId]
                if (existing != null) {
                    countMap[item.foodId] = (existing.first + 1) to existing.second
                } else {
                    countMap[item.foodId] = 1 to if (item.factor > 0.0) item.factor else 1.0
                }
            }
        }
        val out = countMap.entries
            .sortedByDescending { it.value.first }
            .take(limit)
            .map { it.key to it.value.second }
            .toMutableList()
        for (seedId in FREQUENT_SEED_IDS) {
            if (out.size >= limit) break
            if (out.none { it.first == seedId }) out += seedId to 1.0
        }
        return out
    }
}
