package com.esimfreeglobal.checker

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * تخزين الأكواد على الجهاز بس — ملف JSON داخلي.
 * مفيش أي كود بيطلع من الموبايل.
 */
class CodeStore(context: Context) {

    private val file: File = File(context.filesDir, "codes.json")
    private val lock = Any()

    fun loadAll(): MutableList<EsimCode> = synchronized(lock) {
        if (!file.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(file.readText())
            val out = mutableListOf<EsimCode>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out += EsimCode(
                    id = o.optString("id"),
                    raw = o.optString("raw"),
                    smdp = o.optString("smdp").takeIf { it.isNotEmpty() },
                    activationCode = o.optString("activationCode").takeIf { it.isNotEmpty() },
                    status = runCatching { CodeStatus.valueOf(o.optString("status")) }
                        .getOrDefault(CodeStatus.NOT_CHECKED),
                    reason = o.optString("reason"),
                    manualFallback = o.optBoolean("manualFallback", false),
                    addedAt = o.optLong("addedAt", 0L)
                )
            }
            out
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun saveAll(codes: List<EsimCode>) = synchronized(lock) {
        val arr = JSONArray()
        for (c in codes) {
            val o = JSONObject()
            o.put("id", c.id)
            o.put("raw", c.raw)
            o.put("smdp", c.smdp ?: "")
            o.put("activationCode", c.activationCode ?: "")
            o.put("status", c.status.name)
            o.put("reason", c.reason)
            o.put("manualFallback", c.manualFallback)
            o.put("addedAt", c.addedAt)
            arr.put(o)
        }
        file.writeText(arr.toString())
    }

    fun addAll(newCodes: List<EsimCode>) {
        val all = loadAll()
        all.addAll(newCodes)
        saveAll(all)
    }

    fun update(code: EsimCode) {
        val all = loadAll()
        val idx = all.indexOfFirst { it.id == code.id }
        if (idx >= 0) {
            all[idx] = code
            saveAll(all)
        }
    }

    fun delete(id: String) {
        val all = loadAll()
        all.removeAll { it.id == id }
        saveAll(all)
    }

    fun clearAll() {
        synchronized(lock) {
            if (file.exists()) file.delete()
        }
    }
}
