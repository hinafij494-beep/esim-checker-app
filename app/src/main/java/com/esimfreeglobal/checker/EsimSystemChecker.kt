package com.esimfreeglobal.checker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.euicc.EuiccManager

/**
 * الفحص الحقيقي من نظام الموبايل نفسه.
 *
 * ملاحظة مهمة وصريحة: دالة EuiccManager.getDownloadableSubscriptionMetadata
 * مخفية (@SystemApi) ومش موجودة في الـ SDK العام — يعني مفيش أي تطبيق
 * عادي يقدر يستدعيها أو يقرأ حكم النظام أوتوماتيك. الحكم بيظهر بس
 * في حوار "إضافة eSIM" بتاع النظام نفسه.
 *
 * اللي التطبيق بيعمله: بيفتح حوار النظام للكود (من غير أي تثبيت —
 * المستخدم بيلغي من الحوار لو الكود سليم)، والمستخدم بيعلّم النتيجة
 * بضغطة واحدة (شغالة / بايظة) فالكود بيتنقل لوحده للقايمة الصح.
 * الفحص الأولي (صيغة + مكرر + سيرفر) بيشتغل أوتوماتيك في الخلفية.
 */
object EsimSystemChecker {

    const val ACTION_METADATA_RESULT = "com.esimfreeglobal.checker.METADATA_RESULT"
    const val EXTRA_CODE_ID = "code_id"

    /** هل الموبايل ده فيه eSIM وفحص النظام متاح؟ */
    fun isAvailable(context: Context): Boolean {
        return try {
            val em = context.getSystemService(EuiccManager::class.java) ?: return false
            em.isEnabled
        } catch (e: Exception) {
            false
        }
    }

    /**
     * يفتح حوار "إضافة eSIM" بتاع النظام لكود واحد — من غير أي تثبيت.
     * لو الكود سليم الحوار بيعرض الإضافة والمستخدم بيلغي؛
     * ولو مستخدم بالفعل الحوار نفسه بيقول كده.
     * @return false لو مقدرناش نفتح الحوار أصلاً (الكود ناقص السيرفر).
     */
    fun openSystemCheck(context: Context, code: EsimCode): Boolean {
        val link = systemCheckLink(code) ?: return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * لينك فحص النظام — بيفتح حوار "إضافة eSIM" بتاع النظام.
     * الصيغة الرسمية (Universal Link): المسار لازم يكون
     * /esim_qrcode_provisioning والـ LPA زي ما هو من غير ترميز —
     * المسار القديم /esi مش موجود على سيرفر جوجل أصلاً (404).
     */
    fun systemCheckLink(code: EsimCode): String? {
        val lpa = code.lpaString() ?: return null
        return "https://esimsetup.android.com/esim_qrcode_provisioning?carddata=$lpa"
    }
}
