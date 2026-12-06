package com.kekestudio.kimchi

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.icon
import com.kekestudio.kimchi.Ui.iconBtn
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.regular
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

/**
 * AI 전화 설정(따로 뽑은 화면): 무엇을 하는지 → 연결 3단계 → 받는 방법(응대 지침) → 대신 받기(응답 모드).
 * 키·계정 ID 는 금고(SecureBox)에만 두고 다시 보여 주지 않는다. 한국어 전용 화면.
 */
class AiTelActivity : AppCompatActivity() {
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.DEBUG) window.setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE, android.view.WindowManager.LayoutParams.FLAG_SECURE)
        box = Ui.vbox(this).apply { setPadding(dp(18), dp(12), dp(18), dp(40)) }
        setContentView(ScrollView(this).apply { addView(box); setBackgroundColor(c(R.color.bg)); fitsSystemWindows = true })
    }

    override fun onResume() { super.onResume(); draw() }

    private fun card() = Ui.vbox(this).apply { background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(16), dp(16), dp(16), dp(16)) }
    private fun title(card: LinearLayout, t: String) = card.addView(text(t, 17f, c(R.color.ink), true), lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
    private fun note(t: String) = text(t, 14f, c(R.color.sub)).apply { setLineSpacing(0f, 1.25f) }
    /** 번호 동그라미 + 굵은 한 줄 + 회색 설명 */
    private fun step(card: LinearLayout, n: String, head: String, sub: String = ""): LinearLayout {
        val r = Ui.hbox(this).apply { gravity = Gravity.TOP }
        r.addView(text(n, 13f, c(R.color.ink), true).apply { gravity = Gravity.CENTER; background = round(c(R.color.soft), dp(13).toFloat()) }, lp(dp(26), dp(26)).apply { marginEnd = dp(12); topMargin = dp(1) })
        val col = Ui.vbox(this)
        col.addView(text(head, 15f, c(R.color.ink), true))
        if (sub.isNotEmpty()) col.addView(note(sub), lp(MATCH, WRAP).apply { topMargin = dp(2) })
        r.addView(col, lp(0, WRAP, 1f)); card.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(12) }); return col
    }
    private fun field(hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
        this.hint = hint; setText(value); typeface = regular(); textSize = 15f
        setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub))
        background = round(c(R.color.soft), dp(14).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12))
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
    }
    private fun gap(top: Int = 10) = lp(MATCH, WRAP).apply { topMargin = dp(top) }

    private val sp by lazy { getSharedPreferences("kimchi_prefs", MODE_PRIVATE) }
    private fun stamp() = java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.KOREA).format(java.util.Date())

    private fun meterKo(m: String) = when (m) { "outbound_seconds" -> "건 전화"; "inbound_seconds" -> "받은 전화"; "transfer_seconds" -> "전환"; "transcription_seconds" -> "받아쓰기"; "summary_seconds" -> "요약"
        "sms" -> "문자(단문)"; "lms" -> "문자(장문)"; "mms" -> "문자(사진)"; "amd_invocations" -> "자동응답 감지"; else -> m }
    private fun tiles(card: LinearLayout, rows: List<Pair<String, String>>) {
        rows.chunked(2).forEach { pair ->
            val line = Ui.hbox(this)
            pair.forEachIndexed { k, (l, v) ->
                val t = Ui.vbox(this).apply { background = round(c(R.color.soft), dp(14).toFloat()); setPadding(dp(12), dp(10), dp(12), dp(10)) }
                t.addView(text(l, 12f, c(R.color.sub))); t.addView(text(v, 15f, c(R.color.ink), true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                line.addView(t, lp(0, WRAP, 1f).apply { marginStart = dp(if (k == 0) 0 else 8) })
            }
            if (pair.size == 1) line.addView(View(this), lp(0, 1, 1f).apply { marginStart = dp(8) })
            card.addView(line, gap(8))
        }
    }

    /** 내 계정: 번호·에이전트 설정값 · 이번 주기 사용량 · 결제(콘솔). 한국AI통신에서 바로 읽어 온다 */
    private fun accountCard(): LinearLayout {
        val t = card(); title(t, "내 한국AI통신 계정")
        val body = Ui.vbox(this); t.addView(body)
        body.addView(note("불러오는 중…"))
        // 번호가 없으면: 받기
        if (AiTel.fromNumber(this).isEmpty()) t.addView(pill("070 번호 받기", c(R.color.brand), 0xFFFFFFFF.toInt()) {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("070 번호 받기").setMessage("한국AI통신에서 내 070 번호를 하나 발급받아요. 요금제에 따라 월 요금이 생길 수 있어요.")
                .setPositiveButton("받기") { _, _ -> Thread { val r = runCatching { AiTel.issueNumber(this) }; runOnUiThread { Toast.makeText(this, r.fold({ n -> if (n.isNotEmpty()) "내 번호 $n" else "번호를 받지 못했어요" }, { e -> "실패: ${e.message.orEmpty().take(80)}" }), Toast.LENGTH_LONG).show(); if (!isFinishing) draw() } }.start() }
                .setNegativeButton("취소", null).show()
        }, gap(10))
        t.addView(pill("결제·요금제·잔액 보기", c(R.color.soft), c(R.color.ink)) { startActivity(Intent(this, AiTelLinkActivity::class.java)) }, gap(10))
        t.addView(note("금액과 남은 잔액은 한국AI통신이 앱에 알려 주지 않아서, 위 버튼으로 내 계정 화면에서 봐요."), gap(8))
        Thread {
            val rows = ArrayList<Pair<String, String>>(); val use = ArrayList<Pair<String, String>>(); var period = ""; var routed: Boolean? = null; var err = ""
            runCatching {
                rows.add("내 070 번호" to AiTel.fromNumber(this).ifEmpty { "없음" })
                if (AiTel.agentId(this).isNotEmpty()) AiTel.agent(this).let { a ->
                    rows.add("에이전트" to a.optString("name").ifEmpty { AiTel.agentId(this) })
                    rows.add("AI 모델" to a.optString("model").removePrefix("gpt-"))
                    rows.add("먼저 인사" to if (a.optBoolean("greeting")) "켜짐" else "꺼짐")
                    a.optInt("maxDurationSeconds").takeIf { it > 0 }?.let { rows.add("최대 통화" to "${it / 60}분") }
                } else rows.add("에이전트" to "없음")
                if (AiTel.fromNumber(this).isNotEmpty()) AiTel.number(this).let { n ->
                    routed = n.optString("routingType") == "agent" && n.optString("agentId") == AiTel.agentId(this)
                    rows.add("받는 전화" to if (routed == true) "AI가 받음" else "AI 연결 안 됨")
                }
                val u = AiTel.usage(this)
                u.optJSONObject("period")?.let { p -> period = p.optString("from").take(10).drop(5).replace("-", "/") + " ~ " + p.optString("to").take(10).drop(5).replace("-", "/") }
                val tot = u.optJSONArray("totals") ?: org.json.JSONArray()
                for (i in 0 until tot.length()) tot.getJSONObject(i).let { m ->
                    val q = m.optDouble("quantity"); if (q <= 0) return@let
                    use.add(meterKo(m.optString("meter")) to if (m.optString("unit") == "second") "${if (m.isNull("billableMinutes")) Math.ceil(q / 60).toInt() else m.optInt("billableMinutes")}분" else "${q.toInt()}건")
                }
            }.onFailure { err = it.message.orEmpty().take(80) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                body.removeAllViews()
                if (rows.isNotEmpty()) tiles(body, rows)
                if (routed == false && AiTel.agentId(this).isNotEmpty()) body.addView(pill("받는 전화를 AI가 받게 하기", c(R.color.brand), 0xFFFFFFFF.toInt()) {
                    Thread { val r = runCatching { AiTel.routeToAgent(this) }; runOnUiThread { Toast.makeText(this, if (r.isSuccess) "이제 내 070 으로 온 전화를 AI가 받아요" else "실패: ${r.exceptionOrNull()?.message.orEmpty().take(80)}", Toast.LENGTH_LONG).show(); if (!isFinishing) draw() } }.start()
                }, gap(10))
                body.addView(text("이번 청구 주기 사용량" + if (period.isNotEmpty()) " · $period" else "", 13f, c(R.color.sub), true), gap(16))
                if (use.isEmpty()) body.addView(note(if (err.isEmpty()) "아직 쓴 게 없어요." else "불러오지 못했어요: $err"), gap(6)) else tiles(body, use)
            }
        }.start()
        return t
    }

    /** 시험해 보기: 걸기(내 폰으로 실제 전화) · 받기(내 070 으로 걸어 보기) — 각각 결과를 화면에서 바로 확인 */
    private fun testCard(): LinearLayout {
        val t = card(); title(t, "시험해 보기")
        // ① 걸기 시험
        val a = step(t, "1", "걸기 시험", "AI가 내 휴대폰으로 전화를 걸어요. 받아서 \"네\"라고 답하면 끝나요. 실제 통화라 통화료가 조금 나가요.")
        val to = field("내 휴대폰 번호 (010…)", sp.getString("aitel_test_to", "").orEmpty()).apply { inputType = InputType.TYPE_CLASS_PHONE }
        a.addView(to, gap(8))
        val outLine = note(sp.getString("aitel_test_out", "").orEmpty().ifEmpty { "아직 시험하지 않았어요." })
        a.addView(pill("내 폰으로 시험 전화 걸기", c(R.color.brand), 0xFFFFFFFF.toInt()) { v ->
            val num = AiTel.digits(to.text.toString())
            if (num.length < 9) { Toast.makeText(this, "휴대폰 번호를 넣어 주세요", Toast.LENGTH_SHORT).show(); return@pill }
            sp.edit().putString("aitel_test_to", num).apply(); v.isEnabled = false; v.alpha = 0.5f; outLine.text = "거는 중…"
            Thread {
                val res = runCatching {
                    val id = AiTel.call(this, num, "시험 통화다. \"안녕하세요, JAI AI 전화 시험입니다. 잘 들리시면 네 라고 말씀해 주세요.\"라고 말하고, 대답을 들으면 \"확인됐습니다. 감사합니다.\"라고 한 뒤 끊는다. 다른 말은 하지 않는다.").optString("callId")
                    if (id.isEmpty()) error("통화 번호를 받지 못했어요")
                    var st = "queued"; var sec = 0; var cause = ""
                    for (k in 0 until 30) {   // 최대 2분 30초 지켜봄
                        Thread.sleep(5000)
                        val c = AiTel.getCall(this, id); st = c.optString("status"); sec = c.optInt("duration"); cause = c.optString("hangupCause").takeIf { it != "null" }.orEmpty()
                        runOnUiThread { outLine.text = AiCallRecord.status(st) + if (sec > 0) " · ${sec}초" else "" }
                        if (st !in setOf("initiated", "queued", "ringing", "in-progress")) break
                    }
                    if (st == "completed" && sec > 0) "✔ 걸기 성공 · ${sec}초 통화 · ${stamp()}" else "✘ ${AiCallRecord.status(st)}${if (cause.isNotEmpty()) " ($cause)" else ""} · ${stamp()}"
                }.getOrElse { "✘ 걸지 못했어요: ${it.message.orEmpty().take(80)} · ${stamp()}" }
                sp.edit().putString("aitel_test_out", res).apply()
                runOnUiThread { if (!isFinishing) { outLine.text = res; v.isEnabled = true; v.alpha = 1f } }
            }.start()
        }, gap(8))
        a.addView(outLine, gap(8))
        // ② 받기 시험
        val b = step(t, "2", "받기 시험", "내 070 번호로 직접 전화를 걸어 보세요. AI가 받아서 인사하면 성공이에요. 끊은 뒤 아래 확인을 눌러요.")
        val inLine = note(sp.getString("aitel_test_in", "").orEmpty().ifEmpty { "아직 시험하지 않았어요." })
        val row = Ui.hbox(this)
        row.addView(pill("070 으로 걸기", c(R.color.brand), 0xFFFFFFFF.toInt()) {
            sp.edit().putLong("aitel_test_in_at", System.currentTimeMillis()).apply()
            runCatching { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + AiTel.fromNumber(this)))) }
        }, lp(0, WRAP, 1f).apply { marginEnd = dp(8) })
        row.addView(pill("받았는지 확인", c(R.color.soft), c(R.color.ink)) {
            inLine.text = "확인 중…"
            Thread {
                val res = runCatching {
                    val l = AiTel.recentCalls(this, 10)
                    val hit = (0 until l.length()).map { l.getJSONObject(it) }.firstOrNull { it.optString("direction") == "inbound" }
                    when {
                        hit == null -> "✘ 받은 전화 기록이 없어요 · ${stamp()}"
                        hit.optString("status") == "completed" -> "✔ AI가 받았어요 · ${hit.optInt("duration")}초 통화 · 최근 기록 기준"
                        else -> "… ${AiCallRecord.status(hit.optString("status"))} (조금 뒤 다시 확인)"
                    }
                }.getOrElse { "✘ 확인하지 못했어요: ${it.message.orEmpty().take(80)}" }
                sp.edit().putString("aitel_test_in", res).apply()
                runOnUiThread { if (!isFinishing) inLine.text = res }
            }.start()
        }, lp(0, WRAP, 1f))
        b.addView(row, gap(8)); b.addView(inLine, gap(8))
        // ③ 대신 받기 시험
        step(t, "3", "대신 받기 시험", "JAI에게 \"응답 모드 켜 줘\"라고 한 다음, 다른 전화로 내 휴대폰 번호에 걸어 보세요. AI가 받으면 성공이에요. 끝나면 위 '받았는지 확인'을 눌러요.")
        return t
    }

    private fun draw() {
        box.removeAllViews()
        val linked = AiTel.apiKey(this).isNotEmpty() && AiTel.fromNumber(this).isNotEmpty()
        val top = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(iconBtn(R.drawable.ic5_arrow_left, tr(R.string.s_back)) { finish() }, lp(dp(44), dp(44)).apply { marginEnd = dp(10) })
        top.addView(text("AI 전화", 22f, c(R.color.ink), true), lp(0, WRAP, 1f))
        top.addView(text(if (linked) "연결됨" else "연결 전", 13f, if (linked) c(R.color.ok) else c(R.color.sub), true).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6)); background = round(c(if (linked) R.color.leafSoft else R.color.card), dp(14).toFloat()) })
        box.addView(top, lp(MATCH, WRAP).apply { bottomMargin = dp(14) })

        box.addView(pill("최근 AI 통화", c(R.color.card), c(R.color.ink)) {
            if (AiTel.apiKey(this).isBlank() || AiTel.accountId(this).isBlank()) {
                Toast.makeText(this, "아래에서 한국AI통신 계정을 먼저 연결해 주세요.", Toast.LENGTH_LONG).show()
            } else {
                AiCallHistoryDialog(this, { AiTel.recentCalls(this, 20) }, { AiTel.savedReport(this, it) }).show()
            }
        }, lp(MATCH, WRAP).apply { bottomMargin = dp(14) })

        // 1) 무엇을 하나요
        val what = card(); title(what, "AI 전화로 할 수 있는 일")
        listOf(Triple(R.drawable.ic5_phone, "대신 걸기", "가게·병원·고객센터에 AI가 전화해서 묻고, 통화 내용을 요약해 줘요."),
            Triple(R.drawable.ic5_users, "대신 받기", "내가 못 받는 전화를 AI가 받아서 누가 왜 걸었는지 적어 둬요."),
            Triple(R.drawable.ic5_shield_check, "내 번호는 그대로", "상대에게는 내 070 번호가 보여요. 휴대폰 번호는 알려지지 않아요.")).forEach { (ic, h, s) ->
            val r = Ui.hbox(this).apply { gravity = Gravity.TOP }
            r.addView(icon(ic, c(R.color.iconInk)).apply { background = round(c(R.color.soft), dp(11).toFloat()); setPadding(dp(8), dp(8), dp(8), dp(8)) }, lp(dp(36), dp(36)).apply { marginEnd = dp(12) })
            val col = Ui.vbox(this); col.addView(text(h, 15f, c(R.color.ink), true)); col.addView(note(s), lp(MATCH, WRAP).apply { topMargin = dp(2) })
            r.addView(col, lp(0, WRAP, 1f)); what.addView(r, gap(12))
        }
        box.addView(what, lp(MATCH, WRAP))

        // 2) 연결 3단계
        val link = card(); title(link, "연결하기")
        step(link, "1", "한국AI통신에 가입해요", "본인 확인을 하고 070 번호를 받아요. 통화료는 한국AI통신에 직접 내요.")
            .addView(pill("가입하고 자동으로 연결하기", c(R.color.brand), 0xFFFFFFFF.toInt()) { startActivity(Intent(this, AiTelLinkActivity::class.java)) }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        step(link, "2", "콘솔에서 에이전트를 만들고 API 키 화면을 열어요", "키와 계정 ID 가 화면에 보이면 JAI가 읽어서 저장하고, 내 070 번호와 에이전트도 자동으로 채워요. 가입·본인 확인·결제는 직접 해 주세요.")
        val s3 = step(link, "3", "자동으로 안 되면 직접 붙여 넣어요", "키와 계정 ID 는 이 폰 금고에만 저장돼요. 저장한 뒤에는 다시 보여 주지 않아요.")
        val saved = AiTel.apiKey(this)
        val key = field(if (saved.isNotEmpty()) "API 키 저장됨 (…${saved.takeLast(4)}) · 바꿀 때만 입력" else "API 키", "", secret = true); s3.addView(key, gap())
        val acct = field(if (AiTel.accountId(this).isNotEmpty()) "계정 ID 저장됨 · 바꿀 때만 입력" else "계정 ID (AC로 시작)", "", secret = true); s3.addView(acct, gap(8))
        val from = field("내 070 번호 (비우면 자동으로 채워요)", AiTel.fromNumber(this)).apply { inputType = InputType.TYPE_CLASS_PHONE }; s3.addView(from, gap(8))
        val agent = field("에이전트 ID (비우면 자동으로 채워요)", AiTel.agentId(this)); s3.addView(agent, gap(8))
        fun save() {
            key.text.toString().trim().takeIf { it.isNotEmpty() }?.let { AiTel.setApiKey(this, it) }
            acct.text.toString().trim().takeIf { it.isNotEmpty() }?.let { AiTel.setAccountId(this, it) }
            AiTel.setFromNumber(this, from.text.toString()); AiTel.setAgentId(this, agent.text.toString())
        }
        link.addView(pill("저장하고 연결 확인", c(R.color.brand), 0xFFFFFFFF.toInt()) {
            save()
            Thread {
                val msg = runCatching {
                    val nums = AiTel.numbers(this); var ags = AiTel.agents(this)
                    runOnUiThread { if (from.text.isBlank() && nums.isNotEmpty()) from.setText(nums[0]); if (agent.text.isBlank() && ags.isNotEmpty()) agent.setText(ags[0].first); save() }
                    Thread.sleep(300)
                    // 에이전트가 하나도 없으면 기본 에이전트를 만들어 둔다(통화할 때만 요금)
                    val made = if (ags.isEmpty()) runCatching { AiTel.createAgent(this, "JAI") }.getOrDefault("") else ""
                    "연결됐어요 · 번호 ${nums.size}개, 에이전트 ${if (made.isNotEmpty()) "새로 만듦" else "${ags.size}개"}" + if (nums.isEmpty()) " · 아래에서 070 번호를 받아 주세요" else ""
                }.getOrElse { "연결 실패: ${it.message.orEmpty()}" }
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); if (!isFinishing) draw() }
            }.start()
        }, gap(16))
        if (saved.isNotEmpty()) link.addView(pill("연결 지우기", c(R.color.soft), c(R.color.sub)) { AiTel.clear(this); draw() }, gap(8))
        box.addView(link, gap(12))

        if (AiTel.apiKey(this).isNotEmpty() && AiTel.accountId(this).isNotEmpty()) box.addView(accountCard(), gap(12))
        if (linked) box.addView(testCard(), gap(12))

        // 3) 기록과 비용
        val keep = card(); title(keep, "기록과 비용")
        keep.addView(note("· 통화는 폰에서 한국AI통신으로 바로 가요. JAI 서버를 거치지 않아요.\n· 통화 녹음과 받아쓰기는 내 한국AI통신 계정에 남아요.\n· AI가 받거나 건 전화의 요약은 JAI 대화에 카드로 올라와요."))
        box.addView(keep, gap(12))

        // 4) 받는 방법
        val guide = card(); title(guide, "AI가 전화를 받는 방법")
        guide.addView(note("누가 걸었을 때 뭐라고 답할지, 말투, 말하면 안 되는 정보를 정해요."))
        guide.addView(pill("응대 지침 열기 · " + CallGuideSync.status(this).take(20), c(R.color.soft), c(R.color.ink)) { startActivity(Intent(this, CallGuideActivity::class.java)) }, gap(12))
        box.addView(guide, gap(12))

        // 5) 대신 받기(응답 모드)
        val ans = card(); title(ans, "대신 받기 (응답 모드)")
        if (AiTel.fromNumber(this).isEmpty()) ans.addView(note("먼저 위에서 연결을 끝내면 켤 수 있어요."))
        else {
            // 응답 모드는 AI 에게 말로 맡긴다(직접 누르는 단계 없음): 대화에서 answer_mode 도구가 통신사에 맞는 번호를 전화 앱에 채운다
            ans.addView(note("내가 못 받는 전화를 AI가 받게 해요. 켜고 끄는 건 JAI에게 말하면 돼요."))
            step(ans, "1", "\"응답 모드 켜 줘\"라고 말해요", "JAI가 통신사에 맞는 번호를 전화 앱에 채워 줘요. 통화 버튼만 누르면 켜져요.")
            step(ans, "2", "끌 때는 \"응답 모드 꺼 줘\"", "켜 둔 동안에는 모든 전화가 AI에게 가요.")
            val b = Ui.hbox(this)
            fun ask(t: String) { startActivity(Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(DoListActivity.EXTRA_ASK, t)); finish() }
            b.addView(pill("AI에게 켜 달라고 하기", c(R.color.brand), 0xFFFFFFFF.toInt()) { ask("응답 모드 켜 줘") }, lp(0, WRAP, 1f).apply { marginEnd = dp(8) })
            b.addView(pill("꺼 달라고 하기", c(R.color.soft), c(R.color.ink)) { ask("응답 모드 꺼 줘") }, lp(0, WRAP, 1f))
            ans.addView(b, gap(14))
            ans.addView(note("통신사 '착신전환' 부가서비스(유료)에 가입돼 있어야 해요. 통신사 앱이나 114 에서 신청해요."), gap(14))
        }
        box.addView(ans, gap(12))
    }
}
