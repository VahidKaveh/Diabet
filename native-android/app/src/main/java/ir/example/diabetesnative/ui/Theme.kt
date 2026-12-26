package ir.example.diabetesnative.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.domain.JalaliCalendar
import ir.example.diabetesnative.domain.PersianDigits

val TealPrimary = Color(0xFF0F766E)
val TealContainer = Color(0xFFCCFBF1)
val TealOnContainer = Color(0xFF134E4A)
val AlertRed = Color(0xFFB91C1C)
val AlertRedBg = Color(0xFFFEF2F2)
val WarnAmber = Color(0xFFB45309)
val WarnAmberBg = Color(0xFFFFFBEB)
val CalmBg = Color(0xFFF6F9F9)

val NightBg = Color(0xFF0B1220)
val NightSurface = Color(0xFF131D31)
val NightPrimary = Color(0xFF5EEAD4)

private val LightColors = lightColorScheme(
    primary = TealPrimary,
    onPrimary = Color.White,
    primaryContainer = TealContainer,
    onPrimaryContainer = TealOnContainer,
    secondary = Color(0xFF0E7490),
    background = CalmBg,
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEEF3F3),
    onSurfaceVariant = Color(0xFF475569),
    error = AlertRed,
    errorContainer = AlertRedBg,
    onErrorContainer = Color(0xFF7F1D1D)
)

private val DarkColors = darkColorScheme(
    primary = NightPrimary,
    onPrimary = Color(0xFF042F2E),
    primaryContainer = Color(0xFF115E59),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Color(0xFF67E8F9),
    background = NightBg,
    onBackground = Color(0xFFE2E8F0),
    surface = NightSurface,
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = Color(0xFFFCA5A5),
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFECACA)
)

@Composable
fun PediatricDiabetesTheme(
    nightMode: Boolean,
    fontScaleMultiplier: Float = 1.0f,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val scaledDensity = Density(density.density, density.fontScale * fontScaleMultiplier.coerceIn(0.9f, 1.4f))
    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Rtl,
        LocalDensity provides scaledDensity
    ) {
        MaterialTheme(
            colorScheme = if (nightMode) DarkColors else LightColors,
            content = content
        )
    }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
        }
    }
}

@Composable
fun PrimaryTouchButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 52.dp),
        shape = RoundedCornerShape(14.dp)
    ) {
        Text(text = text, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun SecondaryTouchButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp)
    ) {
        Text(text = text, fontWeight = FontWeight.Medium)
    }
}

/**
 * Pure native Jalali/Shamsi date & Tehran time picker dialog.
 * Guarantees high-contrast readability in both light and dark themes (never white-on-white, never Gregorian).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JalaliDateTimePickerDialog(
    initialIso: String,
    onDismiss: () -> Unit,
    onConfirmIso: (String) -> Unit
) {
    val initMs = JalaliCalendar.parseIsoMs(initialIso) ?: System.currentTimeMillis()
    val initJ = JalaliCalendar.jalaliOf(initMs)
    val initP = JalaliCalendar.tehranParts(initMs)

    var jy by remember { mutableIntStateOf(initJ.jy) }
    var jm by remember { mutableIntStateOf(initJ.jm) }
    var jd by remember { mutableIntStateOf(initJ.jd) }
    var hourText by remember { mutableStateOf(PersianDigits.faInt(initP.hour)) }
    var minText by remember { mutableStateOf(PersianDigits.toFa("%02d".format(initP.minute))) }
    var monthExpanded by remember { mutableStateOf(false) }

    val maxDays = JalaliCalendar.daysInJalaliMonth(jy, jm)
    if (jd > maxDays) jd = maxDays

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("انتخاب تاریخ شمسی و ساعت", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Year selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("سال:")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { jy -= 1 }) { Text("−") }
                        Text(PersianDigits.faInt(jy), fontWeight = FontWeight.Bold)
                        TextButton(onClick = { jy += 1 }) { Text("+") }
                    }
                }
                // Month dropdown
                ExposedDropdownMenuBox(
                    expanded = monthExpanded,
                    onExpandedChange = { monthExpanded = it }
                ) {
                    OutlinedTextField(
                        value = JalaliCalendar.MONTHS_FA.getOrElse(jm - 1) { "" },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("ماه") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = monthExpanded) },
                        modifier = Modifier.menuAnchor().fillMaxWidth()
                    )
                    ExposedDropdownMenu(
                        expanded = monthExpanded,
                        onDismissRequest = { monthExpanded = false }
                    ) {
                        JalaliCalendar.MONTHS_FA.forEachIndexed { idx, name ->
                            DropdownMenuItem(
                                text = { Text(name) },
                                onClick = {
                                    jm = idx + 1
                                    monthExpanded = false
                                }
                            )
                        }
                    }
                }
                // Day selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("روز:")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { if (jd > 1) jd -= 1 }) { Text("−") }
                        Text(PersianDigits.faInt(jd), fontWeight = FontWeight.Bold)
                        TextButton(onClick = { if (jd < maxDays) jd += 1 }) { Text("+") }
                    }
                }
                // Time inputs
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hourText,
                        onValueChange = { hourText = it },
                        label = { Text("ساعت (۰–۲۳)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(4.dp))
                    OutlinedTextField(
                        value = minText,
                        onValueChange = { minText = it },
                        label = { Text("دقیقه (۰–۵۹)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${PersianDigits.faInt(jd)} ${JalaliCalendar.MONTHS_FA[jm - 1]} ${PersianDigits.faInt(jy)} — تهران",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val h = (PersianDigits.parseIntInput(hourText) ?: initP.hour).coerceIn(0, 23)
                val m = (PersianDigits.parseIntInput(minText) ?: initP.minute).coerceIn(0, 59)
                JalaliCalendar.tehranDateTimeToIso(jy, jm, jd, h, m)?.let(onConfirmIso)
                onDismiss()
            }) { Text("تأیید") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("انصراف") }
        }
    )
}
