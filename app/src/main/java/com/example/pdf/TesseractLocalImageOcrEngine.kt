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
import java.security.MessageDigest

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

        copyBundledModel(
            context, tessdataDir, "ara.traineddata",
            ARABIC_MODEL_BYTES, ARABIC_MODEL_GIT_BLOB_SHA1
        )
        copyBundledModel(
            context, tessdataDir, "eng.traineddata",
            ENGLISH_MODEL_BYTES, ENGLISH_MODEL_GIT_BLOB_SHA1
        )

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
        expectedBytes: Long,
        expectedGitBlobSha1: String
    ) {
        val destination = File(destinationDirectory, fileName)
        if (destination.isFile &&
            destination.length() == expectedBytes &&
            gitBlobSha1(destination) == expectedGitBlobSha1
        ) {
            return
        }

        val temporary = File(destinationDirectory, "$fileName.tmp")
        try {
            context.assets.open("tessdata/$fileName").use { input ->
                temporary.outputStream().use { output -> input.copyTo(output) }
            }
            if (temporary.length() != expectedBytes ||
                gitBlobSha1(temporary) != expectedGitBlobSha1
            ) {
                throw IOException("ملف نموذج OCR تالف أو غير مكتمل: $fileName")
            }
            if (destination.exists() && !destination.delete()) {
                throw IOException("تعذر استبدال نموذج OCR: $fileName")
            }
            if (!temporary.renameTo(destination)) {
                throw IOException("تعذر تثبيت نموذج OCR: $fileName")
            }
        } catch (error: Exception) {
            temporary.delete()
            throw error
        }
    }

    private fun gitBlobSha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${file.length()}\u0000".toByteArray(Charsets.UTF_8))
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private companion object {
        const val ARABIC_MODEL_BYTES = 1_432_056L
        const val ENGLISH_MODEL_BYTES = 4_113_088L
        const val ARABIC_MODEL_GIT_BLOB_SHA1 = "c8d129c67821c1592cac46836686b057ecc203dc"
        const val ENGLISH_MODEL_GIT_BLOB_SHA1 = "bbef4675053b5b468cdb477053e28b1c698ba08e"
    }
}
