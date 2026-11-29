# Local Arabic and English OCR

The Android app uses Tesseract 5 through Tesseract4Android for on-device OCR of images and scanned PDF pages. Arabic (`ara`) and English (`eng`) LSTM models are packaged as APK assets. The app copies them into its private files directory on first OCR use. Recognition does not require Firebase, cloud APIs, or runtime network access.

The Gradle `preBuild` task retrieves the two upstream model files and their Apache-2.0 license from the immutable `tessdata_fast` commit `65727574dfcd264acbb0c3e07860e4e9e9b22185`, then verifies their Git blob SHA-1 and exact byte sizes before adding them to the APK assets. A clean build therefore needs internet access to retrieve the pinned assets; OCR after installation works offline.

Digital PDFs continue to use PDFBox text extraction. Pages without an embedded text layer are rendered locally and passed to the Arabic-English OCR engine. Image OCR uses the same engine. OCR accuracy depends on scan quality, resolution, orientation, font size, and page layout. Diacritic recovery is not guaranteed.

Tesseract4Android and the bundled language models are third-party components. See the dependency's bundled third-party notices and the generated `OCR_MODEL_LICENSE.txt` APK asset for license information.
