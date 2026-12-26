package ir.example.diabetesnative.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.data.CompanionPermissions
import ir.example.diabetesnative.domain.AlarmEngine
import ir.example.diabetesnative.domain.BedtimeCheck
import ir.example.diabetesnative.domain.BedtimeDecision
import ir.example.diabetesnative.domain.DueKind
import ir.example.diabetesnative.domain.GlucoseAge
import ir.example.diabetesnative.domain.JalaliCalendar
import ir.example.diabetesnative.domain.NextStepEngine
import ir.example.diabetesnative.domain.PersianDigits

@Composable
fun HomeScreen(
    state: MainUiState,
    onGoGlucose: (String?) -> Unit,
    onGoFood: () -> Unit,
    onGoHypo: () -> Unit,
    onGoSettings: () -> Unit,
    onLogBasal: () -> Unit,
    onConfirmPending: (String, Boolean) -> Unit,
    onSnoozeAlarm: (String) -> Unit
) {
    val nowMs = System.currentTimeMillis()
    val s = state.settings
    val lastReading = remember(state.entries) { GlucoseAge.lastMeasuredReading(state.entries) }
    val pendingMeals = remember(state.entries) { state.entries.filter { it.kind == "meal" && it.status == "pending" } }
    val dueAlarms = remember(state.entries, s, state.prefs.snoozedUntil, state.prefs.activeHypoStartedAtIso) {
        AlarmEngine.dueAlarms(nowMs, s, state.entries, state.prefs.snoozedUntil, state.prefs.activeHypoStartedAtIso)
    }
    val nextAlarm = remember(state.entries, s, state.prefs.activeHypoStartedAtIso) {
        AlarmEngine.upcomingAlarms(nowMs, s, state.entries, state.prefs.activeHypoStartedAtIso).firstOrNull()
    }
    val nextStep = remember(state.entries, s, nextAlarm) {
        NextStepEngine.decide(nowMs, state.entries, s, nextAlarm)
    }

    var bedtimeDecisionText by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Jalali date header
        item {
            Text(
                text = JalaliCalendar.formatJalaliWithWeekday(nowMs),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Fresh install welcome card (single calm card, never duplicate red banner)
        if (!s.hasConfiguredRegimen) {
            item {
                SectionCard(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        text = "شروع تنظیمات اولیه پزشک",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "برای محاسبه دقیق دوز، مقدار انسولین پایه و ضریب‌های تجویزشده پزشک را در تنظیمات وارد کن.",
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    PrimaryTouchButton(
                        text = "رفتن به تنظیمات پزشک",
                        onClick = onGoSettings,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Urgent pending meal confirmations (R1: companion use/manager can tap «زدم» or «نزدم»)
        if (pendingMeals.isNotEmpty()) {
            item {
                val meal = pendingMeals.first()
                SectionCard(containerColor = WarnAmberBg) {
                    Text(
                        text = "تأیید تزریق ${meal.label.ifBlank { "وعده" }}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = WarnAmber
                    )
                    Text(
                        text = "مقدار پیشنهادی: ${PersianDigits.faNumber(meal.finalUnits ?: 0.0, 2)} واحد — ساعت ${JalaliCalendar.formatTehranTimeFa(meal.occurredAt)}"
                    )
                    if (CompanionPermissions.canConfirmPendingMeal(state.role)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PrimaryTouchButton(
                                text = "زدم",
                                onClick = { onConfirmPending(meal.id, true) },
                                modifier = Modifier.weight(1f)
                            )
                            SecondaryTouchButton(
                                text = "نزدم",
                                onClick = { onConfirmPending(meal.id, false) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // Due alarms banner (urgent hypo / overdue checks)
        if (dueAlarms.isNotEmpty()) {
            item {
                val top = dueAlarms.first()
                SectionCard(containerColor = if (top.urgent) AlertRedBg else WarnAmberBg) {
                    Text(
                        text = top.titleFa,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (top.urgent) AlertRed else WarnAmber
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrimaryTouchButton(
                            text = if (top.action == "hypo") "بررسی افت قند" else if (top.action == "home") "ثبت انسولین پایه" else "ثبت قند الان",
                            onClick = {
                                when {
                                    top.action == "hypo" -> onGoHypo()
                                    top.action == "home" -> onLogBasal()
                                    top.action.startsWith("glucose:") -> onGoGlucose(top.action.removePrefix("glucose:"))
                                    else -> onGoGlucose(null)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (!top.urgent) {
                            SecondaryTouchButton(
                                text = "۱۵ دقیقه بعد",
                                onClick = { onSnoozeAlarm(top.id) }
                            )
                        }
                    }
                }
            }
        }

        // Mother-first Next Step card
        if (s.hasConfiguredRegimen && pendingMeals.isEmpty()) {
            item {
                SectionCard {
                    Text(
                        text = "قدم بعدی",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    when {
                        nextStep.due.contains(DueKind.basal) -> {
                            Text("وقت ثبت انسولین پایه (${PersianDigits.faNumber(s.basalUnits, 2)} واحد) است.")
                            PrimaryTouchButton("ثبت انسولین پایه", onClick = onLogBasal, modifier = Modifier.fillMaxWidth())
                        }
                        nextStep.due.contains(DueKind.twoHour) -> {
                            Text("وقت تست قند دو ساعت بعد غذا است.")
                            PrimaryTouchButton("ثبت قند الان", onClick = { onGoGlucose("دو ساعت بعد غذا") }, modifier = Modifier.fillMaxWidth())
                        }
                        nextStep.due.contains(DueKind.bedtime) -> {
                            Text("وقت تست قند قبل خواب است.")
                            PrimaryTouchButton("ثبت قند قبل خواب", onClick = { onGoGlucose("قبل خواب") }, modifier = Modifier.fillMaxWidth())
                        }
                        nextStep.due.contains(DueKind.night) -> {
                            Text("وقت تست قند شب طبق برنامه پزشک است.")
                            PrimaryTouchButton("ثبت قند شب", onClick = { onGoGlucose("۳ بامداد") }, modifier = Modifier.fillMaxWidth())
                        }
                        nextStep.mealStart != null -> {
                            Text("برای ${nextStep.mealStart.fa} آماده‌اید؟ اول قند را ثبت یا غذا را انتخاب کنید.")
                            PrimaryTouchButton("شروع ${nextStep.mealStart.fa}", onClick = onGoFood, modifier = Modifier.fillMaxWidth())
                        }
                        nextStep.future != null -> {
                            val whenText = (if (nextStep.future.tomorrow) "فردا " else "ساعت ") +
                                JalaliCalendar.formatTehranTimeFa(nextStep.future.atMs)
                            Text("${nextStep.future.titleFa} ($whenText)")
                        }
                        else -> Text("فعلاً مورد فوری ثبت نشده است.")
                    }
                }
            }
        }

        // Last glucose reading & quick primary actions
        item {
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("آخرین قند خون", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = if (lastReading != null) PersianDigits.faNumber(lastReading.value, 0) else "—",
                            style = MaterialTheme.typography.displaySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (lastReading != null) {
                            Text(
                                text = "${lastReading.label.ifBlank { "ثبت‌شده" }} — ${JalaliCalendar.formatTehranTimeFa(lastReading.measuredMs)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryTouchButton(text = "ثبت قند", onClick = { onGoGlucose(null) })
                        SecondaryTouchButton(text = "غذا و انسولین", onClick = onGoFood)
                    }
                }
            }
        }

        // «به‌زودی می‌خوابد» bedtime check (R7: passes configured ketoneThreshold)
        item {
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("بررسی قبل خواب", fontWeight = FontWeight.Bold)
                    TextButton(onClick = {
                        val decision = BedtimeCheck.decide(
                            nowMs = nowMs,
                            entries = state.entries,
                            lastReading = lastReading,
                            twoHourMinutes = s.twoHourMinutes,
                            hypoThreshold = s.hypoThreshold,
                            ketoneThreshold = s.ketoneThreshold.toDouble()
                        )
                        bedtimeDecisionText = when (decision) {
                            is BedtimeDecision.Fresh ->
                                "قند ${PersianDigits.faNumber(decision.value, 0)} (${PersianDigits.faInt(decision.ageMinutes)} دقیقه پیش) هنوز برای قبل خواب تازه است؛ اگر علامت افت ندارد تست تکراری لازم نیست."
                            is BedtimeDecision.Test -> when (decision.reason) {
                                "low" -> "آخرین قند پایین بوده؛ حتماً دوباره تست بگیر و وارد بخش افت قند شو."
                                "high" -> "آخرین قند بالای آستانه کتون (${PersianDigits.faInt(s.ketoneThreshold)}) بوده؛ قبل خواب دوباره چک کن."
                                "meal_after" -> "بعد از آخرین قند غذا خورده شده؛ برای قبل خواب یک تست تازه بگیر."
                                "merged_two_hour" -> "تست دو ساعت بعد غذا نزدیک است؛ یک تست الان هر دو را پوشش می‌دهد."
                                "stale" -> "از آخرین قند بیشتر از ۶۰ دقیقه گذشته؛ یک تست تازه قبل خواب بگیر."
                                else -> "هنوز قندی ثبت نشده؛ قبل خواب یک تست بگیر."
                            }
                        }
                    }) {
                        Text("به‌زودی می‌خوابد")
                    }
                }
                bedtimeDecisionText?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
