package com.example.workspace

import java.util.Locale

data class BookIdentityInput(
    val gradeKey: String,
    val editionKey: String,
    val subjectKey: String,
    val componentKey: String? = null,
    val partKey: String = "P01",
    val customTitle: String = "",
    val expectedSourceSha256: String? = null
) {
    fun normalized(): BookIdentityInput = copy(
        gradeKey = WorkspacePathContract.normalizeKey(gradeKey),
        editionKey = WorkspacePathContract.normalizeKey(editionKey),
        subjectKey = WorkspacePathContract.normalizeKey(subjectKey),
        componentKey = componentKey?.trim()?.takeIf { it.isNotEmpty() }?.let(WorkspacePathContract::normalizeKey),
        partKey = WorkspacePathContract.normalizeKey(partKey),
        customTitle = customTitle.trim(),
        expectedSourceSha256 = expectedSourceSha256?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
    )
}

data class GradeOption(val key: String, val labelAr: String)
data class PartOption(val key: String, val labelAr: String)
data class SubjectSeed(val key: String, val nameAr: String, val sortOrder: Int)
data class ComponentSeed(val key: String, val nameAr: String, val sortOrder: Int)

object BookMetadataMapper {
    val gradeOptions: List<GradeOption> = (1..12).map { num ->
        val padded = num.toString().padStart(2, '0')
        GradeOption(key = "G$padded", labelAr = "الصف $num (G$padded)")
    }

    val partOptions: List<PartOption> = listOf(
        PartOption("P01", "الجزء الأول (P01)"),
        PartOption("P02", "الجزء الثاني (P02)"),
        PartOption("BOTH", "الكتاب الكامل / الجزآن (BOTH)")
    )

    val defaultSubjects: List<SubjectSeed> = listOf(
        SubjectSeed("ARAB", "اللغة العربية", 1),
        SubjectSeed("ISL", "التربية الإسلامية", 2),
        SubjectSeed("QUR", "القرآن الكريم وعلومه", 3),
        SubjectSeed("MATH", "الرياضيات", 4),
        SubjectSeed("SOC", "الدراسات الاجتماعية", 5),
        SubjectSeed("ENG", "اللغة الإنجليزية", 6),
        SubjectSeed("COMP", "الحاسوب وتقنية المعلومات", 7),
        SubjectSeed("BIO", "الأحياء", 8),
        SubjectSeed("CHEM", "الكيمياء", 9),
        SubjectSeed("PHYS", "الفيزياء", 10),
        SubjectSeed("SCI", "العلوم", 11)
    )

    // Components are completely optional and extensible via Room without hardcoded subject restrictions
    val defaultComponents: List<ComponentSeed> = listOf(
        ComponentSeed("GEO", "الجغرافيا", 1),
        ComponentSeed("HIST", "التاريخ", 2),
        ComponentSeed("TARBIA", "التربية الوطنية", 3),
        ComponentSeed("COURSE", "كتاب الطالب (Course)", 4),
        ComponentSeed("WORKBOOK", "كتاب التدريبات (Workbook)", 5),
        ComponentSeed("GRAMMAR", "النحو والقواعد", 6),
        ComponentSeed("READING", "القراءة والنصوص", 7)
    )

    fun defaultDisplayTitle(input: BookIdentityInput, subjectNameAr: String?, componentNameAr: String?): String {
        val norm = input.normalized()
        if (norm.customTitle.isNotBlank()) return norm.customTitle
        val subjectLabel = subjectNameAr ?: norm.subjectKey
        val componentLabel = componentNameAr?.let { " - $it" } ?: norm.componentKey?.let { " - $it" }.orEmpty()
        return "$subjectLabel$componentLabel (${norm.gradeKey} • ${norm.partKey} • ${norm.editionKey})"
    }
}

data class ParsedWorkspacePath(
    val gradeKey: String,
    val editionKey: String,
    val subjectKey: String,
    val componentKey: String?,
    val partKey: String
)

object WorkspacePathContract {
    private val gradeRegex = Regex("^G(0[1-9]|1[0-2])$")
    private val editionRegex = Regex("^20[0-9]{2}$")
    private val keyRegex = Regex("^[A-Z][A-Z0-9_]{1,23}$")
    private val partRegex = Regex("^(P[0-9]{2}|BOTH)$")
    private val sha256Regex = Regex("^[0-9a-f]{64}$")

    fun normalizeKey(raw: String): String = raw.trim().uppercase(Locale.ROOT).replace(' ', '_')

    fun isValidGradeKey(key: String): Boolean = gradeRegex.matches(normalizeKey(key))

    fun isValidEditionKey(key: String): Boolean = editionRegex.matches(normalizeKey(key))

    fun isValidCatalogKey(key: String): Boolean = keyRegex.matches(normalizeKey(key))

    fun isValidPartKey(key: String): Boolean = partRegex.matches(normalizeKey(key))

    fun isValidSha256Hex(hash: String): Boolean = sha256Regex.matches(hash.trim().lowercase(Locale.ROOT))

    fun buildPath(input: BookIdentityInput): String {
        val norm = input.normalized()
        return if (norm.componentKey == null) {
            "${norm.gradeKey}/${norm.editionKey}/${norm.subjectKey}/${norm.partKey}"
        } else {
            "${norm.gradeKey}/${norm.editionKey}/${norm.subjectKey}/${norm.componentKey}/${norm.partKey}"
        }
    }

    fun parsePath(path: String): ParsedWorkspacePath? {
        val segments = path.trim().split('/').filter { it.isNotEmpty() }
        return when (segments.size) {
            4 -> ParsedWorkspacePath(
                gradeKey = normalizeKey(segments[0]),
                editionKey = normalizeKey(segments[1]),
                subjectKey = normalizeKey(segments[2]),
                componentKey = null,
                partKey = normalizeKey(segments[3])
            )
            5 -> ParsedWorkspacePath(
                gradeKey = normalizeKey(segments[0]),
                editionKey = normalizeKey(segments[1]),
                subjectKey = normalizeKey(segments[2]),
                componentKey = normalizeKey(segments[3]),
                partKey = normalizeKey(segments[4])
            )
            else -> null
        }
    }

    /**
     * Validates book identity without hardcoded subject-to-component coupling.
     * componentKey is optional for every subject; when provided, it only needs to exist and be active in the Room catalog.
     */
    fun validateBookIdentity(
        input: BookIdentityInput,
        activeSubjectKeys: Set<String>,
        activeComponentKeys: Set<String>
    ): List<String> {
        val norm = input.normalized()
        val errors = mutableListOf<String>()

        if (!isValidGradeKey(norm.gradeKey)) {
            errors.add("رمز الصف غير صالح (المتوقع G01..G12).")
        }
        if (!isValidEditionKey(norm.editionKey)) {
            errors.add("سنة الطبعة غير صالحة (المتوقع 4 أرقام مثل 2026).")
        }
        if (!isValidCatalogKey(norm.subjectKey)) {
            errors.add("رمز المادة غير صالح.")
        } else if (norm.subjectKey !in activeSubjectKeys) {
            errors.add("المادة (${norm.subjectKey}) غير مسجلة أو غير مفعّلة في الكتالوج.")
        }

        val component = norm.componentKey
        if (component != null) {
            if (!isValidCatalogKey(component)) {
                errors.add("رمز القسم غير صالح.")
            } else if (component !in activeComponentKeys) {
                errors.add("القسم ($component) غير موجود أو غير مفعّل في الكتالوج.")
            }
        }

        if (!isValidPartKey(norm.partKey)) {
            errors.add("رمز الجزء غير صالح (المتوقع P01 أو P02 أو BOTH).")
        }

        norm.expectedSourceSha256?.let { sha ->
            if (!isValidSha256Hex(sha)) {
                errors.add("بصمة SHA-256 المتوقعة غير صالحة (يجب أن تكون 64 حرفاً ست عشرياً).")
            }
        }
        return errors
    }

    fun isValidBookIdentity(
        input: BookIdentityInput,
        activeSubjectKeys: Set<String>,
        activeComponentKeys: Set<String>
    ): Boolean = validateBookIdentity(input, activeSubjectKeys, activeComponentKeys).isEmpty()
}

/**
 * Lesson draft separating workspace image numbers (1..N matching N.png = PDF page N+1)
 * from the book's printed page numbers.
 */
data class BookIndexLessonDraft(
    val id: String,
    val title: String,
    val startImagePage: Int,
    val endImagePage: Int,
    val printedStartPage: Int? = null,
    val printedEndPage: Int? = null
)

data class BookIndexUnitDraft(
    val id: String,
    val title: String,
    val lessons: List<BookIndexLessonDraft>
)

/**
 * Validation rules here apply ONLY to approving an index draft and linking lesson images.
 * Book registration itself never requires units, lessons, or index confirmation.
 * Image numbers follow 1..totalImagePages where N.png maps to PDF page N + 1 (cover.png is excluded).
 */
data class BookIndexIntakeDraft(
    val workspacePath: String,
    val totalImagePages: Int,
    val selectedIndexImagePages: List<Int>,
    val units: List<BookIndexUnitDraft>,
    val isUserReviewed: Boolean = false
) {
    fun validationErrors(): List<String> {
        val errors = mutableListOf<String>()
        if (selectedIndexImagePages.isEmpty()) {
            errors.add("يجب اختيار صورة فهرس واحدة على الأقل.")
        } else if (selectedIndexImagePages.any { it <= 0 }) {
            errors.add("لا يمكن تضمين صورة الغلاف (cover.png) ضمن صفحات الفهرس؛ يبدأ الترقيم من الصورة 1.")
        }
        if (totalImagePages <= 0) {
            errors.add("لا توجد صور صفحات محتوى (1.png..N.png) في مساحة الكتاب.")
        }
        if (units.isEmpty()) {
            errors.add("يجب وجود وحدة واحدة على الأقل لاعتماد الفهرس.")
        }
        units.forEachIndexed { unitIdx, unit ->
            val unitLabel = unit.title.ifBlank { "الوحدة ${unitIdx + 1}" }
            if (unit.title.isBlank()) {
                errors.add("عنوان الوحدة رقم ${unitIdx + 1} فارغ.")
            }
            if (unit.lessons.isEmpty()) {
                errors.add("«$unitLabel» لا تحتوي على أي درس.")
            }
            unit.lessons.forEachIndexed { lessonIdx, lesson ->
                val lessonLabel = lesson.title.ifBlank { "الدرس ${lessonIdx + 1} في $unitLabel" }
                if (lesson.title.isBlank()) {
                    errors.add("عنوان الدرس رقم ${lessonIdx + 1} في «$unitLabel» فارغ.")
                }
                if (lesson.startImagePage <= 0 || lesson.endImagePage <= 0) {
                    errors.add("لا يمكن تضمين الغلاف (cover.png) في نطاق صور «$lessonLabel»؛ يبدأ الترقيم من 1.")
                } else if (lesson.startImagePage > totalImagePages || lesson.endImagePage > totalImagePages || lesson.startImagePage > lesson.endImagePage) {
                    errors.add(
                        "نطاق صور «$lessonLabel» (${lesson.startImagePage}-${lesson.endImagePage}) خارج تسلسل صور الكتاب (1..$totalImagePages)."
                    )
                }
                if (lesson.printedStartPage != null && lesson.printedStartPage < 1) {
                    errors.add("رقم الصفحة المطبوعة الأول لـ «$lessonLabel» يجب أن يكون 1 على الأقل.")
                }
                if (lesson.printedEndPage != null && lesson.printedEndPage < 1) {
                    errors.add("رقم الصفحة المطبوعة الأخير لـ «$lessonLabel» يجب أن يكون 1 على الأقل.")
                }
                if (lesson.printedStartPage != null && lesson.printedEndPage != null &&
                    lesson.printedStartPage > lesson.printedEndPage
                ) {
                    errors.add("نطاق الصفحات المطبوعة لـ «$lessonLabel» غير متسق (${lesson.printedStartPage}-${lesson.printedEndPage}).")
                }
            }
        }
        if (!isUserReviewed) {
            errors.add("يرجى تأكيد مراجعة المسودة قبل اعتماد الفهرس.")
        }
        return errors
    }

    fun isValidForApproval(): Boolean = validationErrors().isEmpty()
}
