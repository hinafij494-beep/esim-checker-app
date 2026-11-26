package com.esimfreeglobal.checker

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.esimfreeglobal.checker.databinding.ItemCodeBinding
import com.esimfreeglobal.checker.databinding.ItemSectionBinding

/** عناصر القايمة: عنوان قسم أو كود. */
sealed class ListItem {
    data class Header(val status: CodeStatus, val count: Int) : ListItem()
    data class Row(val code: EsimCode) : ListItem()
}

class CodeAdapter(
    private val callbacks: Callbacks,
    private var systemCheckAvailable: Boolean
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface Callbacks {
        fun onCopyAll(status: CodeStatus)
        fun onSystemCheck(code: EsimCode)
        fun onCopy(code: EsimCode)
        fun onMarkWorking(code: EsimCode)
        fun onMarkBroken(code: EsimCode)
        fun onDelete(code: EsimCode)
    }

    private var items: List<ListItem> = emptyList()

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ROW = 1
    }

    fun submit(codes: List<EsimCode>, systemCheckAvailable: Boolean) {
        this.systemCheckAvailable = systemCheckAvailable
        val built = mutableListOf<ListItem>()
        val order = listOf(CodeStatus.WORKING, CodeStatus.BROKEN, CodeStatus.NOT_CHECKED)
        for (status in order) {
            val group = codes.filter { it.status == status }.sortedBy { it.addedAt }
            if (group.isEmpty()) continue
            built += ListItem.Header(status, group.size)
            for (code in group) built += ListItem.Row(code)
        }
        items = built
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is ListItem.Header -> TYPE_HEADER
        is ListItem.Row -> TYPE_ROW
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderViewHolder(ItemSectionBinding.inflate(inflater, parent, false))
        } else {
            CodeViewHolder(ItemCodeBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is ListItem.Header -> (holder as HeaderViewHolder).bind(item)
            is ListItem.Row -> (holder as CodeViewHolder).bind(item.code)
        }
    }

    inner class HeaderViewHolder(private val b: ItemSectionBinding) :
        RecyclerView.ViewHolder(b.root) {
        fun bind(header: ListItem.Header) {
            val ctx = b.root.context
            val title = when (header.status) {
                CodeStatus.WORKING -> ctx.getString(R.string.section_working)
                CodeStatus.BROKEN -> ctx.getString(R.string.section_broken)
                CodeStatus.NOT_CHECKED -> ctx.getString(R.string.section_pending)
            }
            b.sectionTitle.text = "$title (${header.count})"
            b.copyAllButton.setOnClickListener { callbacks.onCopyAll(header.status) }
        }
    }

    inner class CodeViewHolder(private val b: ItemCodeBinding) :
        RecyclerView.ViewHolder(b.root) {
        fun bind(code: EsimCode) {
            val ctx = b.root.context
            b.codeText.text = code.raw
            b.metaText.text = buildString {
                code.providerName()?.let { append(it) }
                code.smdp?.let { append(" • $it") }
                if (code.activationCode != null) {
                    if (isNotEmpty()) append(" • ")
                    append(code.activationCode)
                }
            }
            b.reasonText.text = code.reason
            b.reasonText.visibility = if (code.reason.isBlank()) View.GONE else View.VISIBLE

            val chipColor: Int
            val chipText: String
            when (code.status) {
                CodeStatus.WORKING -> {
                    chipText = "شغالة ✅"
                    chipColor = ContextCompat.getColor(ctx, R.color.green_ok)
                }
                CodeStatus.BROKEN -> {
                    chipText = "بايظة ❌"
                    chipColor = ContextCompat.getColor(ctx, R.color.red_bad)
                }
                CodeStatus.NOT_CHECKED -> {
                    chipText = "مستنية ⏳"
                    chipColor = ContextCompat.getColor(ctx, R.color.amber_wait)
                }
            }
            b.statusChip.text = chipText
            b.statusChip.setTextColor(chipColor)

            // زرار الفحص — حسب إمكانية فحص النظام على الموبايل ده
            // (نرجّع الظهور لـ VISIBLE صراحة لأن الـ ViewHolder بيتعاد استخدامه)
            if (code.status == CodeStatus.NOT_CHECKED) {
                b.actionsRow.visibility = View.VISIBLE
                b.systemCheckButton.visibility = View.VISIBLE
                b.systemCheckButton.text = if (systemCheckAvailable) {
                    ctx.getString(R.string.check_from_phone)
                } else {
                    ctx.getString(R.string.open_system_check)
                }
                b.systemCheckButton.setOnClickListener { callbacks.onSystemCheck(code) }
                b.copyButton.setOnClickListener { callbacks.onCopy(code) }
            } else {
                b.actionsRow.visibility = View.VISIBLE
                b.systemCheckButton.visibility = View.GONE
                b.copyButton.setOnClickListener { callbacks.onCopy(code) }
            }

            // التعليم اليدوي — بس لما فحص النظام مش متاح أو طلب تأكيد
            val showManual = code.status == CodeStatus.NOT_CHECKED &&
                (!systemCheckAvailable || code.manualFallback)
            b.manualRow.visibility = if (showManual) View.VISIBLE else View.GONE
            if (showManual) {
                b.markWorkingButton.setOnClickListener { callbacks.onMarkWorking(code) }
                b.markBrokenButton.setOnClickListener { callbacks.onMarkBroken(code) }
            }

            b.deleteButton.setOnClickListener { callbacks.onDelete(code) }
        }
    }
}
