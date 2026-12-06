package com.kekestudio.kimchi

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.regular
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text
import org.json.JSONObject

/**
 * 예약 모드 화면. 탭 셋: 예약(요약·날짜별 카드·확정·직접 추가) · 받기 설정(문자·전화·자동 응대·문자 시험) · 가게 정보.
 */
class ShopActivity : AppCompatActivity() {
    private lateinit var box: LinearLayout
    private val fields = HashMap<String, EditText>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply { setBackgroundColor(c(R.color.bg)) }
        box = Ui.vbox(this).apply { setPadding(dp(18), dp(18), dp(18), dp(40)) }
        scroll.addView(box); setContentView(Tabs.page(this, scroll, Tabs.BOOKING)); paint()
    }

    private fun card() = Ui.vbox(this).apply { background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(14)) }
        .also { box.addView(it, lp(MATCH, WRAP).apply { topMargin = dp(12) }) }
    private fun head(t: String) = box.addView(text(t, 13f, c(R.color.sub), true), lp(MATCH, WRAP).apply { topMargin = dp(22) })
    private fun field(card: LinearLayout, key: String, label: String, value: String, hint: String, lines: Int = 1, number: Boolean = false) {
        card.addView(text(label, 12f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(8) })
        val e = EditText(this).apply {
            setText(value); this.hint = hint; typeface = regular(); textSize = 15f; setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub))
            background = round(c(R.color.soft), dp(12).toFloat()); setPadding(dp(12), dp(9), dp(12), dp(9))
            if (lines > 1) { minLines = lines; gravity = Gravity.TOP; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE } else { setSingleLine(); if (number) inputType = InputType.TYPE_CLASS_NUMBER }
        }
        fields[key] = e; card.addView(e, lp(MATCH, WRAP).apply { topMargin = dp(4) })
    }

    /** 0 예약 · 1 받기 설정 · 2 가게 정보. 한 화면에 다 몰아 두지 않는다(2026-11-20 사용자 "너무 한 화면에 다 박아 놓았잖아") */
    private var tab = -1

    private fun paint() {
        box.removeAllViews(); fields.clear()
        val p = Shop.profile(this)
        if (tab < 0) tab = if (p.optString("name").isBlank()) 2 else if (!p.optBoolean("on")) 1 else 0
        // 제목 + 켜짐 상태
        val top = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(text("예약 모드", 26f, c(R.color.ink), true), lp(0, WRAP, 1f))
        val on = p.optBoolean("on")
        top.addView(text(if (on) "받는 중" else "꺼짐", 13f, if (on) 0xFFFFFFFF.toInt() else c(R.color.sub), true).apply {
            background = round(c(if (on) R.color.brand else R.color.soft), dp(14).toFloat()); setPadding(dp(12), dp(6), dp(12), dp(6)) })
        box.addView(top)
        // 탭
        val tabs = Ui.hbox(this).apply { background = round(c(R.color.card), dp(22).toFloat()); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        listOf("예약", "받기 설정", "가게 정보").forEachIndexed { i, name ->
            tabs.addView(text(name, 15f, c(if (i == tab) R.color.ink else R.color.sub), true).apply {
                gravity = Gravity.CENTER; if (i == tab) background = round(c(R.color.soft), dp(18).toFloat())
                contentDescription = name; setOnClickListener { if (tab != i) { save(); tab = i; paint() } } }, lp(0, dp(40), 1f))
        }
        box.addView(tabs, lp(MATCH, WRAP).apply { topMargin = dp(14) })
        when (tab) { 0 -> paintBookings(p); 1 -> paintReceive(p); else -> paintInfo(p) }
    }

    // ───────── 예약 탭: 예약 전문 화면처럼(주간 날짜 줄 → 그날의 시간표) ─────────
    private fun source(b: JSONObject) = when (b.optString("note")) { "전화" -> "📞 전화"; "직접" -> "✍️ 직접"; else -> "💬 문자" }
    private fun who(b: JSONObject) = b.optString("name").ifBlank { "손님 " + b.optString("number").takeLast(4) }
    /** 보고 있는 날짜와 주(0 = 오늘부터 7일) */
    private var day = ""; private var week = 0
    private val WD = listOf("일", "월", "화", "수", "목", "금", "토")

    private fun paintBookings(p: JSONObject) {
        val today = Shop.today(); val tomorrow = Shop.dayPlus(1)
        if (day.isEmpty()) day = today
        val live = Shop.list(Shop.bookings(this)).filter { it.optString("status") in setOf("ok", "req") && it.optString("date") >= today }
            .sortedBy { it.optString("date") + it.optString("time") }
        // 요약 세 칸
        val sum = Ui.hbox(this)
        listOf("오늘" to live.count { it.optString("date") == today }, "내일" to live.count { it.optString("date") == tomorrow }, "확정 전" to live.count { it.optString("status") == "req" })
            .forEachIndexed { i, (name, n) ->
                val t = Ui.vbox(this).apply { background = round(c(R.color.card), dp(18).toFloat()); setPadding(dp(14), dp(10), dp(14), dp(10)); contentDescription = "$name ${n}건" }
                t.addView(text(name, 12f, c(R.color.sub))); t.addView(text("$n", 22f, c(if (i == 2 && n > 0) R.color.brand else R.color.ink), true))
                sum.addView(t, lp(0, WRAP, 1f).apply { if (i > 0) marginStart = dp(8) })
            }
        box.addView(sum, lp(MATCH, WRAP).apply { topMargin = dp(14) })

        // 확정을 기다리는 예약: 어느 날이든 맨 위에서 바로 보인다
        val waiting = live.filter { it.optString("status") == "req" }
        if (waiting.isNotEmpty()) {
            val w = Ui.vbox(this).apply { background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(16), dp(12), dp(16), dp(8)) }
            w.addView(text("확정을 기다리는 예약", 13f, c(R.color.brand), true))
            waiting.take(5).forEach { b ->
                val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)); contentDescription = "확정 대기 ${who(b)}"; setOnClickListener { detail(b) } }
                r.addView(text("${Shop.dayWord(b.optString("date"))} ${b.optString("time")}", 14f, c(R.color.sub)), lp(WRAP, WRAP).apply { marginEnd = dp(10) })
                r.addView(text(who(b) + (if (b.optString("menu").isNotBlank()) " · ${b.optString("menu")}" else ""), 15f, c(R.color.ink), true), lp(0, WRAP, 1f))
                r.addView(Ui.run { icon(R.drawable.ic5_caret_right, c(R.color.sub)) }, lp(dp(16), dp(16)))
                w.addView(r)
            }
            box.addView(w, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }

        // 주간 날짜 줄: ‹ 기간 › + 일곱 칸(요일·날짜·예약 수)
        val days = (0..6).map { Shop.dayPlus(week * 7 + it) }
        if (day !in days) day = days.first()
        val nav = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun arrow(icon: Int, name: String, on: Boolean, go: () -> Unit) = Ui.run { icon(icon, c(if (on) R.color.ink else R.color.line)) }.apply {
            contentDescription = name; setPadding(dp(9), dp(9), dp(9), dp(9)); background = round(c(R.color.card), dp(18).toFloat()); if (on) setOnClickListener { go() } }
        nav.addView(arrow(R.drawable.ic5_arrow_left, "이전 주", week > 0) { week--; day = ""; paint() }, lp(dp(36), dp(36)))
        nav.addView(text("${Shop.dayWord(days.first()).substringBefore("(")} – ${Shop.dayWord(days.last()).substringBefore("(")}", 15f, c(R.color.ink), true).apply { gravity = Gravity.CENTER }, lp(0, WRAP, 1f))
        if (week != 0) nav.addView(pill("이번 주로", c(R.color.soft), c(R.color.ink)) { week = 0; day = today; paint() }, lp(WRAP, dp(36)).apply { marginEnd = dp(8) })
        nav.addView(arrow(R.drawable.ic5_arrow_right, "다음 주", week < 8) { week++; day = ""; paint() }, lp(dp(36), dp(36)))
        box.addView(nav, lp(MATCH, WRAP).apply { topMargin = dp(16) })
        val strip = Ui.hbox(this)
        days.forEach { d ->
            val n = live.count { it.optString("date") == d }; val sel = d == day
            val wd = Shop.weekday(d) ?: 0; val closed = p.optString("closed").contains(WD[wd])
            val cell = Ui.vbox(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(8), 0, dp(8)); background = round(c(if (sel) R.color.brand else R.color.card), dp(16).toFloat())
                contentDescription = "${Shop.dayWord(d)} ${n}건"; setOnClickListener { day = d; paint() } }
            cell.addView(text(if (d == today) "오늘" else WD[wd], 12f, if (sel) 0xFFFFFFFF.toInt() else c(if (wd == 0) R.color.brand else R.color.sub)).apply { gravity = Gravity.CENTER })
            cell.addView(text(d.takeLast(2).trimStart('0'), 18f, if (sel) 0xFFFFFFFF.toInt() else c(if (closed) R.color.sub else R.color.ink), true).apply { gravity = Gravity.CENTER })
            cell.addView(text(if (closed) "휴무" else if (n > 0) "$n" else "·", 11f, if (sel) 0xFFFFFFFF.toInt() else c(if (n > 0) R.color.brand else R.color.sub), n > 0).apply { gravity = Gravity.CENTER })
            strip.addView(cell, lp(0, WRAP, 1f).apply { if (d != days.first()) marginStart = dp(5) })
        }
        box.addView(strip, lp(MATCH, WRAP).apply { topMargin = dp(10) })

        // 그날의 시간표
        val mine = live.filter { it.optString("date") == day }
        val open = Shop.mins(p.optString("open", "10:00")) ?: 600; val close = (Shop.mins(p.optString("close", "20:00")) ?: 1200).let { if (it <= open) open + 60 else it }
        val closedDay = p.optString("closed").contains(WD[Shop.weekday(day) ?: 0])
        val step = maxOf(p.optInt("slot", 60), 30)
        val grid = !closedDay && step < 720
        val slots = if (grid) generateSequence(open) { it + step }.takeWhile { it < close }.toList() else emptyList()
        val freeN = slots.count { t -> Shop.why(p, live, day, Shop.hm(t), "", 1, today, Shop.nowMin()) == null }
        val headRow = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        headRow.addView(text("${when (day) { today -> "오늘 · "; tomorrow -> "내일 · "; else -> "" }}${Shop.dayWord(day)}", 18f, c(R.color.ink), true), lp(0, WRAP, 1f))
        headRow.addView(text(if (closedDay) "쉬는 날" else "예약 ${mine.size} · 빈 시간 $freeN", 13f, c(R.color.sub)).apply { contentDescription = "예약 ${mine.size}건" })
        box.addView(headRow, lp(MATCH, WRAP).apply { topMargin = dp(20) })
        box.addView(pill("＋ 예약 직접 추가", c(R.color.soft), c(R.color.ink)) { addSheet(day, "") }, lp(MATCH, dp(44)).apply { topMargin = dp(10) })

        fun block(b: JSONObject): View {
            val req = b.optString("status") == "req"
            val v = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(c(R.color.card), dp(16).toFloat()); setPadding(0, 0, dp(12), 0)
                contentDescription = Shop.line(b) + " · " + source(b) + if (req) " · 확정 전" else ""; setOnClickListener { detail(b) } }
            v.addView(View(this).apply { background = round(c(if (req) R.color.brand else R.color.ok), dp(3).toFloat()) }, lp(dp(5), dp(44)).apply { marginStart = dp(8); marginEnd = dp(12) })
            val t = Ui.vbox(this).apply { setPadding(0, dp(10), 0, dp(10)) }
            t.addView(text(who(b) + if (b.optInt("people") > 1) " · ${b.optInt("people")}명" else "", 16f, c(R.color.ink), true))
            val dur = Shop.duration(p, b.optString("menu"))
            t.addView(text(listOfNotNull(b.optString("time") + "–" + Shop.hm((Shop.mins(b.optString("time")) ?: 0) + dur), b.optString("menu").takeIf { it.isNotBlank() }, "확정 전".takeIf { req }).joinToString(" · "),
                13f, c(if (req) R.color.brand else R.color.sub)), lp(WRAP, WRAP).apply { topMargin = dp(2) })
            v.addView(t, lp(0, WRAP, 1f))
            v.addView(text(source(b), 12f, c(R.color.sub), true).apply { background = round(c(R.color.soft), dp(12).toFloat()); setPadding(dp(9), dp(5), dp(9), dp(5)) })
            return v
        }
        fun line(label: String, content: View) {
            val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
            r.addView(text(label, 13f, c(R.color.sub)).apply { gravity = Gravity.END }, lp(dp(46), WRAP).apply { marginEnd = dp(10) })
            r.addView(content, lp(0, WRAP, 1f))
            box.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        }
        if (!grid) {
            // 쉬는 날이거나 하루 단위(숙박) 업종: 시간표 없이 그날 예약만
            if (mine.isEmpty()) box.addView(text(if (closedDay) "쉬는 날이에요" else "이 날은 예약이 없어요", 15f, c(R.color.sub)).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP).apply { topMargin = dp(36) })
            mine.forEach { b -> line(b.optString("time"), block(b)) }
        } else {
            val placed = HashSet<String>()
            slots.forEach { t ->
                val here = mine.filter { b -> val m = Shop.mins(b.optString("time")) ?: -1; m >= t && m < t + step }
                here.forEach { placed.add(it.optString("id")) }
                // 앞 예약이 이 칸까지 이어지는지(펌 120분 같은 긴 메뉴)
                val busy = here.isEmpty() && mine.any { b -> val m = Shop.mins(b.optString("time")) ?: return@any false; m < t && m + Shop.duration(p, b.optString("menu")) > t }
                if (here.isNotEmpty()) here.forEachIndexed { i, b -> line(if (i == 0) Shop.hm(t) else "", block(b)) }
                else {
                    val past = day == today && t + step <= Shop.nowMin()
                    if (past) return@forEach   // 오늘의 지나간 빈 시간은 줄이지 않고 아예 뺀다
                    val empty = text(if (busy) "앞 예약 진행 중" else if (past) "" else "＋", 13f, c(R.color.line)).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, 0, 0); background = round(if (busy) c(R.color.card) else 0, dp(12).toFloat()).also { if (!busy) it.setStroke(dp(1), c(R.color.card)) }
                        if (!busy && !past) { contentDescription = "${Shop.hm(t)} 빈 시간"; setOnClickListener { addSheet(day, Shop.hm(t)) } } }
                    line(Shop.hm(t), empty.also { it.minimumHeight = dp(40) })
                }
            }
            // 영업시간 밖에 잡힌 예약도 빠뜨리지 않는다
            mine.filter { it.optString("id") !in placed }.forEach { b -> line(b.optString("time"), block(b)) }
        }
    }

    /** 예약 한 건: 자세히 보고 확정·취소·대화 보기 */
    private fun detail(b: JSONObject) {
        val p = Shop.profile(this); val req = b.optString("status") == "req"
        val dlg = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = Ui.vbox(this).apply { setPadding(dp(20), dp(20), dp(20), dp(28)); background = Ui.sheetBg(this@ShopActivity) }
        val h = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        h.addView(text(who(b), 22f, c(R.color.ink), true), lp(0, WRAP, 1f))
        h.addView(text(if (req) "확정 전" else "확정", 12f, 0xFFFFFFFF.toInt(), true).apply { background = round(c(if (req) R.color.brand else R.color.ok), dp(12).toFloat()); setPadding(dp(10), dp(5), dp(10), dp(5)) })
        v.addView(h)
        val info = Ui.vbox(this).apply { background = round(c(R.color.card), dp(18).toFloat()); setPadding(dp(16), dp(6), dp(16), dp(6)) }
        fun row(k: String, t: String) { if (t.isBlank()) return
            val r = Ui.hbox(this).apply { setPadding(0, dp(9), 0, dp(9)) }
            r.addView(text(k, 14f, c(R.color.sub)), lp(dp(72), WRAP)); r.addView(text(t, 15f, c(R.color.ink), true), lp(0, WRAP, 1f)); info.addView(r) }
        row("날짜", Shop.dayWord(b.optString("date")))
        row("시간", b.optString("time") + "–" + Shop.hm((Shop.mins(b.optString("time")) ?: 0) + Shop.duration(p, b.optString("menu"))))
        row("메뉴", b.optString("menu")); row("인원", if (b.optInt("people") > 1) "${b.optInt("people")}명" else "")
        row("연락처", b.optString("number").let { n -> if (n.length >= 8) n.take(3) + "-••••-" + n.takeLast(4) else "" }); row("받은 곳", source(b))
        v.addView(info, lp(MATCH, WRAP).apply { topMargin = dp(14) })
        if (req) v.addView(pill("확정", c(R.color.brand), 0xFFFFFFFF.toInt()) { dlg.dismiss(); confirm(b) }, lp(MATCH, dp(48)).apply { topMargin = dp(16) })
        val more = Ui.hbox(this)
        if (Shop.talkOf(this, b.optString("number")).length() > 0) more.addView(pill("대화 보기", c(R.color.soft), c(R.color.ink)) { dlg.dismiss(); talk(b) }, lp(0, dp(46), 1f).apply { marginEnd = dp(8) })
        more.addView(pill("예약 취소", c(R.color.soft), c(R.color.ink)) { dlg.dismiss(); cancel(b) }, lp(0, dp(46), 1f))
        v.addView(more, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        dlg.setContentView(ScrollView(this).apply { addView(v) }); dlg.show()
    }

    /** 확정 전 예약을 확정: 손님에게 보낼 문자를 먼저 보여 주고, 눌러야 보낸다 */
    private fun confirm(b: JSONObject) {
        val p = Shop.profile(this)
        val body = "[${p.optString("name", "예약 안내")}] ${Shop.dayWord(b.optString("date"))} ${Shop.timeWord(b.optString("time"))}" +
            (if (b.optString("menu").isNotBlank()) " ${b.optString("menu")}" else "") + " 예약이 확정되었습니다." + Shop.place(p).let { if (it.isEmpty()) "" else "\n$it" }
        val canText = Shop.isMobile(b.optString("number"))
        val d = androidx.appcompat.app.AlertDialog.Builder(this).setTitle("예약을 확정할까요?").setMessage(if (canText) "손님에게 보낼 문자:\n$body" else "${Shop.line(b)}")
            .setNeutralButton(if (canText) "문자 없이 확정" else "확정") { _, _ -> Shop.setStatus(this, b.optString("id"), "ok"); paint() }.setNegativeButton("닫기", null)
        if (canText) d.setPositiveButton("확정하고 문자 보내기") { _, _ -> Shop.setStatus(this, b.optString("id"), "ok"); Sms.send(this, b.optString("number"), body); Shop.say(this, b.optString("number"), "me", body); paint() }
        d.show()
    }

    /** 이 손님과 주고받은 문자 */
    private fun talk(b: JSONObject) {
        val t = Shop.talkOf(this, b.optString("number"))
        val lines = (0 until t.length()).map { t.getJSONObject(it) }.takeLast(12).joinToString("\n\n") { (if (it.optString("who") == "me") "가게: " else "손님: ") + it.optString("text") }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(b.optString("name").ifBlank { "손님 " + b.optString("number").takeLast(4) }).setMessage(lines).setPositiveButton("닫기", null).show()
    }

    /** 전화·문자가 아닌 예약(방문·메신저)을 사장님이 직접 적는다. 찬 시간·쉬는 날은 앱이 막는다 */
    private fun addSheet(dateInit: String, timeInit: String) {
        val p = Shop.profile(this)
        val dlg = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val v = Ui.vbox(this).apply { setPadding(dp(20), dp(18), dp(20), dp(28)); background = Ui.sheetBg(this@ShopActivity) }
        v.addView(text("예약 직접 추가", 20f, c(R.color.ink), true))
        fun input(label: String, value: String, hint: String, number: Boolean = false): EditText {
            v.addView(text(label, 12f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(12) })
            return EditText(this).apply { setText(value); this.hint = hint; typeface = regular(); textSize = 15f; setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub)); setSingleLine()
                background = round(c(R.color.soft), dp(12).toFloat()); setPadding(dp(12), dp(9), dp(12), dp(9)); if (number) inputType = InputType.TYPE_CLASS_PHONE }.also { v.addView(it, lp(MATCH, WRAP).apply { topMargin = dp(4) }) }
        }
        val name = input("손님 이름", "", "예: 김민지")
        val phone = input("연락처 (선택)", "", "010-0000-0000", number = true)
        var date = dateInit.ifEmpty { Shop.dayPlus(1) }
        v.addView(text("날짜", 12f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(12) })
        val days = ((0..6).map { Shop.dayPlus(it) } + date).distinct().sorted()
        val dayBox = Ui.vbox(this); v.addView(dayBox, lp(MATCH, WRAP).apply { topMargin = dp(4) })
        fun label(d: String) = when (d) { Shop.today() -> "오늘"; Shop.dayPlus(1) -> "내일"; else -> Shop.dayWord(d).substringAfter("월 ") }
        fun drawDays() { dayBox.removeAllViews(); dayBox.addView(wrap(days.map(::label), label(date)) { picked -> date = days.first { label(it) == picked }; drawDays() }) }
        drawDays()
        val time = input("시각", timeInit, "예: 14:00")
        val items = Shop.menu(p.optString("menu")).map { it.name }
        var item = items.firstOrNull().orEmpty()
        if (items.isNotEmpty()) {
            v.addView(text("메뉴", 12f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(12) })
            val itemBox = Ui.vbox(this); v.addView(itemBox, lp(MATCH, WRAP).apply { topMargin = dp(4) })
            fun drawItems() { itemBox.removeAllViews(); itemBox.addView(wrap(items, item) { item = it; drawItems() }) }
            drawItems()
        }
        val people = if (Shop.needsPeople(p)) input("인원", "2", "2", number = true) else null
        v.addView(pill("장부에 적기", c(R.color.brand), 0xFFFFFFFF.toInt()) {
            val hm = Shop.mins(time.text.toString().trim().replace(Regex("^(\\d{1,2})$"), "$1:00"))?.let(Shop::hm)
            if (hm == null) { Toast.makeText(this, "시각을 14:00처럼 적어 주세요", Toast.LENGTH_SHORT).show(); return@pill }
            val n = people?.text?.toString()?.toIntOrNull()?.coerceIn(1, 99) ?: 1
            val no = Shop.why(p, Shop.list(Shop.bookings(this)), date, hm, item, n, Shop.today(), Shop.nowMin())
            if (no != null) { Toast.makeText(this, "이 시간은 받을 수 없어요: $no", Toast.LENGTH_LONG).show(); return@pill }
            Shop.add(this, phone.text.toString().filter { it.isDigit() }, name.text.toString().trim(), date, hm, n, item, "직접", "ok")
            dlg.dismiss(); day = date; paint()
        }, lp(MATCH, dp(48)).apply { topMargin = dp(18) })
        dlg.setContentView(ScrollView(this).apply { addView(v) }); dlg.show()
    }

    // ───────── 받기 설정 탭 ─────────
    private var resumedOnce = false
    override fun onResume() { super.onResume(); if (resumedOnce && tab == 1) paint(); resumedOnce = true }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) { super.onRequestPermissionsResult(requestCode, permissions, grantResults); if (requestCode == 77) paint() }
    private fun paintReceive(p: JSONObject) {
        // 켜기 · 자동 응대
        val sw = card()
        fun toggle(title: String, sub: String, key: String) {
            val on = p.optBoolean(key)
            val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
            val l = Ui.vbox(this); l.addView(text(title, 16f, c(R.color.ink), true)); l.addView(text(sub, 12f, c(R.color.sub)))
            r.addView(l, lp(0, WRAP, 1f))
            r.addView(pill(if (on) "켜짐" else "꺼짐", if (on) c(R.color.brand) else c(R.color.soft), if (on) 0xFFFFFFFF.toInt() else c(R.color.ink)) {
                if (key == "auto" && !on) androidx.appcompat.app.AlertDialog.Builder(this).setTitle("자동 응대를 켤까요?")
                    .setMessage("손님 문자에 JAI가 가게 이름으로 바로 답장을 보냅니다. 꺼 두면 답장 초안만 만들고 사장님이 눌러야 나갑니다.")
                    .setPositiveButton("켜기") { _, _ -> save(); Shop.saveProfile(this, Shop.profile(this).put(key, true)); paint() }.setNegativeButton("취소", null).show()
                else { save(); Shop.saveProfile(this, Shop.profile(this).put(key, !on)); paint() }
            }, lp(WRAP, dp(40)))
            sw.addView(r)
        }
        toggle("예약 모드", "손님 전화·문자 예약을 받아 장부에 적어요", "on")
        // 문자 예약: 손님이 보낸 예약 문자를 알아보고 장부에 적는다
        run {
            val on = p.optBoolean("on") && p.optBoolean("sms", true)
            val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
            val l = Ui.vbox(this); l.addView(text("문자 예약 받기", 16f, c(R.color.ink), true))
            l.addView(text("손님 예약 문자를 읽어 예약을 적고 답장을 준비해요", 12f, c(R.color.sub)))
            r.addView(l, lp(0, WRAP, 1f))
            r.addView(pill(if (on) "켜짐" else "꺼짐", if (on) c(R.color.brand) else c(R.color.soft), if (on) 0xFFFFFFFF.toInt() else c(R.color.ink)) {
                save(); val q = Shop.profile(this)
                if (!q.optBoolean("on")) q.put("on", true).put("sms", true) else q.put("sms", !q.optBoolean("sms", true))
                Shop.saveProfile(this, q); paint()
            }, lp(WRAP, dp(40)))
            sw.addView(r)
        }
        // 전화 예약: 못 받은 전화를 070 AI 비서가 받아 예약을 적는다(AI 전화가 연결돼 있어야 한다)
        run {
            val linked = AiTel.configured(this); val on = linked && p.optBoolean("on") && p.optBoolean("call", true)
            val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
            val l = Ui.vbox(this); l.addView(text("전화 예약 받기", 16f, c(R.color.ink), true))
            l.addView(text(if (linked) "못 받은 전화를 AI가 가게 이름으로 받아 예약을 적어요" else "AI 전화를 먼저 연결해야 해요", 12f, c(R.color.sub)))
            r.addView(l, lp(0, WRAP, 1f))
            r.addView(pill(if (!linked) "연결하기" else if (on) "켜짐" else "꺼짐", if (on) c(R.color.brand) else c(R.color.soft), if (on) 0xFFFFFFFF.toInt() else c(R.color.ink)) {
                if (!linked) startActivity(android.content.Intent(this, AiTelActivity::class.java))
                else { save(); Shop.saveProfile(this, Shop.profile(this).put("call", !p.optBoolean("call", true))); CallGuideSync.pushAsync(this, force = true); paint() }
            }, lp(WRAP, dp(40)))
            sw.addView(r)
        }
        toggle("자동 응대", "켜면 답장을 바로 보내요. 끄면 초안만", "auto")
        // 문자를 실제로 받을 수 없는 상태면 여기서 바로 알려 준다(조용히 안 되는 일이 없게)
        if (Shop.smsOn(this)) {
            val granted = listOf(android.Manifest.permission.RECEIVE_SMS, android.Manifest.permission.SEND_SMS, android.Manifest.permission.READ_SMS)
                .all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
            val why = when { !Sms.allowed(this) -> "JAI를 기본 디지털 어시스턴트로 지정해야 문자 예약을 받을 수 있어요"; !granted -> "문자 권한을 허용해야 문자 예약을 받을 수 있어요"; else -> null }
            if (why != null) {
                val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
                r.addView(text("⚠ $why", 13f, c(R.color.brand), true), lp(0, WRAP, 1f))
                r.addView(pill(if (!Sms.allowed(this)) "지정하기" else "허용하기", c(R.color.brand), 0xFFFFFFFF.toInt()) {
                    if (!Sms.allowed(this)) runCatching { startActivity(android.content.Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                    else requestPermissions(arrayOf(android.Manifest.permission.RECEIVE_SMS, android.Manifest.permission.SEND_SMS, android.Manifest.permission.READ_SMS), 77)
                }, lp(WRAP, dp(40)))
                sw.addView(r)
            }
            // 채팅+(RCS)로 온 문자는 알림으로만 읽을 수 있다. 알림 접근이 꺼져 있으면 일반 문자(SMS)만 받는다
            if (why == null && !Messengers.enabled(this)) {
                val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
                r.addView(text("⚠ 채팅+(RCS)로 온 예약 문자도 받으려면 알림 접근을 켜 주세요. 지금은 일반 문자만 받아요", 13f, c(R.color.brand), true), lp(0, WRAP, 1f))
                r.addView(pill("켜기", c(R.color.brand), 0xFFFFFFFF.toInt()) { runCatching { Messengers.openSettings(this) } }, lp(WRAP, dp(40)))
                sw.addView(r)
            }
        }


        // 문자 시험: 실제로 보내지 않고 답장만 미리 본다
        head("문자 시험 (보내지 않음)")
        val tc = card()
        val tin = EditText(this).apply { hint = "예: 내일 오후 2시 커트 예약 되나요?"; typeface = regular(); textSize = 15f; setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub))
            background = round(c(R.color.soft), dp(12).toFloat()); setPadding(dp(12), dp(9), dp(12), dp(9)); setSingleLine() }
        tc.addView(tin, lp(MATCH, WRAP))
        val tout = text("", 15f, c(R.color.ink)).apply { visibility = View.GONE; setLineSpacing(dp(3).toFloat(), 1f) }
        tc.addView(pill("답장 미리 보기", c(R.color.soft), c(R.color.ink)) { v ->
            val t = tin.text.toString().trim(); if (t.isEmpty()) return@pill
            save(); v.isEnabled = false; tout.visibility = View.VISIBLE; tout.setTextColor(c(R.color.sub)); tout.text = "읽는 중…"
            Thread {
                val d = runCatching { Shop.handle(applicationContext, "01000000000", t, dry = true) }.getOrNull()
                runOnUiThread { if (isFinishing) return@runOnUiThread; v.isEnabled = true; tout.setTextColor(c(R.color.ink))
                    tout.text = if (d == null) "읽지 못했어요. 다시 시도해 주세요" else (if (d.reply.isBlank()) "(예약과 상관없는 문자로 보고 답하지 않아요)" else d.reply) +
                        when (d?.act) { "book" -> "\n→ 장부: ${d.date} ${d.time} 예약"; "change" -> "\n→ 장부: ${d.date} ${d.time} 로 변경"; "cancel" -> "\n→ 장부: 취소"; else -> if (d?.note.isNullOrBlank()) "" else "\n→ ${d?.note}" } }
            }.start()
        }, lp(MATCH, dp(44)).apply { topMargin = dp(8) })
        tc.addView(tout, lp(MATCH, WRAP).apply { topMargin = dp(10) })

    }

    // ───────── 가게 정보 탭 ─────────
    private fun paintInfo(p: JSONObject) {
        // 가게 정보
        head("가게 정보")
        val kc = card(); kc.addView(text("업종", 12f, c(R.color.sub)))
        // 큰 분류 → 세부 업종. 옆으로 밀지 않고 여러 줄로 감싼다(2026-11-20 사용자 "업종이 잘려서 보여", "업종을 더 많이 자세하게")
        val kind = p.optString("kind")
        val g = group ?: Shop.groupOf(kind) ?: Shop.GROUPS.first()
        kc.addView(wrap(Shop.GROUPS, g) { save(); group = it; paint() }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        kc.addView(text("세부 업종을 누르면 기본값이 채워져요", 12f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(12) })
        kc.addView(wrap(Shop.PRESETS.filter { it.group == g }.map { it.kind }, kind) { k ->
            save(); val ps = Shop.PRESETS.first { it.kind == k }
            val q = Shop.profile(this); val old = Shop.PRESETS.firstOrNull { it.kind == q.optString("kind") }?.menu.orEmpty()
            q.put("kind", ps.kind).put("slot", ps.slot).put("cap", ps.cap)
            // 메뉴가 비었거나 앞 업종의 기본값 그대로면 새 업종 기본값으로 바꾼다(손으로 고친 메뉴는 그대로)
            if (q.optString("menu").isBlank() || q.optString("menu").trim() == old.trim()) q.put("menu", ps.menu)
            Shop.saveProfile(this, q); paint()
        }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        field(kc, "name", "가게 이름", p.optString("name"), "예: 홍대 헤어")
        field(kc, "addr", "주소", p.optString("addr"), "예: 서울 마포구 양화로 100, 2층", lines = 2)
        field(kc, "way", "오는 방법 (역·출구·주차)", p.optString("way"), "예: 2호선 홍대입구역 9번 출구에서 걸어서 3분, 1층 편의점 건물", lines = 2)
        field(kc, "open", "여는 시각", p.optString("open", "10:00"), "10:00"); field(kc, "close", "닫는 시각", p.optString("close", "20:00"), "20:00")
        field(kc, "closed", "쉬는 요일", p.optString("closed"), "예: 일, 월")
        field(kc, "slot", "예약 간격(분)", p.optInt("slot", 60).toString(), "60", number = true); field(kc, "cap", "같은 시간에 받는 예약 수", p.optInt("cap", 1).toString(), "1", number = true)
        field(kc, "menu", "메뉴·서비스 (한 줄에 하나: 이름 시간 가격)", p.optString("menu"), "커트 30분 20000원", lines = 3)
        field(kc, "rules", "손님에게 알릴 것 (주차·예약금·취소 규정)", p.optString("rules"), "예: 건물 뒤 주차 2대, 노쇼 시 다음 예약 제한", lines = 2)
        kc.addView(pill("저장", c(R.color.brand), 0xFFFFFFFF.toInt()) { save(); Toast.makeText(this, "저장했어요", Toast.LENGTH_SHORT).show(); paint() }, lp(MATCH, dp(48)).apply { topMargin = dp(14) })
    }

    private var group: String? = null

    /** 단추들을 화면 너비에 맞춰 여러 줄로 놓는다 */
    private fun wrap(items: List<String>, selected: String, onPick: (String) -> Unit): LinearLayout {
        val col = Ui.vbox(this); var row = Ui.hbox(this); var used = 0
        val room = resources.displayMetrics.widthPixels - dp(76)
        items.forEach { name ->
            val on = name == selected
            val chip = pill(name, if (on) c(R.color.brand) else c(R.color.soft), if (on) 0xFFFFFFFF.toInt() else c(R.color.ink)) { onPick(name) }
            chip.measure(0, 0); val w = chip.measuredWidth + dp(6)
            if (used > 0 && used + w > room) { col.addView(row, lp(WRAP, WRAP).apply { bottomMargin = dp(6) }); row = Ui.hbox(this); used = 0 }
            row.addView(chip, lp(WRAP, dp(40)).apply { marginEnd = dp(6) }); used += w
        }
        col.addView(row); return col
    }

    private fun save() {
        if (fields.isEmpty()) return
        val p = Shop.profile(this)
        for (k in listOf("name", "addr", "way", "open", "close", "closed", "menu", "rules")) fields[k]?.let { p.put(k, it.text.toString().trim()) }
        p.put("slot", fields["slot"]?.text.toString().toIntOrNull()?.coerceIn(10, 1440) ?: 60); p.put("cap", fields["cap"]?.text.toString().toIntOrNull()?.coerceIn(1, 99) ?: 1)
        Shop.saveProfile(this, p)
    }

    /** 사장님이 예약을 취소: 손님에게 보낼 문자를 보여 주고, 눌러야 보낸다 */
    private fun cancel(b: JSONObject) {
        val body = "[${Shop.profile(this).optString("name", "예약 안내")}] ${Shop.dayWord(b.optString("date"))} ${Shop.timeWord(b.optString("time"))} 예약이 가게 사정으로 취소되었습니다. 죄송합니다. 다른 날짜를 원하시면 문자 주세요."
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("예약을 취소할까요?").setMessage("손님에게 보낼 문자:\n$body")
            .setPositiveButton("취소하고 문자 보내기") { _, _ -> Shop.setStatus(this, b.optString("id"), "cancel"); Sms.send(this, b.optString("number"), body); Shop.say(this, b.optString("number"), "me", body); paint() }
            .setNeutralButton("문자 없이 취소") { _, _ -> Shop.setStatus(this, b.optString("id"), "cancel"); paint() }.setNegativeButton("닫기", null).show()
    }
}
