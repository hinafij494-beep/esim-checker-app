package com.esimfreeglobal.checker

import android.content.Context
import android.content.Intent
import android.telephony.euicc.EuiccManager

/**
 * الفحص الحقيقي من نظام الموبايل نفسه.
 *
 * ملاحظة مهمة وصريحة: دالة EuiccManager.getDownloadableSubscriptionMetadata
 * مخفية (@SystemApi) ومش موجودة في الـ SDK العام — يعني مفيش أي تطبيق
 * عادي يقدر يستدعيها أو يقرأ حكم النظام أوتوماتيك. ودالة
 * downloadSubscription() المباشرة محتاجة صلاحية WRITE_EMBEDDED_SUBSCRIPTIONS
 * أو صلاحيات شركة اتصالات — تطبيق عادي ميقدرش ياخدها.
 *
 * لينك الـ Universal Link (esimsetup.android.com) كان بيفتح كروم على
 * موبايلات زي سامسونج لأن النظام مش بيلتقط اللينك — فالطريق المضمون
 * لتطبيق عادي هو شاشة إدارة الـ eSIM بتاعة النظام نفسها
 * (ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS — الطريق الرسمي الموثق
 * للتطبيقات اللي مش LPA): المستخدم بيدوس "إضافة eSIM" وبيلصق الكود
 * اللي نسخه من التطبيق، والنظام بيقول سليم ولا مستخدم، وبيلغي من
 * غير ما يثبّت حاجة — وبعدين بيعلّم النتيجة بضغطة واحدة في التطبيق.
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
     * يفتح شاشة إدارة الـ eSIM بتاعة النظام — من غير أي متصفح.
     * @return false لو مقدرناش نفتح الشاشة أصلاً.
     */
    fun openSystemCheck(context: Context, code: EsimCode): Boolean {
        return try {
            val intent = Intent(EuiccManager.ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}
