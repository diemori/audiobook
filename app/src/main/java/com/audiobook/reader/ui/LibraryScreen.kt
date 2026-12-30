package com.audiobook.reader.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audiobook.reader.App
import com.audiobook.reader.R
import com.audiobook.reader.data.BookSort
import com.audiobook.reader.data.BookSummary
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(app: App, books: List<BookSummary>?, connection: PlayerConnection, onOpen: (Long) -> Unit, onSettings: () -> Unit) {
    val library = app.library
    val scanning by library.scanning.collectAsStateWithLifecycle()
    val roots by library.roots.collectAsStateWithLifecycle()
    val message by library.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val sort by app.sort.value.collectAsStateWithLifecycle()
    val sorted = remember(books, sort) { books?.let(sort::sort) }
    val list = rememberLazyGridState()
    var showFolders by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) app.scope.launch { library.addRoot(uri) }
    }
    val addFolder: () -> Unit = {
        try {
            picker.launch(null)
        } catch (_: ActivityNotFoundException) {
            library.message.value = "이 기기에는 폴더 선택 앱이 없습니다"
        }
    }
    LaunchedEffect(message) {
        message?.let {
            library.message.value = null
            app.scope.launch { snackbar.showSnackbar(it) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppIcon(Modifier.size(32.dp))
                        Text("서재", maxLines = 1)
                    }
                },
                actions = {
                    SortMenu(sort) {
                        app.sort.set(it)
                        list.requestScrollToItem(0)
                    }
                    IconButton(onClick = { app.scope.launch { library.scan() } }, enabled = !scanning) {
                        Icon(painterResource(R.drawable.ic_refresh), "새로고침")
                    }
                    IconButton(onClick = { showFolders = true }) { Icon(painterResource(R.drawable.ic_folder), "폴더 관리") }
                    IconButton(onClick = onSettings) { Icon(painterResource(R.drawable.ic_settings), "설정") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            val now = connection.now
            books?.find { it.book.id == now?.bookId }?.let { MiniPlayer(app, it, connection) { onOpen(it.book.id) } }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                sorted == null -> Unit
                sorted.isEmpty() -> Empty(scanning, roots.isNotEmpty(), addFolder)
                else -> LazyVerticalGrid(
                    // One column on a phone, two on an unfolded one.
                    GridCells.Adaptive(TWO_PAGES / 2), Modifier.fillMaxSize(), state = list,
                ) {
                    items(sorted, key = { it.book.id }) { BookRow(app, it) { onOpen(it.book.id) } }
                }
            }
        }
    }

    if (showFolders) {
        AlertDialog(
            onDismissRequest = { showFolders = false },
            title = { Text("책 폴더") },
            text = {
                Column {
                    if (roots.isEmpty()) Text("추가한 폴더가 없습니다.")
                    roots.forEach { root ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(library.rootName(root), Modifier.weight(1f))
                            TextButton(onClick = { app.scope.launch { library.removeRoot(root) } }) { Text("빼기") }
                        }
                    }
                    Text(
                        "빼더라도 파일과 읽던 위치는 지워지지 않습니다.",
                        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showFolders = false; addFolder() }) { Text("폴더 추가") } },
            dismissButton = { TextButton(onClick = { showFolders = false }) { Text("닫기") } },
        )
    }
}

/** The launcher icon, in the shape this phone gives it. */
@Composable
private fun AppIcon(modifier: Modifier) {
    val context = LocalContext.current
    val icon = remember { context.packageManager.getApplicationIcon(context.packageName).toBitmap(192, 192).asImageBitmap() }
    Image(icon, contentDescription = null, modifier)
}

@Composable
private fun SortMenu(current: BookSort, onChoose: (BookSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // On a narrow screen, such as a folded phone, the label would push the title out.
    val roomForLabel = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 400.dp
    Box {
        if (roomForLabel) {
            TextButton(onClick = { open = true }) {
                Icon(painterResource(R.drawable.ic_sort), "정렬", Modifier.padding(end = 6.dp).size(20.dp))
                Text(current.label)
            }
        } else {
            IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_sort), "정렬: ${current.label}") }
        }
        DropdownMenu(open, { open = false }) {
            BookSort.entries.forEach { sort ->
                DropdownMenuItem(
                    text = { Text(sort.label) },
                    onClick = { open = false; onChoose(sort) },
                    trailingIcon = { if (sort == current) Icon(painterResource(R.drawable.ic_check), "선택됨") },
                )
            }
        }
    }
}

@Composable
private fun Empty(scanning: Boolean, hasRoots: Boolean, addFolder: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            when {
                scanning -> "책을 찾는 중입니다"
                hasRoots -> "폴더에서 오디오북을 찾지 못했습니다"
                else -> "오디오북이 들어 있는 폴더를 골라 주세요"
            },
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
        )
        if (!scanning) {
            Text(
                "안쪽 폴더 하나가 책 한 권, 그 안의 파일이 챕터가 됩니다.",
                Modifier.padding(vertical = 12.dp), textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = addFolder) { Text("폴더 고르기") }
        }
    }
}

fun statusLine(item: BookSummary): String = when {
    item.finished -> "완독"
    !item.started -> "읽지 않음 · ${item.chapterCount}챕터" + if (item.totalMs > 0) " · ${spoken(item.totalMs)}" else ""
    else -> "${item.currentNumber.coerceAtLeast(1)}/${item.chapterCount}챕터 · ${(item.progress * 100).toInt()}% · " +
        "${spoken(item.totalMs - item.listenedMs)} 남음"
}

@Composable
private fun BookRow(app: App, item: BookSummary, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Cover(app.library.coverFile(item.book.id), item.totalMs, item.book.title, MaterialTheme.typography.headlineSmall, Modifier.size(64.dp))
        Column(Modifier.weight(1f)) {
            Text(item.book.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(statusLine(item), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (item.started && !item.finished) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { item.progress }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun MiniPlayer(app: App, item: BookSummary, connection: PlayerConnection, onClick: () -> Unit) {
    val now = connection.now ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.clickable(onClick = onClick)) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(app.library.coverFile(item.book.id), item.totalMs, item.book.title, MaterialTheme.typography.titleMedium, Modifier.size(44.dp))
            Column(Modifier.weight(1f)) {
                Text(item.book.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${item.currentNumber}/${item.chapterCount}챕터 · ${clock(now.positionMs)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            IconButton(onClick = { if (now.isPlaying) connection.pause() else connection.play(item.book.id) }) {
                Icon(
                    painterResource(if (now.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    if (now.isPlaying) "일시정지" else "이어듣기",
                )
            }
        }
    }
}
