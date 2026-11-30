package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.BookExtractionJobEntity
import com.example.data.local.BookExtractionRepository
import com.example.data.local.ExtractedPageEntity
import com.example.data.local.ExtractionJobStatus
import com.example.pdf.BatchProgressUpdate
import com.example.pdf.DeviceBatchProfile
import com.example.pdf.ExtractionEngineMode
import com.example.pdf.LocalPdfDocument

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullBookBatchCard(
    document: LocalPdfDocument,
    deviceProfile: DeviceBatchProfile?,
    activeJob: BookExtractionJobEntity?,
    extractedPages: List<ExtractedPageEntity>,
    batchProgress: BatchProgressUpdate?,
    isBatchRunning: Boolean,
    batchErrorMessage: String?,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onRetryFailed: () -> Unit,
    onResetJob: () -> Unit,
    onCopyMerged: () -> Unit,
    onExportTxt: () -> Unit,
    onExportMarkdown: () -> Unit,
    modifier: Modifier = Modifier,
    engineMode: ExtractionEngineMode = ExtractionEngineMode.LOCAL_OFFLINE,
    onExportDocx: () -> Unit = {},
    onShareTxt: () -> Unit = {},
    onShareDocx: () -> Unit = {}
) {
    val totalPages = activeJob?.totalPages ?: document.pageCount
    val completedPages = activeJob?.completedPages ?: batchProgress?.completedPages ?: 0
    val failedPages = activeJob?.failedPages ?: batchProgress?.failedPages ?: 0
    val progressFraction = if (totalPages > 0) {
        (completedPages.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = progressFraction,
        label = "full_book_progress"
    )
    var showPreview by remember { mutableStateOf(false) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("full_book_batch_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoStories,
                    contentDescription = "معالجة الكتاب كاملاً",
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (engineMode == ExtractionEngineMode.LOCAL_OFFLINE) {
                            "استخراج الكتاب كاملاً محلياً (بدون إنترنت)"
                        } else {
                            "استخراج الكتاب كاملاً بدُفعات ذكية"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (engineMode == ExtractionEngineMode.LOCAL_OFFLINE) {
                            "معالجة مباشرة على الجهاز + حفظ في قاعدة البيانات"
                        } else {
                            deviceProfile?.profileLabelAr ?: "حفظ تلقائي للاستئناف والتصدير"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("device_batch_profile_text")
                    )
                }
            }

            if (activeJob != null || isBatchRunning) {
                val pct = (progressFraction * 100).toInt()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "تم حفظ $completedPages من $totalPages صفحة",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("full_book_saved_counter")
                        )
                        Text(
                            text = "$pct%",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("full_book_progress_percentage")
                        )
                    }

                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .testTag("full_book_progress_bar"),
                        strokeCap = StrokeCap.Round
                    )

                    val statusText = when {
                        isBatchRunning -> batchProgress?.statusMessage ?: "جاري المعالجة المتسلسلة..."
                        activeJob?.status == ExtractionJobStatus.COMPLETED.name -> "اكتمل استخراج جميع الصفحات وحفظها بنجاح"
                        activeJob?.status == ExtractionJobStatus.PAUSED.name -> "متوقف مؤقتاً — يمكنك الاستئناف من حيث توقفت"
                        failedPages > 0 -> "توجد $failedPages صفحة تعذر استخراجها ويمكن إعادة محاولتها"
                        else -> "جاهز للاستئناف"
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("full_book_status_text")
                    )
                }
            }

            batchErrorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("full_book_error_banner")
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Primary Batch Controls
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isBatchRunning) {
                    Button(
                        onClick = onPause,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                        modifier = Modifier.testTag("pause_full_book_button")
                    ) {
                        Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("إيقاف مؤقت (حفظ التقدم)")
                    }
                } else if (completedPages < totalPages) {
                    Button(
                        onClick = onStartOrResume,
                        modifier = Modifier.testTag("start_resume_full_book_button")
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            when {
                                completedPages > 0 -> "استئناف الاستخراج"
                                engineMode == ExtractionEngineMode.LOCAL_OFFLINE -> "بدء الاستخراج المحلي للكتاب"
                                else -> "بدء استخراج الكتاب كاملاً"
                            }
                        )
                    }
                }

                if (!isBatchRunning && failedPages > 0) {
                    OutlinedButton(
                        onClick = onRetryFailed,
                        modifier = Modifier.testTag("retry_failed_pages_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("إعادة المحاولة والمتابعة ($failedPages)")
                    }
                }
            }

            // Export / Copy / Reset Controls when some pages are saved
            if (completedPages > 0 && activeJob != null) {
                HorizontalDivider()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onCopyMerged,
                        modifier = Modifier.testTag("copy_merged_book_button")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("نسخ النص المجمّع")
                    }

                    OutlinedButton(
                        onClick = onExportTxt,
                        modifier = Modifier.testTag("export_txt_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تصدير TXT")
                    }

                    OutlinedButton(
                        onClick = onExportDocx,
                        modifier = Modifier.testTag("export_docx_button")
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تصدير Word")
                    }

                    OutlinedButton(
                        onClick = onExportMarkdown,
                        modifier = Modifier.testTag("export_md_button")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تصدير MD")
                    }

                    OutlinedButton(
                        onClick = onShareTxt,
                        modifier = Modifier.testTag("share_txt_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("مشاركة TXT")
                    }

                    OutlinedButton(
                        onClick = onShareDocx,
                        modifier = Modifier.testTag("share_docx_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("مشاركة Word")
                    }

                    if (!isBatchRunning) {
                        TextButton(
                            onClick = onResetJob,
                            modifier = Modifier.testTag("reset_full_book_button")
                        ) {
                            Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("إعادة تعيين")
                        }
                    }
                }

                TextButton(
                    onClick = { showPreview = !showPreview },
                    modifier = Modifier.testTag("toggle_merged_preview_button")
                ) {
                    Text(if (showPreview) "إخفاء معاينة النص المستخرج" else "عرض معاينة النص المستخرج ($completedPages صفحة)")
                }

                if (showPreview) {
                    val previewText = remember(activeJob, extractedPages) {
                        BookExtractionRepository.buildMergedBookText(activeJob, extractedPages, asMarkdown = false)
                    }
                    if (previewText.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("merged_book_preview")
                        ) {
                            Text(
                                text = previewText,
                                style = MaterialTheme.typography.bodySmall,
                                lineHeight = 22.sp,
                                maxLines = 18,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
