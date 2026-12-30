package com.audiobook.reader.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class BookSort(val label: String, private val order: Comparator<BookSummary>) {
    /** Books never played follow, by title. */
    RECENTLY_PLAYED("최근 재생순", compareByDescending<BookSummary> { it.book.lastPlayedAt }.then(byTitle)),
    TITLE("제목순", byTitle),
    /** Ids are handed out in the order books were first found. */
    RECENTLY_ADDED("최근 추가순", compareByDescending { it.book.id });

    fun sort(books: List<BookSummary>) = books.sortedWith(order)
}

private val byTitle: Comparator<BookSummary> get() = compareBy(NaturalOrder) { it.book.title }

/** Remembers the chosen order across restarts. */
class SortPreference(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(
        BookSort.entries.find { it.name == prefs.getString(KEY, null) } ?: BookSort.RECENTLY_PLAYED
    )
    val value: StateFlow<BookSort> = state

    fun set(sort: BookSort) {
        state.value = sort
        prefs.edit { putString(KEY, sort.name) }
    }

    private companion object {
        const val KEY = "bookSort"
    }
}
