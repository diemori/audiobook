package com.audiobook.reader.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audiobook.reader.App
import com.audiobook.reader.R
import com.audiobook.reader.playback.SleepSoundService
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(app: App, sleepActive: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dao = app.sleepDb.dao()
    val span by remember { dao.span() }.collectAsStateWithLifecycle(null)
    var busy by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val megabytes by produceState(0L, span, busy) {
        value = withContext(Dispatchers.IO) { app.sleepFiles.totalBytes() } / 1_000_000
    }

    val settings = remember { context.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var recordSound by remember {
        mutableStateOf(settings.getBoolean(SleepSoundService.PREF_RECORD, false) && SleepSoundService.canRecord(context))
    }
    val permission = rememberSoundPermission { granted ->
        recordSound = granted
        if (!granted) scope.launch { snackbar.showSnackbar("마이크 권한이 필요합니다. 휴대폰 설정에서 허용해 주세요.") }
    }

    val nights = span?.takeIf { it.count > 0 }
    val period = nights?.let {
        DateUtils.formatDateRange(
            context, it.firstAt, it.lastAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR,
        )
    }

    fun send() {
        busy = true
        scope.launch {
            try {
                app.sleepLog.flush()
                val file = withContext(Dispatchers.IO) { app.sleepFiles.pack(dao) }
                quickShare(context, file)
            } catch (_: IOException) {
                launch { snackbar.showSnackbar("전송할 파일을 만들지 못했습니다. 저장 공간을 확인해 주세요.") }
            } finally {
                busy = false
            }
        }
    }

    fun delete() {
        confirmDelete = false
        busy = true
        scope.launch {
            app.sleepLog.flush()
            dao.deleteAll()
            withContext(Dispatchers.IO) { app.sleepFiles.deleteAll() }
            busy = false
            snackbar.showSnackbar("취침 데이터를 모두 삭제했습니다.")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("설정") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "서재로") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // Lines stay readable, and the switch near its label, on a wide screen.
        Column(Modifier.padding(padding).widthIn(max = TWO_PAGES)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                "취침 데이터", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            )
            MenuRow(
                "취침 데이터 전송하기",
                if (nights == null) "아직 모은 데이터가 없습니다" else "${nights.count}번 · ${megabytes}MB · Quick Share로 보내기",
                enabled = nights != null && !busy, onClick = ::send,
            )
            MenuRow(
                "취침 데이터 삭제하기",
                if (sleepActive) "취침 기능을 쓰는 중에는 삭제할 수 없습니다" else period ?: "아직 모은 데이터가 없습니다",
                enabled = nights != null && !busy && !sleepActive, onClick = { confirmDelete = true },
            )
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("소리도 기록")
                    Text(
                        "취침 기능을 쓰는 동안 방 안 소리를 녹음합니다. 직접 전송하기 전에는 이 폰을 떠나지 않습니다.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(recordSound, { wanted ->
                    recordSound = wanted
                    settings.edit { putBoolean(SleepSoundService.PREF_RECORD, wanted) }
                    if (wanted) permission()
                })
            }
        }
    }

    if (confirmDelete && nights != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("취침 데이터를 모두 삭제할까요?") },
            text = { Text("$period\n${nights.count}번의 기록 · ${megabytes}MB\n\n삭제하면 되돌릴 수 없습니다. 책과 읽던 위치는 그대로 남습니다.") },
            confirmButton = { TextButton(onClick = ::delete) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun MenuRow(title: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f).padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(title)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
