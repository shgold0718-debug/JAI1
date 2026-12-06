package com.kekestudio.kimchi

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

/**
 * 해줘 리스트: 김치가 맡아 줄 수 있는 일을 분야별로 보여 주고 [부탁하기]로 바로 시작.
 * 실제 도구가 있는 일만 올린다(없는 기능·가짜 사용 숫자 금지). 결제·발송·확정은 여전히 사용자가 누른다.
 * 글은 한국어·영어 두 벌(중·일은 영어로).
 */
class DoListActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ASK = "do_ask"
        const val EXTRA_SKILL = "do_skill"
        const val EXTRA_TITLE = "do_title"
        const val EXTRA_FORM = "do_form"
        private const val SHOW = 4
    }

    private val ko by lazy { Lang.isKo(this) }
    /** 한국형 스킬(kSections)은 이름·설명이 한국어뿐이라 한국어 화면에서만 보인다(외국어 화면은 대화로 부르면 된다) */
    private val sectionsAll by lazy { DoListData.localized(this) + (if (ko) kSections else emptyList()) }
    private val open = mutableSetOf<Int>()
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        box = Ui.vbox(this).apply { setPadding(0, dp(14), 0, dp(40)) }
        pageScroll = ScrollView(this).apply { setBackgroundColor(c(R.color.bg)); addView(box) }
        setContentView(Tabs.page(this, pageScroll, 1))
    }

    override fun onResume() { super.onResume(); draw() }

    private lateinit var searchField: android.widget.EditText
    private lateinit var pageScroll: ScrollView

    private fun draw() {
        box.removeAllViews()
        box.addView(text(getString(R.string.l_dl_title), 24f, c(R.color.ink), true), lp(MATCH, WRAP).apply { marginStart = dp(18); bottomMargin = dp(14) })
        // 찾기 칸: 항목이 260개가 넘어 내려 보기만으로는 못 찾는다. 글자를 넣으면 맞는 것만 보여 준다
        val find = android.widget.EditText(this).apply {
            hint = getString(R.string.l_dl_search); setText(query); setSelection(query.length); setSingleLine(); textSize = 15f; typeface = with(Ui) { regular() }
            setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub)); background = round(c(R.color.card), dp(22).toFloat()); setPadding(dp(18), dp(11), dp(18), dp(11))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable?) { val t = e.toString().trim(); if (t != query) { query = t; drawFound() } }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        searchField = find
        find.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
        find.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND && query.isNotBlank()) {
                submitDirect(); true
            } else false
        }
        box.addView(find, lp(MATCH, WRAP).apply { marginStart = dp(16); marginEnd = dp(16); bottomMargin = dp(14) })
        foundBox = Ui.vbox(this); box.addView(foundBox, lp(MATCH, WRAP))
        restBox = Ui.vbox(this); box.addView(restBox, lp(MATCH, WRAP))
        val page = box; box = restBox
        try { drawRest() } finally { box = page }
        drawFound()
    }
    private var query = ""
    private lateinit var foundBox: LinearLayout
    private lateinit var restBox: LinearLayout

    /** 찾기 결과: 글자가 있으면 맞는 항목만 타일로, 나머지는 숨긴다 */
    private fun drawFound() {
        foundBox.removeAllViews(); restBox.visibility = if (query.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        if (query.isEmpty()) return
        foundBox.addView(Ui.run { this@DoListActivity.pill(getString(R.string.l_dl_direct), c(R.color.brand), android.graphics.Color.WHITE) { submitDirect() } },
            lp(MATCH, dp(48)).apply { marginStart = dp(16); marginEnd = dp(16) })
        val words = query.split(Regex("""\s+"""))
        val hit = sectionsAll.flatMap { it.items }.filter { item ->
            val description = listOf(item.ko, item.en, item.koSub, item.enSub, item.koAsk, item.enAsk).joinToString(" ")
            words.all { description.contains(it, ignoreCase = true) }
        }.distinctBy { it.koAsk }.take(40)
        if (hit.isEmpty()) { foundBox.addView(text(getString(R.string.l_dl_none), 14f, c(R.color.sub)), lp(MATCH, WRAP).apply { marginStart = dp(20); topMargin = dp(10) }); return }
        hit.chunked(2).forEach { pair ->
            val line = Ui.hbox(this).apply { setPadding(dp(16), 0, dp(16), 0) }
            line.addView(tile(pair[0]), lp(0, dp(124), 1f))
            if (pair.size > 1) line.addView(tile(pair[1]), lp(0, dp(124), 1f).apply { marginStart = dp(10) }) else line.addView(android.view.View(this), lp(0, 1, 1f).apply { marginStart = dp(10) })
            foundBox.addView(line, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }
    }

    private fun submitDirect() {
        val ask = query.trim()
        if (ask.isNotEmpty()) go(ask, "", getString(R.string.l_dl_direct_title))
    }

    private fun recentRequests() {
        val recent = Store(this).messages().asReversed().asSequence()
            .filter { it.role == "user" && it.steps.startsWith("JAI의 제안 · ") }
            .distinctBy { it.text }.take(3).toList()
        if (recent.isEmpty()) return
        box.addView(text(getString(R.string.l_dl_recent), 15f, c(R.color.sub), true),
            lp(MATCH, WRAP).apply { marginStart = dp(18); bottomMargin = dp(4) })
        val row = Ui.hbox(this)
        for (message in recent) {
            val title = message.steps.substringAfter(" · ")
            val firstLine = message.text.lineSequence().first()
            val item = sectionsAll.asSequence().flatMap { it.items.asSequence() }.firstOrNull {
                firstLine == it.koAsk || firstLine == it.enAsk || title == it.ko || title == it.en
            }
            val label = if (item == null) firstLine else if (ko) item.ko else item.en
            row.addView(Ui.run { this@DoListActivity.pill(label, c(R.color.card), c(R.color.ink)) {
                if (item != null) plan(item, if (ko) item.koAsk else item.enAsk, item.key.ifEmpty { item.koAsk })
                else {
                    searchField.setText(message.text)
                    searchField.setSelection(searchField.text.length)
                    searchField.requestFocus()
                    pageScroll.smoothScrollTo(0, 0)
                }
            } }.apply { maxWidth = dp(210); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END },
                lp(WRAP, dp(44)).apply { marginEnd = dp(8) })
        }
        box.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; setPadding(dp(16), 0, dp(16), 0); addView(row)
        }, lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
    }

    private fun drawRest() {
        recentRequests()
        myFeeds()
        mySkills()
        marketSection()
        val sections = sectionsAll
        val heads = arrayOfNulls<android.view.View>(sections.size)
        // 분야 동그라미 줄: 누르면 그 분야로 내려간다
        val chips = Ui.hbox(this).apply { gravity = Gravity.TOP; setPadding(dp(12), 0, dp(12), 0) }
        sections.forEachIndexed { si, s ->
            val chip = Ui.vbox(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setOnClickListener { heads[si]?.let { h -> pageScroll.smoothScrollTo(0, h.top - dp(8)) } } }
            chip.addView(text(s.items.firstOrNull()?.emoji ?: "•", 22f).apply { gravity = Gravity.CENTER; background = round(c(R.color.card), dp(26).toFloat()) }, lp(dp(52), dp(52)))
            chip.addView(text((if (ko) s.ko else s.en).substringBefore(" ·").substringBefore(" ("), 12f, c(R.color.sub), true).apply { gravity = Gravity.CENTER; maxLines = 1 }, lp(dp(64), WRAP).apply { topMargin = dp(6) })
            chips.addView(chip, lp(dp(64), WRAP))
        }
        box.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })

        sections.forEachIndexed { si, s ->
            val sh = Ui.hbox(this).apply { setPadding(dp(18), 0, dp(18), 0) }
            sh.addView(text((if (ko) s.ko else s.en).substringBefore(" ·"), 14f, c(R.color.sub), true), lp(0, WRAP, 1f))
            if (s.items.size > SHOW) {
                val more = si in open
                sh.addView(text(if (more) getString(R.string.l_less) else getString(R.string.l_more), 13f, c(R.color.sub)).apply {
                    setPadding(dp(10), dp(8), 0, dp(8)); setOnClickListener { if (!open.remove(si)) open.add(si); val y = pageScroll.scrollY; draw(); pageScroll.post { pageScroll.scrollTo(0, y) } }
                })
            }
            heads[si] = sh
            box.addView(sh, lp(MATCH, WRAP).apply { topMargin = dp(22); bottomMargin = dp(2) })
            val shown = if (si in open) s.items else s.items.take(SHOW)
            shown.chunked(2).forEach { pair ->
                val line = Ui.hbox(this).apply { setPadding(dp(16), 0, dp(16), 0) }
                line.addView(tile(pair[0]), lp(0, dp(124), 1f))
                if (pair.size > 1) line.addView(tile(pair[1]), lp(0, dp(124), 1f).apply { marginStart = dp(10) })
                else line.addView(android.view.View(this), lp(0, 1, 1f).apply { marginStart = dp(10) })
                box.addView(line, lp(MATCH, WRAP).apply { topMargin = dp(10) })
            }
        }
    }

    // ---------- 내 뉴스 · 내 채널 ----------
    private val prefs by lazy { getSharedPreferences("kimchi_prefs", MODE_PRIVATE) }
    private fun feedList(k: String) = prefs.getString(k, "").orEmpty().split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    /** 맨 위 두 장: 내 뉴스(고른 주제만 지금 요약) · 내 채널(좋아하는 유튜브 채널 새 영상). 처음 누르면 고르기, 길게 누르면 고치기 */
    private fun myFeeds() {
        val line = Ui.hbox(this).apply { setPadding(dp(16), 0, dp(16), 0) }
        fun tile(emoji: String, name: String, key: String, hint: String, ask: (List<String>) -> String, k: Int) {
            val l = feedList(key)
            val t = Ui.vbox(this).apply {
                background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(14), dp(14), dp(14), dp(12))
                setOnClickListener { val now = feedList(key); if (now.isEmpty()) feedEdit(name, key, hint) { run -> if (run) go(ask(feedList(key)), "", name) else draw() } else go(ask(now), "", name) }
                setOnLongClickListener { feedEdit(name, key, hint) { draw() }; true }
            }
            t.addView(text(emoji, 26f))
            t.addView(text(name, 15f, c(R.color.ink), true), lp(MATCH, WRAP).apply { topMargin = dp(8) })
            t.addView(text(if (l.isEmpty()) getString(R.string.l_dl_pick) else l.joinToString(" · "), 12f, c(R.color.sub)).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(MATCH, WRAP).apply { topMargin = dp(2) })
            line.addView(t, lp(0, dp(124), 1f).apply { marginStart = dp(if (k == 0) 0 else 10) })
        }
        tile("📰", getString(R.string.l_dl_news), "my_news", getString(R.string.l_dl_news_hint), { l ->
            "내 관심 뉴스만 지금 요약해 줘.\n- 주제: ${l.joinToString(", ")}\n- 주제마다 지금 가장 중요한 기사 2개씩만 찾아서, 제목과 한 줄 요약으로 show_links 카드 하나에 담아 줘. 관심 주제가 아닌 기사는 넣지 마. 말은 한 줄만." }, 0)
        tile("▶️", getString(R.string.l_dl_ch), "my_channels", getString(R.string.l_dl_ch_hint), { l ->
            "내가 좋아하는 유튜브 채널의 새 영상을 보여 줘.\n- 채널: ${l.joinToString(", ")}\n- 채널마다 가장 최근 영상 2개씩 youtube_videos 로 찾아 show_videos 카드로 보여 줘. 다른 채널 영상은 넣지 마. 말은 한 줄만." }, 1)
        box.addView(line, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
    }

    /** 주제·채널 고치기: 한 줄에 하나씩 적는 칸 하나 + [저장하고 보기] */
    private fun feedEdit(name: String, key: String, hint: String, done: (Boolean) -> Unit) {
        val e = android.widget.EditText(this).apply { setText(feedList(key).joinToString("\n")); this.hint = hint; minLines = 4; textSize = 16f; gravity = Gravity.TOP
            setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub)); setPadding(dp(22), dp(14), dp(22), dp(14)) }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(name).setView(e)
            .setPositiveButton(getString(R.string.l_dl_save_go)) { _, _ -> prefs.edit().putString(key, e.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }.take(8).joinToString("\n")).apply(); done(feedList(key).isNotEmpty()) }
            .setNeutralButton(getString(R.string.l_dl_save)) { _, _ -> prefs.edit().putString(key, e.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }.take(8).joinToString("\n")).apply(); done(false) }
            .setNegativeButton(getString(R.string.m_cancel), null).show()
    }

    /** 내 스킬: JAI가 해낸 일을 굳힌 것. 맨 위에 카드로(점수 높은 순). 없으면 아무것도 그리지 않는다 */
    private fun mySkills() {
        val l = com.kekestudio.kimchi.friends.Skills.rank(com.kekestudio.kimchi.friends.Skills.all(this))
        if (l.isEmpty()) return
        box.addView(text(getString(R.string.c_skill_mine), 14f, c(R.color.sub), true), lp(MATCH, WRAP).apply { marginStart = dp(18); topMargin = dp(4) })
        l.chunked(2).forEach { pair ->
            val line = Ui.hbox(this).apply { setPadding(dp(16), 0, dp(16), 0) }
            pair.forEachIndexed { k, o ->
                val t = Ui.vbox(this).apply {
                    background = round(c(R.color.card), dp(20).toFloat(), c(R.color.lineBrand), dp(1)); setPadding(dp(14), dp(14), dp(14), dp(12))
                    setOnClickListener { skillSheet(o) }
                }
                t.addView(text(o.optString("emoji").ifBlank { "🧩" }, 26f))
                t.addView(text(o.optString("name"), 15f, c(R.color.ink), true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                t.addView(text(listOf(if (o.optInt("uses") > 0) "${o.optInt("uses")}번 씀" else "", if (o.optString("from", "나") != "나") o.optString("from") else "").filter { it.isNotEmpty() }.joinToString(" · "), 12f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(2) })
                line.addView(t, lp(0, dp(124), 1f).apply { marginStart = dp(if (k == 0) 0 else 10) })
            }
            if (pair.size == 1) line.addView(android.view.View(this), lp(0, 1, 1f).apply { marginStart = dp(10) })
            box.addView(line, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }
        box.addView(android.view.View(this), lp(MATCH, dp(8)))
    }

    // ---------- 김치 스킬 마켓 ----------
    private var market: List<org.json.JSONObject>? = null
    private var marketLoading = false
    private fun bg(work: () -> Unit, done: (Throwable?) -> Unit) { Thread { val e = runCatching(work).exceptionOrNull(); runOnUiThread { if (!isFinishing) done(e) } }.start() }
    private fun toast(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()

    /** 인기순 스킬 카드(그림 · 이름 · 👍 수 · 받은 수). 처음엔 뒤에서 불러오고 오면 다시 그린다 */
    private fun marketSection() {
        val l = market
        if (l == null) {
            if (!marketLoading) { marketLoading = true; var got: List<org.json.JSONObject> = emptyList()
                bg({ got = com.kekestudio.kimchi.friends.Market.list(this) }) { e -> marketLoading = false; market = if (e == null) got else emptyList(); if (e == null && got.isNotEmpty()) { val y = pageScroll.scrollY; draw(); pageScroll.post { pageScroll.scrollTo(0, y) } } } }
            return
        }
        val mine = com.kekestudio.kimchi.friends.Skills.all(this).let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("mid") }.toSet() }
        val show = l.filter { !it.optBoolean("mine") && it.optString("id") !in mine }.take(6)
        if (show.isEmpty()) return
        box.addView(text(getString(R.string.c_market), 14f, c(R.color.sub), true), lp(MATCH, WRAP).apply { marginStart = dp(18); topMargin = dp(8) })
        show.chunked(2).forEach { pair ->
            val line = Ui.hbox(this).apply { setPadding(dp(16), 0, dp(16), 0) }
            pair.forEachIndexed { k, o ->
                val t = Ui.vbox(this).apply { background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(14), dp(14), dp(14), dp(12)); setOnClickListener { marketSheet(o) } }
                t.addView(text(o.optString("emoji").ifBlank { "🧩" }, 26f))
                t.addView(text(o.optString("name"), 15f, c(R.color.ink), true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                t.addView(text("👍 ${o.optInt("good")} · ↓ ${o.optInt("downloads")}", 12f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(2) })
                line.addView(t, lp(0, dp(124), 1f).apply { marginStart = dp(if (k == 0) 0 else 10) })
            }
            if (pair.size == 1) line.addView(android.view.View(this), lp(0, 1, 1f).apply { marginStart = dp(10) })
            box.addView(line, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }
        box.addView(android.view.View(this), lp(MATCH, dp(8)))
    }

    private fun stepRows(b: LinearLayout, steps: String) {
        com.kekestudio.kimchi.friends.Skills.stepLines(steps).filterNot { it.startsWith("부탁:") }.take(6).forEachIndexed { i, st ->
            val r = Ui.hbox(this).apply { gravity = Gravity.TOP; background = round(c(R.color.card), dp(12).toFloat()); setPadding(dp(10), dp(9), dp(12), dp(9)) }
            r.addView(text("${i + 1}", 12f, c(R.color.sub), true).apply { gravity = Gravity.CENTER; background = round(c(R.color.soft), dp(8).toFloat()) }, lp(dp(22), dp(22)).apply { marginEnd = dp(10) })
            r.addView(text(st, 15f, c(R.color.ink)).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, WRAP, 1f))
            b.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        }
    }
    private fun sheetBox(dlg: com.google.android.material.bottomsheet.BottomSheetDialog, emoji: String, name: String, sub: String = ""): LinearLayout {
        val b = Ui.vbox(this).apply { setPadding(dp(22), dp(14), dp(22), dp(26)); background = Ui.sheetBg(this@DoListActivity) }
        b.addView(android.view.View(this).apply { background = round(c(R.color.line), dp(3).toFloat()) }, lp(dp(40), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(16) })
        val head = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(emoji.ifBlank { "🧩" }, 30f), lp(dp(50), WRAP))
        val col = Ui.vbox(this); col.addView(text(name, 20f, c(R.color.ink), true)); if (sub.isNotEmpty()) col.addView(text(sub, 13f, c(R.color.sub)))
        head.addView(col, lp(0, WRAP, 1f))
        b.addView(head, lp(MATCH, WRAP).apply { bottomMargin = dp(14) })
        dlg.setContentView(ScrollView(this).apply { addView(b) })
        return b
    }
    private fun small(t: String, on: () -> Unit) = text(t, 15f, c(R.color.ink), true).apply {
        gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); background = round(c(R.color.card), dp(26).toFloat()); setOnClickListener { on() } }
    private fun big(t: String, on: () -> Unit) = text(t, 18f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER; background = round(c(R.color.brand), dp(26).toFloat()); setOnClickListener { on() } }

    /** 마켓 스킬 창: 단계 미리보기 · [신고] [받기] */
    private fun marketSheet(o: org.json.JSONObject) {
        val dlg = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val b = sheetBox(dlg, o.optString("emoji"), o.optString("name"), "👍 ${o.optInt("good")} · 👎 ${o.optInt("bad")} · ↓ ${o.optInt("downloads")}")
        stepRows(b, o.optString("steps"))
        val btns = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        btns.addView(small(getString(R.string.c_market_report)) { bg({ com.kekestudio.kimchi.friends.Market.report(this, o.optString("id")) }) { dlg.dismiss(); market = market?.filter { it !== o }; draw() } }, lp(WRAP, dp(52)).apply { marginEnd = dp(10) })
        btns.addView(big(getString(R.string.c_market_take)) {
            bg({ com.kekestudio.kimchi.friends.Market.take(this, o.optString("id")) }) { e -> dlg.dismiss(); if (e != null) toast(e.message.orEmpty()) else draw() }
        }, lp(0, dp(52), 1f))
        b.addView(btns, lp(MATCH, WRAP).apply { topMargin = dp(20) })
        dlg.show()
    }

    /** 올리기 전: 공개될 글을 그대로 보여 주고 확인받는다 */
    private fun publishAsk(name: String, after: () -> Unit) {
        val o = com.kekestudio.kimchi.friends.Skills.byName(this, name) ?: return
        val shown = com.kekestudio.kimchi.friends.Market.sanitize(o.optString("steps"))
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(getString(R.string.c_market_up) + " · " + name).setMessage(shown)
            .setPositiveButton(getString(R.string.c_market_up)) { _, _ ->
                bg({ com.kekestudio.kimchi.friends.Market.publish(this, name) }) { e -> toast(e?.message ?: getString(R.string.c_market_done)); market = null; after() }
            }.setNegativeButton(getString(R.string.m_cancel), null).show()
    }

    /** 내 스킬 창: 이름 · 단계 · [버리기] [해줘] */
    private fun skillSheet(o: org.json.JSONObject) {
        val name = o.optString("name")
        val dlg = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val b = Ui.vbox(this).apply { setPadding(dp(22), dp(14), dp(22), dp(26)); background = Ui.sheetBg(this@DoListActivity) }
        b.addView(android.view.View(this).apply { background = round(c(R.color.line), dp(3).toFloat()) }, lp(dp(40), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(16) })
        val head = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(o.optString("emoji").ifBlank { "🧩" }, 30f), lp(dp(50), WRAP))
        head.addView(text(name, 20f, c(R.color.ink), true), lp(0, WRAP, 1f))
        b.addView(head, lp(MATCH, WRAP).apply { bottomMargin = dp(14) })
        com.kekestudio.kimchi.friends.Skills.stepLines(o.optString("steps")).take(6).forEachIndexed { i, st ->
            val r = Ui.hbox(this).apply { gravity = Gravity.TOP; background = round(c(R.color.card), dp(12).toFloat()); setPadding(dp(10), dp(9), dp(12), dp(9)) }
            r.addView(text("${i + 1}", 12f, c(R.color.sub), true).apply { gravity = Gravity.CENTER; background = round(c(R.color.soft), dp(8).toFloat()) }, lp(dp(22), dp(22)).apply { marginEnd = dp(10) })
            r.addView(text(st, 15f, c(R.color.ink)), lp(0, WRAP, 1f))
            b.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        }
        val mk = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (o.optString("from", "나") == "나") {
            val up = o.optString("mid").isNotEmpty()
            mk.addView(small(getString(if (up) R.string.c_market_down else R.string.c_market_up)) {
                if (up) bg({ com.kekestudio.kimchi.friends.Market.remove(this, name) }) { e -> dlg.dismiss(); e?.message?.let { toast(it) }; market = null; draw() }
                else { dlg.dismiss(); publishAsk(name) { draw() } }
            }, lp(WRAP, dp(44)))
        } else if (o.optString("mid").isNotEmpty()) {
            listOf(true to "👍", false to "👎").forEach { (good, t) ->
                val on = o.optInt("my") == (if (good) 1 else -1)
                mk.addView(text(t, 18f).apply { gravity = Gravity.CENTER; background = round(c(if (on) R.color.me else R.color.card), dp(22).toFloat())
                    setOnClickListener { bg({ com.kekestudio.kimchi.friends.Market.rate(this@DoListActivity, name, good) }) { e -> dlg.dismiss(); e?.message?.let { m -> toast(m) }; market = null; draw() } } }, lp(dp(56), dp(44)).apply { marginEnd = dp(8) })
            }
        }
        if (mk.childCount > 0) b.addView(mk, lp(MATCH, WRAP).apply { topMargin = dp(14) })
        val btns = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        btns.addView(text(getString(R.string.c_skill_drop), 15f, c(R.color.ink), true).apply {
            gravity = Gravity.CENTER; setPadding(dp(18), 0, dp(18), 0); background = round(c(R.color.card), dp(26).toFloat())
            setOnClickListener {
                androidx.appcompat.app.AlertDialog.Builder(this@DoListActivity).setTitle(name).setMessage(getString(R.string.c_skill_drop) + "?")
                    .setPositiveButton(getString(R.string.c_skill_drop)) { _, _ -> com.kekestudio.kimchi.friends.Skills.delete(this@DoListActivity, name); dlg.dismiss(); draw() }
                    .setNegativeButton(getString(R.string.m_cancel), null).show()
            }
        }, lp(WRAP, dp(52)).apply { marginEnd = dp(10) })
        btns.addView(text(getString(R.string.l_dl_do), 18f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER; background = round(c(R.color.brand), dp(26).toFloat())
            setOnClickListener { dlg.dismiss(); go(o.optString("ask").ifBlank { "$name 해 줘" }, "s:$name", name) }
        }, lp(0, dp(52), 1f))
        b.addView(btns, lp(MATCH, WRAP).apply { topMargin = dp(20) })
        dlg.setContentView(ScrollView(this).apply { addView(b) }); dlg.show()
    }

    /** k-skill(MIT) 107개를 분야별로: 줄 = 스킬 한 줄 설명, [해줘] 는 그 스킬 설명서대로 처리 */
    private val kSections: List<DoListData.Section> by lazy {
        val icon = mapOf("쇼핑" to "🛍️", "부동산" to "🏠", "교통" to "🚆", "공공" to "🏛️", "금융" to "📈", "의료" to "🏥", "조달" to "📑", "미디어" to "📰",
            "문서" to "📝", "지역" to "📍", "채용" to "💼", "생활" to "🧺", "스포츠" to "⚽")
        runCatching {
            val a = org.json.JSONArray(assets.open("kskill/index.json").bufferedReader().readText())
            val off = com.kekestudio.kimchi.tools.kskill.KSkillHealth.off(this)
            (0 until a.length()).map { a.getJSONObject(it) }.filter { com.kekestudio.kimchi.tools.kskill.KSkillHealth.available(it.optString("name"), off) }.groupBy { it.optString("cat") }.map { (cat, l) ->
                val e = icon.entries.firstOrNull { cat.startsWith(it.key) }?.value ?: "🧩"
                // 화면에는 "한국 스킬·K-skill" 같은 표시를 붙이지 않는다(2026-11-14 사용자 지시). 분야 이름만
                DoListData.Section(cat, cat, l.map { o ->
                    val t = o.optString("ko").substringBefore(" (").trim()
                    DoListData.Item(e, t, o.optString("ko"), t + " 해 줘", o.optString("name"), o.optString("desc").take(120), o.optString("name"), "k:" + o.optString("name"))
                })
            }
        }.getOrDefault(emptyList())
    }

    /** 카드 한 장 = 그림 + 굵은 약속 한 줄(끝의 마침표·"~게요" 꼬리는 그대로, 설명은 누르면) */
    private fun tile(it: DoListData.Item): LinearLayout {
        val ask = if (ko) it.koAsk else it.enAsk
        val key = it.key.ifEmpty { it.koAsk }
        val item = it
        return Ui.vbox(this).apply {
            background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(14), dp(14), dp(14), dp(12))
            addView(text(it.emoji, 26f))
            addView(text((if (ko) it.ko else it.en).trimEnd('.'), 15f, c(R.color.ink), true).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.1f) }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
            contentDescription = getString(R.string.l_dl_cd) + ask
            setOnClickListener { plan(item, ask, key) }
        }
    }

    /** 이렇게 할게요: 무엇을·어떤 순서로 할지 먼저 보여 주고 [해줘]로 시작(닫기 ✕) */
    private fun plan(item: DoListData.Item, ask: String, key: String) {
        val it = item
        val dlg = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val b = Ui.vbox(this).apply { setPadding(dp(22), dp(14), dp(22), dp(26)); background = Ui.sheetBg(this@DoListActivity) }
        b.addView(android.view.View(this).apply { background = round(c(R.color.line), dp(3).toFloat()) }, lp(dp(40), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(16) })
        val head = Ui.hbox(this).apply { gravity = Gravity.TOP }
        head.addView(text(it.emoji, 34f), lp(dp(50), WRAP))
        head.addView(text(if (ko) it.ko else it.en, 20f, c(R.color.ink), true), lp(0, WRAP, 1f))
        b.addView(head)
        b.addView(text(if (ko) it.koSub else it.enSub, 16f, c(R.color.sub)).apply { setLineSpacing(0f, 1.2f) }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        b.addView(android.view.View(this).apply { setBackgroundColor(c(R.color.line)) }, lp(MATCH, dp(1)).apply { topMargin = dp(16); bottomMargin = dp(14) })
        val steps = DoListSkills.steps(key)
        if (steps.isNotEmpty()) {
            b.addView(text(getString(R.string.l_dl_how), 16f, c(R.color.sub), true), lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
            steps.forEachIndexed { i, st ->
                val r = Ui.hbox(this).apply { gravity = Gravity.TOP; setPadding(0, dp(5), 0, dp(5)) }
                r.addView(text("${i + 1}", 13f, c(R.color.ink), true).apply { gravity = Gravity.CENTER; background = round(c(R.color.card), dp(11).toFloat(), c(R.color.line), dp(1)) }, lp(dp(22), dp(22)).apply { marginEnd = dp(10); topMargin = dp(1) })
                r.addView(text(st, 16f, c(R.color.ink)), lp(0, WRAP, 1f))
                b.addView(r, lp(MATCH, WRAP))
            }
        }
        // 필요한 내용을 이미 아는 사람은 선택 단계를 거치지 않고 직접 적을 수 있다.
        val request = if (ko && DoForms.has(key)) android.widget.EditText(this).apply {
            hint = "한 문장으로 바로 부탁하기 (선택)"
            setSingleLine(false); maxLines = 3; textSize = 16f
            setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub))
            background = round(c(R.color.card), dp(14).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12))
            b.addView(this, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        } else null
        val btns = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        btns.addView(text("✕", 20f, c(R.color.sub), true).apply {
            gravity = Gravity.CENTER; background = round(c(R.color.card), dp(26).toFloat(), c(R.color.line), dp(1)); contentDescription = getString(R.string.l_close); setOnClickListener { dlg.dismiss() }
        }, lp(dp(52), dp(52)).apply { marginEnd = dp(12) })
        btns.addView(text(getString(R.string.l_dl_do), 18f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER; background = round(c(R.color.brand), dp(26).toFloat())
            setOnClickListener {
                val detail = request?.text?.toString()?.trim().orEmpty()
                dlg.dismiss()
                withCapability(key) {
                    when {
                        detail.isNotEmpty() -> go("$ask\n$detail", key, item.ko)
                        ko && DoForms.has(key) -> form(item, key)
                        else -> go(ask, key, if (ko) item.ko else item.en)
                    }
                }
            }   // 고르기 화면(DoForms)은 한국어로만 만들어 두었다. 외국어는 부탁을 바로 보내고 비서가 그 언어로 묻는다
        }, lp(0, dp(52), 1f))
        b.addView(btns, lp(MATCH, WRAP).apply { topMargin = dp(22) })
        dlg.setContentView(ScrollView(this).apply { addView(b) }); dlg.show()
    }

    /** 묻는 말: 칸 이름 → 사람 말 */
    private fun question(sl: DoForms.Slot): String = when {
        sl.kind == "place" -> "어느 ${sl.key}인가요?"
        sl.kind == "date" -> if (sl.key == "날짜") "언제 할까요?" else "${sl.key} 날짜를 골라 주세요"
        sl.kind == "time" -> if (sl.key == "시각") "몇 시로 할까요?" else "${sl.key} 시간을 골라 주세요"
        sl.kind == "count" -> if (sl.key == "박") "몇 박인가요?" else "몇 명인가요?"
        sl.key in setOf("누구", "어디", "무엇", "언제") -> "${sl.key}?"
        sl.kind == "choice" -> "${sl.key} 선택"
        else -> "${sl.key} 선택"
    }

    /** 자주 연락하는 사람(즐겨찾기 먼저). 연락처 권한이 이미 있을 때만 읽고, 없으면 묻지 않는다 */
    private fun closePeople(): List<String> {
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return emptyList()
        return runCatching {
            val out = LinkedHashSet<String>()
            contentResolver.query(android.provider.ContactsContract.Contacts.CONTENT_URI, arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME),
                "${android.provider.ContactsContract.Contacts.HAS_PHONE_NUMBER}=1", null,
                "${android.provider.ContactsContract.Contacts.STARRED} DESC, ${android.provider.ContactsContract.Contacts.LAST_TIME_CONTACTED} DESC")?.use { c ->
                while (c.moveToNext() && out.size < 6) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            }
            out.toList()
        }.getOrDefault(emptyList())
    }

    /**
     * 시작 전 질문은 전부 객관식(2026-11-20 사용자 "주관식이 너무 불편해. 객관식으로, 가능한 한 미리 선택하게. 간편하게").
     * 고를 수 있는 건 미리 골라 두고 바로 [이대로 해줘] 화면을 보여 준다. 미리 고를 수 없는 것(사람·물건처럼 지어내면 안 되는 것)만 하나씩 묻는다.
     * 직접 적기는 보기 맨 아래 한 줄로만 남긴다. 값은 앱이 받으므로 AI 가 지어낼 수 없다.
     */
    private fun form(item: DoListData.Item, key: String) {
        val ask = item.koAsk
        val all = DoForms.slots(key)
        val sp = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
        fun last(sl: DoForms.Slot) = if (sl.key in DoForms.REMEMBER) sp.getString("do_last_${sl.key}", "").orEmpty() else ""
        val vals = LinkedHashMap<DoForms.Slot, String>()
        val open = LinkedHashSet<DoForms.Slot>()          // 아직 꼭 물어봐야 하는 칸
        all.forEach { sl -> val v = DoForms.preset(ask, sl, last(sl)); vals[sl] = v.orEmpty(); if (v == null) open.add(sl) }
        var memo = ""
        val people by lazy { closePeople() }
        val dlg = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val b = Ui.vbox(this).apply { setPadding(dp(22), dp(14), dp(22), dp(26)); background = Ui.sheetBg(this@DoListActivity); isFocusable = true; isFocusableInTouchMode = true }
        dlg.setContentView(ScrollView(this).apply { addView(b) })
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dlg.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        val summary = all.size
        lateinit var show: (Int) -> Unit
        /** 고른 뒤 갈 곳: 아직 못 정한 칸이 있으면 그 칸, 없으면 확인 화면 */
        fun next() = show(all.indexOfFirst { it in open }.let { if (it < 0) summary else it })
        fun pick(sl: DoForms.Slot, v: String) { vals[sl] = v; open.remove(sl); next() }
        fun choice(t: String, on: Boolean) = text(t, 18f, if (on) 0xFFFFFFFF.toInt() else c(R.color.ink), true).apply {
            setPadding(dp(18), dp(14), dp(18), dp(14)); background = if (on) round(c(R.color.brand), dp(18).toFloat()) else round(c(R.color.card), dp(18).toFloat())
        }
        fun header(step: Int) {
            b.removeAllViews()
            b.addView(android.view.View(this).apply { background = round(c(R.color.line), dp(3).toFloat()) }, lp(dp(40), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(12) })
            val h = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
            h.addView(text("${item.emoji}  ${item.ko}", 15f, c(R.color.sub), true), lp(0, WRAP, 1f))
            if (step < summary && open.isNotEmpty()) h.addView(text("남은 질문 ${open.size}", 14f, c(R.color.sub), true))
            b.addView(h, lp(MATCH, WRAP).apply { bottomMargin = dp(18) })
        }
        fun back(step: Int) = text(if (step == summary || open.isNotEmpty()) "닫기" else "← 돌아가기", 16f, c(R.color.sub), true).apply {
            setPadding(dp(4), dp(16), dp(4), dp(4)); setOnClickListener { if (step == summary || open.isNotEmpty()) dlg.dismiss() else show(summary) }
        }
        /** 직접 적기: 그 칸 하나만, 적고 [다음] */
        fun write(sl: DoForms.Slot, step: Int) {
            header(step)
            b.addView(text(question(sl), 22f, c(R.color.ink), true), lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
            val known = vals[sl].orEmpty().takeIf { v -> v.isNotBlank() && v !in DoForms.suggest(ask, sl) && v !in sl.opts }.orEmpty()
            val box = android.widget.EditText(this).apply {
                textSize = 18f; setText(known); setSelection(known.length); hint = sl.hint.ifBlank { sl.key }; setSingleLine(true)
                if (DoForms.numeric(sl.key)) inputType = android.text.InputType.TYPE_CLASS_NUMBER
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                background = round(c(R.color.card), dp(12).toFloat(), c(R.color.line), dp(1)); setPadding(dp(14), dp(13), dp(14), dp(13))
            }
            fun done() {
                val v = box.text.toString().trim()
                if (v.isEmpty() && !sl.optional && sl.kind != "place") { android.widget.Toast.makeText(this, "${sl.key} · 한 번만 적어 주세요", android.widget.Toast.LENGTH_SHORT).show(); return }
                imm.hideSoftInputFromWindow(box.windowToken, 0); pick(sl, v)
            }
            box.setOnEditorActionListener { _, _, _ -> done(); true }
            b.addView(box, lp(MATCH, WRAP))
            b.addView(text("다음", 18f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER; background = round(c(R.color.brand), dp(26).toFloat()); setOnClickListener { done() } },
                lp(MATCH, dp(56)).apply { topMargin = dp(14) })
            b.addView(text("← 보기에서 고르기", 16f, c(R.color.sub), true).apply { setPadding(dp(4), dp(16), dp(4), dp(4)); setOnClickListener { imm.hideSoftInputFromWindow(box.windowToken, 0); show(step) } })
            box.requestFocus(); box.post { imm.showSoftInput(box, 0) }
        }
        show = { step ->
            dlg.currentFocus?.let { f -> imm.hideSoftInputFromWindow(f.windowToken, 0); f.clearFocus() }
            header(step); b.requestFocus()
            if (step < summary) {
                val sl = all[step]
                b.addView(text(question(sl), 22f, c(R.color.ink), true), lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
                val clip = if (sl.key.endsWith("주소")) runCatching {
                    (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()?.trim()?.takeIf { it.startsWith("http") }
                }.getOrNull() else null
                val opts = when (sl.kind) {
                    "date" -> listOf("오늘", "내일", "모레", "이번 주 토요일", "이번 주 일요일")
                    "time" -> sl.opts.ifEmpty { listOf("10:00", "12:00", "15:00", "18:00", "19:00", "20:00") }
                    "count" -> if (sl.key == "박") listOf("1박", "2박", "3박", "4박") else listOf("1명", "2명", "3명", "4명", "5명 이상")
                    "place" -> listOf("근처에서 찾아 줘")
                    "choice" -> sl.opts.filter { !it.startsWith("직접") }
                    else -> (listOf(last(sl)) + (if (sl.key in setOf("누구", "받는 사람")) people else emptyList()) + listOfNotNull(clip) +
                        DoForms.suggest(ask, sl).filter { clip == null || it != "복사해 둔 주소 쓰기" }).filter { it.isNotBlank() }.distinct()
                }.let { if (sl.optional && sl.kind != "place") it + "상관없음" else it }
                val now = vals[sl].orEmpty()
                opts.forEach { v ->
                    val on = if (v == "근처에서 찾아 줘" || v == "상관없음") now.isEmpty() && sl !in open else now == v
                    b.addView(choice(v, on).apply {
                        setOnClickListener { pick(sl, if (v == "근처에서 찾아 줘" || v == "상관없음") "" else v) }
                    }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                }
                val cal = java.util.Calendar.getInstance()
                if (sl.kind == "date" || DoForms.calendar(sl.key)) b.addView(choice("📅 달력에서 고르기", false).apply {
                    setOnClickListener {
                        android.app.DatePickerDialog(this@DoListActivity, { _, y, m, d ->
                            pick(sl, (if (sl.key == "생년월일") "${y}년 " else "") + (if (sl.key == "음력 생일") "음력 " else "") + "${m + 1}월 ${d}일")
                        }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).show()
                    }
                }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                if (sl.kind == "time") b.addView(choice("🕒 시계에서 고르기", false).apply {
                    setOnClickListener { android.app.TimePickerDialog(this@DoListActivity, { _, h, mi -> pick(sl, "%02d:%02d".format(h, mi)) }, 19, 0, true).show() }
                }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                // 직접 적기는 맨 아래 한 줄로만(날짜·시각·인원은 달력·시계·보기로 충분)
                if (sl.kind in setOf("text", "choice", "place")) b.addView(choice(if (now.isNotBlank() && now !in opts) "✏️ $now" else "✏️ 직접 적기", now.isNotBlank() && now !in opts).apply {
                    setOnClickListener { write(sl, step) }
                }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                b.addView(back(step))
            } else {
                // 확인 화면: 미리 고른 것까지 다 보여 주고, 줄을 누르면 그 칸만 고친다
                b.addView(text("이대로 할까요?", 22f, c(R.color.ink), true), lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
                all.forEachIndexed { i, sl ->
                    val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); background = round(c(R.color.card), dp(14).toFloat()); setOnClickListener { show(i) } }
                    r.addView(text(sl.key, 16f, c(R.color.sub)), lp(dp(96), WRAP))
                    r.addView(text(vals[sl].orEmpty().ifBlank { if (sl.kind == "place") "근처에서 찾기" else "상관없음" }, 16f, c(R.color.ink), true), lp(0, WRAP, 1f))
                    r.addView(text("바꾸기", 14f, c(R.color.brand), true))
                    b.addView(r, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
                }
                // 더 적을 게 있을 때만 여는 칸(기본은 접어 둔다)
                val more = android.widget.EditText(this).apply {
                    textSize = 17f; setText(memo); hint = "예: 창가 자리, 조용한 곳"; minLines = 2; visibility = if (memo.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
                    background = round(c(R.color.card), dp(12).toFloat(), c(R.color.line), dp(1)); setPadding(dp(14), dp(13), dp(14), dp(13))
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun afterTextChanged(e: android.text.Editable?) { memo = e?.toString()?.trim().orEmpty() }
                        override fun beforeTextChanged(a: CharSequence?, x: Int, y: Int, z: Int) {}
                        override fun onTextChanged(a: CharSequence?, x: Int, y: Int, z: Int) {}
                    })
                }
                b.addView(text("✏️ 더 알려 줄 것 (선택)", 15f, c(R.color.sub), true).apply {
                    setPadding(dp(4), dp(12), dp(4), dp(8)); setOnClickListener { more.visibility = android.view.View.VISIBLE; more.requestFocus(); more.post { imm.showSoftInput(more, 0) } }
                })
                b.addView(more, lp(MATCH, WRAP))
                b.addView(text("보내기·예약·결제는 마지막에 직접 눌러요.", 14f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(8) })
                b.addView(text("이대로 해줘", 18f, 0xFFFFFFFF.toInt(), true).apply {
                    gravity = Gravity.CENTER; background = round(c(R.color.brand), dp(26).toFloat())
                    setOnClickListener {
                        sp.edit().apply { all.filter { it.key in DoForms.REMEMBER && vals[it].orEmpty().isNotBlank() }.forEach { putString("do_last_${it.key}", vals[it]) } }.apply()
                        dlg.dismiss()
                        go(DoForms.compose(ask, vals.toList(), memo), key, item.ko, form = true)
                    }
                }, lp(MATCH, dp(56)).apply { topMargin = dp(18) })
                b.addView(back(step))
            }
        }
        next()
        dlg.show()
    }

    /** 지금 AI 로 안 되는 일이면 먼저 설명(Capability) — [AI 바꾸기] 또는 [그래도 해 보기] */
    private fun withCapability(key: String, go: () -> Unit) {
        val why = Capability.missing(this, key) ?: return go()
        android.app.AlertDialog.Builder(this).setTitle(getString(R.string.cap_title)).setMessage(why)
            .setPositiveButton(getString(R.string.cap_change)) { _, _ -> startActivity(Intent(this, AiModelActivity::class.java)) }
            .setNegativeButton(getString(R.string.cap_try)) { _, _ -> go() }.show()
    }

    /** 메인 대화로 돌아가 그 부탁을 바로 시작 */
    private fun go(ask: String, key: String, title: String = "", form: Boolean = false) {
        startActivity(Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_ASK, ask).putExtra(EXTRA_SKILL, key).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_FORM, form))
        finish()
    }
}
