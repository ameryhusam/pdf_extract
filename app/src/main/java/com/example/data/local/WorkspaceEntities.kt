package com.example.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

enum class BookIndexStatus {
    UNINDEXED,
    APPROVED
}

@Entity(tableName = "workspace_subjects")
data class WorkspaceSubjectEntity(
    @PrimaryKey
    val key: String,
    val nameAr: String,
    val isActive: Boolean = true,
    val sortOrder: Int = 0
)

@Entity(tableName = "workspace_components")
data class WorkspaceComponentEntity(
    @PrimaryKey
    val key: String,
    val nameAr: String,
    val isActive: Boolean = true,
    val sortOrder: Int = 0
)

/**
 * Book workspace metadata in Room.
 * Per image storage contract, neither cover.png nor individual page images (1.png..N.png) have Room rows.
 */
@Entity(tableName = "book_workspaces")
data class BookWorkspaceEntity(
    @PrimaryKey
    val workspacePath: String,
    val gradeKey: String,
    val editionKey: String,
    val subjectKey: String,
    val componentKey: String? = null,
    val partKey: String,
    val displayTitle: String,
    val sourceUriString: String,
    val sourceDisplayName: String,
    val sourceSha256: String,
    val totalPdfPages: Int,
    val totalImagePages: Int,
    val indexStatus: String = BookIndexStatus.UNINDEXED.name,
    val selectedIndexPagesCsv: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "book_index_units",
    foreignKeys = [
        ForeignKey(
            entity = BookWorkspaceEntity::class,
            parentColumns = ["workspacePath"],
            childColumns = ["workspacePath"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["workspacePath"])]
)
data class BookIndexUnitEntity(
    @PrimaryKey
    val id: String,
    val workspacePath: String,
    val unitOrder: Int,
    val title: String
)

/**
 * Lesson index metadata.
 * startImagePage / endImagePage reference workspace image numbers 1..N (N.png = PDF page N+1),
 * kept strictly separate from printedStartPage / printedEndPage from the book's printed pagination.
 */
@Entity(
    tableName = "book_index_lessons",
    foreignKeys = [
        ForeignKey(
            entity = BookIndexUnitEntity::class,
            parentColumns = ["id"],
            childColumns = ["unitId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["unitId"]), Index(value = ["workspacePath"])]
)
data class BookIndexLessonEntity(
    @PrimaryKey
    val id: String,
    val unitId: String,
    val workspacePath: String,
    val lessonOrder: Int,
    val title: String,
    val startImagePage: Int,
    val endImagePage: Int,
    val printedStartPage: Int? = null,
    val printedEndPage: Int? = null
)

/**
 * Lesson-to-image reference storing image sequence number (1..N) and source PDF page (N+1).
 */
@Entity(
    tableName = "book_lesson_page_links",
    primaryKeys = ["lessonId", "imageNumber"],
    foreignKeys = [
        ForeignKey(
            entity = BookIndexLessonEntity::class,
            parentColumns = ["id"],
            childColumns = ["lessonId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["lessonId"]), Index(value = ["workspacePath"])]
)
data class BookLessonPageLinkEntity(
    val lessonId: String,
    val workspacePath: String,
    val imageNumber: Int,
    val sourcePdfPageNumber: Int,
    val imagePath: String
)

data class LessonWithPageLinks(
    @Embedded val lesson: BookIndexLessonEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "lessonId"
    )
    val pageLinks: List<BookLessonPageLinkEntity>
)

data class UnitWithLessons(
    @Embedded val unit: BookIndexUnitEntity,
    @Relation(
        entity = BookIndexLessonEntity::class,
        parentColumn = "id",
        entityColumn = "unitId"
    )
    val lessons: List<LessonWithPageLinks>
)
