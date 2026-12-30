package com.audiobook.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audiobook.reader.ui.AppTheme
import com.audiobook.reader.ui.BookScreen
import com.audiobook.reader.ui.LibraryScreen
import com.audiobook.reader.ui.PlayerConnection
import com.audiobook.reader.ui.SettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val connection by lazy { PlayerConnection(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        if (savedInstanceState == null) app.scope.launch { app.library.scan() }
        setContent {
            AppTheme {
                val books by app.books.collectAsStateWithLifecycle(null)
                var openId by rememberSaveable { mutableStateOf<Long?>(null) }
                LaunchedEffect(connection.now?.isPlaying, connection.sleep != null) {
                    while (connection.now?.isPlaying == true || connection.sleep != null) {
                        delay(500)
                        connection.refresh()
                    }
                }
                var settings by rememberSaveable { mutableStateOf(false) }
                val open = books?.find { it.book.id == openId }
                if (settings) {
                    BackHandler { settings = false }
                    SettingsScreen(app, sleepActive = connection.sleep != null, onBack = { settings = false })
                } else if (open != null) {
                    BackHandler { openId = null }
                    BookScreen(app, open, connection, onBack = { openId = null })
                } else {
                    LibraryScreen(app, books, connection, onOpen = { openId = it }, onSettings = { settings = true })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        connection.connect()
    }

    override fun onStop() {
        connection.disconnect()
        super.onStop()
    }
}
