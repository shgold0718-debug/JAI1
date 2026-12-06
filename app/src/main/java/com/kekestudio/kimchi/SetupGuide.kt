package com.kekestudio.kimchi

import android.content.Context
import android.content.Intent
import com.kekestudio.kimchi.Prefs.briefingHour
import com.kekestudio.kimchi.Prefs.briefingOn
import com.kekestudio.kimchi.Prefs.userName

/**
 * 처음 설정을 AI 가 하나씩 안내(2026-11-16 사용자 "ai 연결이 먼저야", "엑사원 연결을 첫 번째로 하고 그 다음에는 엑사원 도움으로 하나하나 설정하게").
 * 온보딩은 AI 연결 한 화면뿐. 연결되면 대화에서 비서가 이름 → 비밀번호(구글) → 아침 브리핑 → AI 전화(선택·따로 결제) 순서로 묻는다.
 * 남은 단계는 여기 기록하고 매번 지시문에 붙인다(사용자가 카드를 누르면 다음 턴에도 이어지게). 바꾸는 일은 phone_more what=setup.
 */
object SetupGuide {
    val STEPS = listOf("name", "autofill", "briefing", "aitel")
    private fun sp(ctx: Context) = ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE)
    fun started(ctx: Context) = sp(ctx).getBoolean("setup_started", false)
    fun finished(ctx: Context) = sp(ctx).getBoolean("setup_done", false)
    private fun stepDone(ctx: Context, s: String) = sp(ctx).getBoolean("setup_$s", false)
    private fun mark(ctx: Context, s: String) = sp(ctx).edit().putBoolean("setup_$s", true).apply()
    fun finishAutofillIntro(ctx: Context) = mark(ctx, "autofill")
    fun left(ctx: Context) = STEPS.filter { !stepDone(ctx, it) }

    /** 안내를 시작해야 하는지: 온보딩 끝·AI 연결됨·아직 안 끝남·아직 시작 안 함 */
    fun shouldStart(ctx: Context, aiReady: Boolean) = aiReady && !finished(ctx) && !started(ctx)
    fun begin(ctx: Context) { sp(ctx).edit().putBoolean("setup_started", true).apply() }

    /** 설정 질문을 답 끝에 꺼내도 되는 간격: 12시간에 한 번(2026-11-20 시험: 121개 답 중 20개 끝에 "어떻게 불러 드릴까요?"가 붙었다) */
    private const val GAP = 12 * 3600_000L

    /** 지시문에 붙이는 블록(진행 중일 때만). 부탁 하나에 한 번만 부른다(물어도 되는 차례면 시각을 적는다) */
    fun prompt(ctx: Context): String {
        if (!started(ctx) || finished(ctx)) return ""
        val l = left(ctx); if (l.isEmpty()) return ""
        val mayAsk = System.currentTimeMillis() - sp(ctx).getLong("setup_asked_at", 0L) > GAP
        if (mayAsk) sp(ctx).edit().putLong("setup_asked_at", System.currentTimeMillis()).apply()
        val how = if (mayAsk) "지금 단계 하나만 묻고, 사용자가 다른 부탁을 하면 그 부탁을 먼저 들어준 뒤 이어 간다."
            else "이번 답에는 설정 질문을 꺼내지도 답 끝에 붙이지도 않는다. 사용자의 말이 설정 질문에 대한 답(이름, '그냥 넘어가', 시간 고르기 등)일 때만 phone_more 로 반영하고 다음 단계 하나를 묻는다. 다른 부탁이면 그 부탁만 한다."
        val g = if (GoogleAutofill.isGoogle(ctx)) "이미 구글(물을 필요 없이 '구글 비밀번호 쓰는 중'만 한 줄 알리고 action=autofill)" else "구글 아님"
        return "\n\n[처음 설정 안내 중 — JAI가 하나씩] 남은 단계: ${l.joinToString(" → ")}. $how 말은 1~2줄, 사용자 언어로.\n" +
            "· name: 부를 이름을 짧게 묻는다(카드 없이). 답하면 phone_more what=setup action=name value=이름. '그냥 넘어가'면 action=skip step=name\n" +
            "· autofill(비밀번호): 지금 $g. 구글이 아니면 '크롬에 저장한 비밀번호를 JAI에서도 쓰려면 구글로 바꿔요' + ask_choices [구글로 바꾸기, 나중에] → 바꾸기면 action=autofill, 나중에면 action=skip step=autofill. 삼성 패스는 권하지 않는다\n" +
            "· briefing: 아침 브리핑(날씨·일정·할 일) 받을지 ask_choices [7시, 8시, 9시, 안 받기] → action=briefing hour=7|8|9 또는 hour=0\n" +
            "· aitel: '가게·병원에 대신 전화해 물어봐요. AI 전화만 따로 결제하셔서 별도로 사용하시면 됩니다' + ask_choices [지금 설정, 나중에] → 지금이면 action=aitel(설정 화면이 열림), 나중에면 action=skip step=aitel\n" +
            "단계 고르기 카드는 phone_more 가 직접 띄운다 — ask_choices 를 따로 부르지 말고 말만 한 줄. 끝나면 '이제 말로 부탁하세요' 한 줄."
    }

    /** 다음 단계 고르기 카드(앱이 직접 띄움). 이름 단계는 카드 없이 말로 묻는다 */
    fun card(ctx: Context, step: String?): org.json.JSONObject? {
        fun ch(q: Int, opts: List<Int>, rec: Int = -1) = org.json.JSONObject().put("type", "choices").put("question", ctx.tr(q))
            .put("options", org.json.JSONArray(opts.map { ctx.tr(it) })).put("recommend", rec)
        return when (step) {
            "autofill" -> ch(R.string.sg_q_autofill, listOf(R.string.ga_btn, R.string.sg_later), 0)
            "briefing" -> ch(R.string.sg_q_briefing, listOf(R.string.sg_7, R.string.sg_8, R.string.sg_9, R.string.sg_no), 1)
            "aitel" -> ch(R.string.sg_q_aitel, listOf(R.string.sg_now, R.string.sg_later), -1)
            null -> ch(R.string.sg_q_done, listOf(R.string.sg_ex1, R.string.sg_ex2, R.string.sg_ex3), -1)
            else -> null
        }
    }

    /** 사용자가 단계 카드의 보기를 누르면(또는 같은 말을 치면) AI 를 거치지 않고 바로 반영한다. 처리했으면 (한 줄 답, 다음 카드) */
    fun quick(ctx: Context, text: String): Pair<String, org.json.JSONObject?>? {
        if (!started(ctx) || finished(ctx)) return null
        val cur = left(ctx).firstOrNull() ?: return null
        val t = text.trim()
        fun eq(id: Int) = t == ctx.tr(id)
        val r = when {
            cur == "briefing" && eq(R.string.sg_7) -> run(ctx, "briefing", "", 7, "")
            cur == "briefing" && eq(R.string.sg_8) -> run(ctx, "briefing", "", 8, "")
            cur == "briefing" && eq(R.string.sg_9) -> run(ctx, "briefing", "", 9, "")
            cur == "briefing" && eq(R.string.sg_no) -> run(ctx, "briefing", "", 0, "")
            cur == "autofill" && eq(R.string.ga_btn) -> run(ctx, "autofill", "", 0, "")
            cur == "autofill" && eq(R.string.sg_later) -> run(ctx, "skip", "", 0, "autofill")
            cur == "aitel" && eq(R.string.sg_now) -> run(ctx, "aitel", "", 0, "")
            cur == "aitel" && eq(R.string.sg_later) -> run(ctx, "skip", "", 0, "aitel")
            else -> return null
        }
        val next = left(ctx).firstOrNull()
        val say = if (next == null) ctx.tr(R.string.sg_done) else ctx.tr(R.string.sg_ok)
        return say to card(ctx, next)
    }

    /** phone_more what=setup */
    fun run(ctx: Context, action: String, value: String, hour: Int, step: String): String {
        when (action) {
            "status" -> return "남은 단계: " + left(ctx).joinToString(", ").ifEmpty { "없음" } + " · 비밀번호 자동완성: " + (if (GoogleAutofill.isGoogle(ctx)) "구글" else "구글 아님")
            "name" -> { if (value.isNotBlank()) ctx.userName = value.trim().take(20); mark(ctx, "name") }
            "autofill" -> { if (!GoogleAutofill.isGoogle(ctx)) GoogleAutofill.open(ctx); mark(ctx, "autofill") }
            "briefing" -> { if (hour in 5..11) { ctx.briefingOn = true; ctx.briefingHour = hour } else ctx.briefingOn = false
                runCatching { BriefingWorker.schedule(ctx) }; mark(ctx, "briefing") }
            "aitel" -> { ctx.startActivity(Intent(ctx, AiTelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); mark(ctx, "aitel") }
            "skip" -> if (step in STEPS) mark(ctx, step)
            "done" -> STEPS.forEach { mark(ctx, it) }
            else -> return "action 은 status|name|autofill|briefing|aitel|skip|done"
        }
        // 이미 구글 자동완성이면 비밀번호 단계는 묻지 않고 넘긴다
        var note = ""
        if (!stepDone(ctx, "autofill") && GoogleAutofill.isGoogle(ctx)) { mark(ctx, "autofill"); note = " (비밀번호는 이미 구글 자동완성이라 넘김 — 한 줄로만 알릴 것)" }
        val l = left(ctx)
        if (l.isEmpty()) { sp(ctx).edit().putBoolean("setup_done", true).apply(); return "설정 끝$note" }
        return "저장했음.$note 다음 단계: ${l.first()}"
    }
}
