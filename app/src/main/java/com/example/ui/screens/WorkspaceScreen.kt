package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.rememberAsyncImagePainter
import com.example.data.local.BookIndexStatus
import com.example.data.local.BookWorkspaceEntity
import com.example.data.local.WorkspaceComponentEntity
import com.example.data.local.WorkspaceSubjectEntity
import com.example.pdf.LocalPdfRepository
import com.example.pdf.rememberPdfPickerLauncher
import com.example.viewmodel.WorkspaceRegistrationState
import com.example.viewmodel.WorkspaceViewModel
import com.example.workspace.BookIdentityInput
import com.example.workspace.BookMetadataMapper
import com.example.workspace.PdfBookImageRenderer
import com.example.workspace.WorkspacePathContract
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(workspaceViewModel: WorkspaceViewModel = viewModel()) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val subjects by workspaceViewModel.subjects.collectAsStateWithLifecycle()
    val components by workspaceViewModel.components.collectAsStateWithLifecycle()
    val workspaces by workspaceViewModel.workspaces.collectAsStateWithLifecycle()
    val searchQuery by workspaceViewModel.searchQuery.collectAsStateWithLifecycle()
    val identityInput by workspaceViewModel.identityInput.collectAsStateWithLifecycle()
    val allowReplace by workspaceViewModel.allowReplaceExisting.collectAsStateWithLifecycle()
    val deleteSourceOnSuccess by workspaceViewModel.deleteSourcePdfOnSuccess.collectAsStateWithLifecycle()
    val pickedPdf by workspaceViewModel.pickedPdf.collectAsStateWithLifecycle()
    val pickedPdfError by workspaceViewModel.pickedPdfError.collectAsStateWithLifecycle()
    val registrationState by workspaceViewModel.registrationState.collectAsStateWithLifecycle()
    val activeWorkspace by workspaceViewModel.activeWorkspace.collectAsStateWithLifecycle()

    var showAddSubjectDialog by rememberSaveable { mutableStateOf(false) }
    var showAddComponentDialog by rememberSaveable { mutableStateOf(false) }

    val filteredWorkspaces = remember(workspaces, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) workspaces else {
            workspaces.filter {
                it.displayTitle.contains(q, ignoreCase = true) ||
                    it.workspacePath.contains(q, ignoreCase = true) ||
                    it.subjectKey.contains(q, ignoreCase = true) ||
                    it.gradeKey.contains(q, ignoreCase = true)
            }
        }
    }

    LaunchedEffect(Unit) {
        workspaceViewModel.initializeCatalog(context)
    }

    if (activeWorkspace != null) {
        BackHandler {
            workspaceViewModel.closeWorkspace()
        }
        WorkspaceDetailScreen(
            viewModel = workspaceViewModel,
            onBack = { workspaceViewModel.closeWorkspace() }
        )
        return
    }

    val pdfPickerLauncher = rememberPdfPickerLauncher { uri ->
        workspaceViewModel.onWorkspacePdfPicked(context, uri)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("مكتبة الكتب المصورة") },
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
                BookWorkspaceIdentityCard(
                    identityInput = identityInput,
                    subjects = subjects,
                    components = components,
                    canonicalPath = WorkspacePathContract.buildPath(identityInput),
                    onUpdateInput = workspaceViewModel::updateIdentityInput,
                    onRequestAddSubject = { showAddSubjectDialog = true },
                    onRequestAddComponent = { showAddComponentDialog = true }
                )

                // Stage 1: Independent PDF selection, conversion to PNG images, and Room registration
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "تسجيل الكتاب وتحويل صفحاته إلى صور",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "يحوّل صفحة الغلاف إلى cover.png وبقية الصفحات إلى 1.png..N.png ثم يسجل الكتاب في Room دون تشغيل الفهرسة تلقائياً.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = allowReplace,
                                onCheckedChange = workspaceViewModel::setAllowReplaceExisting,
                                modifier = Modifier.testTag("allow_replace_checkbox")
                            )
                            Text(
                                text = "استبدال الكتاب إذا كانت نفس الهوية مسجلة مسبقاً",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = deleteSourceOnSuccess,
                                onCheckedChange = workspaceViewModel::setDeleteSourcePdfOnSuccess,
                                modifier = Modifier.testTag("delete_source_pdf_checkbox")
                            )
                            Text(
                                text = "حذف ملف PDF الأصلي بعد نجاح التحويل والتسجيل",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                                enabled = registrationState !is WorkspaceRegistrationState.Converting,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("workspace_pick_pdf_button")
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (pickedPdf == null) "اختيار ملف PDF" else "تغيير الملف")
                            }

                            Button(
                                onClick = { workspaceViewModel.registerPickedBookWorkspace(context) },
                                enabled = pickedPdf != null && registrationState !is WorkspaceRegistrationState.Converting,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("workspace_register_book_button")
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("تسجيل وتحويل للصور")
                            }
                        }

                        pickedPdf?.let { doc ->
                            Text(
                                text = "الملف المختار: ${doc.displayName} (${doc.pageCount} صفحة • ${LocalPdfRepository.formatFileSize(doc.sizeBytes)})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        pickedPdfError?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        when (val state = registrationState) {
                            is WorkspaceRegistrationState.Converting -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("workspace_conversion_progress"),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(text = state.message, style = MaterialTheme.typography.bodySmall)
                                    val progress = if (state.totalPages > 0) {
                                        (state.currentPage.toFloat() / state.totalPages.toFloat()).coerceIn(0f, 1f)
                                    } else 0f
                                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            is WorkspaceRegistrationState.Registered -> {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("workspace_registered_success_card")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "تم تسجيل الكتاب (${state.workspace.workspacePath})",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            val deleteNote = if (state.sourcePdfDeleted) " • تم حذف ملف PDF المصدر" else ""
                                            Text(
                                                text = "تم إنشاء cover.png و${state.workspace.totalImagePages} صورة صفحة$deleteNote — يمكنك فتح العارض لتحديد الفهرس.",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        TextButton(
                                            onClick = { workspaceViewModel.openWorkspace(context, state.workspace.workspacePath) },
                                            modifier = Modifier.testTag("workspace_open_registered_button")
                                        ) {
                                            Text("فتح العارض")
                                        }
                                    }
                                }
                            }
                            is WorkspaceRegistrationState.Error -> {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("workspace_registration_error_card")
                                ) {
                                    Text(
                                        text = state.message,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                            is WorkspaceRegistrationState.Idle -> Unit
                        }
                    }
                }

                HorizontalDivider()

                Text(
                    text = "الكتب المسجلة (${filteredWorkspaces.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                if (workspaces.isNotEmpty()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = workspaceViewModel::setSearchQuery,
                        label = { Text("بحث في المكتبة (اسم الكتاب أو الرمز أو المسار)") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("workspace_search_input")
                    )
                }

                if (filteredWorkspaces.isEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Book, contentDescription = null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(
                                text = if (workspaces.isEmpty()) {
                                    "لا توجد كتب مسجلة بعد. املأ بيانات الهوية واختر ملف PDF لتحويل صفحاته وتسجيله."
                                } else {
                                    "لا توجد نتائج مطابقة للبحث."
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                } else {
                    filteredWorkspaces.forEach { ws ->
                        RegisteredWorkspaceCard(
                            workspace = ws,
                            onOpen = { workspaceViewModel.openWorkspace(context, ws.workspacePath) },
                            onDelete = { workspaceViewModel.deleteWorkspace(context, ws.workspacePath) }
                        )
                    }
                }
            }
        }
    }

    if (showAddSubjectDialog) {
        AddCatalogItemDialog(
            title = "إضافة مادة جديدة للكتالوج",
            keyHint = "مثال: FRENCH أو ART",
            nameHint = "مثال: اللغة الفرنسية",
            onDismiss = { showAddSubjectDialog = false },
            onConfirm = { key, name ->
                workspaceViewModel.addCustomSubject(context, key, name) { err ->
                    coroutineScope.launch { snackbarHostState.showSnackbar(err) }
                }
                showAddSubjectDialog = false
            }
        )
    }

    if (showAddComponentDialog) {
        AddCatalogItemDialog(
            title = "إضافة قسم اختياري جديد",
            keyHint = "مثال: GRAMMAR أو READING",
            nameHint = "مثال: النحو والقواعد",
            onDismiss = { showAddComponentDialog = false },
            onConfirm = { key, name ->
                workspaceViewModel.addCustomComponent(context, key, name) { err ->
                    coroutineScope.launch { snackbarHostState.showSnackbar(err) }
                }
                showAddComponentDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookWorkspaceIdentityCard(
    identityInput: BookIdentityInput,
    subjects: List<WorkspaceSubjectEntity>,
    components: List<WorkspaceComponentEntity>,
    canonicalPath: String,
    onUpdateInput: ((BookIdentityInput) -> BookIdentityInput) -> Unit,
    onRequestAddSubject: () -> Unit,
    onRequestAddComponent: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "هوية الكتاب ومسار مساحة العمل",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = canonicalPath,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("workspace_path_preview")
                )
            }

            Text(text = "الصف الدراسي", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BookMetadataMapper.gradeOptions.forEach { grade ->
                    FilterChip(
                        selected = identityInput.gradeKey.equals(grade.key, ignoreCase = true),
                        onClick = { onUpdateInput { it.copy(gradeKey = grade.key) } },
                        label = { Text(grade.key) },
                        modifier = Modifier.testTag("grade_chip_${grade.key}")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "المادة الدراسية", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                TextButton(
                    onClick = onRequestAddSubject,
                    modifier = Modifier.testTag("add_subject_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("إضافة مادة")
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                subjects.forEach { subject ->
                    FilterChip(
                        selected = identityInput.subjectKey.equals(subject.key, ignoreCase = true),
                        onClick = { onUpdateInput { it.copy(subjectKey = subject.key) } },
                        label = { Text("${subject.nameAr} (${subject.key})") },
                        modifier = Modifier.testTag("subject_chip_${subject.key}")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "القسم (اختياري لجميع المواد)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                TextButton(
                    onClick = onRequestAddComponent,
                    modifier = Modifier.testTag("add_component_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("إضافة قسم")
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = identityInput.componentKey == null,
                    onClick = { onUpdateInput { it.copy(componentKey = null) } },
                    label = { Text("بدون قسم") },
                    modifier = Modifier.testTag("component_chip_NONE")
                )
                components.forEach { comp ->
                    FilterChip(
                        selected = identityInput.componentKey.equals(comp.key, ignoreCase = true),
                        onClick = { onUpdateInput { it.copy(componentKey = comp.key) } },
                        label = { Text("${comp.nameAr} (${comp.key})") },
                        modifier = Modifier.testTag("component_chip_${comp.key}")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = identityInput.editionKey,
                    onValueChange = { valStr -> onUpdateInput { it.copy(editionKey = valStr) } },
                    label = { Text("الطبعة (السنة)") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("edition_input")
                )
                OutlinedTextField(
                    value = identityInput.customTitle,
                    onValueChange = { valStr -> onUpdateInput { it.copy(customTitle = valStr) } },
                    label = { Text("عنوان مخصص (اختياري)") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("custom_title_input")
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BookMetadataMapper.partOptions.forEach { part ->
                    FilterChip(
                        selected = identityInput.partKey.equals(part.key, ignoreCase = true),
                        onClick = { onUpdateInput { it.copy(partKey = part.key) } },
                        label = { Text(part.labelAr) },
                        modifier = Modifier.testTag("part_chip_${part.key}")
                    )
                }
            }

            OutlinedTextField(
                value = identityInput.expectedSourceSha256.orEmpty(),
                onValueChange = { sha -> onUpdateInput { it.copy(expectedSourceSha256 = sha.ifBlank { null }) } },
                label = { Text("بصمة SHA-256 المتوقعة للتحقق (اختياري)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("expected_sha256_input")
            )
        }
    }
}

@Composable
private fun RegisteredWorkspaceCard(
    workspace: BookWorkspaceEntity,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val coverFile = remember(workspace.workspacePath) {
        PdfBookImageRenderer.coverFile(
            PdfBookImageRenderer.workspaceImagesDirectory(context, workspace.workspacePath)
        )
    }
    val hasCover = remember(coverFile) { coverFile.exists() && coverFile.length() > 8L }
    val isApproved = workspace.indexStatus == BookIndexStatus.APPROVED.name

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("workspace_book_card_${workspace.workspacePath}"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 48.dp, height = 64.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    if (hasCover) {
                        Image(
                            painter = rememberAsyncImagePainter(model = coverFile),
                            contentDescription = "غلاف ${workspace.displayTitle}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            Icons.Default.Book,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = workspace.displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${workspace.workspacePath} • ${workspace.totalImagePages} صورة (+ الغلاف)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_workspace_${workspace.workspacePath}")) {
                    Icon(Icons.Default.Delete, contentDescription = "حذف الكتاب من مساحة العمل")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = onOpen,
                    label = { Text(if (isApproved) "مفهرس ومعتمد" else "مسجل بدون فهرس") },
                    leadingIcon = {
                        if (isApproved) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                )
                Button(
                    onClick = onOpen,
                    modifier = Modifier.testTag("open_workspace_${workspace.workspacePath}")
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("فتح العارض والفهرس")
                }
            }
        }
    }
}

@Composable
private fun AddCatalogItemDialog(
    title: String,
    keyHint: String,
    nameHint: String,
    onDismiss: () -> Unit,
    onConfirm: (key: String, nameAr: String) -> Unit
) {
    var keyText by remember { mutableStateOf("") }
    var nameText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    label = { Text("الرمز المختصر (بالإنجليزي)") },
                    placeholder = { Text(keyHint) },
                    singleLine = true,
                    modifier = Modifier.testTag("catalog_dialog_key_input")
                )
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    label = { Text("الاسم بالعربية") },
                    placeholder = { Text(nameHint) },
                    singleLine = true,
                    modifier = Modifier.testTag("catalog_dialog_name_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(keyText, nameText) },
                enabled = keyText.isNotBlank() && nameText.isNotBlank(),
                modifier = Modifier.testTag("catalog_dialog_confirm")
            ) {
                Text("حفظ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}
