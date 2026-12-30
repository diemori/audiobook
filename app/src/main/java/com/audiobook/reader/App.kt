package com.audiobook.reader

import android.app.Application
import androidx.room.Room
import com.audiobook.reader.data.Library
import com.audiobook.reader.data.LibraryDb
import com.audiobook.reader.data.SortPreference
import com.audiobook.reader.data.SerialWriter
import com.audiobook.reader.data.SleepDb
import com.audiobook.reader.data.SleepFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val db by lazy { Room.databaseBuilder(this, LibraryDb::class.java, "library.db").build() }
    val books by lazy { db.dao().library() }
    val library by lazy { Library(this, db) }
    val sort by lazy { SortPreference(this) }
    val progress by lazy { SerialWriter(db.dao()) }
    val sleepDb by lazy { Room.databaseBuilder(this, SleepDb::class.java, "sleep.db").build() }
    val sleepLog by lazy { SerialWriter(sleepDb.dao()) }
    val sleepFiles by lazy { SleepFiles(this) }
}
