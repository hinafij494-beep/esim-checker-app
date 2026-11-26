package com.esimfreeglobal.checker

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * الفحص الأولي — بيشتغل في الخلفية (WorkManager) من غير ما المستخدم يعمل حاجة:
 * تحقق من الصيغة + كشف المكرر + هل سيرفر SM-DP+ بيرد ولا لأ.
 *
 * اللي يعدّي الفحص الأولي بيفضل "لسه ما اتفحصتش من الموبايل" لحد ما
 * فحص النظام الحقيقي (EuiccManager) يقول كلمته في الواجهة.
 */
class PreCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : Worker(appContext, params) {

    companion object {
        const val KEY_IDS = "ids" // StringArray: معرّفات الأكواد اللي تتفحص
    }

    override fun doWork(): Result {
        val store = CodeStore(applicationContext)
        val ids = inputData.getStringArray(KEY_IDS)?.toSet() ?: return Result.success()
        if (ids.isEmpty()) return Result.success()

        val all = store.loadAll()

        var changed = false
        for (code in all) {
            if (code.id !in ids) continue
            if (code.status != CodeStatus.NOT_CHECKED) continue

            // 1) الصيغة — الكود اتحلل أصلاً وقت الإضافة، بس نأكد تاني
            val parsed = LpaParser.parse(code.raw)
            if (parsed == null) {
                code.status = CodeStatus.BROKEN
                code.reason = applicationContext.getString(R.string.reason_bad_format)
                changed = true
                continue
            }

            // 2) المكرر — نفس النص ظهر قبل كده (في الدفعة أو في السجل)
            val normalized = LpaParser.normalize(code.raw)
            val occurrences = all.count { LpaParser.normalize(it.raw) == normalized }
            if (occurrences > 1) {
                // أول واحد يفضل، والباقي مكرر
                val first = all.first { LpaParser.normalize(it.raw) == normalized }
                if (first.id != code.id) {
                    code.status = CodeStatus.BROKEN
                    code.reason = applicationContext.getString(R.string.reason_duplicate)
                    changed = true
                    continue
                }
            }

            // 3) السيرفر — محاولة HTTPS سريعة؛ أي رد HTTP يعني السيرفر حي.
            // مهم: فشل المحاولة مش حكم على الكود — سيرفرات SM-DP+
            // أغلبها مبتردش على طلب GET عادي (بتستنى طلبات بروتوكول
            // الـ RSP على مسار معين)، فالكود السليم كان بيتعلم "بايظ"
            // غلط. الحكم الحقيقي بييجي من حوار النظام بس، فالكود
            // بيفضل مستني فحص النظام حتى لو المحاولة فشلت.
            val smdp = parsed.first
            if (!smdp.isNullOrBlank() && !isServerReachable(smdp)) {
                code.reason = applicationContext.getString(R.string.reason_server_unverified)
            } else {
                code.reason = applicationContext.getString(R.string.reason_pending)
            }
            changed = true
        }

        if (changed) store.saveAll(all)
        return Result.success()
    }

    private fun isServerReachable(host: String): Boolean {
        return try {
            val url = URL("https://$host/")
            val conn = url.openConnection() as HttpsURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.requestMethod = "GET"
            conn.instanceFollowRedirects = true
            // أي رد HTTP (حتى 404/405) يعني السيرفر موجود وبيرد
            conn.responseCode
            conn.disconnect()
            true
        } catch (e: Exception) {
            // المحاولة فشلت — جرّب الـ DNS: لو الدومين بيتحل يبقى
            // السيرفر موجود، والمشكلة في البروتوكول مش في الكود.
            try {
                java.net.InetAddress.getByName(host)
                true
            } catch (e2: Exception) {
                false
            }
        }
    }
}
