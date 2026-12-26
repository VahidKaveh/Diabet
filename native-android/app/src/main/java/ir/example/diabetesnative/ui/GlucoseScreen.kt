package ir.example.diabetesnative.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.domain.JalaliCalendar
import ir.example.diabetesnative.domain.KetoneGuidance
import ir.example.diabetesnative.domain.KetoneLevel
import ir.example.diabetesnative.domain.KetoneReadingLite
import ir.example.diabetesnative.domain.KetoneSymptom
import ir.example.diabetesnative.domain.NextStepEngine
import ir.example.diabetesnative.domain.PersianDigits
import ir.example.diabetesnative.domain.Standards
import java.time.Instant

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GlucoseScreen(
    state: MainUiState,
    presetLabel: String?,
    onSaveGlucose: (Double, String, String, Boolean, List<String>, String?, String) -> Unit,
    onOpenHypo: () -> Unit
) {
    val nowMs = System.currentTimeMillis()
    val defaultLabel = remember(presetLabel, state.entries) {
        presetLabel ?: NextStepEngine.smartGlucoseLabel(nowMs, state.entries)
    }
    var glucoseText by remember { mutableStateOf("") }
    var label by remember { mutableStateOf(defaultLabel) }
    var occurredAtIso by remember { mutableStateOf(Instant.now().toString()) }
    var showDatePicker by remember { mutableStateOf(false) }
    var sickDay by remember { mutableStateOf(false) }
    val selectedSymptoms = remember { mutableStateListOf<KetoneSymptom>() }
    var ketoneResult by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    var errorFa by remember { mutableStateOf<String?>(null) }

    val labelOptions = listOf(
        "ناشتا / قبل صبحانه", "قبل ناهار", "قبل میان‌وعده", "قبل شام",
        "دو ساعت بعد غذا", "دیررس بعد غذای چرب", "قبل خواب", "۳ بامداد", "دیگر"
    )
    val parsedGlucose = PersianDigits.parseDecimalInput(glucoseText)
    val priorReadings = remember(state.entries) {
        state.entries.mapNotNull { e ->
            val g = e.glucose ?: return@mapNotNull null
            val ms = JalaliCalendar.parseIsoMs(e.occurredAt) ?: return@mapNotNull null
            if (e.glucoseContextOnly) return@mapNotNull null
            KetoneReadingLite(g, ms, e.ketoneResult)
        }
    }
    val ketoneDecision = remember(parsedGlucose, sickDay, selectedSymptoms.toList(), state.settings) {
        KetoneGuidance.decide(
            glucose = parsedGlucose,
            nowMs = JalaliCalendar.parseIsoMs(occurredAtIso) ?: nowMs,
            threshold = state.settings.ketoneThreshold,
            persistenceMinutes = state.settings.ketonePersistenceMinutes,
            testOnFirstHigh = state.settings.ketoneTestOnFirstHigh,
            priorReadings = priorReadings,
            sick = sickDay,
            symptoms = selectedSymptoms.toList(),
            doctorPlanFa = state.settings.sickDayPlanFa
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard {
                Text("ثبت قند خون", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = glucoseText,
                    onValueChange = {
                        glucoseText = it
                        errorFa = null
                    },
                    label = { Text("عدد قند خون (mg/dL)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = errorFa != null,
                    supportingText = errorFa?.let { { Text(it) } },
                    modifier = Modifier.fillMaxWidth()
                )
                if (parsedGlucose != null && parsedGlucose > 400.0) {
                    Text(
                        "قند بالای ۴۰۰ ثبت شده؛ یک بار دیگر عدد دستگاه را بررسی کن که اشتباه تایپی نباشد.",
                        color = WarnAmber,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (parsedGlucose != null && parsedGlucose < state.settings.hypoThreshold) {
                    SectionCard(containerColor = AlertRedBg) {
                        Text(
                            "این عدد افت قند است! اول قند را بالا بیاور و تزریق نکن.",
                            color = AlertRed,
                            fontWeight = FontWeight.Bold
                        )
                        PrimaryTouchButton(text = "باز کردن راهنمای فوری افت قند", onClick = onOpenHypo, modifier = Modifier.fillMaxWidth())
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(JalaliCalendar.formatJalaliDateTimeFa(occurredAtIso), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { showDatePicker = true }) { Text("تغییر تاریخ/ساعت") }
                }
            }
        }

        item {
            SectionCard {
                Text("زمان تست", fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    labelOptions.forEach { opt ->
                        FilterChip(
                            selected = label == opt,
                            onClick = { label = opt },
                            label = { Text(opt) }
                        )
                    }
                }
            }
        }

        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = sickDay, onCheckedChange = { sickDay = it })
                    Text("امروز روز بیماری / تب است")
                }
                if (sickDay || (parsedGlucose != null && parsedGlucose >= state.settings.ketoneThreshold)) {
                    Text("علامت‌ها (اختیاری)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        KetoneSymptom.entries.forEach { sym ->
                            val selected = sym in selectedSymptoms
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    if (selected) selectedSymptoms.remove(sym) else selectedSymptoms.add(sym)
                                },
                                label = { Text(sym.labelFa) }
                            )
                        }
                    }
                }
                if (ketoneDecision.level != KetoneLevel.none && ketoneDecision.messageFa.isNotBlank()) {
                    val bg = when (ketoneDecision.level) {
                        KetoneLevel.urgent -> AlertRedBg
                        KetoneLevel.test_now -> WarnAmberBg
                        else -> MaterialTheme.colorScheme.primaryContainer
                    }
                    SectionCard(containerColor = bg) {
                        Text(ketoneDecision.messageFa, fontWeight = FontWeight.Medium)
                        ketoneDecision.citationFa?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (sickDay || ketoneDecision.level == KetoneLevel.test_now || ketoneDecision.level == KetoneLevel.urgent || ketoneResult != null) {
                    Text("نتیجه کتون (در صورت تست)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Standards.KETONE_LABELS.forEach { (key, labelFa) ->
                            FilterChip(
                                selected = ketoneResult == key,
                                onClick = { ketoneResult = if (ketoneResult == key) null else key },
                                label = { Text(labelFa) }
                            )
                        }
                    }
                }
            }
        }

        item {
            SectionCard {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("یادداشت کوتاه (اختیاری)") },
                    modifier = Modifier.fillMaxWidth()
                )
                PrimaryTouchButton(
                    text = "ذخیره قند خون",
                    onClick = {
                        val g = PersianDigits.parseDecimalInput(glucoseText)
                        if (g == null || g < 20.0 || g > 800.0) {
                            errorFa = "عدد قند بین ۲۰ تا ۸۰۰ وارد کن."
                            return@PrimaryTouchButton
                        }
                        onSaveGlucose(
                            g, label, occurredAtIso, sickDay,
                            selectedSymptoms.map { it.key }, ketoneResult, note
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showDatePicker) {
        JalaliDateTimePickerDialog(
            initialIso = occurredAtIso,
            onDismiss = { showDatePicker = false },
            onConfirmIso = { occurredAtIso = it }
        )
    }
}
