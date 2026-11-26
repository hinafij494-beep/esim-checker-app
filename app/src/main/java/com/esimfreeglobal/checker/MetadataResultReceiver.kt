package com.esimfreeglobal.checker

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.euicc.EuiccManager

/**
 * بيستقبل نتيجة فحص النظام (getDownloadableSubscriptionMetadata) ويسجلها
 * في التخزين على طول — فالكود بيتنقل لوحده لقايمة الشغالة أو البايظة
 * من غير أي تعليم يدوي.
 *
 * أكواد النتيجة (EuiccManager):
 * - EMBEDDED_SUBSCRIPTION_RESULT_OK (0) أو Activity.RESULT_OK: الباقة موجودة — شغالة.
 * - EMBEDDED_SUBSCRIPTION_RESULT_RESOLVABLE_ERROR (1): النظام محتاج تأكيد
 *   من المستخدم — نرجع للـ fallback (حوار النظام + تعليم يدوي).
 * - غير كده: خطأ — الباقة مرفوضة (في الغالب مستخدمة بالفعل على جهاز تاني).
 */
class MetadataResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val codeId = intent.getStringExtra(EsimSystemChecker.EXTRA_CODE_ID) ?: return
        val store = CodeStore(context)
        val all = store.loadAll()
        val code = all.firstOrNull { it.id == codeId } ?: return

        val detailed = try {
            intent.getIntExtra(EuiccManager.EXTRA_EMBEDDED_SUBSCRIPTION_DETAILED_CODE, 0)
        } catch (e: Exception) {
            0
        }

        when (resultCode) {
            Activity.RESULT_OK, EuiccManager.EMBEDDED_SUBSCRIPTION_RESULT_OK -> {
                code.status = CodeStatus.WORKING
                code.reason = context.getString(R.string.reason_working)
                code.manualFallback = false
            }
            EuiccManager.EMBEDDED_SUBSCRIPTION_RESULT_RESOLVABLE_ERROR -> {
                // النظام محتاج تأكيد من المستخدم — fallback يدوي
                code.status = CodeStatus.NOT_CHECKED
                code.manualFallback = true
                code.reason = context.getString(R.string.reason_pending_manual)
            }
            else -> {
                // بعد ما الكود عدّى الفحص الأولي (صيغة سليمة + السيرفر بيرد)،
                // رفض النظام للبيانات معناه إن الباقة مش متاحة — في الغالب
                // مستخدمة بالفعل على جهاز تاني.
                code.status = CodeStatus.BROKEN
                code.manualFallback = false
                code.reason = if (detailed != 0) {
                    context.getString(R.string.reason_likely_used) +
                        " (" + context.getString(R.string.reason_detail_code, detailed) + ")"
                } else {
                    context.getString(R.string.reason_likely_used)
                }
            }
        }

        store.update(code)
        MetadataEvents.notify(codeId, resultCode)
    }
}

/** وسيط بسيط: الـ Receiver يبلّغ الواجهة إن نتيجة وصلت. */
object MetadataEvents {
    var listener: ((codeId: String, resultCode: Int) -> Unit)? = null

    fun notify(codeId: String, resultCode: Int) {
        listener?.invoke(codeId, resultCode)
    }
}
