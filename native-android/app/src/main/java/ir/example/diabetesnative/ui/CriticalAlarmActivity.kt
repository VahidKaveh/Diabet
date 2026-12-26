package ir.example.diabetesnative.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ir.example.diabetesnative.MainActivity
import ir.example.diabetesnative.platform.AlarmScheduler

/**
 * Full-screen critical alarm screen used ONLY for urgent hypo retest or doctor-enabled night alerts.
 */
class CriticalAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val title = intent?.getStringExtra(AlarmScheduler.EXTRA_TITLE) ?: "هشدار فوری تست قند"
        val action = intent?.getStringExtra(AlarmScheduler.EXTRA_ACTION) ?: "hypo"

        setContent {
            PediatricDiabetesTheme(nightMode = true) {
                Surface(modifier = Modifier.fillMaxSize(), color = AlertRed) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = {
                                startActivity(Intent(this@CriticalAlarmActivity, MainActivity::class.java).apply {
                                    putExtra("route", if (action == "hypo") "hypo" else "glucose")
                                })
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Text(
                                text = "باز کردن و ثبت قند",
                                color = AlertRed,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
