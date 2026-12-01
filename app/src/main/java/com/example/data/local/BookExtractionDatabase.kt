package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BookExtractionJobEntity::class,
        ExtractedPageEntity::class,
        WorkspaceSubjectEntity::class,
        WorkspaceComponentEntity::class,
        BookWorkspaceEntity::class,
        BookIndexUnitEntity::class,
        BookIndexLessonEntity::class,
        BookLessonPageLinkEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class BookExtractionDatabase : RoomDatabase() {
    abstract fun bookExtractionDao(): BookExtractionDao
    abstract fun workspaceDao(): WorkspaceDao

    companion object {
        @Volatile
        private var INSTANCE: BookExtractionDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `workspace_subjects` (
                        `key` TEXT NOT NULL,
                        `nameAr` TEXT NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`key`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `workspace_components` (
                        `key` TEXT NOT NULL,
                        `nameAr` TEXT NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`key`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_workspaces` (
                        `workspacePath` TEXT NOT NULL,
                        `gradeKey` TEXT NOT NULL,
                        `editionKey` TEXT NOT NULL,
                        `subjectKey` TEXT NOT NULL,
                        `componentKey` TEXT,
                        `partKey` TEXT NOT NULL,
                        `displayTitle` TEXT NOT NULL,
                        `sourceUriString` TEXT NOT NULL,
                        `sourceDisplayName` TEXT NOT NULL,
                        `sourceSha256` TEXT NOT NULL,
                        `totalPages` INTEGER NOT NULL,
                        `indexStatus` TEXT NOT NULL,
                        `selectedIndexPagesCsv` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`workspacePath`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_workspace_pages` (
                        `workspacePath` TEXT NOT NULL,
                        `pageNumber` INTEGER NOT NULL,
                        `imagePath` TEXT NOT NULL,
                        `widthPx` INTEGER NOT NULL,
                        `heightPx` INTEGER NOT NULL,
                        `sha256` TEXT NOT NULL,
                        PRIMARY KEY(`workspacePath`, `pageNumber`),
                        FOREIGN KEY(`workspacePath`) REFERENCES `book_workspaces`(`workspacePath`) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_workspace_pages_workspacePath` ON `book_workspace_pages` (`workspacePath`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_index_units` (
                        `id` TEXT NOT NULL,
                        `workspacePath` TEXT NOT NULL,
                        `unitOrder` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`workspacePath`) REFERENCES `book_workspaces`(`workspacePath`) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_index_units_workspacePath` ON `book_index_units` (`workspacePath`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_index_lessons` (
                        `id` TEXT NOT NULL,
                        `unitId` TEXT NOT NULL,
                        `workspacePath` TEXT NOT NULL,
                        `lessonOrder` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `startPage` INTEGER NOT NULL,
                        `endPage` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`unitId`) REFERENCES `book_index_units`(`id`) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_index_lessons_unitId` ON `book_index_lessons` (`unitId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_index_lessons_workspacePath` ON `book_index_lessons` (`workspacePath`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_lesson_page_links` (
                        `lessonId` TEXT NOT NULL,
                        `workspacePath` TEXT NOT NULL,
                        `pageNumber` INTEGER NOT NULL,
                        `imagePath` TEXT NOT NULL,
                        PRIMARY KEY(`lessonId`, `pageNumber`),
                        FOREIGN KEY(`lessonId`) REFERENCES `book_index_lessons`(`id`) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_lesson_page_links_lessonId` ON `book_lesson_page_links` (`lessonId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_lesson_page_links_workspacePath` ON `book_lesson_page_links` (`workspacePath`)"
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `book_workspace_pages`")

                // Recreate book_workspaces with totalPdfPages & totalImagePages
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_workspaces_new` (
                        `workspacePath` TEXT NOT NULL,
                        `gradeKey` TEXT NOT NULL,
                        `editionKey` TEXT NOT NULL,
                        `subjectKey` TEXT NOT NULL,
                        `componentKey` TEXT,
                        `partKey` TEXT NOT NULL,
                        `displayTitle` TEXT NOT NULL,
                        `sourceUriString` TEXT NOT NULL,
                        `sourceDisplayName` TEXT NOT NULL,
                        `sourceSha256` TEXT NOT NULL,
                        `totalPdfPages` INTEGER NOT NULL,
                        `totalImagePages` INTEGER NOT NULL,
                        `indexStatus` TEXT NOT NULL,
                        `selectedIndexPagesCsv` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`workspacePath`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `book_workspaces_new` (
                        workspacePath, gradeKey, editionKey, subjectKey, componentKey, partKey,
                        displayTitle, sourceUriString, sourceDisplayName, sourceSha256,
                        totalPdfPages, totalImagePages, indexStatus, selectedIndexPagesCsv, createdAt, updatedAt
                    )
                    SELECT
                        workspacePath, gradeKey, editionKey, subjectKey, componentKey, partKey,
                        displayTitle, sourceUriString, sourceDisplayName, sourceSha256,
                        totalPages, CASE WHEN totalPages > 1 THEN totalPages - 1 ELSE 0 END,
                        indexStatus, selectedIndexPagesCsv, createdAt, updatedAt
                    FROM `book_workspaces`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `book_workspaces`")
                db.execSQL("ALTER TABLE `book_workspaces_new` RENAME TO `book_workspaces`")

                // Recreate book_index_lessons with startImagePage/endImagePage + separate printedStartPage/printedEndPage
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_index_lessons_new` (
                        `id` TEXT NOT NULL,
                        `unitId` TEXT NOT NULL,
                        `workspacePath` TEXT NOT NULL,
                        `lessonOrder` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `startImagePage` INTEGER NOT NULL,
                        `endImagePage` INTEGER NOT NULL,
                        `printedStartPage` INTEGER,
                        `printedEndPage` INTEGER,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`unitId`) REFERENCES `book_index_units`(`id`) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `book_index_lessons_new` (
                        id, unitId, workspacePath, lessonOrder, title,
                        startImagePage, endImagePage, printedStartPage, printedEndPage
                    )
                    SELECT
                        id, unitId, workspacePath, lessonOrder, title,
                        startPage, endPage, NULL, NULL
                    FROM `book_index_lessons`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `book_index_lessons`")
                db.execSQL("ALTER TABLE `book_index_lessons_new` RENAME TO `book_index_lessons`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_index_lessons_unitId` ON `book_index_lessons` (`unitId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_index_lessons_workspacePath` ON `book_index_lessons` (`workspacePath`)"
                )

                // Recreate book_lesson_page_links with imageNumber & sourcePdfPageNumber
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_lesson_page_links_new` (
                        `lessonId` TEXT NOT NULL,
                        `workspacePath` TEXT NOT NULL,
                        `imageNumber` INTEGER NOT NULL,
                        `sourcePdfPageNumber` INTEGER NOT NULL,
                        `imagePath` TEXT NOT NULL,
                        PRIMARY KEY(`lessonId`, `imageNumber`),
                        FOREIGN KEY(`lessonId`) REFERENCES `book_index_lessons`(`id`) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `book_lesson_page_links_new` (
                        lessonId, workspacePath, imageNumber, sourcePdfPageNumber, imagePath
                    )
                    SELECT
                        lessonId, workspacePath, pageNumber, pageNumber + 1, imagePath
                    FROM `book_lesson_page_links`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `book_lesson_page_links`")
                db.execSQL("ALTER TABLE `book_lesson_page_links_new` RENAME TO `book_lesson_page_links`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_lesson_page_links_lessonId` ON `book_lesson_page_links` (`lessonId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_lesson_page_links_workspacePath` ON `book_lesson_page_links` (`workspacePath`)"
                )
            }
        }

        fun getInstance(context: Context): BookExtractionDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BookExtractionDatabase::class.java,
                    "book_extraction_db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
