package app.simplifymy.browser.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private val DEFAULT_TILES = listOf(
    "Wikipedia" to "https://www.wikipedia.org",
    "YouTube" to "https://m.youtube.com",
    "Reddit" to "https://www.reddit.com",
    "GitHub" to "https://github.com",
    "BBC News" to "https://www.bbc.com/news",
    "Amazon" to "https://www.amazon.com",
    "IMDb" to "https://m.imdb.com",
    "Booking" to "https://www.booking.com",
)

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `tab_groups` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `colorArgb` INTEGER NOT NULL,
                `iconKey` TEXT NOT NULL,
                `sortOrder` INTEGER NOT NULL,
                `sortMode` TEXT NOT NULL,
                `gridColumns` INTEGER NOT NULL,
                `isPinned` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `saved_tabs` (
                `id` TEXT NOT NULL,
                `url` TEXT NOT NULL,
                `normalizedUrl` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `domain` TEXT NOT NULL,
                `liveTabId` TEXT,
                `previewKey` TEXT NOT NULL,
                `previewMode` TEXT NOT NULL,
                `previewUpdatedAt` INTEGER NOT NULL,
                `previewScrollY` REAL NOT NULL,
                `faviconPath` TEXT,
                `addedAt` INTEGER NOT NULL,
                `lastVisitedAt` INTEGER NOT NULL,
                `visitCount` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_saved_tabs_normalizedUrl` ON `saved_tabs` (`normalizedUrl`)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `tab_group_memberships` (
                `groupId` TEXT NOT NULL,
                `savedTabId` TEXT NOT NULL,
                `position` INTEGER NOT NULL,
                `addedToGroupAt` INTEGER NOT NULL,
                PRIMARY KEY(`groupId`, `savedTabId`),
                FOREIGN KEY(`groupId`) REFERENCES `tab_groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`savedTabId`) REFERENCES `saved_tabs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tab_group_memberships_groupId` ON `tab_group_memberships` (`groupId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tab_group_memberships_savedTabId` ON `tab_group_memberships` (`savedTabId`)")
    }
}

@Database(
    entities = [
        SpeedDialTile::class,
        TabGroupEntity::class,
        SavedTabEntity::class,
        TabGroupMembershipEntity::class,
    ],
    version = 2,
)
abstract class BrowserDatabase : RoomDatabase() {
    abstract fun speedDial(): SpeedDialDao
    abstract fun tabGroups(): TabGroupDao

    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, BrowserDatabase::class.java, "browser.db")
            .addCallback(SeedDefaultTiles)
            .addMigrations(MIGRATION_1_2)
            .build()
    }
}

private object SeedDefaultTiles : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        DEFAULT_TILES.forEachIndexed { position, (title, url) ->
            db.execSQL("INSERT INTO speed_dial (title, url, position) VALUES (?, ?, ?)", arrayOf<Any>(title, url, position))
        }
    }
}
