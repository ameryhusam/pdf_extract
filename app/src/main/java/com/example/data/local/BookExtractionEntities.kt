package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ExtractionJobStatus {
    IDLE,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED
}

enum class ExtractedPageStatus {
    PENDING,
    DONE,
    FAILED
}

@Entity(tableName = "book_extraction_jobs")
data class BookExtractionJobEntity(
    @PrimaryKey
    val uriString: String,
    val displayName: String,
    val sizeBytes: Long,
    val totalPages: Int,
    val modeName: String,
    val batchSize: Int,
    val status: String = ExtractionJobStatus.IDLE.name,
    val completedPages: Int = 0,
    val failedPages: Int = 0,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "extracted_pages",
    primaryKeys = ["jobUri", "pageNumber"],
    foreignKeys = [
        ForeignKey(
            entity = BookExtractionJobEntity::class,
            parentColumns = ["uriString"],
            childColumns = ["jobUri"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["jobUri"])]
)
data class ExtractedPageEntity(
    val jobUri: String,
    val pageNumber: Int,
    val status: String = ExtractedPageStatus.PENDING.name,
    val extractedText: String = "",
    val isEmptyPage: Boolean = false,
    val errorMessage: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)
