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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.domain.DoseContext
import ir.example.diabetesnative.domain.DoseEngine
import ir.example.diabetesnative.domain.DoseOutcome
import ir.example.diabetesnative.domain.FatProteinEngine
import ir.example.diabetesnative.domain.FatProteinItemInput
import ir.example.diabetesnative.domain.FoodBankItem
import ir.example.diabetesnative.domain.FoodEngine
import ir.example.diabetesnative.domain.GlucoseAge
import ir.example.diabetesnative.domain.JalaliCalendar
import ir.example.diabetesnative.domain.LearningEngine
import ir.example.diabetesnative.domain.MealItemSnapshot
import ir.example.diabetesnative.domain.MealKey
import ir.example.diabetesnative.domain.NextStepEngine
import ir.example.diabetesnative.domain.PersianDigits
import ir.example.diabetesnative.domain.SnackRuleEngine
import java.time.Instant
import kotlin.math.max

private data class SelectedMealFood(
    val item: FoodBankItem,
    val factor: Double,
    val tipDone: Boolean = false
)

/**
 * 3-step mother-first food & insulin flow:
 * Step 1: meal & glucose (exact-ms stale gate)
 * Step 2: progressive 5-item search, frequent foods, editable amounts, C27 labels, custom label food
 * Step 3: transparent dose result + collapsible ISPAD/ADA explanation + «زدم» / «بعداً» / «نزدم»
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MealFoodScreen(
    state: MainUiState,
    onSaveMeal: (
        MealKey, Double, String, Boolean, Double, Double, Double, Double, Double?, String,
        List<MealItemSnapshot>, Boolean, String, Double?, Double?, Int?, Boolean, Boolean, Boolean
    ) -> Unit,
    onAddCustomFood: (String, Double, String, Double?, Double?, Boolean) -> Unit,
    onGoGlucose: () -> Unit,
    onGoHypo: () -> Unit
) {
    val nowMs = System.currentTimeMillis()
    val defaultMeal = remember(state.entries) { NextStepEngine.smartMealDefault(nowMs, state.entries) }
    val lastReading = remember(state.entries) { GlucoseAge.lastMeasuredReading(state.entries) }

    var meal by remember { mutableStateOf(defaultMeal) }
    var glucoseText by remember {
        mutableStateOf(lastReading?.value?.let { PersianDigits.faNumber(it, 0) } ?: "")
    }
    var glucoseMeasuredIso by remember { mutableStateOf(lastReading?.measuredAtIso ?: Instant.now().toString()) }
    var useFreshNow by remember { mutableStateOf(lastReading == null) }
    var searchQuery by remember { mutableStateOf("") }
    var visibleCount by remember { mutableIntStateOf(FoodEngine.FOOD_PAGE_SIZE) }
    val selected = remember { mutableStateListOf<SelectedMealFood>() }
    var sickDay by remember { mutableStateOf(false) }
    var activity by remember { mutableStateOf(false) }
    var showExplanation by remember { mutableStateOf(false) }
    var showCustomDialog by remember { mutableStateOf(false) }
    var errorFa by remember { mutableStateOf<String?>(null) }

    val combined = remember(selected.toList()) {
        FoodEngine.combineSelectedFoods(selected.map { it.item to it.factor })
    }
    val fpSummary = remember(selected.toList(), state.settings.fatProtein) {
        FatProteinEngine.summarize(
            items = selected.map { s ->
                FatProteinItemInput(
                    name = s.item.name_fa,
                    fatPerReferenceG = s.item.fat_protein?.fat_g?.typical,
                    proteinPerReferenceG = s.item.fat_protein?.protein_g?.typical,
                    factor = s.factor,
                    tipFa = s.item.fat_protein?.tip_fa,
                    tipDone = s.tipDone,
                    tipFatReduction = s.item.fat_protein?.tip_fat_reduction ?: 0.0,
                    tipProteinReduction = s.item.fat_protein?.tip_protein_reduction ?: 0.0
                )
            },
            settingsIn = state.settings.fatProtein
        )
    }

    val searchMatches = remember(searchQuery, state.foodBank) {
        FoodEngine.search(state.foodBank, searchQuery)
    }
    val frequentIds = remember(state.entries) { FoodEngine.frequentFoods(state.entries, 6) }
    val parsedGlucose = PersianDigits.parseDecimalInput(glucoseText)
    val effectiveMeasuredIso = if (useFreshNow) Instant.now().toString() else glucoseMeasuredIso
    val ageAssessment = remember(effectiveMeasuredIso, combined.totalFoodUnits, combined.hasUnknownCarbs) {
        GlucoseAge.assess(effectiveMeasuredIso, System.currentTimeMillis(), combined.totalFoodUnits, combined.hasUnknownCarbs)
    }

    val priorInjections = remember(state.entries) {
        state.entries.filter { it.kind == "meal" && it.status == "injected" }.mapNotNull { e ->
            val u = e.actualUnits ?: e.finalUnits ?: return@mapNotNull null
            val ms = JalaliCalendar.parseIsoMs(e.occurredAt) ?: return@mapNotNull null
            u to ms
        }
    }
    val recentInjMinAgo = priorInjections.maxOfOrNull { it.second }?.let { ((nowMs - it) / 60_000.0).toInt() }
    val learning = state.learningState

    val doseResult = remember(parsedGlucose, combined, meal, state.settings, fpSummary, ageAssessment, sickDay, activity, learning) {
        if (parsedGlucose == null) null else {
            val coeff = if (state.settings.useFixedCoefficient) state.settings.fixedCoefficient else state.settings.coefficients.forMeal(meal)
            val rawForSnack = combined.totalFoodUnits * coeff
            val snackDecision = if (meal == MealKey.snack) {
                SnackRuleEngine.decide(
                    glucose = parsedGlucose,
                    foodUnits = combined.totalFoodUnits,
                    rawDose = rawForSnack,
                    nowMs = nowMs,
                    injections = priorInjections,
                    rule = state.settings.snackRule,
                    learningSettings = state.settings.learning,
                    learningIobTrust = learning.iobTrust,
                    learningBiasUnits = LearningEngine.snackBiasUnits(learning, state.settings.correctionDivisor, coeff),
                    hasSimilarHighSnack = learning.hasSimilarHighSnack,
                    sickDay = sickDay,
                    hasUnknownCarbs = combined.hasUnknownCarbs,
                    highFatProtein = fpSummary.high
                )
            } else null

            DoseEngine.calculate(
                glucose = parsedGlucose,
                foodUnits = combined.totalFoodUnits,
                meal = meal,
                settings = state.settings,
                ctx = DoseContext(
                    activeInsulin = snackDecision?.effectiveIob ?: 0.0,
                    fatProteinExtraUnits = fpSummary.extraInsulinUnits,
                    glucoseContextOnly = ageAssessment.stale && ageAssessment.zeroUnitOk,
                    glucoseMeasuredAtIso = effectiveMeasuredIso,
                    sickDay = sickDay,
                    activity = activity,
                    hasUnknownCarbs = combined.hasUnknownCarbs,
                    freeAllowanceCarbsG = combined.freeZeroAllowanceUsedG
                ),
                recentInjectionMinutesAgo = recentInjMinAgo,
                snackDecision = snackDecision
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Step 1: Meal & glucose
        item {
            SectionCard {
                Text("۱. وعده و قند الان", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MealKey.entries.forEach { m ->
                        FilterChip(
                            selected = meal == m,
                            onClick = { meal = m },
                            label = { Text(m.fa) }
                        )
                    }
                }
                OutlinedTextField(
                    value = glucoseText,
                    onValueChange = {
                        glucoseText = it
                        useFreshNow = true
                        errorFa = null
                    },
                    label = { Text("قند خون (mg/dL)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!useFreshNow && ageAssessment.needsNewTest) {
                    SectionCard(containerColor = WarnAmberBg) {
                        Text(ageAssessment.messageFa, color = WarnAmber)
                        TextButton(onClick = onGoGlucose) { Text("ثبت تست قند تازه") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = sickDay, onCheckedChange = { sickDay = it })
                        Text("بیماری")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = activity, onCheckedChange = { activity = it })
                        Text("بازی / فعالیت")
                    }
                }
            }
        }

        // Step 2: Search, frequent foods, selected items & C27 labels
        item {
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("۲. انتخاب غذا", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { showCustomDialog = true }) { Text("+ برچسب بسته") }
                }
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        visibleCount = FoodEngine.FOOD_PAGE_SIZE
                    },
                    label = { Text("جست‌وجوی غذا (مثلاً برنج، سنگک، شیر)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                val displayItems = if (searchQuery.isBlank()) {
                    frequentIds.mapNotNull { (id, _) -> state.foodBank.firstOrNull { it.id == id } }
                } else {
                    searchMatches.take(visibleCount)
                }

                if (searchQuery.isBlank() && displayItems.isNotEmpty()) {
                    Text("غذاهای پرتکرار", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                displayItems.forEach { food ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(food.name_fa, fontWeight = FontWeight.Medium)
                            val unitTxt = if (food.carbs_g.typical == null) "کربوهیدرات نامشخص"
                            else "${FoodEngine.perReferenceLabelFa(food.reference.label_fa)}: ${PersianDigits.faNumber(food.food_units.typical, 2)} واحد"
                            Text(unitTxt, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            val idx = selected.indexOfFirst { it.item.id == food.id }
                            if (idx >= 0) selected[idx] = selected[idx].copy(factor = selected[idx].factor + 0.5)
                            else selected += SelectedMealFood(food, 1.0)
                        }) { Text("افزودن") }
                    }
                }
                if (searchQuery.isNotBlank() && searchMatches.size > visibleCount) {
                    SecondaryTouchButton(
                        text = "نمایش ${PersianDigits.faInt(FoodEngine.FOOD_PAGE_SIZE)} مورد دیگر",
                        onClick = { visibleCount += FoodEngine.FOOD_PAGE_SIZE },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Selected food basket with editable amounts
        if (selected.isNotEmpty()) {
            item {
                SectionCard {
                    Text("غذاهای انتخاب‌شده", fontWeight = FontWeight.Bold)
                    selected.forEachIndexed { idx, sel ->
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(sel.item.name_fa, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                TextButton(onClick = {
                                    val next = max(0.0, sel.factor - 0.5)
                                    if (next <= 0.0) selected.removeAt(idx) else selected[idx] = sel.copy(factor = next)
                                }) { Text("−") }
                                Text("${PersianDigits.faNumber(sel.factor, 1)}×")
                                TextButton(onClick = {
                                    selected[idx] = sel.copy(factor = sel.factor + 0.5)
                                }) { Text("+") }
                            }
                            sel.item.fat_protein?.tip_fa?.takeIf { it.isNotBlank() }?.let { tip ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = sel.tipDone,
                                        onCheckedChange = { checked -> selected[idx] = sel.copy(tipDone = checked) }
                                    )
                                    Text(tip, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    Text(
                        "جمع: ${PersianDigits.faNumber(combined.totalFoodUnits, 2)} واحد غذا (${PersianDigits.faNumber(combined.totalCarbsG, 1)} گرم کربوهیدرات)",
                        fontWeight = FontWeight.Bold
                    )
                    if (fpSummary.messageFa.isNotBlank()) {
                        Text(fpSummary.messageFa, color = WarnAmber, style = MaterialTheme.typography.bodySmall)
                    }
                    if (fpSummary.unknownMessageFa.isNotBlank()) {
                        Text(fpSummary.unknownMessageFa, color = WarnAmber, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Step 3: Dose result & collapsible explanation
        if (doseResult != null) {
            item {
                val bg = when (doseResult.outcome) {
                    DoseOutcome.hypo -> AlertRedBg
                    DoseOutcome.ask -> WarnAmberBg
                    else -> MaterialTheme.colorScheme.primaryContainer
                }
                SectionCard(containerColor = bg) {
                    Text(
                        text = doseResult.titleFa,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(doseResult.messageFa)
                    doseResult.duplicateWarningFa?.let { Text(it, color = AlertRed, fontWeight = FontWeight.Bold) }
                    doseResult.ketoneWarningFa?.let { Text(it, color = WarnAmber, fontWeight = FontWeight.Medium) }
                    doseResult.warningsFa.forEach { w -> Text("• $w", style = MaterialTheme.typography.bodySmall) }

                    TextButton(onClick = { showExplanation = !showExplanation }) {
                        Text(if (showExplanation) "بستن توضیح محاسبه" else "چطور حساب شد؟")
                    }
                    if (showExplanation) {
                        Text("محاسبه‌شده: ${doseResult.explanation.countedFa}", style = MaterialTheme.typography.bodySmall)
                        Text("فرمول: ${doseResult.explanation.formulaFa}", style = MaterialTheme.typography.bodySmall)
                        Text("چرا: ${doseResult.explanation.whyFa}", style = MaterialTheme.typography.bodySmall)
                        Text("نکته احتیاط: ${doseResult.explanation.uncertainFa}", style = MaterialTheme.typography.bodySmall)
                        Text("مرجع: ${doseResult.explanation.citationFa}", style = MaterialTheme.typography.bodySmall)
                    }

                    if (doseResult.outcome == DoseOutcome.hypo) {
                        PrimaryTouchButton(text = "رفتن به راهنمای افت قند", onClick = onGoHypo, modifier = Modifier.fillMaxWidth())
                    } else if (ageAssessment.needsNewTest && !useFreshNow) {
                        PrimaryTouchButton(text = "اول تست قند تازه بگیر", onClick = onGoGlucose, modifier = Modifier.fillMaxWidth())
                    } else {
                        val snapItems = selected.map { s ->
                            MealItemSnapshot(
                                foodId = s.item.id,
                                name = s.item.name_fa,
                                factor = s.factor,
                                amountLabel = "${PersianDigits.faNumber(s.factor, 1)} برابر",
                                carbUnits = FoodEngine.scaledFoodUnits(s.item, s.factor),
                                carbsG = s.item.carbs_g.typical?.let { it * s.factor },
                                fatG = s.item.fat_protein?.fat_g?.typical?.let { it * s.factor },
                                proteinG = s.item.fat_protein?.protein_g?.typical?.let { it * s.factor },
                                tipFa = s.item.fat_protein?.tip_fa,
                                tipDone = s.tipDone,
                                isUnknown = s.item.carbs_g.typical == null
                            )
                        }
                        fun save(status: String, actual: Double?) {
                            onSaveMeal(
                                meal, parsedGlucose!!, effectiveMeasuredIso, ageAssessment.stale && ageAssessment.zeroUnitOk,
                                combined.totalFoodUnits, doseResult.rawDose, doseResult.correctionUnits,
                                doseResult.finalUnits, actual, status, snapItems,
                                fpSummary.high, fpSummary.level.name, fpSummary.knownFatG, fpSummary.knownProteinG,
                                fpSummary.lateCheckMinutes, combined.hasUnknownCarbs, sickDay, activity
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PrimaryTouchButton(
                                text = if (doseResult.finalUnits > 0.0) "زدم (${PersianDigits.faNumber(doseResult.finalUnits, 2)})" else "ثبت بدون انسولین",
                                onClick = {
                                    if (doseResult.finalUnits > 0.0) save("injected", doseResult.finalUnits)
                                    else save("no_insulin", 0.0)
                                },
                                modifier = Modifier.weight(1f)
                            )
                            if (doseResult.finalUnits > 0.0) {
                                SecondaryTouchButton(text = "بعداً تأیید می‌کنم", onClick = { save("pending", null) })
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomDialog) {
        CustomLabelFoodDialog(
            onDismiss = { showCustomDialog = false },
            onSave = { name, carbs, ref, fat, pro, zeroOk ->
                onAddCustomFood(name, carbs, ref, fat, pro, zeroOk)
                showCustomDialog = false
            }
        )
    }
}

@Composable
private fun CustomLabelFoodDialog(
    onDismiss: () -> Unit,
    onSave: (String, Double, String, Double?, Double?, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var refLabel by remember { mutableStateOf("۱ بسته") }
    var carbsText by remember { mutableStateOf("") }
    var fatText by remember { mutableStateOf("") }
    var proteinText by remember { mutableStateOf("") }
    var zeroConfirmed by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("افزودن خوراکی از روی برچسب") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "توجه: «قند» روی برچسب با «کربوهیدرات کل» فرق دارد. کربوهیدرات کل را وارد کن.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarnAmber
                )
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("نام خوراکی") }, singleLine = true)
                OutlinedTextField(value = refLabel, onValueChange = { refLabel = it }, label = { Text("مقدار مرجع (مثلاً ۱ بسته یا ۱۰۰ گرم)") }, singleLine = true)
                OutlinedTextField(
                    value = carbsText,
                    onValueChange = { carbsText = it; err = null },
                    label = { Text("کربوهیدرات کل (گرم)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = fatText,
                    onValueChange = { fatText = it },
                    label = { Text("چربی گرم (اختیاری)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = proteinText,
                    onValueChange = { proteinText = it },
                    label = { Text("پروتئین گرم (اختیاری)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = zeroConfirmed, onCheckedChange = { zeroConfirmed = it })
                    Text("تأیید می‌کنم کربوهیدرات کل واقعاً صفر است", style = MaterialTheme.typography.bodySmall)
                }
                err?.let { Text(it, color = AlertRed, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val carbs = PersianDigits.parseDecimalInput(carbsText)
                if (name.trim().isEmpty()) {
                    err = "نام خوراکی را بنویس."
                    return@Button
                }
                if (carbs == null || carbs < 0.0 || (carbs == 0.0 && !zeroConfirmed)) {
                    err = "کربوهیدرات کل باید وارد شود (یا صفر بودن آن را تیک بزن)."
                    return@Button
                }
                onSave(
                    name, carbs, refLabel,
                    PersianDigits.parseDecimalInput(fatText),
                    PersianDigits.parseDecimalInput(proteinText),
                    zeroConfirmed
                )
            }) { Text("ذخیره") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } }
    )
}
