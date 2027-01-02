package de.ashberg.labeldroid

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.content.IntentCompat

class MainActivity : ComponentActivity() {
    private val vm: EditorViewModel by viewModels()

    override fun onUserInteraction() {
        super.onUserInteraction()
        vm.onUserInteraction()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            val scheme = if (isSystemInDarkTheme())
                darkColorScheme(
                    primary = Color(0xFF6FD6DA), secondary = Color(0xFF6FD6DA), onSecondary = Color(0xFF003738), onPrimary = Color(0xFF003738),
                    secondaryContainer = Color(0xFF1F4E50), onSecondaryContainer = Color(0xFFCCE8E9))
            else lightColorScheme(
                primary = Color(0xFF00696D), secondary = Color(0xFF00696D), onSecondary = Color.White, onPrimary = Color.White,
                secondaryContainer = Color(0xFFCCE8E9), onSecondaryContainer = Color(0xFF041F21))
            MaterialTheme(scheme) {
                when (vm.screen) {
                    EditorViewModel.Screen.HOME -> HomeScreen(vm)
                    EditorViewModel.Screen.EDITOR -> EditorScreen(vm)
                }
                OpeningDialog(vm)
                vm.sheet?.let { CutDialog(vm, it) }
                vm.scan?.let { ScanDialog(vm, it) }
                if (vm.askRating) RatingDialog(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** Von einer anderen App geteilte oder geöffnete Datei. */
    private fun receive(i: Intent) {
        if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        // Nur fremde Inhalte: Ein Dateipfad könnte auf eigene Daten der App zeigen.
        if (uri?.scheme == "content") vm.openSheet(uri)
    }

    override fun onStart() {
        super.onStart()
        vm.onForeground()
    }

    override fun onStop() {
        super.onStop()
        vm.onBackground()
    }
}
