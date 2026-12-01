package io.github.ottershelf.devtools

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ottershelf.appContainer
import io.github.ottershelf.feature.nextread.NextReadCard
import io.github.ottershelf.feature.nextread.rememberNextRead
import io.github.ottershelf.ui.icons.Lucide
import io.github.ottershelf.ui.nav.LocalAppContainer
import io.github.ottershelf.ui.theme.OttershelfTheme

/**
 * Debug builds only: the finish celebration's "Your next read" card on its own, with the signed-in
 * user's real Want to read list, so the cover wheel can be tried without finishing a book. It only
 * reads. Opening a book from it just closes this screen. Started from adb (the activity asks for
 * DUMP, which the shell holds and apps don't):
 *
 *     adb shell am start -n io.github.ottershelf.dev/io.github.ottershelf.devtools.WheelPreviewActivity
 */
class WheelPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = appContainer
        setContent {
            val themePrefs by container.themePrefs.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { Lucide.preload(applicationContext) }
            OttershelfTheme(prefs = themePrefs) {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            // No book was finished: nothing to leave out of the list.
                            val nextRead = rememberNextRead(bookId = -1L, active = true)
                            NextReadCard(nextRead, onOpen = { finish() })
                        }
                    }
                }
            }
        }
    }
}
