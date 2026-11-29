package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.export.DocumentExporter
import com.example.export.ExportFileFormat
import com.example.viewmodel.BookAnalyzerViewModel
import com.example.viewmodel.UiState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageOcrScreen(viewModel: BookAnalyzerViewModel) {
    val context = LocalContext.current
    val clipboardManager: ClipboardManager = LocalClipboardManager.current
    val uiState by viewModel.imageUiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var showCamera by remember { mutableStateOf(false) }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            selectedImageUri = uri
            viewModel.resetImageState()
        }
    }

    if (showCamera) {
        CameraCaptureScreen(
            onImageCaptured = { uri ->
                selectedImageUri = uri
                showCamera = false
                viewModel.resetImageState()
            },
            onDismiss = { showCamera = false }
        )
        return
    }

    val exportImageTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFileFormat.TXT.mimeType)
    ) { destUri ->
        val currentSuccess = uiState as? UiState.Success
        if (destUri != null && currentSuccess != null) {
            viewModel.exportTextResult(
                context = context,
                destUri = destUri,
                title = currentSuccess.title.ifBlank { "النص المستخرج من الصورة" },
                content = currentSuccess.resultText,
                format = ExportFileFormat.TXT
            ) { result ->
                coroutineScope.launch {
                    val msg = result.fold(
                        onSuccess = { "تم حفظ الملف النصي بنجاح ($it حرفاً)" },
                        onFailure = { it.localizedMessage ?: "فشل حفظ الملف" }
                    )
                    snackbarHostState.showSnackbar(msg)
                }
            }
        }
    }

    val exportImageDocxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(ExportFileFormat.DOCX.mimeType)
    ) { destUri ->
        val currentSuccess = uiState as? UiState.Success
        if (destUri != null && currentSuccess != null) {
            viewModel.exportTextResult(
                context = context,
                destUri = destUri,
                title = currentSuccess.title.ifBlank { "النص المستخرج من الصورة" },
                content = currentSuccess.resultText,
                format = ExportFileFormat.DOCX
            ) { result ->
                coroutineScope.launch {
                    val msg = result.fold(
                        onSuccess = { "تم حفظ ملف Word بنجاح ($it حرفاً)" },
                        onFailure = { it.localizedMessage ?: "فشل حفظ ملف Word" }
                    )
                    snackbarHostState.showSnackbar(msg)
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("استخراج النصوص والتشكيل من الصور") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Image Picker & Camera Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedImageUri != null) {
                        AsyncImage(
                            model = selectedImageUri,
                            contentDescription = "Selected Image",
                            modifier = Modifier
                                .height(200.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.AddPhotoAlternate,
                            contentDescription = "Photo Icon",
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "التقاط صورة لصفحة كتاب أو اختيار صورة",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showCamera = true },
                            modifier = Modifier.weight(1.0f),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("التقاط بالكاميرا")
                        }

                        Button(
                            onClick = {
                                imagePickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier.weight(1.0f),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                        ) {
                            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("من الاستوديو")
                        }
                    }
                }
            }

            // Action Buttons
            if (selectedImageUri != null) {
                val isBusy = uiState is UiState.Loading
                Text(
                    text = "اختر عملية التحليل:",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )

                Button(
                    onClick = { viewModel.analyzeImage(context, selectedImageUri!!, "OCR_DIACRITICS") },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_image_ocr_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Icon(Icons.Default.TextFields, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("استخراج النص مع التشكيل الكامل (AI)")
                }

                OutlinedButton(
                    onClick = { viewModel.analyzeImageLocally(context, selectedImageUri!!) },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("local_image_ocr_button")
                ) {
                    Icon(Icons.Default.OfflineBolt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("استخراج محلي بدون ذكاء اصطناعي (إنجليزي)")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.analyzeImage(context, selectedImageUri!!, "EXPLAIN") },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1.0f),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                    ) {
                        Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("الشرح (غير متاح محلياً)")
                    }

                    Button(
                        onClick = { viewModel.analyzeImage(context, selectedImageUri!!, "TRANSLATE") },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1.0f),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary)
                    ) {
                        Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("الترجمة (غير متاحة محلياً)")
                    }
                }
            }

            // State Handling
            when (val state = uiState) {
                is UiState.Loading -> {
                    AnalysisProgressCard(
                        loadingState = state,
                        onCancel = { viewModel.cancelImageAnalysis() },
                        testTagPrefix = "image"
                    )
                }
                is UiState.Error -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = state.message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                is UiState.Success -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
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
                                    text = state.title.ifBlank { "نتيجة التعرف الضوئي" },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                IconButton(onClick = {
                                    clipboardManager.setText(AnnotatedString(state.resultText))
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("تم نسخ النص إلى الحافظة بنجاح")
                                    }
                                }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "نسخ النص")
                                }
                            }
                            HorizontalDivider()
                            Text(
                                text = state.resultText,
                                style = MaterialTheme.typography.bodyLarge,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Medium
                            )
                            HorizontalDivider()
                            val docTitle = state.title.ifBlank { "النص المستخرج من الصورة" }
                            val baseName = DocumentExporter.sanitizeFileName(docTitle, "image_ocr_text")
                            ExportAndShareActionRow(
                                onSaveTxt = { exportImageTxtLauncher.launch("$baseName.txt") },
                                onSaveDocx = { exportImageDocxLauncher.launch("$baseName.docx") },
                                onShareTxt = {
                                    viewModel.shareTextResult(
                                        context = context,
                                        baseFileName = baseName,
                                        title = docTitle,
                                        content = state.resultText,
                                        format = ExportFileFormat.TXT,
                                        onError = { err -> coroutineScope.launch { snackbarHostState.showSnackbar(err) } }
                                    )
                                },
                                onShareDocx = {
                                    viewModel.shareTextResult(
                                        context = context,
                                        baseFileName = baseName,
                                        title = docTitle,
                                        content = state.resultText,
                                        format = ExportFileFormat.DOCX,
                                        onError = { err -> coroutineScope.launch { snackbarHostState.showSnackbar(err) } }
                                    )
                                },
                                testTagPrefix = "image_result"
                            )
                        }
                    }
                }
                else -> {}
            }
        }
    }
}
