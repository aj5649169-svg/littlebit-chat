package com.littlebit.chat.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/** SQLite/WAL database for chat history. Schema v1 is intentionally immutable in this release. */
class ChatDb(
    context: Context,
    databaseFile: File,
) : SQLiteOpenHelper(
    context.applicationContext,
    databaseFile.absolutePath,
    null,
    ChatSql.DATABASE_VERSION,
) {

    init {
        // Must be requested before the first connection is opened.
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.execSQL(ChatSql.PRAGMA_FOREIGN_KEYS)
        db.execSQL(ChatSql.PRAGMA_SYNCHRONOUS_NORMAL)
    }

    override fun onCreate(db: SQLiteDatabase) {
        super.onCreate(db)
        db.execSQL(ChatSql.CREATE_CHATS)
        db.execSQL(ChatSql.CREATE_MESSAGES)
        db.execSQL(ChatSql.CREATE_SOURCES)
        db.execSQL(ChatSql.CREATE_MESSAGES_INDEX)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 is the first schema. Future versions get their own explicit migration.
        throw IllegalStateException("No chat database migration from $oldVersion to $newVersion")
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException("Cannot downgrade chat database from $oldVersion to $newVersion")
    }
}
