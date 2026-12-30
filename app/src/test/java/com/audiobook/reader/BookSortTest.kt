package com.audiobook.reader

import com.audiobook.reader.data.Book
import com.audiobook.reader.data.BookSort
import com.audiobook.reader.data.BookSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class BookSortTest {
    private fun book(id: Long, title: String, played: Long = 0) =
        BookSummary(Book(id = id, uri = "$id", rootUri = "", title = title, lastPlayedAt = played), 1, 0, 0, 0, 0)

    private val books = listOf(
        book(1, "토지 10권"), book(2, "토지 2권", played = 100), book(3, "데미안", played = 200), book(4, "토지 1권"),
    )

    private fun check(sort: BookSort, vararg titles: String) =
        assertEquals(titles.toList(), sort.sort(books).map { it.book.title })

    @Test fun recentlyPlayedThenTitle() = check(BookSort.RECENTLY_PLAYED, "데미안", "토지 2권", "토지 1권", "토지 10권")
    @Test fun titleCountsNumbers() = check(BookSort.TITLE, "데미안", "토지 1권", "토지 2권", "토지 10권")
    @Test fun recentlyAdded() = check(BookSort.RECENTLY_ADDED, "토지 1권", "데미안", "토지 2권", "토지 10권")
}
