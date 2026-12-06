package com.kekestudio.kimchi

import androidx.core.widget.doAfterTextChanged
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.icon
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

/** 보관함: JAI가 만든 문서(보고서)와 그림(갤러리 Pictures/Kimchi). [만들기]는 대화로 */
class ArchiveActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_MESSAGE_TIME = "archive_message_time"
        const val EXTRA_MESSAGE_ROLE = "archive_message_role"
    }
    private var tab = 0
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        box = Ui.vbox(this).apply { setPadding(dp(18), dp(14), dp(18), dp(30)) }
        setContentView(Tabs.page(this, ScrollView(this).apply { addView(box) }, Tabs.MENU))
        draw()
    }

    private fun draw() {
        box.removeAllViews()
        val head = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(getString(R.string.m_tab_archive), 24f, c(R.color.ink), true), lp(0, WRAP, 1f))
        head.addView(text("＋ " + getString(R.string.m_ar_make), 15f, c(R.color.ink), true).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8)); background = round(c(R.color.card), dp(18).toFloat())
            setOnClickListener { ask(getString(R.string.m_ar_make_ask)) }
        })
        box.addView(head)
        box.addView(text("예약 관리 · 진행 상황, 변경, 취소", 15f, c(R.color.ink), true).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { startActivity(Intent(this@ArchiveActivity, ReservationActivity::class.java)) }
        })
        val seg = Ui.hbox(this).apply { setPadding(0, dp(14), 0, dp(10)) }
        listOf(R.string.m_ar_docs, R.string.m_ar_media).forEachIndexed { i, l ->
            seg.addView(text(getString(l), 14f, if (i == tab) c(R.color.bg) else c(R.color.ink), true).apply {
                setPadding(dp(16), dp(8), dp(16), dp(8)); background = round(if (i == tab) c(R.color.ink) else c(R.color.card), dp(18).toFloat())
                setOnClickListener { tab = i; draw() }
            }, lp(WRAP, WRAP).apply { marginEnd = dp(8) })
        }
        seg.addView(text(getString(R.string.history_search), 14f, c(R.color.ink), true).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = round(c(R.color.card), dp(18).toFloat())
            setOnClickListener { searchChat() }
        }, lp(WRAP, WRAP))
        seg.addView(text(getString(R.string.request_history), 14f, if (tab == 2) c(R.color.bg) else c(R.color.ink), true).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = round(if (tab == 2) c(R.color.ink) else c(R.color.card), dp(18).toFloat())
            setOnClickListener { tab = 2; draw() }
        }, lp(WRAP, WRAP).apply { marginStart = dp(6) })
        box.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(seg) })
        when (tab) {
            0 -> docs()
            1 -> media()
            else -> requests()
        }
    }

    private fun requests() {
        val history = Store(this).messages()
        val answers = history.filter { it.role == "assistant" && it.requestTime != 0L }.associateBy { it.requestTime }
        val requests = history.asReversed().filter { it.role == "user" }
        if (requests.isEmpty()) return empty(R.string.request_history_empty)
        for (request in requests) {
            val answer = answers[request.ts]
            val row = Ui.vbox(this).apply {
                background = round(c(R.color.card), dp(14).toFloat())
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setOnClickListener {
                    val actions = arrayOf(getString(if (answer == null) R.string.history_origin else R.string.request_view_answer),
                        getString(R.string.request_reuse))
                    androidx.appcompat.app.AlertDialog.Builder(this@ArchiveActivity).setTitle(request.text.take(100))
                        .setItems(actions) { _, action ->
                            if (action == 0) openMessage(answer ?: request)
                            else {
                                val edit = android.widget.EditText(this@ArchiveActivity).apply { setText(request.text); setSelection(length()) }
                                androidx.appcompat.app.AlertDialog.Builder(this@ArchiveActivity).setTitle(R.string.request_reuse)
                                    .setView(edit).setPositiveButton(R.string.request_send) { _, _ ->
                                        edit.text.toString().trim().takeIf { it.isNotEmpty() }?.let(::ask)
                                    }.setNegativeButton(android.R.string.cancel, null).show()
                            }
                        }.show()
                }
            }
            row.addView(text(request.text, 15f, c(R.color.ink), true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
            row.addView(text(date.format(java.util.Date(request.ts)), 12f, c(R.color.sub)))
            box.addView(row, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
        }
    }

    private fun searchChat() {
        val input = android.widget.EditText(this).apply { hint = getString(R.string.history_hint) }
        val results = android.widget.ListView(this)
        val panel = Ui.vbox(this).apply {
            setPadding(dp(16), 0, dp(16), 0)
            addView(input)
            addView(results, lp(MATCH, dp(310)))
        }
        val messages = Store(this).messages().asReversed()
        var day: java.time.LocalDate? = null
        val zone = java.time.ZoneId.systemDefault()
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this).setTitle(getString(R.string.history_search)).setView(panel).setNeutralButton(getString(R.string.history_pick_day), null)
            .setNegativeButton("닫기", null).create()
        fun filter(query: String) {
            val found = messages.filter { m -> day == null || java.time.Instant.ofEpochMilli(m.ts).atZone(zone).toLocalDate() == day }
                .mapNotNull { m -> searchLine(m, query)?.let { m to it } }
            val labels = found.map { (m, line) ->
                val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT).format(java.util.Date(m.ts))
                "$date · ${if (m.role == "user") "나" else "JAI"}\n$line"
            }
            results.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1,
                if (labels.isEmpty()) listOf(getString(R.string.history_empty)) else labels)
            results.setOnItemClickListener { _, _, index, _ ->
                val m = found.getOrNull(index)?.first ?: return@setOnItemClickListener
                dialog.dismiss()
                openMessage(m)
            }
        }
        input.doAfterTextChanged { filter(it.toString()) }
        filter("")
        dialog.show()
        val date = dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL)
        date.setOnClickListener {
            if (day != null) {
                day = null
                date.text = getString(R.string.history_pick_day)
                filter(input.text.toString())
            } else {
                val today = java.time.LocalDate.now(zone)
                android.app.DatePickerDialog(this, { _, year, month, number ->
                    day = java.time.LocalDate.of(year, month + 1, number)
                    date.text = getString(R.string.archive_clear_day, day.toString())
                    filter(input.text.toString())
                }, today.year, today.monthValue - 1, today.dayOfMonth).show()
            }
        }
    }

    private fun openMessage(m: Msg) {
        startActivity(Trusted.main(this)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_MESSAGE_TIME, m.ts).putExtra(EXTRA_MESSAGE_ROLE, m.role))
        finish()
    }

    private fun searchLine(message: Msg, query: String): String? {
        val fields = mutableListOf(message.text)
        for (i in 0 until message.actions.length()) {
            val card = message.actions.optJSONObject(i) ?: continue
            fields.add(card.optString("title"))
            fields.add(card.optString("summary"))
            val items = card.optJSONArray("items") ?: continue
            for (j in 0 until items.length()) items.optJSONObject(j)?.let { item ->
                fields.add(item.optString("name"))
                fields.add(item.optString("title"))
            }
        }
        val term = query.trim()
        for (field in fields) {
            if (field.isBlank()) continue
            val position = field.indexOf(term, ignoreCase = true)
            if (position >= 0) return field.drop((position - 20).coerceAtLeast(0)).replace('\n', ' ').take(110)
        }
        return null
    }

    private fun empty(t: Int) = box.addView(text(getString(t), 16f, c(R.color.sub)).apply { gravity = Gravity.CENTER; setPadding(0, dp(60), 0, dp(60)) }, lp(MATCH, WRAP))

    private fun docs() {
        val l = ReportStore.list(this)
        if (l.length() == 0) return empty(R.string.m_ar_docs_empty)
        val original = mutableMapOf<String, Msg>()
        for (m in Store(this).messages()) for (j in 0 until m.actions.length()) {
            val card = m.actions.optJSONObject(j) ?: continue
            if (card.optString("type") == "report") original[card.optString("id")] = m
        }
        for (i in l.length() - 1 downTo 0) {
            val o = l.getJSONObject(i)
            val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(12), dp(12), dp(14), dp(12))
                setOnClickListener {
                    if (o.optString("format") in ReportFiles.mime) ReportFiles.open(this@ArchiveActivity, o.getString("id"), o.getString("title"), o.getString("format"))
                    else ask(getString(R.string.m_ar_open_doc, o.optString("title")))
                } }
            r.addView(icon(R.drawable.ic5_file_text, c(R.color.iconInk)).apply { background = round(c(R.color.soft), dp(12).toFloat()); setPadding(dp(9), dp(9), dp(9), dp(9)) }, lp(dp(40), dp(40)).apply { marginEnd = dp(12) })
            val col = Ui.vbox(this)
            col.addView(text(o.optString("title"), 16f, c(R.color.ink), true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            o.optLong("at").takeIf { it > 0 }?.let { col.addView(text(java.text.SimpleDateFormat("M/d(E) HH:mm", java.util.Locale.forLanguageTag(Lang.code(this))).format(java.util.Date(it)), 12f, c(R.color.sub))) }
            r.addView(col, lp(0, WRAP, 1f))
            original[o.optString("id")]?.let { message ->
                r.addView(text(getString(R.string.history_origin), 13f, c(R.color.ink), true).apply {
                    setPadding(dp(10), dp(12), dp(4), dp(12))
                    setOnClickListener { openMessage(message) }
                })
            }
            box.addView(r, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
    }

    private fun media() {
        val uris = if (android.os.Build.VERSION.SDK_INT < 29) {
            val dir = java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "Kimchi")
            dir.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }
                .sortedByDescending { it.lastModified() }.take(60).map { com.kekestudio.kimchi.phone.MediaIo.fileUri(this, it) }
        } else runCatching {
            contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?", arrayOf("%Pictures/Kimchi%"), "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { cur ->
                val out = mutableListOf<android.net.Uri>(); while (cur.moveToNext() && out.size < 60) out.add(android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cur.getLong(0))); out
            } ?: emptyList()
        }.getOrDefault(emptyList())
        if (uris.isEmpty()) return empty(R.string.m_ar_media_empty)
        val w = (resources.displayMetrics.widthPixels - dp(36) - dp(12)) / 3
        uris.chunked(3).forEach { row ->
            val r = Ui.hbox(this)
            row.forEach { u ->
                r.addView(android.widget.ImageView(this).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = round(c(R.color.card), dp(12).toFloat())
                    val thumbnail = if (android.os.Build.VERSION.SDK_INT >= 29) runCatching {
                        contentResolver.loadThumbnail(u, android.util.Size(w, w), null)
                    }.getOrNull() else null
                    val bitmap = thumbnail ?: com.kekestudio.kimchi.phone.MediaIo.loadBitmap(this@ArchiveActivity, u, w)
                    if (bitmap != null) setImageBitmap(bitmap) else {
                        scaleType = android.widget.ImageView.ScaleType.CENTER
                        setImageResource(R.drawable.ic5_image)
                    }
                    setOnClickListener { runCatching { startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } }
                }, lp(w, w).apply { marginEnd = dp(6); bottomMargin = dp(6) })
            }
            box.addView(r)
        }
    }

    private fun ask(t: String) {
        startActivity(Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(DoListActivity.EXTRA_ASK, t))
        finish()
    }
}
