package com.audiobook.reader.ui

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audiobook.reader.App
import com.audiobook.reader.data.Chapter
import com.audiobook.reader.playback.PlaybackService
import com.audiobook.reader.playback.SleepSoundService

private val SLEEP_MINUTES = listOf(10, 20, 30, 45, 60, 90)

@Composable
fun SleepMenu(connection: PlayerConnection, enabled: Boolean) {
    var open by remember { mutableStateOf(false) }
    val sleep = connection.sleep
    val context = LocalContext.current
    val settings = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var waiting by remember { mutableStateOf<Int?>(null) }
    val permission = rememberSoundPermission { waiting?.let(connection::setSleep); waiting = null }

    waiting?.let { minutes ->
        if (!settings.contains(SleepSoundService.PREF_RECORD)) SoundConsent(
            onAgree = { settings.edit { putBoolean(SleepSoundService.PREF_RECORD, true) }; permission() },
            onDecline = {
                settings.edit { putBoolean(SleepSoundService.PREF_RECORD, false) }
                connection.setSleep(minutes)
                waiting = null
            },
            onCancel = { waiting = null },
        )
    }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled) {
            Text(
                when (sleep?.mode) {
                    null -> "취침"
                    PlaybackService.SLEEP_AUTO -> "잠들면"
                    PlaybackService.SLEEP_CHAPTER_END -> "챕터 끝"
                    else -> clock(sleep.remainingMs)
                }
            )
        }
        DropdownMenu(open, { open = false }) {
            fun choose(minutes: Int) {
                open = false
                // Asked once; after that it is a switch in the settings.
                if (minutes != PlaybackService.SLEEP_OFF && !settings.contains(SleepSoundService.PREF_RECORD)) waiting = minutes
                else connection.setSleep(minutes)
            }
            if (sleep != null) DropdownMenuItem(text = { Text("끄기") }, onClick = { choose(PlaybackService.SLEEP_OFF) })
            DropdownMenuItem(
                text = {
                    Column {
                        Text("잠들면 멈춤")
                        Text("폰을 침대 위에 두세요", style = MaterialTheme.typography.bodySmall)
                    }
                },
                onClick = { choose(PlaybackService.SLEEP_AUTO) },
            )
            DropdownMenuItem(text = { Text("이 챕터 끝까지") }, onClick = { choose(PlaybackService.SLEEP_CHAPTER_END) })
            SLEEP_MINUTES.forEach { DropdownMenuItem(text = { Text("${it}분") }, onClick = { choose(it) }) }
        }
    }
}

/**
 * The way back after falling asleep. Recognising a passage is easier than recalling where one drifted off, hence the
 * second button: listen, and if it is still unfamiliar, start earlier.
 */
@Composable
fun WayBack(app: App, bookId: Long, chapters: List<Chapter>, connection: PlayerConnection) {
    val session by remember(bookId) { app.sleepDb.dao().lastStop(bookId) }.collectAsStateWithLifecycle(null)
    val night = session ?: return
    val chapter = chapters.find { it.id == night.awakeChapterId } ?: return
    val sameChapter = night.stopChapterId == night.awakeChapterId
    if (sameChapter && (night.stopPositionMs ?: 0) - night.awakePositionMs < WORTH_OFFERING_MS) return
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp)) {
            Text("마지막으로 깨어 있던 곳", style = MaterialTheme.typography.titleSmall)
            Text(
                (if (sameChapter) "" else "${chapter.title} · ") + clock(night.awakePositionMs),
                style = MaterialTheme.typography.bodySmall,
            )
            Row {
                TextButton(onClick = { connection.goBack(night.startedAt, 0) }) { Text("거기부터 듣기") }
                TextButton(onClick = { connection.goBack(night.startedAt, EARLIER_MS) }) { Text("5분 더 앞에서") }
            }
        }
    }
}

private const val WORTH_OFFERING_MS = 30_000L
private const val EARLIER_MS = 5 * 60_000L

/** Asks for the microphone, and for the notification that shows it is in use. Reports whether recording is possible. */
@Composable
fun rememberSoundPermission(onResult: (Boolean) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onResult(it[Manifest.permission.RECORD_AUDIO] == true)
    }
    return {
        launcher.launch(
            if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
            else arrayOf(Manifest.permission.RECORD_AUDIO)
        )
    }
}

@Composable
private fun SoundConsent(onAgree: () -> Unit, onDecline: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("잠드는 소리도 기록할까요?") },
        text = {
            Text(
                "취침 기능을 쓰는 동안과 멈춘 뒤 10분까지 방 안 소리를 녹음합니다. 코골이나 뒤척임을 분석해 " +
                    "잠드는 순간을 더 잘 알아내는 데 씁니다.\n\n" +
                    "녹음은 이 폰에만 저장되고, 설정에서 직접 전송할 때만 밖으로 나갑니다. 함께 자는 사람의 말소리도 녹음될 수 있으니 미리 알려 주세요.\n\n" +
                    "서재의 설정에서 언제든 끄거나 지울 수 있습니다."
            )
        },
        confirmButton = { TextButton(onClick = onAgree) { Text("기록하기") } },
        dismissButton = { TextButton(onClick = onDecline) { Text("소리는 빼기") } },
    )
}
