package com.yj.firefly.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 应用 Room 数据库：歌词缓存 + 标题/歌手本地覆盖 + 歌曲索引。
 */
@Database(
    entities = [LyricsCacheEntry::class, TagOverrideEntry::class, SongIndexEntry::class],
    version = 3,
    exportSchema = false
)
abstract class FireflyDatabase : RoomDatabase() {

    abstract fun lyricsCacheDao(): LyricsCacheDao
    abstract fun tagOverrideDao(): TagOverrideDao
    abstract fun songIndexDao(): SongIndexDao

    companion object {
        @Volatile
        private var instance: FireflyDatabase? = null

        /** v1 -> v2：新增标签覆盖表。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tag_override` (" +
                        "`mediaId` INTEGER NOT NULL PRIMARY KEY, " +
                        "`title` TEXT NOT NULL, " +
                        "`artist` TEXT NOT NULL)"
                )
            }
        }

        /** v2 -> v3：新增歌曲本地索引表。 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `song_index` (" +
                        "`contentUri` TEXT NOT NULL PRIMARY KEY, " +
                        "`folderUri` TEXT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`artist` TEXT NOT NULL, " +
                        "`album` TEXT NOT NULL, " +
                        "`durationMs` INTEGER NOT NULL, " +
                        "`fileUpdateMs` INTEGER NOT NULL, " +
                        "`displayName` TEXT NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_song_index_folderUri` ON `song_index`(`folderUri`)")
            }
        }

        fun get(context: Context): FireflyDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    FireflyDatabase::class.java,
                    "firefly.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }
        }
    }
}
