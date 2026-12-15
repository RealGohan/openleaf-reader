package com.openleaf.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.openleaf.reader.ui.OpenLeafApp
import com.openleaf.reader.ui.theme.OpenLeafTheme
import kotlinx.coroutines.flow.MutableSharedFlow

object VolumeKeyBus {
    val events = MutableSharedFlow<Int>(extraBufferCapacity = 16)

    @Volatile
    var interceptEnabled: Boolean = false
}

class MainActivity : ComponentActivity() {
    private var incomingBookUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        incomingBookUri = extractBookUri(intent)
        setContent {
            OpenLeafTheme {
                OpenLeafApp(
                    incomingBookUri = incomingBookUri,
                    onConsumeIncomingBookUri = { incomingBookUri = null },
                )
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (VolumeKeyBus.interceptEnabled &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val delta = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) 1 else -1
                VolumeKeyBus.events.tryEmit(delta)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractBookUri(intent)?.let { uri ->
            incomingBookUri = uri
        }
    }

    private fun extractBookUri(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        return intent.data
    }
}
