package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkspaceDao {

    @Query("SELECT * FROM workspace_subjects WHERE isActive = 1 ORDER BY sortOrder ASC, nameAr ASC")
    fun observeActiveSubjects(): Flow<List<WorkspaceSubjectEntity>>

    @Query("SELECT * FROM workspace_subjects WHERE isActive = 1 ORDER BY sortOrder ASC, nameAr ASC")
    suspend fun getActiveSubjects(): List<WorkspaceSubjectEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSubjectsIgnore(subjects: List<WorkspaceSubjectEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubject(subject: WorkspaceSubjectEntity)

    @Query("SELECT * FROM workspace_components WHERE isActive = 1 ORDER BY sortOrder ASC, nameAr ASC")
    fun observeActiveComponents(): Flow<List<WorkspaceComponentEntity>>

    @Query("SELECT * FROM workspace_components WHERE isActive = 1 ORDER BY sortOrder ASC, nameAr ASC")
    suspend fun getActiveComponents(): List<WorkspaceComponentEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertComponentsIgnore(components: List<WorkspaceComponentEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComponent(component: WorkspaceComponentEntity)

    @Query("SELECT * FROM book_workspaces ORDER BY updatedAt DESC")
    fun observeAllWorkspaces(): Flow<List<BookWorkspaceEntity>>

    @Query("SELECT * FROM book_workspaces WHERE workspacePath = :workspacePath LIMIT 1")
    fun observeWorkspace(workspacePath: String): Flow<BookWorkspaceEntity?>

    @Query("SELECT * FROM book_workspaces WHERE workspacePath = :workspacePath LIMIT 1")
    suspend fun getWorkspace(workspacePath: String): BookWorkspaceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkspace(workspace: BookWorkspaceEntity)

    @Query("DELETE FROM book_workspaces WHERE workspacePath = :workspacePath")
    suspend fun deleteWorkspace(workspacePath: String)

    @Transaction
    @Query("SELECT * FROM book_index_units WHERE workspacePath = :workspacePath ORDER BY unitOrder ASC")
    fun observeUnitsWithLessons(workspacePath: String): Flow<List<UnitWithLessons>>

    @Transaction
    @Query("SELECT * FROM book_index_units WHERE workspacePath = :workspacePath ORDER BY unitOrder ASC")
    suspend fun getUnitsWithLessons(workspacePath: String): List<UnitWithLessons>

    @Query("DELETE FROM book_index_units WHERE workspacePath = :workspacePath")
    suspend fun deleteUnitsForWorkspace(workspacePath: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUnits(units: List<BookIndexUnitEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLessons(lessons: List<BookIndexLessonEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLessonPageLinks(links: List<BookLessonPageLinkEntity>)

    @Query("SELECT * FROM book_lesson_page_links WHERE lessonId = :lessonId ORDER BY imageNumber ASC")
    suspend fun getLessonPageLinks(lessonId: String): List<BookLessonPageLinkEntity>

    @Query(
        """
        UPDATE book_workspaces
        SET indexStatus = :indexStatus,
            selectedIndexPagesCsv = :selectedIndexPagesCsv,
            updatedAt = :updatedAt
        WHERE workspacePath = :workspacePath
        """
    )
    suspend fun updateWorkspaceIndexStatus(
        workspacePath: String,
        indexStatus: String,
        selectedIndexPagesCsv: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Transaction
    suspend fun commitApprovedIndexAndLinks(
        workspacePath: String,
        selectedIndexPagesCsv: String,
        units: List<BookIndexUnitEntity>,
        lessons: List<BookIndexLessonEntity>,
        links: List<BookLessonPageLinkEntity>,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        deleteUnitsForWorkspace(workspacePath)
        insertUnits(units)
        insertLessons(lessons)
        insertLessonPageLinks(links)
        updateWorkspaceIndexStatus(
            workspacePath = workspacePath,
            indexStatus = BookIndexStatus.APPROVED.name,
            selectedIndexPagesCsv = selectedIndexPagesCsv,
            updatedAt = updatedAt
        )
    }
}
