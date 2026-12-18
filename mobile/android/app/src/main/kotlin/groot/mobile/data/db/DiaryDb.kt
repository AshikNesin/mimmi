package groot.mobile.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * The phone's copy of the diary, in plaintext, app-private (DESIGN.md §3.2). Platform SQLite, no Room.
 * `json` is the full record as last written; the other columns are indexes over it.
 */
class DiaryDb(context: Context, name: String? = "diary.db") : SQLiteOpenHelper(context, name, null, VERSION) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        listOf(
            """CREATE TABLE journals (id TEXT PRIMARY KEY, name TEXT NOT NULL, color TEXT NOT NULL, ord INTEGER NOT NULL,
                json TEXT NOT NULL, server_rev INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER NOT NULL DEFAULT 0)""",
            """CREATE TABLE entries (id TEXT PRIMARY KEY, journal_id TEXT NOT NULL, created_at INTEGER NOT NULL,
                local_date TEXT NOT NULL, month_day TEXT NOT NULL, tz TEXT NOT NULL, title TEXT NOT NULL,
                body TEXT NOT NULL, place TEXT, json TEXT NOT NULL, server_rev INTEGER NOT NULL DEFAULT 0,
                dirty INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0)""",
            "CREATE INDEX entries_created ON entries (created_at DESC)",
            "CREATE INDEX entries_journal ON entries (journal_id, created_at DESC)",
            "CREATE INDEX entries_date ON entries (local_date)",
            "CREATE INDEX entries_month_day ON entries (month_day)",
            "CREATE TABLE entry_tags (entry_id TEXT NOT NULL, tag TEXT NOT NULL, PRIMARY KEY (entry_id, tag))",
            "CREATE INDEX entry_tags_tag ON entry_tags (tag)",
            """CREATE TABLE templates (id TEXT PRIMARY KEY, name TEXT NOT NULL, json TEXT NOT NULL, ord INTEGER NOT NULL,
                server_rev INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0)""",
            """CREATE TABLE attachments (blob_id TEXT NOT NULL, entry_id TEXT NOT NULL, journal_id TEXT NOT NULL,
                kind TEXT NOT NULL, created_at INTEGER NOT NULL, thumb_id TEXT, duration_ms INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (blob_id, entry_id))""",
            "CREATE INDEX attachments_entry ON attachments (entry_id)",
            "CREATE TABLE outbox (blob_id TEXT PRIMARY KEY, is_thumb INTEGER NOT NULL, bytes INTEGER NOT NULL, entry_id TEXT)",
            "CREATE VIRTUAL TABLE entries_fts USING fts4 (title, body, tags, place, tokenize=unicode61)",
            "CREATE TABLE sync_state (k TEXT PRIMARY KEY, v TEXT)",
        ).forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 is the first schema; later versions add steps here.
    }

    companion object {
        const val VERSION = 1
    }
}
