package com.example.viewmodel

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "BookAnalyzerVM"

sealed interface UiState {
    data object Idle : UiState
    data object Loading : UiState
    data class Success(val resultText: String, val title: String = "") : UiState
    data class Error(val message: String) : UiState
}

sealed interface ChatState {
    data class Message(val role: String, val text: String)
}

class BookAnalyzerViewModel : ViewModel() {

    private val model by lazy {
        Firebase.ai.generativeModel("gemini-3.8-flash")
    }

    private val chatModel by lazy {
        Firebase.ai.generativeModel("gemini-3.8-flash")
    }

    private val chatSession by lazy {
        chatModel.startChat(
            history = listOf(
                content("user") { text("أنت مساعد ذكي متخصص في تحليل الكتب، استخراج النصوص، الفهارس، وتشكيل الكلمات العربية بدقة.") },
                content("model") { text("أهلاً بك! أنا جاهز لمساعدتك في تحليل الكتب، استخراج الفهارس، وقراءة النصوص العربية والإنجليزية بدقة تامة مع التشكيل.") }
            )
        )
    }

    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<ChatState.Message>>(
        listOf(
            ChatState.Message("model", "أهلاً بك! اسألني عن أي كتاب أو اطلب مني تلخيص فصل أو استخراج الفهرس.")
        )
    )
    val chatMessages: StateFlow<List<ChatState.Message>> = _chatMessages.asStateFlow()

    fun resetState() {
        _uiState.value = UiState.Idle
    }

    fun analyzePdf(context: Context, uri: Uri, taskType: String) {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: throw IllegalStateException("تعذر قراءة ملف الـ PDF")

                val prompt = when (taskType) {
                    "SUMMARIZE" -> "قم بتلخيص هذا الكتاب أو المستند بشكل شامل مع ذكر النقاط الرئيسية والأفكار الأساسية باللغة العربية."
                    "TOC" -> "قم باستخراج فهرس المحتويات (الفصول والأقسام ورقم الصفحة إن وجد) بدقة من هذا المستند على شكل قائمة منظمة وواضحة باللغة العربية."
                    else -> "استخرج جميع النصوص المهمة المكتوبة باللغة العربية أو الإنجليزية من هذا المستند ونظّمها بشكل منسق."
                }

                val response = withTimeout(60_000L) {
                    model.generateContent(
                        content {
                            inlineData(bytes, "application/pdf")
                            text(prompt)
                        }
                    )
                }

                val textResult = response.text
                if (!textResult.isNullOrBlank()) {
                    _uiState.value = UiState.Success(textResult, when(taskType) {
                        "SUMMARIZE" -> "ملخص الكتاب"
                        "TOC" -> "فهرس المحتويات"
                        else -> "النصوص المستخرجة"
                    })
                } else {
                    _uiState.value = UiState.Error("أرجع النموذج نتيجة فارغة.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "PDF analysis timed out", e)
                _uiState.value = UiState.Error("انتهت مهلة التحليل (60 ثانية). يرجى المحاولة مرة أخرى.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "PDF analysis failed", e)
                _uiState.value = UiState.Error(e.localizedMessage ?: "حدث خطأ أثناء تحليل الـ PDF.")
            }
        }
    }

    fun analyzeImage(context: Context, uri: Uri, taskType: String) {
        viewModelScope.launch {
            _uiState.value = UiState.Loading
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                } ?: throw IllegalStateException("تعذر قراءة الصورة")

                val prompt = when (taskType) {
                    "OCR_DIACRITICS" -> "قم باستخراج جميع النص الموجود في الصورة بدقة تامة مع إضافة التشكيل الكامل (الفتحة، الضمة، الكسرة، الشدة، السكون) على الحروف العربية كما ينبغي لغوياً."
                    "EXPLAIN" -> "اشرح محتوى هذه الصورة التعليمية أو النصية بوضوح وتفصيل باللغة العربية."
                    else -> "ترجم النص الموجود في الصورة إلى العربية مع الحفاظ على المعنى والدقة."
                }

                val response = withTimeout(60_000L) {
                    model.generateContent(
                        content {
                            image(bitmap)
                            text(prompt)
                        }
                    )
                }

                val textResult = response.text
                if (!textResult.isNullOrBlank()) {
                    _uiState.value = UiState.Success(textResult, when(taskType) {
                        "OCR_DIACRITICS" -> "النصوص المستخرجة مع التشكيل"
                        "EXPLAIN" -> "شرح محتوى الصورة"
                        else -> "الترجمة"
                    })
                } else {
                    _uiState.value = UiState.Error("أرجع النموذج نتيجة فارغة.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Image analysis timed out", e)
                _uiState.value = UiState.Error("انتهت مهلة تحليل الصورة.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image analysis failed", e)
                _uiState.value = UiState.Error(e.localizedMessage ?: "حدث خطأ أثناء تحليل الصورة.")
            }
        }
    }

    fun sendChatMessage(messageText: String) {
        if (messageText.isBlank()) return
        viewModelScope.launch {
            val currentList = _chatMessages.value.toMutableList()
            currentList.add(ChatState.Message("user", messageText))
            _chatMessages.value = currentList

            try {
                val response = withTimeout(45_000L) {
                    chatSession.sendMessage(messageText)
                }
                val reply = response.text ?: "عذراً، لم أتمكن من الرد."
                currentList.add(ChatState.Message("model", reply))
                _chatMessages.value = currentList.toList()
            } catch (e: Exception) {
                Log.e(TAG, "Chat error", e)
                currentList.add(ChatState.Message("model", "عذراً، حدث خطأ في الاتصال بالذكاء الاصطناعي."))
                _chatMessages.value = currentList.toList()
            }
        }
    }
}
