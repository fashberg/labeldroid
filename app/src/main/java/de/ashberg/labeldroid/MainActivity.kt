package de.ashberg.labeldroid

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

class MainActivity : ComponentActivity() {
    private val vm: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
            }
        }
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
