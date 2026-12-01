package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.rememberAsyncImagePainter
import com.example.data.local.BookIndexStatus
import com.example.data.local.BookLessonPageLinkEntity
import com.example.data.local.UnitWithLessons
import com.example.viewmodel.LessonStudyUiState
import com.example.viewmodel.WorkspaceAiIndexState
import com.example.viewmodel.WorkspaceViewModel
import com.example.workspace.BookIndexIntakeDraft
import com.example.workspace.PageImageIntegrityStatus
import com.example.workspace.WorkspaceImageSlot
import com.example.workspace.WorkspaceImagesScanResult
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceDetailScreen(
    viewModel: WorkspaceViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val workspace by viewModel.activeWorkspace.collectAsStateWithLifecycle()
    val scanResult by viewModel.imageScanResult.collectAsStateWithLifecycle()
    val currentImageNum by viewModel.currentViewerImagePage.collectAsStateWithLifecycle()
    val selectedIndexImages by viewModel.selectedIndexImagePages.collectAsStateWithLifecycle()
    val unitsWithLessons by viewModel.unitsWithLessons.collectAsStateWithLifecycle()
    val aiIndexState by viewModel.aiIndexState.collectAsStateWithLifecycle()
    val lessonLinkedPages by viewModel.lessonLinkedPages.collectAsStateWithLifecycle()
    val selectedLessonTitle by viewModel.selectedLessonTitle.collectAsStateWithLifecycle()
    val lessonStudyState by viewModel.lessonStudyState.collectAsStateWithLifecycle()

    var rangeStartText by remember { mutableStateOf("1") }
    var rangeEndText by remember { mutableStateOf("2") }

    val currentWorkspace = workspace ?: return
    val slots = scanResult?.slots.orEmpty()
    val currentSlot = slots.firstOrNull { it.imageNumber == currentImageNum }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("workspace_detail_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = currentWorkspace.displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1
                        )
                        Text(
                            text = "${currentWorkspace.workspacePath} • ${currentWorkspace.totalImagePages} صورة صفحة",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshWorkspaceImages(context) },
                        modifier = Modifier.testTag("refresh_workspace_images_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث فحص الصور")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (scanResult != null) {
                    CoverPreviewCard(scanResult = scanResult!!)
                }

                if (scanResult?.hasSequenceGaps == true) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("workspace_sequence_gap_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                            Text(
                                text = "تنبيه فجوة في تسلسل الصور عند: ${scanResult!!.missingImageNumbers.joinToString("، ") { "$it.png" }} — تبقى أرقام الصور اللاحقة ثابتة دون إعادة ترقيم.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                PageImageViewerCard(
                    slots = slots,
                    currentImageNum = currentImageNum,
                    currentSlot = currentSlot,
                    selectedIndexImages = selectedIndexImages,
                    onSelectImage = viewModel::setViewerImagePage,
                    onToggleIndexImage = viewModel::toggleIndexImageSelection
                )

                // Independent AI Indexing Request Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "فهرسة الكتاب عبر الذكاء الاصطناعي",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (selectedIndexImages.isEmpty()) {
                                "حدد صور الفهرس من العارض أعلاه أو أدخل نطاقاً متصلاً (بدءاً من الصورة 1، دون الغلاف) ثم أرسله للذكاء الاصطناعي."
                            } else {
                                "صور الفهرس المحددة للإرسال فقط: ${selectedIndexImages.sorted().joinToString("، ") { "$it.png" }}"
                            },
                            style = MaterialTheme.typography.bodySmall
                        )

                        // Quick contiguous range selector
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = rangeStartText,
                                onValueChange = { rangeStartText = it },
                                label = { Text("من صورة") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("index_range_start_input")
                            )
                            OutlinedTextField(
                                value = rangeEndText,
                                onValueChange = { rangeEndText = it },
                                label = { Text("إلى صورة") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("index_range_end_input")
                            )
                            OutlinedButton(
                                onClick = {
                                    val s = rangeStartText.trim().toIntOrNull() ?: 0
                                    val e = rangeEndText.trim().toIntOrNull() ?: 0
                                    viewModel.selectIndexImageRange(s, e)
                                },
                                modifier = Modifier.testTag("apply_index_range_button")
                            ) {
                                Text("تحديد النطاق")
                            }
                        }

                        if (selectedIndexImages.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                selectedIndexImages.sorted().forEach { imgNum ->
                                    FilterChip(
                                        selected = true,
                                        onClick = { viewModel.setViewerImagePage(imgNum) },
                                        label = { Text("فهرس: $imgNum.png") }
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { viewModel.extractIndexWithAi(context) },
                                enabled = aiIndexState !is WorkspaceAiIndexState.Extracting,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("extract_ai_index_button")
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("استخراج الفهرس بالذكاء الاصطناعي")
                            }
                            if (selectedIndexImages.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { viewModel.clearIndexPageSelection() },
                                    modifier = Modifier.testTag("clear_index_pages_button")
                                ) {
                                    Text("مسح التحديد")
                                }
                            }
                        }

                        when (val aiState = aiIndexState) {
                            is WorkspaceAiIndexState.Extracting -> {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(
                                    text = "جاري إرسال ${aiState.selectedPagesCount} صورة فهرس إلى الذكاء الاصطناعي...",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            is WorkspaceAiIndexState.Error -> {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("workspace_ai_error_card")
                                ) {
                                    Text(
                                        text = aiState.message,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                            is WorkspaceAiIndexState.Approved -> {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("workspace_index_approved_card")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null)
                                        Text(
                                            text = "تم اعتماد الفهرس (${aiState.unitsCount} وحدات / ${aiState.lessonsCount} درساً) وربط الصور بالدروس.",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                            else -> Unit
                        }
                    }
                }

                if (aiIndexState is WorkspaceAiIndexState.DraftReady) {
                    val draft = (aiIndexState as WorkspaceAiIndexState.DraftReady).draft
                    BookIndexDraftEditorCard(
                        draft = draft,
                        onUpdateUnitTitle = viewModel::updateUnitTitle,
                        onAddUnit = viewModel::addUnitToDraft,
                        onRemoveUnit = viewModel::removeUnitFromDraft,
                        onUpdateLesson = viewModel::updateLessonInDraft,
                        onAddLesson = viewModel::addLessonToDraft,
                        onRemoveLesson = viewModel::removeLessonFromDraft,
                        onToggleReviewed = viewModel::setDraftUserReviewed,
                        onApprove = { viewModel.approveDraft(context) }
                    )
                }

                if (unitsWithLessons.isNotEmpty() || currentWorkspace.indexStatus == BookIndexStatus.APPROVED.name) {
                    ApprovedUnitsAndLinksCard(
                        units = unitsWithLessons,
                        selectedLessonTitle = selectedLessonTitle,
                        lessonLinkedPages = lessonLinkedPages,
                        lessonStudyState = lessonStudyState,
                        onSelectLesson = { lessonId, title ->
                            viewModel.inspectLessonPages(context, lessonId, title)
                        },
                        onJumpToImage = viewModel::setViewerImagePage,
                        onSummarizeLesson = viewModel::summarizeSelectedLesson
                    )
                }
            }
        }
    }
}

@Composable
private fun CoverPreviewCard(scanResult: WorkspaceImagesScanResult) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("workspace_cover_card"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 56.dp, height = 76.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (scanResult.coverStatus == PageImageIntegrityStatus.VALID) {
                    Image(
                        painter = rememberAsyncImagePainter(model = scanResult.coverFile),
                        contentDescription = "صورة الغلاف cover.png (PDF صفحة 1)",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (scanResult.coverStatus == PageImageIntegrityStatus.MISSING) {
                            Icons.Default.Image
                        } else {
                            Icons.Default.BrokenImage
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "صورة الغلاف المستقلة (cover.png)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when (scanResult.coverStatus) {
                        PageImageIntegrityStatus.VALID -> "تمثل صفحة PDF رقم 1، ومستقلة تماماً خارج تسلسل الصور 1..${scanResult.expectedImageCount}."
                        PageImageIntegrityStatus.MISSING -> "ملف cover.png مفقود — لم تتأثر أرقام بقية الصور (1.png..${scanResult.expectedImageCount}.png)."
                        PageImageIntegrityStatus.CORRUPTED -> "ملف cover.png تالف — لا يؤثر على ترقيم بقية الصفحات."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (scanResult.coverStatus == PageImageIntegrityStatus.VALID) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    }
                )
            }
        }
    }
}

@Composable
private fun PageImageViewerCard(
    slots: List<WorkspaceImageSlot>,
    currentImageNum: Int,
    currentSlot: WorkspaceImageSlot?,
    selectedIndexImages: Set<Int>,
    onSelectImage: (Int) -> Unit,
    onToggleIndexImage: (Int) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("workspace_image_viewer_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "عارض صور الصفحات ($currentImageNum.png / ${slots.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (currentSlot != null) {
                        Text(
                            text = "يمثل صفحة PDF رقم ${currentSlot.sourcePdfPageNumber}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row {
                    IconButton(
                        onClick = { onSelectImage(currentImageNum - 1) },
                        enabled = currentImageNum > 1,
                        modifier = Modifier.testTag("viewer_prev_page")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = "الصورة السابقة")
                    }
                    IconButton(
                        onClick = { onSelectImage(currentImageNum + 1) },
                        enabled = currentImageNum < slots.size,
                        modifier = Modifier.testTag("viewer_next_page")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = "الصورة التالية")
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (currentSlot != null && currentSlot.status == PageImageIntegrityStatus.VALID) {
                    Image(
                        painter = rememberAsyncImagePainter(model = currentSlot.file),
                        contentDescription = "صورة الكتاب رقم $currentImageNum (صفحة PDF ${currentSlot.sourcePdfPageNumber})",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.BrokenImage, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.error)
                        Text(
                            text = when (currentSlot?.status) {
                                PageImageIntegrityStatus.MISSING -> "فجوة في التسلسل: ملف ${currentImageNum}.png مفقود دون إعادة ترقيم الصور اللاحقة."
                                PageImageIntegrityStatus.CORRUPTED -> "ملف ${currentImageNum}.png تالف ولا يمكن فك ترميزه."
                                else -> "لا توجد صور صفحات محتوى للعرض."
                            },
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = currentImageNum in selectedIndexImages,
                    onCheckedChange = { onToggleIndexImage(currentImageNum) },
                    enabled = slots.isNotEmpty(),
                    modifier = Modifier.testTag("toggle_index_page_checkbox")
                )
                Text(
                    text = "تحديد الصورة $currentImageNum.png (PDF ص ${currentImageNum + 1}) كصورة فهرس",
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            if (slots.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(slots, key = { it.imageNumber }) { slot ->
                        val isIndex = slot.imageNumber in selectedIndexImages
                        val label = when {
                            slot.status == PageImageIntegrityStatus.MISSING -> "! ${slot.imageNumber}"
                            isIndex -> "★ ${slot.imageNumber}"
                            else -> "${slot.imageNumber}"
                        }
                        FilterChip(
                            selected = slot.imageNumber == currentImageNum,
                            onClick = { onSelectImage(slot.imageNumber) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("viewer_page_chip_${slot.imageNumber}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BookIndexDraftEditorCard(
    draft: BookIndexIntakeDraft,
    onUpdateUnitTitle: (unitId: String, title: String) -> Unit,
    onAddUnit: () -> Unit,
    onRemoveUnit: (unitId: String) -> Unit,
    onUpdateLesson: (
        unitId: String,
        lessonId: String,
        title: String,
        startImagePage: Int,
        endImagePage: Int,
        printedStartPage: Int?,
        printedEndPage: Int?
    ) -> Unit,
    onAddLesson: (unitId: String) -> Unit,
    onRemoveLesson: (unitId: String, lessonId: String) -> Unit,
    onToggleReviewed: (Boolean) -> Unit,
    onApprove: () -> Unit
) {
    val errors = draft.validationErrors()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("workspace_draft_editor_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "مراجعة مسودة الفهرس قبل الاعتماد",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onAddUnit, modifier = Modifier.testTag("draft_add_unit_button")) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("إضافة وحدة")
                }
            }

            draft.units.forEach { unit ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = unit.title,
                                onValueChange = { onUpdateUnitTitle(unit.id, it) },
                                label = { Text("عنوان الوحدة") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { onRemoveUnit(unit.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "حذف الوحدة")
                            }
                        }

                        unit.lessons.forEach { lesson ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = lesson.title,
                                        onValueChange = {
                                            onUpdateLesson(
                                                unit.id,
                                                lesson.id,
                                                it,
                                                lesson.startImagePage,
                                                lesson.endImagePage,
                                                lesson.printedStartPage,
                                                lesson.printedEndPage
                                            )
                                        },
                                        label = { Text("الدرس") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1.8f)
                                    )
                                    OutlinedTextField(
                                        value = lesson.startImagePage.toString(),
                                        onValueChange = { v ->
                                            val parsed = v.toIntOrNull() ?: lesson.startImagePage
                                            onUpdateLesson(
                                                unit.id,
                                                lesson.id,
                                                lesson.title,
                                                parsed,
                                                lesson.endImagePage,
                                                lesson.printedStartPage,
                                                lesson.printedEndPage
                                            )
                                        },
                                        label = { Text("من صورة") },
                                        singleLine = true,
                                        modifier = Modifier.weight(0.75f)
                                    )
                                    OutlinedTextField(
                                        value = lesson.endImagePage.toString(),
                                        onValueChange = { v ->
                                            val parsed = v.toIntOrNull() ?: lesson.endImagePage
                                            onUpdateLesson(
                                                unit.id,
                                                lesson.id,
                                                lesson.title,
                                                lesson.startImagePage,
                                                parsed,
                                                lesson.printedStartPage,
                                                lesson.printedEndPage
                                            )
                                        },
                                        label = { Text("إلى صورة") },
                                        singleLine = true,
                                        modifier = Modifier.weight(0.75f)
                                    )
                                    IconButton(onClick = { onRemoveLesson(unit.id, lesson.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "حذف الدرس")
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedTextField(
                                        value = lesson.printedStartPage?.toString().orEmpty(),
                                        onValueChange = { v ->
                                            val parsed = v.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                                            onUpdateLesson(
                                                unit.id,
                                                lesson.id,
                                                lesson.title,
                                                lesson.startImagePage,
                                                lesson.endImagePage,
                                                parsed,
                                                lesson.printedEndPage
                                            )
                                        },
                                        label = { Text("مطبوع من ص") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = lesson.printedEndPage?.toString().orEmpty(),
                                        onValueChange = { v ->
                                            val parsed = v.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                                            onUpdateLesson(
                                                unit.id,
                                                lesson.id,
                                                lesson.title,
                                                lesson.startImagePage,
                                                lesson.endImagePage,
                                                lesson.printedStartPage,
                                                parsed
                                            )
                                        },
                                        label = { Text("مطبوع إلى ص") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        TextButton(onClick = { onAddLesson(unit.id) }) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("إضافة درس للوحدة")
                        }
                    }
                }
            }

            if (errors.isNotEmpty()) {
                Text(
                    text = errors.joinToString("\n• ", prefix = "• "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = draft.isUserReviewed,
                    onCheckedChange = onToggleReviewed,
                    modifier = Modifier.testTag("workspace_draft_confirm_checkbox")
                )
                Text(
                    text = "أؤكد مراجعة الوحدات والدروس ونطاقات الصور قبل الاعتماد",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Button(
                onClick = onApprove,
                enabled = draft.isValidForApproval(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("workspace_approve_index_button")
            ) {
                Text("اعتماد الفهرس وربط الصور بالدروس")
            }
        }
    }
}

@Composable
private fun ApprovedUnitsAndLinksCard(
    units: List<UnitWithLessons>,
    selectedLessonTitle: String?,
    lessonLinkedPages: List<BookLessonPageLinkEntity>,
    lessonStudyState: LessonStudyUiState,
    onSelectLesson: (lessonId: String, title: String) -> Unit,
    onJumpToImage: (Int) -> Unit,
    onSummarizeLesson: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("workspace_approved_units_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "الفهرس المعتمد والصور المرتبطة",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            units.sortedBy { it.unit.unitOrder }.forEach { unitItem ->
                Text(
                    text = "${unitItem.unit.unitOrder}. ${unitItem.unit.title}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                unitItem.lessons.sortedBy { it.lesson.lessonOrder }.forEach { lessonItem ->
                    val lesson = lessonItem.lesson
                    val printedSuffix = if (lesson.printedStartPage != null) {
                        " • مطبوع ${lesson.printedStartPage}-${lesson.printedEndPage ?: lesson.printedStartPage}"
                    } else ""
                    OutlinedButton(
                        onClick = { onSelectLesson(lesson.id, lesson.title) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("approved_lesson_${lesson.id}")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(lesson.title, modifier = Modifier.weight(1f))
                            Text("صور ${lesson.startImagePage}-${lesson.endImagePage}$printedSuffix (${lessonItem.pageLinks.size} صورة)")
                        }
                    }
                }
                HorizontalDivider()
            }

            if (selectedLessonTitle != null && lessonLinkedPages.isNotEmpty()) {
                Text(
                    text = "صور درس «$selectedLessonTitle» المرتبطة:",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    lessonLinkedPages.forEach { link ->
                        FilterChip(
                            selected = false,
                            onClick = { onJumpToImage(link.imageNumber) },
                            label = { Text("${File(link.imagePath).name} (PDF ${link.sourcePdfPageNumber})") }
                        )
                    }
                }

                Button(
                    onClick = onSummarizeLesson,
                    enabled = lessonStudyState !is LessonStudyUiState.Loading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("summarize_lesson_button")
                ) {
                    Icon(Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تلخيص وشرح الدرس من الصور بالذكاء الاصطناعي")
                }

                when (lessonStudyState) {
                    is LessonStudyUiState.Loading -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is LessonStudyUiState.Ready -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("lesson_study_summary_card")
                        ) {
                            Text(
                                text = lessonStudyState.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    is LessonStudyUiState.Error -> {
                        Text(
                            text = lessonStudyState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    LessonStudyUiState.Idle -> Unit
                }
            }
        }
    }
}
