package com.example.pdf

import android.app.ActivityManager
import android.content.Context
import com.google.firebase.ai.type.Schema
import org.json.JSONObject

data class DeviceBatchProfile(
    val batchSize: Int,
    val targetWidth: Int,
    val jpegQuality: Int,
    val profileLabelAr: String
)

data class BatchPageResult(
    val pageNumber: Int,
    val text: String,
    val isEmpty: Boolean
)

data class BatchParseResult(
    val parsedPages: List<BatchPageResult>,
    val missingPageNumbers: List<Int>
)

object AdaptiveBatchSizer {

    fun detectDeviceProfile(context: Context): DeviceBatchProfile {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = activityManager?.isLowRamDevice ?: false
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        return resolveProfile(maxHeapMb = maxHeapMb, isLowRamDevice = isLowRam)
    }

    fun resolveProfile(maxHeapMb: Long, isLowRamDevice: Boolean): DeviceBatchProfile {
        return when {
            isLowRamDevice || maxHeapMb < 128L -> DeviceBatchProfile(
                batchSize = 2,
                targetWidth = 1080,
                jpegQuality = 80,
                profileLabelAr = "وضع اقتصادي للذاكرة (صفحتان/دفعة)"
            )
            maxHeapMb < 256L -> DeviceBatchProfile(
                batchSize = 3,
                targetWidth = 1280,
                jpegQuality = 85,
                profileLabelAr = "وضع متوازن (3 صفحات/دفعة)"
            )
            else -> DeviceBatchProfile(
                batchSize = 4,
                targetWidth = 1440,
                jpegQuality = 85,
                profileLabelAr = "وضع عالي الدقة (4 صفحات/دفعة)"
            )
        }
    }

    fun buildBatchExtractionSchema(): Schema {
        return Schema.obj(
            properties = mapOf(
                "pages" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "pageNumber" to Schema.integer(description = "1-based page number matching the provided page"),
                            "text" to Schema.string(description = "Accurate extracted text for this page preserving Arabic diacritics, English words, and structure"),
                            "isEmpty" to Schema.boolean(description = "True only if the page has no readable text")
                        )
                    ),
                    description = "Ordered list of extracted results for every page in this batch"
                )
            )
        )
    }

    fun buildStructuredBatchPrompt(
        documentName: String,
        mode: PdfAnalysisMode,
        pageNumbers: List<Int>
    ): String {
        val pagesList = pageNumbers.joinToString(", ")
        val taskInstruction = when (mode) {
            PdfAnalysisMode.EXTRACT_TEXT ->
                "استخرج النص الكامل والدقيق لكل صفحة حرفياً دون اختصار أو تلخيص، مع الحفاظ التام على الكلمات العربية والتشكيل (الفتحة، الضمة، الكسرة، الشدة، السكون) والكلمات الإنجليزية والعناوين والجداول والهوامش."
            PdfAnalysisMode.TOC ->
                "استخرج أي عناصر فهرس محتويات أو عناوين فصول وأقسام وأرقام صفحات تظهر في كل صفحة بدقة، وإذا لم تحتوِ الصفحة على فهرس أو عناوين فضع نصاً مختصراً أو اجعل isEmpty=true إذا كانت خالية."
            PdfAnalysisMode.SUMMARIZE ->
                "قدّم خلاصة دقيقة ومنظمة للأفكار والنقاط الرئيسية الواردة في كل صفحة باللغة العربية دون إسقاط المعلومات المهمة."
        }
        return """
أنت محلل كتب ونصوص احترافي. مرفق صور صفحات من كتاب "$documentName".
أرقام الصفحات المرفقة بالترتيب هي: [$pagesList].
المطلوب: $taskInstruction
أعد كائن JSON يحتوي مصفوفة "pages" بحيث يطابق كل عنصر رقم الصفحة الفعلي (pageNumber) من القائمة [$pagesList] دون تخطي أي صفحة.
        """.trimIndent()
    }

    fun parseBatchExtractionJson(
        jsonString: String,
        expectedPageNumbers: List<Int>
    ): BatchParseResult {
        val root = JSONObject(jsonString)
        val pagesArray = root.optJSONArray("pages")
            ?: throw IllegalStateException("الاستجابة المنظمة لا تحتوي على مصفوفة pages.")

        val expectedSet = expectedPageNumbers.toSet()
        val parsedMap = linkedMapOf<Int, BatchPageResult>()

        for (i in 0 until pagesArray.length()) {
            val obj = pagesArray.optJSONObject(i) ?: continue
            val pageNum = obj.optInt("pageNumber", -1)
            if (pageNum !in expectedSet) continue

            val text = obj.optString("text", "").trim()
            val isEmpty = obj.optBoolean("isEmpty", false)
            if (text.isNotBlank() || isEmpty) {
                parsedMap[pageNum] = BatchPageResult(
                    pageNumber = pageNum,
                    text = text,
                    isEmpty = isEmpty
                )
            }
        }

        val missing = expectedPageNumbers.filter { it !in parsedMap.keys }
        return BatchParseResult(
            parsedPages = expectedPageNumbers.mapNotNull { parsedMap[it] },
            missingPageNumbers = missing
        )
    }
}
