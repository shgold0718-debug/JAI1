package com.kekestudio.kimchi

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Prefs.agentName
import com.kekestudio.kimchi.Prefs.onboarded
import com.kekestudio.kimchi.Prefs.oauthLoggedIn
import com.kekestudio.kimchi.Prefs.userName
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.icon
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.regular
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

/** 첫 실행에서 폰 자동완성을 준비한 뒤 사용할 AI를 연결한다. */
class OnboardingActivity : AppCompatActivity() {
    private var page = 0
    private val LAST = 1
    private var waitingForAutofill = false
    private var lastDrawn = -1
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = Ui.vbox(this).apply { setBackgroundColor(c(R.color.bg)); fitsSystemWindows = true; setPadding(dp(24), dp(20), dp(24), dp(20)) }
        page = savedInstanceState?.getInt("page") ?: if (GoogleAutofill.isGoogle(this)) LAST else 0
        waitingForAutofill = savedInstanceState?.getBoolean("waiting_autofill") ?: false
        if (GoogleAutofill.isGoogle(this)) SetupGuide.finishAutofillIntro(this)
        setContentView(root); draw()
    }

    private var oauthSeenAt = System.currentTimeMillis()
    override fun onResume() {
        super.onResume(); SelfUpdate.onAppOpen(this)
        // 브라우저에서 ChatGPT 로그인을 하는 동안 이 화면이 다시 만들어졌으면 결과를 못 받는다 → 돌아왔을 때 로그인돼 있으면 다시 그린다
        if (OAuthManager.doneAt > oauthSeenAt) { oauthSeenAt = OAuthManager.doneAt; runCatching { draw() } }
        if (waitingForAutofill) {
            waitingForAutofill = false
            if (GoogleAutofill.isGoogle(this)) continueToAi()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page)
        outState.putBoolean("waiting_autofill", waitingForAutofill)
        super.onSaveInstanceState(outState)
    }

    private fun continueToAi() {
        SetupGuide.finishAutofillIntro(this)
        page = LAST
        draw()
    }

    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (page > 0) { page--; draw() } else super.onBackPressed() }

    private fun tile(ic: Int, head: String, sub: String) = Ui.hbox(this).apply {
        gravity = Gravity.CENTER_VERTICAL; background = round(c(R.color.card), dp(18).toFloat()); setPadding(dp(14), dp(14), dp(14), dp(14))
        addView(icon(ic, c(R.color.ink)).apply { background = round(c(R.color.soft), dp(12).toFloat()); setPadding(dp(9), dp(9), dp(9), dp(9)) }, lp(dp(42), dp(42)).apply { marginEnd = dp(14) })
        val col = Ui.vbox(this@OnboardingActivity)
        col.addView(text(head, 16f, c(R.color.ink), true)); if (sub.isNotBlank()) col.addView(text(sub, 14f, c(R.color.sub)).apply { setLineSpacing(0f, 1.2f) }, lp(MATCH, WRAP).apply { topMargin = dp(2) })
        addView(col, lp(0, WRAP, 1f))
    }

    private val prefs get() = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
    /** 필수·선택 접근 권한 안내(원스토어판). 권한을 묻기 전에 한 번 보여 준다 */
    private fun drawAccessNotice() {
        val body = Ui.vbox(this)
        root.addView(android.widget.ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(body) }, lp(MATCH, 0, 1f))
        body.addView(text(getString(R.string.ac_title), 26f, c(R.color.ink), true), lp(MATCH, WRAP).apply { bottomMargin = dp(20) })
        fun add(v: View) = body.addView(v, lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
        fun label(t: String) = body.addView(text(t, 14f, c(R.color.sub), true), lp(MATCH, WRAP).apply { topMargin = dp(6); bottomMargin = dp(8) })
        label(getString(R.string.ac_req))
        add(tile(R.drawable.ic5_check_bold, getString(R.string.ac_none), ""))
        label(getString(R.string.ac_opt))
        add(tile(R.drawable.ic5_chat_text, getString(R.string.ac_sms), getString(R.string.ac_sms_s)))
        add(tile(R.drawable.ic5_users, getString(R.string.ac_contacts), getString(R.string.ac_contacts_s)))
        add(tile(R.drawable.ic5_calendar_check, getString(R.string.ac_cal), getString(R.string.ac_cal_s)))
        add(tile(R.drawable.ic5_map_pin, getString(R.string.ac_loc), getString(R.string.ac_loc_s)))
        add(tile(R.drawable.ic5_microphone, getString(R.string.ac_mic), getString(R.string.ac_mic_s)))
        add(tile(R.drawable.ic5_image, getString(R.string.ac_cam), getString(R.string.ac_cam_s)))
        add(tile(R.drawable.ic5_bell, getString(R.string.ac_notif), getString(R.string.ac_notif_s)))
        add(text(getString(R.string.ac_foot), 14f, c(R.color.sub)).apply { setLineSpacing(0f, 1.2f); setPadding(dp(4), dp(6), dp(4), dp(6)) })
        root.addView(pill(getString(R.string.m_ok), c(R.color.brand), 0xFFFFFFFF.toInt()) { prefs.edit().putBoolean("access_notice_seen", true).apply(); draw() }, lp(MATCH, dp(54)))
    }

    private fun draw() {
        root.removeAllViews()
        if (BuildConfig.ACCESS_NOTICE && !prefs.getBoolean("access_notice_seen", false)) { drawAccessNotice(); return }
        // 자동완성 · AI 연결
        val dots = Ui.hbox(this).apply { gravity = Gravity.CENTER }
        for (i in 0..LAST) dots.addView(View(this).apply { background = round(c(if (i == page) R.color.ink else R.color.line), dp(3).toFloat()) }, lp(dp(if (i == page) 22 else 6), dp(6)).apply { marginEnd = dp(6) })
        if (LAST > 0) root.addView(dots, lp(MATCH, WRAP).apply { bottomMargin = dp(28) })
        // 본문은 스크롤(가로 화면·작은 폰·큰 글씨에서 버튼이 밖으로 밀려 안 보이던 것)
        val body = Ui.vbox(this)
        root.addView(android.widget.ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(body) }, lp(MATCH, 0, 1f))
        fun head(t: String) = body.addView(text(t, 26f, c(R.color.ink), true).apply { setLineSpacing(0f, 1.15f) }, lp(MATCH, WRAP).apply { bottomMargin = dp(20) })
        fun add(v: View) = body.addView(v, lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
        var next = getString(R.string.l_ob_next); var onNext: () -> Unit = { page++; draw() }
        when (page) {
            0 -> {
                head(getString(R.string.ob_autofill_title))
                add(tile(R.drawable.ic5_gear_six, getString(R.string.ga_title), getString(R.string.ob_autofill_detail)))
                if (GoogleAutofill.isGoogle(this)) {
                    add(text(getString(R.string.ga_ok), 15f, c(R.color.ok), true))
                    onNext = { continueToAi() }
                } else {
                    add(pill(getString(R.string.sg_later), c(R.color.card), c(R.color.sub)) { continueToAi() })
                    next = getString(R.string.ga_btn)
                    onNext = {
                        waitingForAutofill = GoogleAutofill.open(this)
                        if (!waitingForAutofill) Toast.makeText(this, R.string.ob_autofill_unavailable, Toast.LENGTH_LONG).show()
                    }
                }
            }
            else -> {
                body.addView(DotFace(this), lp(dp(72), dp(72)).apply { bottomMargin = dp(18) })
                head(getString(R.string.l_ob_h3))
                if (GoogleAutofill.isGoogle(this)) add(text(getString(R.string.ga_ok), 14f, c(R.color.sub)))
                val me = EditText(this).apply { hint = getString(R.string.ob_name_opt); setText(userName); typeface = regular(); textSize = 16f; setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub))
                    background = round(c(R.color.card), dp(16).toFloat()); setPadding(dp(16), dp(14), dp(16), dp(14)) }
                fun finishOb(i: Intent) { userName = me.text.toString().trim(); if (agentName.isBlank() || agentName in setOf("김치", "JAI")) agentName = getString(R.string.s_default_agent); onboarded = true
                    startActivity(i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish() }
                fun done() = finishOb(Trusted.main(this))
                val connected = aiOn()
                if (connected) add(tile(R.drawable.ic5_check_bold, getString(R.string.l_ob_ai_ok), if (oauthLoggedIn) getString(R.string.l_ob_ai_ok_s) else AiProviders.label(this)))
                else {
                    // 아무것도 없는 새 손님(2026-11-16 사용자 "처음에 아무것도 없는 고객이 와서 잘 선택하고 잘 연결하게"):
                    // 할 일은 큰 버튼 하나 — 무료 엑사원 자동 연결(가입·로그인만, 키는 스크립트가). 다른 AI 는 접어 둔다
                    add(tile(R.drawable.ic5_robot, getString(R.string.l_ob_exa), getString(R.string.ob_exa_easy)))
                    add(pill(getString(R.string.l_ob_exa_auto), c(R.color.brand), 0xFFFFFFFF.toInt()) {
                        finishOb(ExaoneSetup.startIntent(this))
                    }.apply { minHeight = dp(60); textSize = 17f })
                    // 다른 AI 쓰기(접힘): ChatGPT 로그인 · 다른 AI 키 · 엑사원 키 직접 붙여넣기
                    val more = Ui.vbox(this)
                    add(text(getString(R.string.ob_other_ai), 14f, c(R.color.sub), true).apply { setPadding(dp(4), dp(14), 0, dp(6)) })
                    fun mAdd(v: View) = more.addView(v, lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
                    mAdd(pill(getString(R.string.l_ob_gpt), c(R.color.card), c(R.color.ink)) {
                        OAuthManager.login(this) { ok, msg -> runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); if (ok) done() else draw() } }
                    }.apply { minHeight = dp(52) })
                    mAdd(pill(getString(R.string.l_ob_key), c(R.color.card), c(R.color.ink)) {
                        userName = me.text.toString().trim(); onboarded = true; startActivity(Trusted.main(this)); startActivity(Intent(this, AiModelActivity::class.java)); finish()
                    }.apply { minHeight = dp(52) })
                    add(more)
                }
                // 부를 이름은 연결 뒤 AI 가 대화로 묻는다(SetupGuide)
                next = if (connected) getString(R.string.l_ob_start) else getString(R.string.l_ob_later); onNext = { done() }
            }
        }
        animateIn(body, page >= lastDrawn); lastDrawn = page
        root.addView(pill(next, if (page == LAST && !aiOn()) c(R.color.card) else c(R.color.brand), if (page == LAST && !aiOn()) c(R.color.sub) else 0xFFFFFFFF.toInt()) { onNext() }, lp(MATCH, dp(54)))
    }
    // 시험 통로(개발 빌드): 처음 설치한 사람 화면 보기 --ez preview_noai true
    private fun aiOn() = !(BuildConfig.DEBUG && intent.getBooleanExtra("preview_noai", false)) &&
        (oauthLoggedIn || AiProviders.ALL.any { it.id != "openai" && AiProviders.key(this, it.id).isNotEmpty() })

    /** 온보딩 애니메이션(2026-11-16 사용자 "온보딩시 애니메이션으로"): 본문은 앞뒤 방향으로 밀려 들어오고, 카드·버튼은 차례로 떠오른다 */
    private fun animateIn(body: LinearLayout, forward: Boolean) {
        val dx = dp(36).toFloat() * (if (forward) 1 else -1)
        body.translationX = dx; body.alpha = 0f
        body.animate().translationX(0f).alpha(1f).setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        for (i in 0 until body.childCount) {
            val v = body.getChildAt(i)
            v.alpha = 0f; v.translationY = dp(18).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(80L + i * 70L).setDuration(380)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start()
            // 첫 화면의 JAI 얼굴은 통 튀어 오른다
            if (v is DotFace) { v.scaleX = 0.6f; v.scaleY = 0.6f; v.animate().scaleX(1f).scaleY(1f).alpha(1f).translationY(0f).setDuration(520).setInterpolator(android.view.animation.OvershootInterpolator(2.4f)).start() }
        }
    }
}
