package ir.example.diabetesnative.domain

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round
import kotlin.math.roundToInt

data class ReportReading(
    val value: Double,
    val atMs: Long,
    val label: String,
    val entryId: String,
    val kind: String
)

data class RangeBand(val label: String, val count: Int, val pct: Int?)

data class DailySummary(
    val dayKey: String,
    val labelJalali: String,
    val avg: Int?,
    val count: Int,
    val rapid: Double,
    val basal: Double,
    val carbsG: Int
)

data class RangeStats(
    val fromMs: Long,
    val toMs: Long,
    val days: Int,
    val readingsCount: Int,
    val avg: Int?,
    val median: Int?,
    val min: Int?,
    val max: Int?,
    val inRangePct: Int?,
    val belowPct: Int?,
    val abovePct: Int?,
    val hypoEvents: Int,
    val lowReadings: Int,
    val ketoneHighs: Int,
    val bands: List<RangeBand>,
    val sickDays: Int,
    val sickDayDatesJalali: List<String>,
    val pendingMeals: Int,
    val notInjectedMeals: Int,
    val unknownCarbsMeals: Int,
    val unverifiedCount: Int,
    val totalCarbsG: Int,
    val rapidUnits: Double,
    val basalUnits: Double,
    val mealsCount: Int,
    val snacksCount: Int,
    val coveragePct: Int,
    val readingsPerDay: Double,
    val hba1cEstimate: Double?,
    val daily: List<DailySummary>
)

/**
 * Exact Kotlin port of client/src/report-stats.ts:
 * - Deduplicates meal copies against standalone fingersticks within 20 minutes.
 * - Uses largest-remainder percents summing to 100.
 * - Uses Jalali-only dates for UI and sick-day lists.
 * - Gates eAG/HbA1c estimate on >=30 readings, >=14d span, and >=50% day coverage.
 */
object ReportStatsEngine {
    private val EATEN = setOf("injected", "no_insulin")

    fun percentsSum100(counts: List<Int>): List<Int?> {
        val total = counts.sum()
        if (total == 0) return counts.map { null }
        val exact = counts.map { (it.toDouble() / total) * 100.0 }
        val base = exact.map { floor(it).toInt() }.toMutableList()
        var rest = 100 - base.sum()
        val order = exact.indices.sortedByDescending { exact[it] - floor(exact[it]) }
        for (i in order) {
            if (rest <= 0) break
            base[i] = base[i] + 1
            rest -= 1
        }
        return base
    }

    fun extractReadings(entries: List<DomainEntry>): List<ReportReading> {
        data class AnchorReading(val r: ReportReading, val anchorMs: Long)
        val raw = mutableListOf<ReportReading>()
        val seenIds = mutableSetOf<String>()
        for (e in entries) {
            if (e.deletedAt != null || e.unverifiedImport || e.queueFailed) continue
            if (!seenIds.add("${e.kind}:${e.id}")) continue
            val atMs = JalaliCalendar.parseIsoMs(e.occurredAt) ?: continue
            when (e.kind) {
                "glucose", "meal" -> {
                    val g = e.glucose ?: continue
                    if (g < 20.0 || g > 800.0) continue
                    val measuredMs = e.glucoseMeasuredAt?.let { JalaliCalendar.parseIsoMs(it) }
                    val contextOnly = e.kind == "meal" && (
                        e.glucoseContextOnly ||
                            (e.glucoseAgeMinutes ?: 0.0) > 0.0 ||
                            (measuredMs != null && atMs - measuredMs > 0L)
                        )
                    val readingMs = if (contextOnly) (measuredMs ?: continue) else atMs
                    val label = e.label.ifBlank {
                        if (e.kind == "meal") "قبل ${MealKey.fromString(e.meal).fa}" else ""
                    }
                    raw += ReportReading(g, readingMs, label, e.id, e.kind)
                }
                "hypo" -> {
                    for (r in e.readings) {
                        if (r.glucose in 20.0..800.0) {
                            val ms = JalaliCalendar.parseIsoMs(r.at) ?: continue
                            raw += ReportReading(r.glucose, ms, "افت قند", e.id, "hypo")
                        }
                    }
                }
            }
        }
        raw.sortBy { it.atMs }
        val out = mutableListOf<AnchorReading>()
        for (r in raw) {
            var bestIdx = -1
            var bestDist = Long.MAX_VALUE
            out.forEachIndexed { idx, kept ->
                if (kept.r.value != r.value) return@forEachIndexed
                if (kept.r.kind != "meal" && r.kind != "meal") return@forEachIndexed
                val dist = abs(kept.anchorMs - r.atMs)
                if (dist <= 20 * 60_000L && dist < bestDist) {
                    bestIdx = idx
                    bestDist = dist
                }
            }
            if (bestIdx == -1) {
                out += AnchorReading(r, r.atMs)
            } else {
                val kept = out[bestIdx]
                val winner = if (kept.r.kind == "meal" && r.kind != "meal") r else kept.r
                val loser = if (winner === r) kept.r else r
                val mergedLabel = if (winner.label.isNotBlank() && winner.label != "دیگر") winner.label else loser.label
                out[bestIdx] = AnchorReading(winner.copy(label = mergedLabel), kept.anchorMs)
            }
        }
        return out.map { it.r }.sortedBy { it.atMs }
    }

    fun compute(
        entries: List<DomainEntry>,
        fromMs: Long,
        toMs: Long,
        hypoThreshold: Double = 70.0,
        ketoneThreshold: Int = 250
    ): RangeStats {
        val seenIds = mutableSetOf<String>()
        val inRangeAll = entries.filter { e ->
            if (e.deletedAt != null) return@filter false
            val t = JalaliCalendar.parseIsoMs(e.occurredAt) ?: return@filter false
            t in fromMs until toMs && seenIds.add("${e.kind}:${e.id}")
        }
        val inRange = inRangeAll.filter { !it.unverifiedImport && !it.queueFailed }
        val readings = extractReadings(entries).filter { it.atMs in fromMs until toMs }
        val values = readings.map { it.value }
        val avg = if (values.isNotEmpty()) values.average().roundToInt() else null
        val sortedVals = values.sorted()
        val median = if (sortedVals.isNotEmpty()) {
            val mid = sortedVals.size / 2
            if (sortedVals.size % 2 == 1) sortedVals[mid].roundToInt()
            else ((sortedVals[mid - 1] + sortedVals[mid]) / 2.0).roundToInt()
        } else null
        val days = max(1, ((toMs - fromMs) / 86_400_000.0).roundToInt())

        val bandCounts = listOf(
            values.count { it < 54.0 },
            values.count { it >= 54.0 && it < 70.0 },
            values.count { it in 70.0..180.0 },
            values.count { it > 180.0 && it <= 250.0 },
            values.count { it > 250.0 }
        )
        val bandPcts = percentsSum100(bandCounts)
        val bandLabels = listOf("زیر ۵۴", "۵۴ تا ۶۹", "۷۰ تا ۱۸۰", "۱۸۱ تا ۲۵۰", "بالای ۲۵۰")
        val bands = bandLabels.mapIndexed { i, lbl -> RangeBand(lbl, bandCounts[i], bandPcts[i]) }
        val triPcts = percentsSum100(listOf(bandCounts[0] + bandCounts[1], bandCounts[2], bandCounts[3] + bandCounts[4]))

        val dailyMap = linkedMapOf<String, MutableList<Double>>()
        val dailyRapid = mutableMapOf<String, Double>()
        val dailyBasal = mutableMapOf<String, Double>()
        val dailyCarbs = mutableMapOf<String, Double>()

        for (i in 0 until days) {
            val key = JalaliCalendar.tehranDayKey(fromMs + i * 86_400_000L + 3_600_000L)
            dailyMap.getOrPut(key) { mutableListOf() }
        }
        for (r in readings) {
            dailyMap.getOrPut(JalaliCalendar.tehranDayKey(r.atMs)) { mutableListOf() } += r.value
        }

        var totalCarbsG = 0.0
        var rapidUnits = 0.0
        var basalUnits = 0.0
        var mealsCount = 0
        var snacksCount = 0
        var pendingMeals = 0
        var notInjectedMeals = 0
        var unknownCarbsMeals = 0
        val sickKeys = sortedSetOf<String>()

        for (e in inRange) {
            val key = JalaliCalendar.tehranDayKey(e.occurredAt)
            if (e.sickDay || e.symptoms.isNotEmpty() || e.illness) sickKeys += key
            when (e.kind) {
                "meal" -> {
                    when (e.status) {
                        "pending" -> pendingMeals += 1
                        "not_injected" -> notInjectedMeals += 1
                        in EATEN -> {
                            if (e.hasUnknownCarbs) unknownCarbsMeals += 1
                            val carbs = (e.foodUnits ?: 0.0) * 15.0
                            totalCarbsG += carbs
                            dailyCarbs[key] = (dailyCarbs[key] ?: 0.0) + carbs
                            if (e.meal == "snack") snacksCount += 1 else mealsCount += 1
                            if (e.status == "injected") {
                                val u = e.actualUnits ?: e.finalUnits ?: 0.0
                                rapidUnits += u
                                dailyRapid[key] = (dailyRapid[key] ?: 0.0) + u
                            }
                        }
                    }
                }
                "basal" -> {
                    val u = e.basalUnits ?: 0.0
                    basalUnits += u
                    dailyBasal[key] = (dailyBasal[key] ?: 0.0) + u
                }
            }
        }

        val daily = dailyMap.entries.sortedBy { it.key }.map { (key, vals) ->
            DailySummary(
                dayKey = key,
                labelJalali = JalaliCalendar.formatJalaliFromKey(key),
                avg = if (vals.isNotEmpty()) vals.average().roundToInt() else null,
                count = vals.size,
                rapid = round((dailyRapid[key] ?: 0.0) * 10.0) / 10.0,
                basal = round((dailyBasal[key] ?: 0.0) * 10.0) / 10.0,
                carbsG = (dailyCarbs[key] ?: 0.0).roundToInt()
            )
        }
        val daysWithReadings = daily.count { it.count > 0 }
        val coveragePct = minOf(100, ((daysWithReadings.toDouble() / days) * 100.0).roundToInt())
        val spanDays = if (readings.size >= 2) (readings.last().atMs - readings.first().atMs) / 86_400_000.0 else 0.0
        val hba1c = if (avg != null && values.size >= 30 && spanDays >= 14.0 && coveragePct >= 50) {
            round(((avg + 46.7) / 28.7) * 10.0) / 10.0
        } else null

        return RangeStats(
            fromMs = fromMs,
            toMs = toMs,
            days = days,
            readingsCount = values.size,
            avg = avg,
            median = median,
            min = values.minOrNull()?.roundToInt(),
            max = values.maxOrNull()?.roundToInt(),
            inRangePct = triPcts[1],
            belowPct = triPcts[0],
            abovePct = triPcts[2],
            hypoEvents = inRange.count { it.kind == "hypo" },
            lowReadings = values.count { it < hypoThreshold },
            ketoneHighs = values.count { it >= ketoneThreshold },
            bands = bands,
            sickDays = sickKeys.size,
            sickDayDatesJalali = sickKeys.map { JalaliCalendar.formatJalaliFromKey(it) },
            pendingMeals = pendingMeals,
            notInjectedMeals = notInjectedMeals,
            unknownCarbsMeals = unknownCarbsMeals,
            unverifiedCount = inRangeAll.count { it.unverifiedImport },
            totalCarbsG = totalCarbsG.roundToInt(),
            rapidUnits = round(rapidUnits * 10.0) / 10.0,
            basalUnits = round(basalUnits * 10.0) / 10.0,
            mealsCount = mealsCount,
            snacksCount = snacksCount,
            coveragePct = coveragePct,
            readingsPerDay = round((values.size.toDouble() / days) * 10.0) / 10.0,
            hba1cEstimate = hba1c,
            daily = daily
        )
    }

    fun toCsv(entries: List<DomainEntry>): String {
        fun esc(v: String): String =
            if (v.any { it == ',' || it == '"' || it == '\n' }) "\"${v.replace("\"", "\"\"")}\"" else v

        val header = "تاریخ شمسی,ساعت تهران,نوع,برچسب/وعده,قند,واحد غذا,انسولین تزریق‌شده,وضعیت,کتون,روز بیماری,یادداشت"
        val kindFa = mapOf("glucose" to "قند", "meal" to "غذا و انسولین", "basal" to "پایه", "hypo" to "افت قند", "note" to "یادداشت")
        val rows = entries.filter { it.deletedAt == null }.sortedBy { it.occurredAt }.map { e ->
            listOf(
                JalaliCalendar.formatJalali(e.occurredAt),
                JalaliCalendar.formatTehranTimeFa(e.occurredAt),
                kindFa[e.kind] ?: e.kind,
                e.label.ifBlank { if (e.kind == "meal") MealKey.fromString(e.meal).fa else "" },
                if (e.glucoseContextOnly) "" else (e.glucose?.roundToInt()?.toString() ?: ""),
                e.foodUnits?.toString() ?: "",
                if (e.kind == "basal") (e.basalUnits?.toString() ?: "") else if (e.status == "injected") ((e.actualUnits ?: e.finalUnits)?.toString() ?: "") else "",
                e.status,
                Standards.ketoneLabelFa(e.ketoneResult),
                if (e.sickDay) "بله" else "",
                e.note
            ).joinToString(",") { esc(it) }
        }
        return "\uFEFF" + (listOf(header) + rows).joinToString("\n")
    }
}
