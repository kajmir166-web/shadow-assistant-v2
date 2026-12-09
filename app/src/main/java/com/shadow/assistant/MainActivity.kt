package com.shadow.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.shadow.assistant.actions.AppState
import com.shadow.assistant.service.WakeWordService
import com.shadow.assistant.ui.ChatScreen
import com.shadow.assistant.ui.ShadowTheme

class MainActivity : ComponentActivity() {
    private val vm: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ShadowTheme {
                ChatScreen(vm)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppState.foreground = true
        WakeWordService.ensureRunning(this, vm.settings) // restart the wake service if the user left it enabled
        WakeWordService.kick()                            // pause it while this screen is visible
        vm.onAppVisibility(true)
    }

    override fun onStop() {
        AppState.foreground = false
        vm.onAppVisibility(false)
        WakeWordService.kick()
        super.onStop()
    }
}
