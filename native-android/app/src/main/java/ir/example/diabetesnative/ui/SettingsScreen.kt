package ir.example.diabetesnative.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.data.CompanionPermissions
import ir.example.diabetesnative.data.SecureTokenStore
import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.PersianDigits
import ir.example.diabetesnative.domain.SettingsFieldError
import ir.example.diabetesnative.platform.AlarmScheduler
import kotlinx.coroutines.launch

/**
 * Grouped, validated SettingsScreen:
 * - Manager PIN unlock (with lockout) before changing doctor regimen when PIN is configured.
 * - Zero auto-confirmed quick-fill buttons: doctorConfirmed flags always require explicit human toggle.
 * - Night-check consistency: toggling nightCheckEnabled syncs reminders.night & alarms.night together.
 * - Native SAF backup export/import (supports v1.8.20 JSON migration) + exact-alarm/battery guidance.
 */
@Composable
fun SettingsScreen(vm: AppViewModel, state: MainUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val canEdit = CompanionPermissions.canEditSettings(state.role)

    var unlocked by remember { mutableStateOf(!vm.tokenStore.hasPin()) }
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }

    var childName by remember(state.settings) { mutableStateOf(state.settings.childName) }
    var birthdateJalali by remember(state.settings) { mutableStateOf(state.settings.childBirthdateJalali) }
    var weightText by remember(state.settings) { mutableStateOf(state.settings.childWeightKg?.let { PersianDigits.faNumber(it, 1) } ?: "") }
    var basalUnitsText by remember(state.settings) { mutableStateOf(if (state.settings.basalUnits > 0.0) PersianDigits.faNumber(state.settings.basalUnits, 2) else "") }
    var basalTime by remember(state.settings) { mutableStateOf(state.settings.basalTime) }
    var coefBreakfast by remember(state.settings) { mutableStateOf(PersianDigits.faNumber(state.settings.coefficients.breakfast, 2)) }
    var coefLunch by remember(state.settings) { mutableStateOf(PersianDigits.faNumber(state.settings.coefficients.lunch, 2)) }
    var coefDinner by remember(state.settings) { mutableStateOf(PersianDigits.faNumber(state.settings.coefficients.dinner, 2)) }
    var coefSnack by remember(state.settings) { mutableStateOf(PersianDigits.faNumber(state.settings.coefficients.snack, 2)) }
    var thresholdText by remember(state.settings) { mutableStateOf(PersianDigits.faNumber(state.settings.threshold, 0)) }
    var divisorText by remember(state.settings) { mutableStateOf(PersianDigits.faNumber(state.settings.correctionDivisor, 0)) }
    var roundingStepText by remember(state.settings) { mutableStateOf(PersianDigits.faNumber(state.settings.roundingStep, 2)) }
    var hypoThresholdText by remember(state.settings) { mutableStateOf(PersianDigits.faNumber(state.settings.hypoThreshold, 0)) }
    var ketoneThresholdText by remember(state.settings) { mutableStateOf(PersianDigits.faInt(state.settings.ketoneThreshold)) }
    var nightEnabled by remember(state.settings) { mutableStateOf(state.settings.nightCheckEnabled) }
    var nightTime by remember(state.settings) { mutableStateOf(state.settings.nightCheckTime) }
    var snackDoctorConfirmed by remember(state.settings) { mutableStateOf(state.settings.snackRule.doctorConfirmed) }
    var learningEnabled by remember(state.settings) { mutableStateOf(state.settings.learning.enabled) }
    var newPinText by remember { mutableStateOf("") }
    var backupMessage by remember { mutableStateOf<String?>(null) }
    var validationErrors by remember { mutableStateOf<List<SettingsFieldError>>(emptyList()) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val jsonText = vm.exportBackupJson()
                context.contentResolver.openOutputStream(uri)?.use { it.write(jsonText.toByteArray(Charsets.UTF_8)) }
                backupMessage = "پشتیبان کامل ذخیره شد."
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                if (raw != null) {
                    val res = vm.importBackupJson(raw)
                    backupMessage = if (res.ok) {
                        "ورود موفق: ${PersianDigits.faInt(res.importedEntries)} مورد جدید؛ ${PersianDigits.faInt(res.skippedDuplicates)} تکراری رد شد."
                    } else {
                        res.errorFa ?: "خطا در ورود فایل پشتیبان."
                    }
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!unlocked && canEdit) {
            item {
                SectionCard {
                    Text("قفل مدیر", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("برای تغییر برنامه پزشک، رمز مدیر را وارد کن.")
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it; pinError = null },
                        label = { Text("رمز مدیر") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    pinError?.let { Text(it, color = AlertRed) }
                    PrimaryTouchButton(
                        text = "باز کردن تنظیمات",
                        onClick = {
                            when (val res = vm.tokenStore.verifyPin(pinInput)) {
                                SecureTokenStore.PinResult.Unlocked -> unlocked = true
                                SecureTokenStore.PinResult.Empty -> pinError = "اول رمز مدیر را بنویس."
                                is SecureTokenStore.PinResult.Wrong -> pinError = res.messageFa
                                is SecureTokenStore.PinResult.LockedOut -> pinError = res.messageFa
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            return@LazyColumn
        }

        // Display & Accessibility
        item {
            SectionCard {
                Text("ظاهر و اندازه نوشته", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("حالت شب آرام")
                    Switch(checked = state.prefs.nightMode, onCheckedChange = { vm.setNightMode(it) })
                }
                Text("بزرگی فونت: ${PersianDigits.faNumber((state.prefs.fontScale * 100).toDouble(), 0)}٪")
                Slider(
                    value = state.prefs.fontScale,
                    onValueChange = { vm.setFontScale(it) },
                    valueRange = 0.9f..1.35f
                )
            }
        }

        // Child & Doctor Regimen
        if (canEdit) {
            item {
                SectionCard {
                    Text("مشخصات کودک", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = childName, onValueChange = { childName = it }, label = { Text("نام کودک (اختیاری)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = birthdateJalali, onValueChange = { birthdateJalali = it }, label = { Text("تاریخ تولد شمسی (مثلاً ۱۳۹۳-۰۲-۲۸)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = weightText,
                        onValueChange = { weightText = it },
                        label = { Text("وزن کودک (کیلوگرم، برای دوز افت قند)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item {
                SectionCard {
                    Text("برنامه انسولین پزشک", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = basalUnitsText, onValueChange = { basalUnitsText = it }, label = { Text("پایه (واحد)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = basalTime, onValueChange = { basalTime = it }, label = { Text("ساعت پایه (۱۱:۰۰)") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = coefBreakfast, onValueChange = { coefBreakfast = it }, label = { Text("ضریب صبحانه") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = coefLunch, onValueChange = { coefLunch = it }, label = { Text("ضریب ناهار") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = coefDinner, onValueChange = { coefDinner = it }, label = { Text("ضریب شام") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = coefSnack, onValueChange = { coefSnack = it }, label = { Text("ضریب میان‌وعده") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = thresholdText, onValueChange = { thresholdText = it }, label = { Text("مرز اصلاحی") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = divisorText, onValueChange = { divisorText = it }, label = { Text("مخرج اصلاحی") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = roundingStepText, onValueChange = { roundingStepText = it }, label = { Text("گام قلم سریع") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = hypoThresholdText, onValueChange = { hypoThresholdText = it }, label = { Text("حد افت قند") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = ketoneThresholdText, onValueChange = { ketoneThresholdText = it }, label = { Text("آستانه هشدار کتون") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = nightEnabled, onCheckedChange = { nightEnabled = it })
                        Text("چک شب طبق برنامه پزشک")
                    }
                    if (nightEnabled) {
                        OutlinedTextField(value = nightTime, onValueChange = { nightTime = it }, label = { Text("ساعت چک شب (۰۳:۰۰)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = snackDoctorConfirmed, onCheckedChange = { snackDoctorConfirmed = it })
                        Text("قاعده کسر میان‌وعده توسط پزشک تأیید شده است")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = learningEnabled, onCheckedChange = { learningEnabled = it })
                        Text("یادگیری فقط‌پیشنهادی فعال باشد")
                    }

                    if (validationErrors.isNotEmpty()) {
                        SectionCard(containerColor = AlertRedBg) {
                            validationErrors.forEach { e ->
                                Text("• ${e.labelFa}: ${e.messageFa}", color = AlertRed, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    PrimaryTouchButton(
                        text = "ذخیره تنظیمات پزشک",
                        onClick = {
                            val next = state.settings.copy(
                                childName = childName.trim(),
                                childBirthdateJalali = birthdateJalali.trim(),
                                childWeightKg = PersianDigits.parseDecimalInput(weightText),
                                basalUnits = PersianDigits.parseDecimalInput(basalUnitsText) ?: 0.0,
                                basalTime = PersianDigits.normalizeDigits(basalTime),
                                coefficients = state.settings.coefficients.copy(
                                    breakfast = PersianDigits.parseDecimalInput(coefBreakfast) ?: 0.0,
                                    lunch = PersianDigits.parseDecimalInput(coefLunch) ?: 0.0,
                                    dinner = PersianDigits.parseDecimalInput(coefDinner) ?: 0.0,
                                    snack = PersianDigits.parseDecimalInput(coefSnack) ?: 0.0
                                ),
                                threshold = PersianDigits.parseDecimalInput(thresholdText) ?: 150.0,
                                correctionDivisor = PersianDigits.parseDecimalInput(divisorText) ?: 50.0,
                                roundingStep = PersianDigits.parseDecimalInput(roundingStepText) ?: 0.5,
                                hypoThreshold = PersianDigits.parseDecimalInput(hypoThresholdText) ?: 70.0,
                                ketoneThreshold = PersianDigits.parseIntInput(ketoneThresholdText) ?: 250,
                                nightCheckEnabled = nightEnabled,
                                nightCheckTime = PersianDigits.normalizeDigits(nightTime),
                                reminders = state.settings.reminders.copy(night = nightEnabled),
                                alarms = state.settings.alarms.copy(
                                    night = state.settings.alarms.night.copy(
                                        enabled = nightEnabled,
                                        time = PersianDigits.normalizeDigits(nightTime)
                                    )
                                ),
                                snackRule = state.settings.snackRule.copy(doctorConfirmed = snackDoctorConfirmed),
                                learning = state.settings.learning.copy(enabled = learningEnabled)
                            )
                            validationErrors = vm.saveSettings(next)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Security PIN setup
            item {
                SectionCard {
                    Text("رمز مدیر روی این گوشی", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = newPinText,
                        onValueChange = { newPinText = it },
                        label = { Text("رمز جدید (۴ تا ۱۶ رقم)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    SecondaryTouchButton(
                        text = if (vm.tokenStore.hasPin()) "تغییر رمز مدیر" else "فعال‌کردن رمز مدیر",
                        onClick = {
                            if (vm.tokenStore.setPin(newPinText)) {
                                newPinText = ""
                                backupMessage = "رمز مدیر به‌صورت امن ذخیره شد."
                            } else {
                                backupMessage = "رمز باید بین ۴ تا ۱۶ کاراکتر باشد."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            item {
                SectionCard {
                    Text("حالت همراه", fontWeight = FontWeight.Bold)
                    Text("این گوشی با نقش «همراه» متصل است؛ تأیید وعده‌های منتظر («زدم»/«نزدم») آزاد است، ولی تغییر برنامه پزشک قفل است.")
                }
            }
        }

        // Android Alarms, Battery & Exact-Alarm Guidance
        item {
            SectionCard {
                Text("آلارم‌های گوشی و باتری", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val exactOk = AlarmScheduler.canScheduleExact(context)
                Text(
                    if (exactOk) "مجوز آلارم دقیق فعال است."
                    else "برای زنگ‌زدن سر وقت در پس‌زمینه، مجوز «آلارم دقیق» را فعال کن."
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SecondaryTouchButton(
                            text = "تنظیم آلارم دقیق",
                            onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    SecondaryTouchButton(
                        text = "استثنای باتری",
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            )
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // SAF Backup & Migration from v1.8.20
        item {
            SectionCard {
                Text("پشتیبان‌گیری و مهاجرت از نسخه قبل", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("می‌توانی پشتیبان JSON نسخه ۱٫۸٫۲۰ را بدون تکراری‌شدن وارد کنی.", style = MaterialTheme.typography.bodySmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryTouchButton(
                        text = "ذخیره پشتیبان",
                        onClick = { exportLauncher.launch("diabetes-backup-1.8.20.json") },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryTouchButton(
                        text = "بازیابی / مهاجرت",
                        onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        modifier = Modifier.weight(1f)
                    )
                }
                backupMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            }
        }
    }
}
