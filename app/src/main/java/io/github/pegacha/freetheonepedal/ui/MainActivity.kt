package io.github.pegacha.freetheonepedal.ui

import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.freetheonepedal.ui.theme.AppTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            val appearance by viewModel.appearance.collectAsStateWithLifecycle()
            AppTheme(appearance) {
                MainScreen(viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) viewModel.onPluggedIn()
    }

    /** The browser coming back from TONE3000. */
    private fun handle(intent: Intent) {
        val address = intent.data ?: return
        if (intent.action == Intent.ACTION_VIEW && address.scheme == "freetheonepedal") viewModel.onBrowserAnswer(address)
    }

    override fun onStart() {
        super.onStart()
        viewModel.connectIfAllowed()
    }
}
