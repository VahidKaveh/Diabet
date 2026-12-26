package ir.example.diabetesnative

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import ir.example.diabetesnative.ui.AppViewModel
import ir.example.diabetesnative.ui.DiabetesApp
import ir.example.diabetesnative.ui.PediatricDiabetesTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val initialRoute = mutableStateOf<String?>(null)

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Permission result handled calmly inside Settings alarm card */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        initialRoute.value = intent?.getStringExtra("route")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val state by vm.uiState.collectAsState()
            PediatricDiabetesTheme(
                nightMode = state.prefs.nightMode,
                fontScaleMultiplier = state.prefs.fontScale
            ) {
                DiabetesApp(
                    vm = vm,
                    state = state,
                    externalRoute = initialRoute.value,
                    onExternalRouteConsumed = { initialRoute.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        initialRoute.value = intent.getStringExtra("route")
    }
}
