package com.example.workspace

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.data.local.BookLessonPageLinkEntity
import com.example.data.local.BookWorkspaceEntity
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

private const val TAG = "BookIndexAiService"

/**
 * Independent AI indexing and lesson-study service operating strictly on verified N.png images.
 * Never executes during PDF registration and never falls back to deterministic/local TOC heuristics on AI failure.
 * Keeps workspace image numbers (1..N, where N.png = PDF page N+1) separate from printed book page numbers.
 */
class BookIndexAiService(
    private val aiJsonGenerator: (suspend (prompt: String, selectedImagePages: List<Pair<Int, Bitmap>>) -> String)? = null,
    private val lessonAiGenerator: (suspend (prompt: String, lessonImages: List<Pair<Int, Bitmap>>) -> String)? = null
) {

    private val structuredIndexModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = buildBookIndexSchema()
            }
        )
    }

    private val lessonStudyModel by lazy {
        Firebase.ai.generativeModel(modelName = "gemini-3.8-flash")
    }

    suspend fun extractIndexDraftFromSelectedPages(
        workspace: BookWorkspaceEntity,
        imagesDir: File,
        selectedImageNumbers: List<Int>
    ): BookIndexIntakeDraft = withContext(Dispatchers.IO) {
        val normalizedSelected = selectedImageNumbers.distinct().sorted()
        if (normalizedSelected.isEmpty()) {
            throw IllegalArgumentException("يرجى تحديد صورة فهرس واحدة على الأقل قبل إرسال الطلب إلى الذكاء الاصطناعي.")
        }
        if (normalizedSelected.any { it <= 0 }) {
            throw IllegalArgumentException("لا يمكن تضمين صورة الغلاف (cover.png) ضمن صفحات الفهرس.")
        }
        if (workspace.totalImagePages <= 0) {
            throw IllegalStateException("لا توجد صور صفحات محتوى (1.png..N.png) في هذا الكتاب.")
        }

        val loadedImages = mutableListOf<Pair<Int, Bitmap>>()
        try {
            for (imageNum in normalizedSelected) {
                if (imageNum !in 1..workspace.totalImagePages) {
                    throw IllegalArgumentException(
                        "رقم صورة الفهرس ($imageNum) خارج تسلسل صور الكتاب (1..${workspace.totalImagePages})."
                    )
                }
                val imageFile = PdfBookImageRenderer.imageFile(imagesDir, imageNum)
                val integrity = PdfBookImageRenderer.verifyImageFileIntegrity(imageFile)
                if (integrity != PageImageIntegrityStatus.VALID) {
                    throw IOException(
                        "صورة الفهرس رقم $imageNum (${imageFile.name}) مفقودة أو تالفة ($integrity)."
                    )
                }
                val bitmap = BitmapFactory.decodeFile(imageFile.absolutePath)
                    ?: throw IOException("تعذر فك تشفير صورة الفهرس رقم $imageNum.")
                loadedImages.add(imageNum to bitmap)
            }

            val prompt = buildIndexPrompt(
                bookTitle = workspace.displayTitle,
                totalImagePages = workspace.totalImagePages,
                selectedImageNumbers = normalizedSelected
            )

            val jsonResponse = if (aiJsonGenerator != null) {
                withTimeout(60_000L) {
                    aiJsonGenerator.invoke(prompt, loadedImages)
                }
            } else {
                withTimeout(60_000L) {
                    val response = structuredIndexModel.generateContent(
                        content {
                            loadedImages.forEach { (imageNum, bitmap) ->
                                val pdfPage = PdfBookImageRenderer.imageNumberToPdfPage(imageNum)
                                text("صورة الفهرس رقم $imageNum (ملف $imageNum.png، صفحة PDF $pdfPage):")
                                image(bitmap)
                            }
                            text(prompt)
                        }
                    )
                    response.text ?: throw IllegalStateException("أرجع نموذج الذكاء الاصطناعي استجابة فارغة.")
                }
            }

            parseIndexDraftJson(
                jsonString = jsonResponse,
                workspacePath = workspace.workspacePath,
                totalImagePages = workspace.totalImagePages,
                selectedIndexImagePages = normalizedSelected
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI index extraction timed out", e)
            throw IOException("انتهت مهلة استخراج الفهرس من الذكاء الاصطناعي (60 ثانية).", e)
        } catch (e: CancellationException) {
            throw e
        } finally {
            loadedImages.forEach { (_, bmp) ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    /**
     * Generates a clean study summary and key concepts for an approved lesson
     * using ONLY that lesson's linked N.png images (no student PII sent).
     */
    suspend fun summarizeLessonFromLinkedImages(
        bookTitle: String,
        lessonTitle: String,
        links: List<BookLessonPageLinkEntity>
    ): String = withContext(Dispatchers.IO) {
        if (links.isEmpty()) {
            throw IllegalArgumentException("لا توجد صور مرتبطة بالدرس «$lessonTitle».")
        }
        val orderedLinks = links.sortedBy { it.imageNumber }.take(8)
        val loadedImages = mutableListOf<Pair<Int, Bitmap>>()
        try {
            for (link in orderedLinks) {
                val file = File(link.imagePath)
                val integrity = PdfBookImageRenderer.verifyImageFileIntegrity(file)
                if (integrity != PageImageIntegrityStatus.VALID) {
                    throw IOException("الصورة المرتبطة ${link.imageNumber}.png مفقودة أو تالفة ($integrity).")
                }
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                    ?: throw IOException("تعذر قراءة الصورة ${link.imageNumber}.png.")
                loadedImages.add(link.imageNumber to bmp)
            }

            val prompt = """
أنت مساعد دراسي يشرح دروس الكتب المدرسية بوضوح وإيجاز باللغة العربية.
الكتاب: "$bookTitle"
الدرس: "$lessonTitle"
المطلوب من صور صفحات الدرس المرفقة فقط:
1. الفكرة الرئيسة للدرس.
2. تلخيص منظم لأهم المفاهيم والقواعد والخطوات الواردة في الصفحات.
3. 3 أسئلة مراجعة سريعة مع إجاباتها المختصرة.
            """.trimIndent()

            val result = if (lessonAiGenerator != null) {
                withTimeout(60_000L) {
                    lessonAiGenerator.invoke(prompt, loadedImages)
                }
            } else {
                withTimeout(60_000L) {
                    val response = lessonStudyModel.generateContent(
                        content {
                            loadedImages.forEach { (imgNum, bmp) ->
                                text("صورة صفحة الدرس ($imgNum.png):")
                                image(bmp)
                            }
                            text(prompt)
                        }
                    )
                    response.text ?: throw IllegalStateException("أرجع الذكاء الاصطناعي استجابة فارغة.")
                }
            }
            result.trim().ifEmpty {
                throw IllegalStateException("لم يرجع الذكاء الاصطناعي ملخصاً صالحاً للدرس.")
            }
        } catch (e: TimeoutCancellationException) {
            throw IOException("انتهت مهلة تحليل الدرس بالذكاء الاصطناعي (60 ثانية).", e)
        } catch (e: CancellationException) {
            throw e
        } finally {
            loadedImages.forEach { (_, bmp) ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    companion object {
        fun buildBookIndexSchema(): Schema {
            return Schema.obj(
                properties = mapOf(
                    "units" to Schema.array(
                        items = Schema.obj(
                            properties = mapOf(
                                "title" to Schema.string(description = "Unit or chapter title as printed in the table of contents"),
                                "lessons" to Schema.array(
                                    items = Schema.obj(
                                        properties = mapOf(
                                            "title" to Schema.string(description = "Lesson or section title"),
                                            "startImagePage" to Schema.integer(description = "1-based workspace image sequence number (1..totalImagePages where N.png = PDF page N+1)"),
                                            "endImagePage" to Schema.integer(description = "1-based workspace image sequence number (1..totalImagePages where N.png = PDF page N+1)"),
                                            "printedStartPage" to Schema.integer(description = "Optional printed start page number as shown in the book's table of contents", nullable = true),
                                            "printedEndPage" to Schema.integer(description = "Optional printed end page number as shown in the book's table of contents", nullable = true)
                                        )
                                    ),
                                    description = "Ordered list of lessons inside this unit"
                                )
                            )
                        ),
                        description = "Ordered list of units/chapters extracted from the selected index images"
                    )
                )
            )
        }

        fun buildIndexPrompt(
            bookTitle: String,
            totalImagePages: Int,
            selectedImageNumbers: List<Int>
        ): String {
            val pagesStr = selectedImageNumbers.joinToString(", ")
            return """
أنت محلل فهارس كتب مدرسية وعلمية.
مرفق صور صفحات الفهرس فقط من كتاب "$bookTitle" (إجمالي صور الصفحات المتسلسلة: $totalImagePages من 1.png إلى $totalImagePages.png؛ حيث الغلاف cover.png منفصل وكل صورة N.png تمثل صفحة PDF رقم N+1، والصور المرفقة هي: [$pagesStr]).
المطلوب:
1. استخرج جميع الوحدات (units) والدروس/الموضوعات التابعة لكل وحدة (lessons) بدقة من صور الفهرس المرفقة فقط.
2. حدد نطاق أرقام الصور في مساحة العمل (startImagePage و endImagePage) ضمن الحدود (1 إلى $totalImagePages)، مع حفظ رقم الصفحة المطبوعة كما ورد في الفهرس بشكل منفصل في (printedStartPage و printedEndPage) إذا ظهر في الفهرس.
3. أعد النتيجة كـ JSON خام مطابق للمخطط المطلوب.
            """.trimIndent()
        }

        fun parseIndexDraftJson(
            jsonString: String,
            workspacePath: String,
            totalImagePages: Int,
            selectedIndexImagePages: List<Int>
        ): BookIndexIntakeDraft {
            val root = JSONObject(jsonString)
            val unitsArray = root.optJSONArray("units")
                ?: throw IllegalStateException("استجابة الذكاء الاصطناعي لا تحتوي على مصفوفة units.")

            val units = mutableListOf<BookIndexUnitDraft>()
            for (uIdx in 0 until unitsArray.length()) {
                val uObj = unitsArray.optJSONObject(uIdx) ?: continue
                val unitTitle = uObj.optString("title", "").trim()
                val lessonsArray = uObj.optJSONArray("lessons")
                val lessons = mutableListOf<BookIndexLessonDraft>()
                if (lessonsArray != null) {
                    for (lIdx in 0 until lessonsArray.length()) {
                        val lObj = lessonsArray.optJSONObject(lIdx) ?: continue
                        val lessonTitle = lObj.optString("title", "").trim()
                        val startImagePage = when {
                            lObj.has("startImagePage") -> lObj.optInt("startImagePage", 1)
                            else -> lObj.optInt("startPage", 1)
                        }
                        val endImagePage = when {
                            lObj.has("endImagePage") -> lObj.optInt("endImagePage", startImagePage)
                            else -> lObj.optInt("endPage", startImagePage)
                        }
                        val printedStart = if (lObj.has("printedStartPage") && !lObj.isNull("printedStartPage")) {
                            lObj.optInt("printedStartPage")
                        } else null
                        val printedEnd = if (lObj.has("printedEndPage") && !lObj.isNull("printedEndPage")) {
                            lObj.optInt("printedEndPage")
                        } else null

                        lessons.add(
                            BookIndexLessonDraft(
                                id = UUID.randomUUID().toString(),
                                title = lessonTitle,
                                startImagePage = startImagePage,
                                endImagePage = endImagePage,
                                printedStartPage = printedStart,
                                printedEndPage = printedEnd
                            )
                        )
                    }
                }
                units.add(
                    BookIndexUnitDraft(
                        id = UUID.randomUUID().toString(),
                        title = unitTitle,
                        lessons = lessons
                    )
                )
            }

            if (units.isEmpty()) {
                throw IllegalStateException("لم يتمكن الذكاء الاصطناعي من استخراج أي وحدة من صور الفهرس المحددة.")
            }

            return BookIndexIntakeDraft(
                workspacePath = workspacePath,
                totalImagePages = totalImagePages,
                selectedIndexImagePages = selectedIndexImagePages,
                units = units,
                isUserReviewed = false
            )
        }
    }
}
