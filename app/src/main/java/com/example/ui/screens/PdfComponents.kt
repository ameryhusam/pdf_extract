package com.example.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pdf.ExtractionEngineMode
import com.example.pdf.LocalPdfDocument
import com.example.pdf.LocalPdfRepository
import com.example.viewmodel.UiState

@Composable
fun PdfMetadataAndPreviewCard(
    document: LocalPdfDocument,
    previewBitmap: Bitmap?,
    currentPageIndex: Int,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("pdf_metadata_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PictureAsPdf,
                            contentDescription = "أيقونة ملف PDF",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = document.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("pdf_file_name")
                    )
                    Text(
                        text = "${document.pageCount} صفحة • ${LocalPdfRepository.formatFileSize(document.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("pdf_metadata_text")
                    )
                }
            }

            if (document.requiresPageRangeForAi) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "تنبيه حجم الملف",
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "حجم الكتاب كبير للرفع المباشر؛ سيتم تحليل نطاق الصفحات المحدد أدناه بدقة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            if (previewBitmap != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                ) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = "معاينة صفحة ${currentPageIndex + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onPrevPage,
                        enabled = currentPageIndex > 0,
                        modifier = Modifier.testTag("pdf_prev_page_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "الصفحة السابقة"
                        )
                    }
                    Text(
                        text = "معاينة صفحة ${currentPageIndex + 1} من ${document.pageCount}",
                        style = MaterialTheme.typography.labelLarge
                    )
                    IconButton(
                        onClick = onNextPage,
                        enabled = currentPageIndex < document.pageCount - 1,
                        modifier = Modifier.testTag("pdf_next_page_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "الصفحة التالية"
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PageRangeSelectorSection(
    totalPages: Int,
    forcePageRange: Boolean,
    usePageRange: Boolean,
    onTogglePageRange: (Boolean) -> Unit,
    startPage: String,
    onStartPageChange: (String) -> Unit,
    endPage: String,
    onEndPageChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!forcePageRange) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = !usePageRange,
                    onClick = { onTogglePageRange(false) },
                    label = { Text("تحليل الملف كاملاً") },
                    modifier = Modifier.testTag("full_pdf_chip")
                )
                FilterChip(
                    selected = usePageRange,
                    onClick = { onTogglePageRange(true) },
                    label = { Text("نطاق صفحات محدد") },
                    modifier = Modifier.testTag("page_range_chip")
                )
            }
        }

        if (usePageRange || forcePageRange) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = startPage,
                    onValueChange = { if (it.all(Char::isDigit)) onStartPageChange(it) },
                    label = { Text("من صفحة") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("start_page_input")
                )
                OutlinedTextField(
                    value = endPage,
                    onValueChange = { if (it.all(Char::isDigit)) onEndPageChange(it) },
                    label = { Text("إلى صفحة (من $totalPages)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("end_page_input")
                )
            }
        }
    }
}

@Composable
fun RecentPdfsSection(
    recentPdfs: List<LocalPdfDocument>,
    selectedUri: String?,
    onSelectRecent: (LocalPdfDocument) -> Unit,
    onRemoveRecent: (String) -> Unit
) {
    if (recentPdfs.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "الكتب المختارة مؤخراً",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }

        recentPdfs.forEach { doc ->
            val isSelected = doc.uriString == selectedUri
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectRecent(doc) }
                    .testTag("recent_pdf_item")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.PictureAsPdf,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = doc.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${doc.pageCount} صفحة • ${LocalPdfRepository.formatFileSize(doc.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = { onRemoveRecent(doc.uriString) },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إزالة من القائمة",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AnalysisProgressCard(
    loadingState: UiState.Loading,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "pdf"
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_loading_indicator"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = loadingState.statusMessage,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${testTagPrefix}_progress_status")
                )
                loadingState.progress?.let { rawProgress ->
                    val pct = (rawProgress.coerceIn(0f, 1f) * 100).toInt()
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("${testTagPrefix}_progress_percentage")
                    )
                }
            }

            val rawProgress = loadingState.progress
            if (rawProgress != null) {
                val animatedProgress by animateFloatAsState(
                    targetValue = rawProgress.coerceIn(0f, 1f),
                    label = "analysis_progress"
                )
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .testTag("${testTagPrefix}_progress_bar"),
                    strokeCap = StrokeCap.Round
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .testTag("${testTagPrefix}_progress_bar"),
                    strokeCap = StrokeCap.Round
                )
            }

            if (loadingState.currentPage != null && loadingState.totalPages != null) {
                Text(
                    text = "الصفحة ${loadingState.currentPage} من ${loadingState.totalPages}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag("${testTagPrefix}_progress_pages")
                )
            }

            if (loadingState.streamedPreview.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = loadingState.streamedPreview,
                        style = MaterialTheme.typography.bodySmall,
                        lineHeight = 20.sp,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(10.dp)
                            .testTag("${testTagPrefix}_streamed_preview")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag("cancel_${testTagPrefix}_analysis_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("إلغاء التحليل")
                }
            }
        }
    }
}

@Composable
fun EngineModeSelectorCard(
    selectedMode: ExtractionEngineMode,
    enabled: Boolean,
    onSelectMode: (ExtractionEngineMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("engine_mode_selector_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "محرك الاستخراج والتحليل:",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedMode == ExtractionEngineMode.AI_CLOUD,
                    onClick = { onSelectMode(ExtractionEngineMode.AI_CLOUD) },
                    enabled = enabled,
                    label = { Text(ExtractionEngineMode.AI_CLOUD.shortLabelAr) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("engine_mode_ai_chip")
                )
                FilterChip(
                    selected = selectedMode == ExtractionEngineMode.LOCAL_OFFLINE,
                    onClick = { onSelectMode(ExtractionEngineMode.LOCAL_OFFLINE) },
                    enabled = enabled,
                    label = { Text(ExtractionEngineMode.LOCAL_OFFLINE.shortLabelAr) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.OfflineBolt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("engine_mode_local_chip")
                )
            }
            Text(
                text = if (selectedMode == ExtractionEngineMode.LOCAL_OFFLINE) {
                    "يعمل محلياً بدون إنترنت: يستخرج النصوص العربية والإنجليزية من ملفات PDF النصية، والإنجليزية من الصفحات المصوّرة."
                } else {
                    "يستخدم الذكاء الاصطناعي السحابي: يدعم النصوص المصوّرة العربية بدقة مع التشكيل والتلخيص واستخراج الفهارس."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("engine_mode_description")
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportAndShareActionRow(
    onSaveTxt: () -> Unit,
    onSaveDocx: () -> Unit,
    onShareTxt: () -> Unit,
    onShareDocx: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "حفظ ومشاركة النتيجة:",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onSaveTxt,
                modifier = Modifier.testTag("${testTagPrefix}_save_txt_button")
            ) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("حفظ TXT")
            }
            OutlinedButton(
                onClick = onSaveDocx,
                modifier = Modifier.testTag("${testTagPrefix}_save_docx_button")
            ) {
                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("حفظ Word")
            }
            OutlinedButton(
                onClick = onShareTxt,
                modifier = Modifier.testTag("${testTagPrefix}_share_txt_button")
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("مشاركة TXT")
            }
            OutlinedButton(
                onClick = onShareDocx,
                modifier = Modifier.testTag("${testTagPrefix}_share_docx_button")
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("مشاركة Word")
            }
        }
    }
}

