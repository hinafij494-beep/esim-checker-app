package com.esimfreeglobal.checker

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.esimfreeglobal.checker.databinding.ActivityMainBinding
import java.io.File
import java.util.ArrayDeque

/**
 * الشاشة الرئيسية — فاحص أكواد eSIM (فحص بس، مفيش تثبيت).
 *
 * التدفق:
 * 1) المستخدم يضيف أكواد (صور QR / كاميرا / لصق / ملف نصي).
 * 2) الفحص الأولي بيشتغل أوتوماتيك في الخلفية (WorkManager): صيغة + مكرر + سيرفر.
 * 3) فحص النظام الحقيقي (EuiccManager metadata) بيشتغل في الواجهة — كود ورا كود —
 *    والنتيجة بتتسجل لوحدها في القوائم من غير أي تعليم يدوي.
 */
class MainActivity : AppCompatActivity(), CodeAdapter.Callbacks {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: CodeStore
    private lateinit var adapter: CodeAdapter

    private var systemCheckAvailable: Boolean = false
    private var autoStartSystemAfterPrecheck: Boolean = false

    // طابور فحص النظام (كود ورا كود — النظام بيفرض حوار لكل كود)
    private val systemQueue: ArrayDeque<String> = ArrayDeque()
    private var currentCheckingId: String? = null

    private var preCheckLiveData: LiveData<WorkInfo>? = null
    private val preCheckObserver: Observer<WorkInfo> = Observer { info ->
        if (info == null) return@Observer
        if (info.state.isFinished) {
            preCheckLiveData?.removeObserver(preCheckObserver)
            preCheckLiveData = null
            binding.progressBar.visibility = View.GONE
            reloadCodes()
            if (autoStartSystemAfterPrecheck) {
                autoStartSystemAfterPrecheck = false
                startSystemQueue()
            }
        }
    }

    // ---------- Activity Result ----------

    private val pickImagesLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        decodeImagesToCodes(uris)
    }

    private var photoUri: Uri? = null
    private val takePhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            photoUri?.let { decodeImagesToCodes(listOf(it)) }
        }
    }

    private val requestCameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchCamera() else {
            Toast.makeText(this, R.string.camera_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private val importTxtLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        Thread {
            try {
                val lines = contentResolver.openInputStream(uri)?.bufferedReader()
                    ?.readLines() ?: emptyList()
                runOnUiThread { addRawCodes(lines) }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, R.string.no_codes_found, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    // ---------- Lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // رقم الإصدار تحت العنوان — عشان نعرف أي نسخة اللي شغالة على الموبايل.
        try {
            val info = packageManager.getPackageInfo(packageName, 0)
            binding.versionText.text = "الإصدار ${info.versionName ?: "?"}"
        } catch (e: Exception) {
            binding.versionText.text = ""
        }

        store = CodeStore(this)
        systemCheckAvailable = EsimSystemChecker.isAvailable(this)

        adapter = CodeAdapter(this, systemCheckAvailable)
        binding.codesList.layoutManager = LinearLayoutManager(this)
        binding.codesList.adapter = adapter

        binding.joinGroupButton.setOnClickListener { openTelegramGroup() }
        binding.pickImagesButton.setOnClickListener {
            pickImagesLauncher.launch("image/*")
        }
        binding.takePhotoButton.setOnClickListener { checkCameraAndLaunch() }
        binding.pasteButton.setOnClickListener { showPasteDialog() }
        binding.importTxtButton.setOnClickListener { importTxtLauncher.launch("text/*") }
        binding.checkAllButton.setOnClickListener { onCheckAll() }
        binding.clearAllButton.setOnClickListener { confirmClearAll() }

        if (!systemCheckAvailable) {
            binding.statusText.text = getString(R.string.system_check_unavailable)
        }

        reloadCodes()

        // إصلاح بيانات قديمة: أكواد اتعلمت "بايظة" في النسخة اللي فاتت
        // بسبب فشل فحص السيرفر بس — رجّعها للفحص من جديد بالمنطق المتصلح.
        val wronglyBroken = store.loadAll().filter {
            it.status == CodeStatus.BROKEN &&
                it.reason == getString(R.string.reason_server_dead)
        }
        if (wronglyBroken.isNotEmpty()) {
            for (code in wronglyBroken) {
                code.status = CodeStatus.NOT_CHECKED
                code.reason = ""
                code.manualFallback = false
                store.update(code)
            }
            reloadCodes()
        }

        // لو فيه أكواد لسه ما اتفحصتش خالص (مثلاً التطبيق اتقفل قبل كده)،
        // شغّل الفحص الأولي أوتوماتيك.
        val pending = store.loadAll()
            .filter { it.status == CodeStatus.NOT_CHECKED && it.reason.isBlank() }
            .map { it.id }
        if (pending.isNotEmpty()) enqueuePreCheck(pending, autoStartSystem = false)
    }

    override fun onResume() {
        super.onResume()
        reloadCodes()
    }

    override fun onPause() {
        super.onPause()
    }

    // ---------- دعاية الجروب ----------

    private fun openTelegramGroup() {
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/esimfreeglobal"))
            )
        } catch (e: Exception) {
            Toast.makeText(this, R.string.group_open_failed, Toast.LENGTH_LONG).show()
        }
    }

    // ---------- الإدخال ----------

    private fun checkCameraAndLaunch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            launchCamera()
        } else {
            requestCameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchCamera() {
        try {
            val dir = File(cacheDir, "qr_photos").apply { mkdirs() }
            val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(
                this,
                "com.esimfreeglobal.checker.fileprovider",
                file
            )
            photoUri = uri
            takePhotoLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.camera_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun decodeImagesToCodes(uris: List<Uri>) {
        binding.progressBar.visibility = View.VISIBLE
        binding.statusText.text = getString(R.string.checking)
        Thread {
            val texts = mutableListOf<String>()
            var noQr = 0
            for (uri in uris) {
                val text = decodeUriToText(uri)
                if (text.isNullOrBlank()) noQr++ else texts += text
            }
            runOnUiThread {
                binding.progressBar.visibility = View.GONE
                binding.statusText.text = ""
                if (texts.isEmpty()) {
                    Toast.makeText(this, R.string.no_qr_in_image, Toast.LENGTH_SHORT).show()
                } else {
                    if (noQr > 0) {
                        Toast.makeText(this, R.string.no_qr_in_image, Toast.LENGTH_SHORT).show()
                    }
                    addRawCodes(texts)
                }
            }
        }.start()
    }

    private fun decodeUriToText(uri: Uri): String? {
        return try {
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            val stream = contentResolver.openInputStream(uri) ?: return null
            val bitmap = BitmapFactory.decodeStream(stream, null, opts)
            stream.close()
            bitmap?.let { QrDecoder.decode(it) }
        } catch (e: Exception) {
            null
        }
    }

    private fun showPasteDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.paste_hint)
            minLines = 5
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val container = LinearLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.paste_codes)
            .setView(container)
            .setPositiveButton(R.string.paste_add) { _, _ ->
                addRawCodes(input.text.toString().lines())
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    /** يضيف نصوص خام كأكواد — الغلط في الصيغة بيروح البايظة، والسليم بيستنى الفحص. */
    private fun addRawCodes(rawLines: List<String>) {
        val fresh = mutableListOf<EsimCode>()
        for (line in rawLines) {
            val raw = line.trim()
            if (raw.isEmpty()) continue
            val parsed = LpaParser.parse(raw)
            if (parsed == null) {
                fresh += EsimCode(
                    raw = raw,
                    status = CodeStatus.BROKEN,
                    reason = getString(R.string.reason_bad_format)
                )
            } else {
                fresh += EsimCode(
                    raw = LpaParser.normalize(raw),
                    smdp = parsed.first,
                    activationCode = parsed.second,
                    status = CodeStatus.NOT_CHECKED,
                    reason = ""
                )
            }
        }
        if (fresh.isEmpty()) {
            Toast.makeText(this, R.string.no_codes_found, Toast.LENGTH_SHORT).show()
            return
        }
        store.addAll(fresh)
        reloadCodes()
        Toast.makeText(
            this,
            getString(R.string.added_count, fresh.size),
            Toast.LENGTH_SHORT
        ).show()

        // الفحص الأولي أوتوماتيك في الخلفية
        val ids = fresh.filter { it.status == CodeStatus.NOT_CHECKED }.map { it.id }
        if (ids.isNotEmpty()) enqueuePreCheck(ids, autoStartSystem = false)
    }

    // ---------- الفحص الأولي (خلفية) ----------

    private fun enqueuePreCheck(ids: List<String>, autoStartSystem: Boolean) {
        if (ids.isEmpty()) {
            if (autoStartSystem) startSystemQueue()
            return
        }
        autoStartSystemAfterPrecheck = autoStartSystem
        binding.progressBar.visibility = View.VISIBLE
        binding.statusText.text = getString(R.string.precheck_running)
        val request = OneTimeWorkRequestBuilder<PreCheckWorker>()
            .setInputData(workDataOf(PreCheckWorker.KEY_IDS to ids.toTypedArray()))
            .build()
        preCheckLiveData?.removeObserver(preCheckObserver)
        val liveData = WorkManager.getInstance(this)
            .getWorkInfoByIdLiveData(request.id)
        preCheckLiveData = liveData
        WorkManager.getInstance(this).enqueue(request)
        liveData.observe(this, preCheckObserver)
    }

    private fun onCheckAll() {
        val all = store.loadAll()
        if (all.isEmpty()) {
            Toast.makeText(this, R.string.need_codes_first, Toast.LENGTH_SHORT).show()
            return
        }
        val needPrecheck = all
            .filter { it.status == CodeStatus.NOT_CHECKED && it.reason.isBlank() }
            .map { it.id }
        if (needPrecheck.isNotEmpty()) {
            enqueuePreCheck(needPrecheck, autoStartSystem = true)
        } else {
            startSystemQueue()
        }
    }

    // ---------- فحص النظام (واجهة — كود ورا كود) ----------

    private fun startSystemQueue() {
        // لو فيه كود عالق مستني التعليم (المستخدم رجع من النظام من غير
        // ما يعلم)، "افحص الكل" بيعيد الطابور من الأول بدل ما يسكت.
        currentCheckingId = null
        val all = store.loadAll()
        // الكود العريان (من غير سيرفر) مينفعش يتفحص من النظام
        for (code in all) {
            if (code.status == CodeStatus.NOT_CHECKED && code.lpaString() == null) {
                code.reason = getString(R.string.reason_no_smdp)
                store.update(code)
            }
        }
        systemQueue.clear()
        store.loadAll()
            .filter { it.status == CodeStatus.NOT_CHECKED && it.lpaString() != null }
            .sortedBy { it.addedAt }
            .forEach { systemQueue.addLast(it.id) }
        reloadCodes()
        if (systemQueue.isEmpty()) {
            binding.statusText.text = getString(R.string.all_checked)
            return
        }
        if (!systemCheckAvailable) {
            binding.statusText.text = getString(R.string.system_check_unavailable)
            return
        }
        processNextSystemCode()
    }

    private fun processNextSystemCode() {
        while (currentCheckingId == null) {
            val nextId = systemQueue.pollFirst()
            if (nextId == null) {
                binding.progressBar.visibility = View.GONE
                binding.statusText.text = getString(R.string.all_checked)
                reloadCodes()
                return
            }
            val code = store.loadAll().firstOrNull { it.id == nextId }
            if (code == null || code.status != CodeStatus.NOT_CHECKED) {
                continue
            }
            binding.progressBar.visibility = View.VISIBLE
            binding.statusText.text = getString(R.string.system_check_running)
            currentCheckingId = nextId
            // بيفتح حوار النظام للكود — الحكم بيظهر في الحوار نفسه،
            // والمستخدم بيعلّم النتيجة (شغالة / بايظة) فالطابور بيكمل لوحده.
            val opened = EsimSystemChecker.openSystemCheck(this, code)
            if (!opened) {
                currentCheckingId = null
                code.manualFallback = true
                code.reason = getString(R.string.reason_pending_manual)
                store.update(code)
                reloadCodes()
                continue
            }
            code.manualFallback = true
            code.reason = getString(R.string.reason_sim_manager_opened)
            store.update(code)
            reloadCodes()
            return
        }
    }

    // ---------- CodeAdapter.Callbacks ----------

    override fun onCopyAll(status: CodeStatus) {
        val codes = store.loadAll()
            .filter { it.status == status }
            .joinToString("\n") { it.raw }
        if (codes.isEmpty()) return
        copyText(codes, getString(R.string.copied_count, codes.lines().size))
    }

    override fun onSystemCheck(code: EsimCode) {
        if (systemCheckAvailable) {
            // لو فيه كود عالق مستني التعليم، رجّعه آخر الطابور وحرّك
            // الطابور من الكود اللي اتداس عليه — بدل ما الزرار يسكت.
            val stuckId = currentCheckingId
            currentCheckingId = null
            if (stuckId != null && stuckId != code.id) {
                systemQueue.addLast(stuckId)
            }
            if (code.id !in systemQueue) {
                systemQueue.addFirst(code.id)
            }
            processNextSystemCode()
        } else {
            Toast.makeText(
                this,
                R.string.system_check_unavailable,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCopy(code: EsimCode) {
        copyText(code.raw, getString(R.string.copied_one))
    }

    override fun onMarkWorking(code: EsimCode) {
        code.status = CodeStatus.WORKING
        code.reason = getString(R.string.reason_manual_working)
        code.manualFallback = false
        store.update(code)
        reloadCodes()
        // كمّل الطابور للكود اللي بعده
        if (code.id == currentCheckingId) {
            currentCheckingId = null
            processNextSystemCode()
        }
    }

    override fun onMarkBroken(code: EsimCode) {
        code.status = CodeStatus.BROKEN
        code.reason = getString(R.string.reason_manual_broken)
        code.manualFallback = false
        store.update(code)
        reloadCodes()
        // كمّل الطابور للكود اللي بعده
        if (code.id == currentCheckingId) {
            currentCheckingId = null
            processNextSystemCode()
        }
    }

    override fun onDelete(code: EsimCode) {
        store.delete(code.id)
        systemQueue.remove(code.id)
        reloadCodes()
    }

    // ---------- أدوات ----------

    private fun copyText(text: String, message: String) {
        val cm = getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("eSIM", text))
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun confirmClearAll() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_all)
            .setMessage(R.string.clear_confirm)
            .setPositiveButton(R.string.yes) { _, _ ->
                store.clearAll()
                systemQueue.clear()
                reloadCodes()
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun reloadCodes() {
        val codes = store.loadAll()
        adapter.submit(codes, systemCheckAvailable)
        binding.emptyText.visibility = if (codes.isEmpty()) View.VISIBLE else View.GONE
    }
}
