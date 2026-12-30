package com.audiobook.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audiobook.reader.App
import com.audiobook.reader.R
import com.audiobook.reader.data.BookSummary
import com.audiobook.reader.data.Chapter

private val SPEEDS = listOf(0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.3f, 1.5f, 1.75f, 2f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookScreen(app: App, item: BookSummary, connection: PlayerConnection, onBack: () -> Unit) {
    val book = item.book
    val chapters by remember(book.id) { app.db.dao().chaptersFlow(book.id) }.collectAsStateWithLifecycle(emptyList())
    val now = connection.now?.takeIf { it.bookId == book.id }
    val currentId = now?.chapterId ?: book.currentChapterId
    val current = chapters.find { it.id == currentId } ?: chapters.firstOrNull()

    val list = rememberLazyListState()
    LaunchedEffect(current?.id) {
        val index = chapters.indexOf(current)
        if (index > 0) list.scrollToItem((index - 1).coerceAtLeast(0))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(book.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "서재로") }
                },
            )
        },
    ) { padding ->
        val chapterList: @Composable (Modifier) -> Unit = { modifier ->
            LazyColumn(modifier, state = list) {
                itemsIndexed(chapters, key = { _, c -> c.id }) { index, chapter ->
                    ChapterRow(index + 1, chapter, chapter.id == current?.id) { connection.play(book.id, chapter.id) }
                }
            }
        }
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            if (maxWidth >= TWO_PAGES) {
                // Like an open book, with the fold between the pages.
                val coverSize = minOf(maxWidth / 2 - 96.dp, maxHeight * 0.42f, 360.dp)
                Row {
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Cover(app.library.coverFile(book.id), item.totalMs, book.title, MaterialTheme.typography.displayLarge, Modifier.size(coverSize))
                        Column(
                            Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) { CurrentChapter(item, current, TextAlign.Center) }
                        WayBack(app, book.id, chapters, connection)
                        if (current != null) Controls(item, current, now, connection)
                    }
                    VerticalDivider()
                    chapterList(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Cover(app.library.coverFile(book.id), item.totalMs, book.title, MaterialTheme.typography.displaySmall, Modifier.size(96.dp))
                        Column { CurrentChapter(item, current, TextAlign.Start) }
                    }
                    WayBack(app, book.id, chapters, connection)
                    if (current != null) Controls(item, current, now, connection)
                    HorizontalDivider()
                    chapterList(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CurrentChapter(item: BookSummary, chapter: Chapter?, align: TextAlign) {
    Text(
        chapter?.title.orEmpty(), style = MaterialTheme.typography.titleLarge, textAlign = align,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
    Text(statusLine(item), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = align)
}

@Composable
private fun Controls(item: BookSummary, chapter: Chapter, now: NowPlaying?, connection: PlayerConnection) {
    val position = now?.positionMs ?: chapter.positionMs
    val duration = now?.durationMs?.takeIf { it > 0 } ?: chapter.durationMs
    var dragged by remember(chapter.id) { mutableStateOf<Float?>(null) }
    // A slip on the slider can cost hours in a long chapter, so offer the way back.
    var jumpedFrom by remember(chapter.id) { mutableStateOf<Long?>(null) }

    Column(Modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Slider(
            value = dragged ?: position.toFloat().coerceIn(0f, duration.toFloat().coerceAtLeast(1f)),
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let {
                    jumpedFrom = position
                    connection.seekTo(it.toLong())
                }
                dragged = null
            },
            valueRange = 0f..duration.toFloat().coerceAtLeast(1f),
            enabled = now != null && duration > 0,
            // Near the start of a chapter the thumb sits where Android listens for the back gesture.
            modifier = Modifier.systemGestureExclusion(),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(clock(dragged?.toLong() ?: position), Modifier.weight(1f))
            if (now?.loading == true) Text("위치를 찾는 중…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text(clock(duration), textAlign = TextAlign.End)
        }
        if (now?.error == true) {
            Text("이 파일을 재생할 수 없습니다. 읽던 위치는 저장되어 있습니다.", color = MaterialTheme.colorScheme.error)
        }
        if (connection.sleep?.asking == true) {
            Text("소리를 줄이는 중입니다. 듣고 있다면 폰을 살짝 움직여 주세요.", color = MaterialTheme.colorScheme.primary)
        }
        jumpedFrom?.let { from ->
            TextButton(onClick = { connection.seekTo(from); jumpedFrom = null }) { Text("${clock(from)}(으)로 되돌아가기") }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SpeedMenu(now?.speed ?: item.book.speed, now != null, connection)
            SkipButton(R.drawable.ic_replay, "15", "15초 뒤로", now != null, connection::skipBack)
            FilledIconButton(
                onClick = { if (now?.isPlaying == true) connection.pause() else connection.play(item.book.id) },
                Modifier.size(72.dp),
            ) {
                val playing = now?.isPlaying == true
                Icon(
                    painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                    if (playing) "일시정지" else "이어듣기", Modifier.size(40.dp),
                )
            }
            SkipButton(R.drawable.ic_forward, "30", "30초 앞으로", now != null, connection::skipForward)
            SleepMenu(connection, now != null)
        }
    }
}

@Composable
private fun SkipButton(icon: Int, label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(56.dp), enabled = enabled) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), description, Modifier.size(44.dp))
            Text(label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SpeedMenu(speed: Float, enabled: Boolean, connection: PlayerConnection) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled) { Text(speedLabel(speed)) }
        DropdownMenu(open, { open = false }) {
            SPEEDS.forEach {
                DropdownMenuItem(text = { Text(speedLabel(it)) }, onClick = { connection.setSpeed(it); open = false })
            }
        }
    }
}

@Composable
private fun ChapterRow(number: Int, chapter: Chapter, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .background(if (current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("$number", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(chapter.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (chapter.completed) {
            Icon(painterResource(R.drawable.ic_check), "완료", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
        val length = if (chapter.durationMs > 0) clock(chapter.durationMs) else ""
        Text(
            if (chapter.positionMs >= 1000) "${clock(chapter.positionMs)} / $length" else length,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
