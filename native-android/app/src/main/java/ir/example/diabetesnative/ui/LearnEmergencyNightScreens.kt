package ir.example.diabetesnative.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.domain.PersianDigits
import ir.example.diabetesnative.domain.Standards

@Composable
fun EmergencyHypoScreen(
    state: MainUiState,
    onSaveHypo: (Double, Double?) -> Unit
) {
    val context = LocalContext.current
    val s = state.settings
    val grams = Standards.hypoTreatmentGrams(s.childWeightKg)

    var startText by remember { mutableStateOf("") }
    var retestText by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard(containerColor = AlertRedBg) {
                Text("اورژانس افت قند", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = AlertRed)
                Text("۱. الان انسولین نزن.")
                Text("۲. حدود ${PersianDigits.faInt(grams)} گرم قند سریع‌اثر بده (برنامه پزشک: ${s.hypoTreatment}).")
                Text("۳. ${PersianDigits.faInt(s.hypoMinutes)} دقیقه صبر کن و دوباره قند را بگیر.")
                if (s.glucagonNote.isNotBlank()) {
                    Text("گلوکاگون / هشدار: ${s.glucagonNote}", fontWeight = FontWeight.Bold, color = AlertRed)
                }
                Text("مرجع: ${Standards.ISPAD_ADA_CITATION_FA}", style = MaterialTheme.typography.bodySmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryTouchButton(
                        text = "تماس با اورژانس (${PersianDigits.toFa(s.emergencyPhone)})",
                        onClick = {
                            context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${s.emergencyPhone}")))
                        },
                        modifier = Modifier.weight(1f)
                    )
                    if (s.doctorPhone.isNotBlank()) {
                        SecondaryTouchButton(
                            text = "تماس با پزشک",
                            onClick = {
                                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${s.doctorPhone}")))
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            SectionCard {
                Text("ثبت افت قند و تست دوباره", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = startText,
                    onValueChange = { startText = it; err = null },
                    label = { Text("قند پایین اولیه (mg/dL)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = retestText,
                    onValueChange = { retestText = it },
                    label = { Text("قند تست دوباره پس از ۱۵ دقیقه (اختیاری)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                err?.let { Text(it, color = AlertRed) }
                PrimaryTouchButton(
                    text = "ثبت رویداد افت قند",
                    onClick = {
                        val startG = PersianDigits.parseDecimalInput(startText)
                        if (startG == null || startG < 20.0 || startG > 400.0) {
                            err = "قند اولیه را وارد کن."
                            return@PrimaryTouchButton
                        }
                        val retestG = PersianDigits.parseDecimalInput(retestText)
                        onSaveHypo(startG, retestG)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun LearnScreen(state: MainUiState) {
    val learning = state.learningState

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionCard(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                Text("پیشنهادهای یادگیری (فقط‌پیشنهادی)", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("یادگیری هرگز بدون تأیید پزشک دوز یا ضریب را عوض نمی‌کند.")
                learning.robustStats.insufficientMessageFa?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodyMedium)
                }
                if (learning.certainEpisodes > 0) {
                    Text(
                        "وعده‌های کامل بررسی‌شده: ${PersianDigits.faInt(learning.certainEpisodes)}" +
                            (learning.robustStats.medianResidual?.let { " | میانه اختلاف: ${PersianDigits.faInt(it)}" } ?: "")
                    )
                }
            }
        }

        items(learning.suggestions, key = { it.id }) { sg ->
            SectionCard {
                Text(sg.textFa, fontWeight = FontWeight.Bold)
                Text(sg.evidenceFa, style = MaterialTheme.typography.bodySmall)
                Text("اثر مورد انتظار: ${sg.expectedEffectFa}", style = MaterialTheme.typography.bodySmall)
                Text("احتیاط: ${sg.riskFa}", style = MaterialTheme.typography.bodySmall, color = WarnAmber)
                Text("مرجع: ${sg.citationFa}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        item {
            SectionCard {
                Text("یادآوری‌های کاربردی خانواده", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("• قانون ۱۵–۱۵: در افت قند، قند سریع‌اثر بده و ۱۵ دقیقه بعد دوباره تست بگیر.")
                Text("• کتون: یک قند بالای گذرا در کودک سرحال هشدار کتون نیست؛ اما بیماری، استفراغ، انسولین جاافتاده یا قند بالای مداوم نیاز به تست کتون دارد.")
                Text("• اثر دیررس چربی و پروتئین: غذاهای پرچرب می‌توانند ۳ تا ۵ ساعت بعد قند را بالا ببرند.")
                Text("• کربوهیدرات نامشخص هرگز صفر حساب نمی‌شود؛ روی برچسب بسته «کربوهیدرات کل» ملاک است، نه فقط «قند».")
            }
        }
    }
}
