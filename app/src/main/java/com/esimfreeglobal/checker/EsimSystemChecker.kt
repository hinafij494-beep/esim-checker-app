package com.esimfreeglobal.checker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.telephony.euicc.DownloadableSubscription
import android.telephony.euicc.EuiccManager

/**
 * الفحص الحقيقي من نظام الموبايل نفسه.
 *
 * بيستخدم EuiccManager.getDownloadableSubscriptionMetadata — فحص بيانات بس
 * (Metadata ONLY)، من غير أي تحميل للباقة.
 *
 * ⚠️ فحص بس — ممنوع تماماً استدعاء downloadSubscription هنا، لأن ده بيثبّت
 * الباقة على الشريحة. التطبيق ده للفحص بس، مش للتثبيت.
 *
 * النتيجة بتوصل عن طريق MetadataResultReceiver (PendingIntent)، وهناك
 * بتتسجل في التخزين وبتتبعت للواجهة — فالكود بيتنقل لوحده للقايمة الصح
 * من غير أي تعليم يدوي.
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
     * يبدأ فحص كود واحد. النتيجة هتوصل لـ MetadataResultReceiver.
     * @return false لو مقدرناش نبدأ الفحص أصلاً (مفيش eUICC / الكود ناقص السيرفر).
     */
    fun startMetadataCheck(context: Context, code: EsimCode): Boolean {
        val lpa = code.lpaString() ?: return false
        return try {
            val em = context.getSystemService(EuiccManager::class.java) ?: return false
            if (!em.isEnabled) return false
            val subscription = DownloadableSubscription.forActivationCode(lpa)
            val intent = Intent(context, MetadataResultReceiver::class.java).apply {
                action = ACTION_METADATA_RESULT
                putExtra(EXTRA_CODE_ID, code.id)
            }
            val pending = PendingIntent.getBroadcast(
                context,
                code.id.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            em.getDownloadableSubscriptionMetadata(subscription, pending)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** لينك فحص النظام (fallback) — بيفتح حوار "إضافة eSIM" بتاع النظام. */
    fun systemCheckLink(code: EsimCode): String? {
        val lpa = code.lpaString() ?: return null
        val encoded = java.net.URLEncoder.encode(lpa, "UTF-8")
        return "https://esimsetup.android.com/esi?carddata=$encoded"
    }
}
