import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.aibooks.rmqvkp"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}


// Tesseract OCR language data is embedded in the APK as generated assets.
// Downloads are pinned to an immutable upstream Git commit and verified using Git blob SHA-1.
val tesseractAssetsDir = layout.buildDirectory.dir("generated/tesseractAssets")
val tesseractModels = listOf(
  Triple(
    "ara.traineddata",
    1_432_056L,
    "c8d129c67821c1592cac46836686b057ecc203dc"
  ),
  Triple(
    "eng.traineddata",
    4_113_088L,
    "bbef4675053b5b468cdb477053e28b1c698ba08e"
  )
)
val tesseractModelCommit = "65727574dfcd264acbb0c3e07860e4e9e9b22185"

val downloadTesseractModels by tasks.registering {
  val generatedAssets = tesseractAssetsDir.get().asFile
  inputs.property("tesseractModelCommit", tesseractModelCommit)
  inputs.property(
    "tesseractModelChecksums",
    tesseractModels.joinToString(";") { (name, size, sha) -> "$name:$size:$sha" }
  )
  outputs.dir(generatedAssets)

  doLast {
    val tessdataDir = generatedAssets.resolve("tessdata")
    check(tessdataDir.mkdirs() || tessdataDir.isDirectory) {
      "Unable to create generated Tesseract tessdata directory: $tessdataDir"
    }

    fun gitBlobSha1(file: java.io.File): String {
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

    tesseractModels.forEach { (fileName, expectedSize, expectedGitSha) ->
      val target = tessdataDir.resolve(fileName)
      if (target.isFile && target.length() == expectedSize && gitBlobSha1(target) == expectedGitSha) {
        logger.lifecycle("Verified bundled OCR model: $fileName")
      } else {
        val url = URI(
          "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$tesseractModelCommit/$fileName"
        ).toURL()
        val temporary = tessdataDir.resolve("$fileName.download")
        val connection = (url.openConnection() as HttpURLConnection).apply {
          connectTimeout = 30_000
          readTimeout = 120_000
        }
        try {
          val responseCode = connection.responseCode
          check(responseCode in 200..299) {
            "HTTP $responseCode while downloading OCR model $fileName"
          }
          connection.inputStream.use { input ->
            temporary.outputStream().use { output -> input.copyTo(output) }
          }
        } finally {
          connection.disconnect()
        }
        check(temporary.length() == expectedSize) {
          "Unexpected size for $fileName: ${temporary.length()} bytes"
        }
        check(gitBlobSha1(temporary) == expectedGitSha) {
          "Integrity check failed for OCR model $fileName"
        }
        check(temporary.renameTo(target)) {
          "Unable to install verified OCR model $fileName"
        }
        logger.lifecycle("Downloaded and verified OCR model: $fileName")
      }
    }

    // Apache-2.0 requires redistributing a copy of the model license with the app.
    val licenseTarget = generatedAssets.resolve("OCR_MODEL_LICENSE.txt")
    val expectedLicenseSize = 11_358L
    val expectedLicenseGitSha = "d645695673349e3947e8e5ae42332d0ac3164cd7"
    if (!(licenseTarget.isFile && licenseTarget.length() == expectedLicenseSize &&
          gitBlobSha1(licenseTarget) == expectedLicenseGitSha)) {
      val licenseUrl = URI(
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$tesseractModelCommit/LICENSE"
      ).toURL()
      val temporaryLicense = generatedAssets.resolve("OCR_MODEL_LICENSE.txt.download")
      val connection = (licenseUrl.openConnection() as HttpURLConnection).apply {
        connectTimeout = 30_000
        readTimeout = 120_000
      }
      try {
        val responseCode = connection.responseCode
        check(responseCode in 200..299) {
          "HTTP $responseCode while downloading OCR model license"
        }
        connection.inputStream.use { input ->
          temporaryLicense.outputStream().use { output -> input.copyTo(output) }
        }
      } finally {
        connection.disconnect()
      }
      check(temporaryLicense.length() == expectedLicenseSize &&
        gitBlobSha1(temporaryLicense) == expectedLicenseGitSha) {
        "OCR model license integrity check failed"
      }
      check(temporaryLicense.renameTo(licenseTarget)) {
        "Unable to install OCR model license"
      }
    }
  }
}

android.sourceSets.getByName("main").assets.directories.add(tesseractAssetsDir.get().asFile.absolutePath)
tasks.named("preBuild").configure { dependsOn(downloadTesseractModels) }

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
    // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.documentfile)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  // Uncomment to use Firestore:

  // Sign-In via Credential Manager:
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  implementation(libs.pdfbox.android)
  implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
