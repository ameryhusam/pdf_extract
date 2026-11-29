package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BookExtractionDao {

    @Query("SELECT * FROM book_extraction_jobs WHERE uriString = :uriString LIMIT 1")
    fun observeJob(uriString: String): Flow<BookExtractionJobEntity?>

    @Query("SELECT * FROM book_extraction_jobs WHERE uriString = :uriString LIMIT 1")
    suspend fun getJob(uriString: String): BookExtractionJobEntity?

    @Query("SELECT * FROM book_extraction_jobs ORDER BY updatedAt DESC")
    fun observeAllJobs(): Flow<List<BookExtractionJobEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertJobIfAbsent(job: BookExtractionJobEntity): Long

    @Update
    suspend fun updateJob(job: BookExtractionJobEntity)

    @Query(
        """
        UPDATE book_extraction_jobs
        SET status = :status,
            completedPages = :completedPages,
            failedPages = :failedPages,
            lastError = :lastError,
            updatedAt = :updatedAt
        WHERE uriString = :uriString
        """
    )
    suspend fun updateJobState(
        uriString: String,
        status: String,
        completedPages: Int,
        failedPages: Int,
        lastError: String?,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("SELECT * FROM extracted_pages WHERE jobUri = :jobUri ORDER BY pageNumber ASC")
    fun observePages(jobUri: String): Flow<List<ExtractedPageEntity>>

    @Query("SELECT * FROM extracted_pages WHERE jobUri = :jobUri ORDER BY pageNumber ASC")
    suspend fun getPages(jobUri: String): List<ExtractedPageEntity>

    @Query(
        """
        SELECT pageNumber FROM extracted_pages
        WHERE jobUri = :jobUri AND status != :doneStatus
        ORDER BY pageNumber ASC
        """
    )
    suspend fun getRemainingPageNumbers(
        jobUri: String,
        doneStatus: String = ExtractedPageStatus.DONE.name
    ): List<Int>

    @Query(
        """
        SELECT pageNumber FROM extracted_pages
        WHERE jobUri = :jobUri AND status = :failedStatus
        ORDER BY pageNumber ASC
        """
    )
    suspend fun getFailedPageNumbers(
        jobUri: String,
        failedStatus: String = ExtractedPageStatus.FAILED.name
    ): List<Int>

    @Query("SELECT COUNT(*) FROM extracted_pages WHERE jobUri = :jobUri AND status = :status")
    suspend fun countPagesByStatus(jobUri: String, status: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPages(pages: List<ExtractedPageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPage(page: ExtractedPageEntity)

    @Query("DELETE FROM book_extraction_jobs WHERE uriString = :uriString")
    suspend fun deleteJob(uriString: String)
}
