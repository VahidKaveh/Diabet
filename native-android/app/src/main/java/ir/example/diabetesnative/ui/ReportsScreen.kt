package ir.example.diabetesnative.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.domain.PersianDigits
import ir.example.diabetesnative.domain.ReportStatsEngine
import ir.example.diabetesnative.platform.ReportExport

@Composable
fun ReportsScreen(state: MainUiState) {
    val context = LocalContext.current
    var days by remember { mutableIntStateOf(14) }
    var showDoctorDetails by remember { mutableStateOf(false) }

    val nowMs = System.currentTimeMillis()
    val fromMs = nowMs - days * 86_400_000L
    val stats = remember(state.entries, days, state.settings.hypoThreshold, state.settings.ketoneThreshold) {
        ReportStatsEngine.compute(
            entries = state.entries,
            fromMs = fromMs,
            toMs = nowMs,
            hypoThreshold = state.settings.hypoThreshold,
            ketoneThreshold = state.settings.ketoneThreshold
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7, 14, 30, 90).forEach { d ->
                    FilterChip(
                        selected = days == d,
                        onClick = { days = d },
                        label = { Text("${PersianDigits.faInt(d)} روز") }
                    )
                }
            }
        }

        // Mother-first plain summary
        item {
            SectionCard(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                Text("خلاصه ${PersianDigits.faInt(days)} روز اخیر", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (stats.readingsCount == 0) {
                    Text("هنوز تستی در این بازه ثبت نشده است.")
                } else {
                    Text(
                        "میانگین قند: ${stats.avg?.let { PersianDigits.faInt(it) } ?: "—"} | در محدوده (۷۰–۱۸۰): ${stats.inRangePct?.let { "${PersianDigits.faInt(it)}٪" } ?: "—"}",
                        fontWeight = FontWeight.Bold
                    )
                    Text("تعداد تست‌ها: ${PersianDigits.faInt(stats.readingsCount)} (${PersianDigits.faNumber(stats.readingsPerDay, 1)} در روز؛ پوشش ${PersianDigits.faInt(stats.coveragePct)}٪)")
                    Text("افت قند: ${PersianDigits.faInt(stats.hypoEvents)} مورد | بالای آستانه کتون: ${PersianDigits.faInt(stats.ketoneHighs)} بار")
                    if (stats.sickDays > 0) {
                        Text("روزهای بیماری (${PersianDigits.faInt(stats.sickDays)}): ${stats.sickDayDatesJalali.joinToString("، ")}")
                    }
                    if (stats.unknownCarbsMeals > 0) {
                        Text("هشدار: ${PersianDigits.faInt(stats.unknownCarbsMeals)} وعده کربوهیدرات نامشخص داشته است.", color = WarnAmber)
                    }
                    if (stats.pendingMeals > 0) {
                        Text("${PersianDigits.faInt(stats.pendingMeals)} وعده هنوز تأیید تزریق نشده و در جمع نیست.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Native export buttons: PDF & CSV via FileProvider Share Sheet
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryTouchButton(
                    text = "گزارش PDF پزشک",
                    onClick = { ReportExport.generateDoctorPdfAndShare(context, state.settings, stats) },
                    modifier = Modifier.weight(1f)
                )
                SecondaryTouchButton(
                    text = "خروجی CSV",
                    onClick = {
                        ReportExport.writeAndShareText(
                            context = context,
                            filename = "diabetes-log-${days}d.csv",
                            mimeType = "text/csv",
                            content = ReportStatsEngine.toCsv(state.entries),
                            chooserTitleFa = "اشتراک‌گذاری فایل CSV"
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Collapsible manager/doctor detail section
        item {
            SectionCard {
                TextButton(onClick = { showDoctorDetails = !showDoctorDetails }) {
                    Text(if (showDoctorDetails) "بستن جزئیات پزشک" else "جزئیات برای پزشک")
                }
                if (showDoctorDetails) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("میانه: ${stats.median?.let { PersianDigits.faInt(it) } ?: "—"} | کمترین: ${stats.min?.let { PersianDigits.faInt(it) } ?: "—"} | بیشترین: ${stats.max?.let { PersianDigits.faInt(it) } ?: "—"}")
                        Text("تخمین HbA1c: ${stats.hba1cEstimate?.let { "${PersianDigits.faNumber(it, 1)}٪ (تقریبی)" } ?: "نیاز به حداقل ۳۰ تست، ۱۴ روز و پوشش ۵۰٪"}")
                        Text("جمع انسولین سریع: ${PersianDigits.faNumber(stats.rapidUnits, 1)} واحد | پایه: ${PersianDigits.faNumber(stats.basalUnits, 1)} واحد")
                        Text("جمع کربوهیدرات: ${PersianDigits.faInt(stats.totalCarbsG)} گرم | وعده: ${PersianDigits.faInt(stats.mealsCount)} | میان‌وعده: ${PersianDigits.faInt(stats.snacksCount)}")
                        Text("بازه استاندارد (درصد از تست‌های انگشتی):", fontWeight = FontWeight.Bold)
                        stats.bands.forEach { b ->
                            Text("• ${b.label}: ${PersianDigits.faInt(b.count)} (${b.pct?.let { "${PersianDigits.faInt(it)}٪" } ?: "—"})")
                        }
                    }
                }
            }
        }
    }
}
