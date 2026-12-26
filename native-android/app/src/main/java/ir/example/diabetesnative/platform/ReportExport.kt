package ir.example.diabetesnative.platform

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.JalaliCalendar
import ir.example.diabetesnative.domain.PersianDigits
import ir.example.diabetesnative.domain.RangeStats
import java.io.File
import java.io.FileOutputStream

/**
 * Native export helpers using FileProvider + Android Share Sheet + PdfDocument (A4 RTL Persian doctor report).
 */
object ReportExport {
    private fun exportDir(context: Context): File =
        File(context.cacheDir, "exports").apply { mkdirs() }

    fun writeAndShareText(
        context: Context,
        filename: String,
        mimeType: String,
        content: String,
        chooserTitleFa: String
    ) {
        val file = File(exportDir(context), filename)
        file.writeText(content, Charsets.UTF_8)
        shareFile(context, file, mimeType, chooserTitleFa)
    }

    fun generateDoctorPdfAndShare(
        context: Context,
        settings: AppSettings,
        stats: RangeStats
    ) {
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create() // A4 portrait
        val page = doc.startPage(pageInfo)
        val canvas = page.canvas

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 18f
            isFakeBoldText = true
            color = 0xFF0F766E.toInt()
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12f
            color = 0xFF0F172A.toInt()
        }

        val lines = buildString {
            appendLine("گزارش پزشک — ${settings.displayChildName}")
            appendLine("تاریخ صدور: ${JalaliCalendar.formatJalaliWithWeekday(System.currentTimeMillis())}")
            appendLine("بازه بررسی: ${PersianDigits.faInt(stats.days)} روز")
            appendLine()
            appendLine("تعداد تست‌ها: ${PersianDigits.faInt(stats.readingsCount)} (${PersianDigits.faNumber(stats.readingsPerDay, 1)} تست در روز)")
            appendLine("میانگین قند: ${stats.avg?.let { PersianDigits.faInt(it) } ?: "—"} | میانه: ${stats.median?.let { PersianDigits.faInt(it) } ?: "—"}")
            appendLine("در بازه (۷۰ تا ۱۸۰): ${stats.inRangePct?.let { "${PersianDigits.faInt(it)}٪" } ?: "—"} | پایین: ${stats.belowPct?.let { "${PersianDigits.faInt(it)}٪" } ?: "—"} | بالا: ${stats.abovePct?.let { "${PersianDigits.faInt(it)}٪" } ?: "—"}")
            appendLine("افت قند ثبت‌شده: ${PersianDigits.faInt(stats.hypoEvents)} | قند بالای آستانه کتون: ${PersianDigits.faInt(stats.ketoneHighs)}")
            appendLine("روزهای بیماری: ${PersianDigits.faInt(stats.sickDays)} ${if (stats.sickDayDatesJalali.isNotEmpty()) "(${stats.sickDayDatesJalali.joinToString("، ")})" else ""}")
            appendLine("تخمین HbA1c: ${stats.hba1cEstimate?.let { "${PersianDigits.faNumber(it, 1)}٪ (تقریبی)" } ?: "داده کافی نیست"}")
            appendLine()
            appendLine("انسولین پایه تنظیمی: ${PersianDigits.faNumber(settings.basalUnits, 2)} واحد ساعت ${PersianDigits.toFa(settings.basalTime)}")
            appendLine("جمع انسولین سریع ثبت‌شده: ${PersianDigits.faNumber(stats.rapidUnits, 1)} واحد | پایه ثبت‌شده: ${PersianDigits.faNumber(stats.basalUnits, 1)} واحد")
            appendLine("کربوهیدرات ثبت‌شده: ${PersianDigits.faInt(stats.totalCarbsG)} گرم | وعده‌ها: ${PersianDigits.faInt(stats.mealsCount)} | میان‌وعده‌ها: ${PersianDigits.faInt(stats.snacksCount)}")
            if (stats.unknownCarbsMeals > 0) {
                appendLine("توجه: ${PersianDigits.faInt(stats.unknownCarbsMeals)} وعده با کربوهیدرات نامشخص دارد.")
            }
            if (stats.pendingMeals > 0) {
                appendLine("توجه: ${PersianDigits.faInt(stats.pendingMeals)} وعده هنوز تأیید تزریق نشده و در جمع‌ها نیست.")
            }
            appendLine()
            appendLine("این گزارش فقط بر اساس ثبت‌های واقعی خانواده است و جایگزین تصمیم پزشک نیست.")
        }

        val headerLayout = StaticLayout.Builder.obtain(
            "خلاصه وضعیت دیابت کودک", 0, "خلاصه وضعیت دیابت کودک".length, titlePaint, 515
        ).setAlignment(Layout.Alignment.ALIGN_OPPOSITE).build()
        canvas.save()
        canvas.translate(40f, 40f)
        headerLayout.draw(canvas)
        canvas.translate(0f, headerLayout.height + 18f)
        val bodyLayout = StaticLayout.Builder.obtain(lines, 0, lines.length, bodyPaint, 515)
            .setAlignment(Layout.Alignment.ALIGN_OPPOSITE)
            .setLineSpacing(6f, 1.25f)
            .build()
        bodyLayout.draw(canvas)
        canvas.restore()

        doc.finishPage(page)
        val file = File(exportDir(context), "doctor-report-${JalaliCalendar.tehranDayKey(System.currentTimeMillis())}.pdf")
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()
        shareFile(context, file, "application/pdf", "اشتراک‌گذاری گزارش PDF پزشک")
    }

    private fun shareFile(context: Context, file: File, mimeType: String, chooserTitleFa: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, chooserTitleFa).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
