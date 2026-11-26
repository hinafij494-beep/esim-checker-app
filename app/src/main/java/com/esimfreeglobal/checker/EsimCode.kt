package com.esimfreeglobal.checker

import java.util.UUID

/** حالة الكود في القوائم. */
enum class CodeStatus {
    /** لسه ما اتفحصش من النظام. */
    NOT_CHECKED,

    /** شغال — السيرفر رد والباقة موجودة وتنفع تتثبت. */
    WORKING,

    /** بايظ — صيغة غلط / مكرر / السيرفر مش بيرد / مستخدمة بالفعل. */
    BROKEN
}

/**
 * كود تفعيل eSIM واحد.
 *
 * @param raw النص الأصلي زي ما اتلصق أو اتفك من الـ QR.
 * @param smdp عنوان سيرفر SM-DP+ (ممكن يكون null للكود العريان).
 * @param activationCode كود التفعيل نفسه.
 */
data class EsimCode(
    val id: String = UUID.randomUUID().toString(),
    val raw: String,
    val smdp: String? = null,
    val activationCode: String? = null,
    var status: CodeStatus = CodeStatus.NOT_CHECKED,
    var reason: String = "",
    /** true لو فحص النظام طلب تأكيد يدوي — نعرض زراري التعليم اليدوي. */
    var manualFallback: Boolean = false,
    val addedAt: Long = System.currentTimeMillis()
) {
    /** نص LPA الكامل اللي النظام بيفهمه (LPA:1$سيرفر$كود). */
    fun lpaString(): String? {
        if (smdp.isNullOrBlank() || activationCode.isNullOrBlank()) return null
        return "LPA:1\$$smdp\$$activationCode"
    }

    /** اسم الشركة من الدومين — للعرض بس. */
    fun providerName(): String? {
        val host = smdp ?: return null
        var name = host
            .removePrefix("smdp.")
            .removePrefix("smdpplus.")
            .removePrefix("smdp-plus.")
            .removePrefix("lpa.")
        val parts = name.split(".")
        if (parts.size >= 2) name = parts[parts.size - 2]
        return name.replaceFirstChar { it.uppercaseChar() }
    }
}

/** نتيجة تحليل نص خام لكود eSIM. */
object LpaParser {

    private val CODE_CHARS = Regex("^[A-Za-z0-9\\-]{4,64}$")

    /**
     * يحلل النص ويرجع (السيرفر، كود التفعيل) أو null لو الصيغة غلط.
     * يقبل: LPA:1$سيرفر$كود ، 1$سيرفر$كود ، أو كود تفعيل عريان.
     */
    fun parse(rawInput: String): Pair<String?, String?>? {
        val raw = rawInput.trim().replace("\\s".toRegex(), "")
        if (raw.isEmpty()) return null

        val body = when {
            raw.startsWith("LPA:1\$", ignoreCase = true) -> raw.substring(6)
            raw.startsWith("1\$") -> raw.substring(2)
            else -> {
                // كود عريان — من غير سيرفر
                return if (CODE_CHARS.matches(raw)) Pair(null, raw) else null
            }
        }

        val parts = body.split("$")
        if (parts.size < 2) return null
        val smdp = parts[0]
        val code = parts[1]
        if (smdp.isBlank() || !smdp.contains(".")) return null
        if (!CODE_CHARS.matches(code)) return null
        return Pair(smdp, code)
    }

    /** التطبيع للمقارنة (كشف المكرر): شيل المسافات ووحّد حالة LPA. */
    fun normalize(rawInput: String): String =
        rawInput.trim().replace("\\s".toRegex(), "")
}
