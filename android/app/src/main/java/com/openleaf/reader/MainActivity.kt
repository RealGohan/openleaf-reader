package com.openleaf.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.openleaf.reader.ui.OpenLeafApp
import com.openleaf.reader.ui.theme.OpenLeafTheme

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
