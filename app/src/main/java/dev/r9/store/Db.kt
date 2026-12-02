package dev.r9.store

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** The downloaded articles and each channel's last check. A cache of the web: nothing here goes
 *  into a backup, and losing it only means downloading again. */
class Db private constructor(context: Context) : SQLiteOpenHelper(context, NAME, null, VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE articles (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                feed TEXT NOT NULL,
                guid TEXT NOT NULL,
                link TEXT,
                title TEXT NOT NULL,
                author TEXT,
                published INTEGER NOT NULL,
                fetched INTEGER NOT NULL,
                summary TEXT NOT NULL DEFAULT '',
                feed_html TEXT,
                page_html TEXT,
                page_url TEXT,
                full INTEGER NOT NULL DEFAULT 0,
                image TEXT,
                read INTEGER NOT NULL DEFAULT 0,
                saved INTEGER NOT NULL DEFAULT 0,
                UNIQUE (feed, guid)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX articles_feed_time ON articles (feed, published DESC)")
        db.execSQL("CREATE INDEX articles_time ON articles (published DESC)")
        db.execSQL(
            """
            CREATE TABLE feeds (
                id TEXT PRIMARY KEY,
                etag TEXT,
                last_modified TEXT,
                checked INTEGER NOT NULL DEFAULT 0,
                ok INTEGER NOT NULL DEFAULT 0,
                error TEXT,
                title TEXT,
                site TEXT
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    companion object {
        const val NAME = "r9.db"
        private const val VERSION = 1

        @Volatile private var instance: Db? = null

        fun get(context: Context): Db =
            instance ?: synchronized(this) { instance ?: Db(context.applicationContext).also { instance = it } }

        /** Tests open a fresh database for each run. */
        fun resetForTest() {
            synchronized(this) {
                instance?.close()
                instance = null
            }
        }
    }
}
