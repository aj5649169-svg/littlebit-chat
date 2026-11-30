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
        // A fresh install gets the complete v2 schema. Creating only the v1
        // tables left every new install without the summary columns, the
        // `active_variant` column and the `variants` table, which crashed reads
        // as soon as a summary or a swipe was touched.
        ChatSql.CREATE_STATEMENTS.forEach { db.execSQL(it) }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v2 adds swipe variants and the rolling summary columns; v3 adds the
        // nullable attachment column. Each version is one transaction so a
        // failure rolls the whole step back and the previous schema stays
        // readable. Every step is additive and idempotent.
        if (oldVersion < 2) ensureV2(db)
        if (oldVersion < 3) ensureV3(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // Heals databases created by the broken v1.3.7/v1.3.9 build, which
        // declared version 2 but installed the v1 tables. Without this, those
        // installs keep failing every summary and swipe read after the update.
        // Every step is idempotent, so a healthy database pays a few no-op DDLs.
        ensureV2(db)
        ensureV3(db)
    }

    /** Applies every missing v1 -> v2 step in one transaction. */
    private fun ensureV2(db: SQLiteDatabase) {        db.beginTransaction()
        try {
            ChatSql.V2_STEPS.forEach { step ->
                when (step) {
                    // A replayed or partially applied upgrade must not fail with
                    // "duplicate column name".
                    is ChatSql.Step.AddColumn ->
                        if (!hasColumn(db, step.table, step.column)) db.execSQL(step.sql)
                    is ChatSql.Step.Raw -> db.execSQL(step.sql)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Applies every missing v2 -> v3 step in one transaction. */
    private fun ensureV3(db: SQLiteDatabase) {
        db.beginTransaction()
        try {
            ChatSql.V3_STEPS.forEach { step ->
                when (step) {
                    is ChatSql.Step.AddColumn ->
                        if (!hasColumn(db, step.table, step.column)) db.execSQL(step.sql)
                    is ChatSql.Step.Raw -> db.execSQL(step.sql)
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** True when [table] already has [column], so an ALTER can be skipped. */
    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean =
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val name = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                if (cursor.getString(name) == column) return@use true
            }
            false
        }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException("Cannot downgrade chat database from $oldVersion to $newVersion")
    }
}
