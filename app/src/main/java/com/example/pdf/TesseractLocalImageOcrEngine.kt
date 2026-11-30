package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Fully on-device OCR using the Arabic and English LSTM models bundled in the APK.
 *
 * Tesseract requires a readable directory containing a child directory named "tessdata".
 * The bundled assets are copied once into the app-private no-backup directory; no runtime
 * network access or external storage permission is required.
 */
class TesseractLocalImageOcrEngine : LocalImageOcrEngine {
    private val mutex = Mutex()
    @Volatile
    private var api: TessBaseAPI? = null

    override suspend fun recognizeText(context: Context, bitmap: Bitmap): String =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val engine = api ?: initialize(context.applicationContext).also { api = it }
                try {
                    engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                    engine.setImage(bitmap)
                    engine.getUTF8Text().orEmpty().trim()
                } finally {
                    engine.clear()
                }
            }
        }

    private fun initialize(context: Context): TessBaseAPI {
        val dataRoot = File(context.noBackupFilesDir, "tesseract")
        val tessdataDir = File(dataRoot, "tessdata")
        if (!tessdataDir.exists() && !tessdataDir.mkdirs()) {
            throw IOException("تعذر إنشاء مجلد بيانات OCR المحلي.")
        }

        copyBundledModel(context, tessdataDir, "ara.traineddata", ARABIC_MODEL_BYTES)
        copyBundledModel(context, tessdataDir, "eng.traineddata", ENGLISH_MODEL_BYTES)

        val engine = TessBaseAPI()
        if (!engine.init(dataRoot.absolutePath, "ara+eng", TessBaseAPI.OEM_LSTM_ONLY)) {
            engine.recycle()
            throw IOException("تعذر تهيئة محرك OCR العربي والإنجليزي. تحقق من تضمين نماذج اللغة داخل التطبيق.")
        }
        return engine
    }

    private fun copyBundledModel(
        context: Context,
        destinationDirectory: File,
        fileName: String,
        expectedBytes: Long
    ) {
        val destination = File(destinationDirectory, fileName)
        if (destination.isFile && destination.length() == expectedBytes) return

        val temporary = File(destinationDirectory, "$fileName.tmp")
        context.assets.open("tessdata/$fileName").use { input ->
            temporary.outputStream().use { output -> input.copyTo(output) }
        }
        if (temporary.length() != expectedBytes) {
            temporary.delete()
            throw IOException("ملف نموذج OCR غير مكتمل: $fileName")
        }
        if (destination.exists() && !destination.delete()) {
            temporary.delete()
            throw IOException("تعذر استبدال نموذج OCR: $fileName")
        }
        if (!temporary.renameTo(destination)) {
            temporary.delete()
            throw IOException("تعذر تثبيت نموذج OCR: $fileName")
        }
    }

    private companion object {
        const val ARABIC_MODEL_BYTES = 1_432_056L
        const val ENGLISH_MODEL_BYTES = 4_113_088L
    }
}
