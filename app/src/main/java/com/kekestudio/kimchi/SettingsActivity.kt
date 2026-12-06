package com.kekestudio.kimchi

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Prefs.chatJson
import com.kekestudio.kimchi.Prefs.gptKey
import com.kekestudio.kimchi.Prefs.gptModel
import com.kekestudio.kimchi.Prefs.oauthEmail
import com.kekestudio.kimchi.Prefs.oauthLoggedIn
import com.kekestudio.kimchi.Prefs.userName
import com.kekestudio.kimchi.Prefs.ttsStyle
import com.kekestudio.kimchi.Prefs.ttsVoice
import com.kekestudio.kimchi.Prefs.appLock
import com.kekestudio.kimchi.Prefs.autoPayLimit
import com.kekestudio.kimchi.Prefs.mcpUrl
import com.kekestudio.kimchi.Prefs.mcpToken
import com.kekestudio.kimchi.Prefs.agentName
import com.kekestudio.kimchi.Prefs.briefingOn
import com.kekestudio.kimchi.Prefs.briefingHour
import com.kekestudio.kimchi.Prefs.updateRepo
import com.kekestudio.kimchi.Prefs.updateToken
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.regular
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

class SettingsActivity : AppCompatActivity() {


    private var tts: android.speech.tts.TextToSpeech? = null

    /** 데모 녹화 중(개발용 빌드만): 이메일 같은 개인 정보는 화면에 안 보이게 */
    private var demo = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 보안 4: 설정 화면은 캡처·녹화·최근 앱 미리보기 차단
        // (개발용 빌드에서 데모 녹화할 때만 잠깐 풀 수 있다: adb 시험 통로의 demo_capture)
        demo = BuildConfig.DEBUG && getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getBoolean("demo_capture", false)
        if (!demo) window.setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE, android.view.WindowManager.LayoutParams.FLAG_SECURE)
        tts = android.speech.tts.TextToSpeech(this) { if (it == android.speech.tts.TextToSpeech.SUCCESS) runOnUiThread { draw() } }
        draw()
    }

    override fun onDestroy() { tts?.shutdown(); super.onDestroy() }

    private fun field(hint: String, value: String, secret: Boolean = false) = EditText(this).apply {
        this.hint = hint; setText(value); typeface = regular(); textSize = 16f
        setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub))
        background = round(c(R.color.card), dp(14).toFloat(), c(R.color.line), dp(1))
        setPadding(dp(14), dp(12), dp(14), dp(12))
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT
    }

    private fun draw() {
        val box = Ui.vbox(this).apply { setPadding(dp(20), dp(16), dp(20), dp(40)); setBackgroundColor(c(R.color.bg)) }
        fun gap() = lp(MATCH, WRAP).apply { topMargin = dp(12) }

        val top = Ui.hbox(this)
        top.addView(Ui.run { iconBtn(R.drawable.ic5_arrow_left, tr(R.string.s_back)) { finish() } }, lp(dp(44), dp(44)).apply { marginEnd = dp(10) })
        top.addView(text(tr(R.string.s_title), 22f, c(R.color.ink), true), lp(0, WRAP, 1f))
        box.addView(top)

        // 🌐 언어: 폰 언어 따르기 + 5개 언어(언어 이름은 그 언어로)
        box.addView(text(getString(R.string.lang_title), 14f, c(R.color.sub), true), gap())
        val langRow = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val langs = Ui.hbox(this); langRow.addView(langs)
        val curLang = Lang.chosen(this)
        Lang.TAGS.forEach { tag ->
            val label = if (tag.isEmpty()) getString(R.string.lang_system) else Lang.NAMES[tag]!!
            val on = tag == curLang
            langs.addView(pill(label, if (on) c(R.color.ink) else c(R.color.card), if (on) c(R.color.bg) else c(R.color.ink)) {
                if (tag != Lang.chosen(this)) Lang.set(this, tag)   // 화면은 AppCompat 이 다시 그린다
            }, lp(WRAP, WRAP).apply { marginEnd = dp(8) })
        }
        box.addView(langRow, gap())

        box.addView(text(tr(R.string.s_name), 14f, c(R.color.sub), true), gap())
        val name = field(tr(R.string.s_name_hint), userName); box.addView(name, gap())

        box.addView(text(tr(R.string.s_agent_name), 14f, c(R.color.sub), true), gap())
        val bot = field(tr(R.string.s_default_agent), agentName); box.addView(bot, gap())

        val brief = android.widget.CheckBox(this).apply {
            text = tr(R.string.s_briefing); isChecked = briefingOn; textSize = 16f
        }
        box.addView(brief, gap())
        // "김치야" 부르면 듣기 설정은 없앴다(2026-11-14 사용자 지시). 켜져 있던 폰은 끈다
        if (WakeWordService.on(this)) WakeWordService.set(this, false)
        val callOn = android.widget.CheckBox(this).apply {
            text = tr(R.string.s_call_listen)
            isChecked = com.kekestudio.kimchi.friends.CallListenService.on(this@SettingsActivity); textSize = 15f
            setOnCheckedChangeListener { _, on -> com.kekestudio.kimchi.friends.CallListenService.set(this@SettingsActivity, on) }
        }
        if (!BuildConfig.STORE) box.addView(callOn, gap())
        // 💻 PC에서 쓰기: PC 브라우저(gimchi.app/pc)와 QR 로 짝짓기
        box.addView(pill(tr(R.string.pc_title), c(R.color.card), c(R.color.ink)) { startActivity(android.content.Intent(this, com.kekestudio.kimchi.pc.PcLinkActivity::class.java)) }, gap())
        val hour = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, (5..11).map { tr(R.string.s_hour, it) })
            setSelection((briefingHour - 5).coerceIn(0, 6))
        }
        box.addView(hour, gap())

        box.addView(text(tr(R.string.s_voice), 14f, c(R.color.sub), true), gap().apply { topMargin = dp(24) })
        val styles = VoiceStyle.STYLES.keys.toList()
        val style = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, styles.map { VoiceStyle.label(this@SettingsActivity, it) })
            setSelection(styles.indexOf(ttsStyle).coerceAtLeast(0))
        }
        box.addView(style, gap())
        // 폰 기본 목소리 고르기는 없앴다(2026-11-14). 목소리는 폰 기본값
        box.addView(pill(tr(R.string.s_listen), c(R.color.card), c(R.color.ink)) {
            val oldS = ttsStyle; val oldV = ttsVoice
            ttsStyle = styles[style.selectedItemPosition]; ttsVoice = ""
            VoiceStyle.apply(this, tts)
            tts?.speak(tr(R.string.s_preview_say, agentName), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "preview")
            ttsStyle = oldS; ttsVoice = oldV
        }, gap())

        // AI 연결·모델은 따로 화면(AiModelActivity)
        box.addView(text("AI", 14f, c(R.color.sub), true), gap().apply { topMargin = dp(24) })
        box.addView(pill(tr(R.string.s_ai_open), c(R.color.card), c(R.color.ink)) { startActivity(android.content.Intent(this, AiModelActivity::class.java)) }, gap())

        // 🔄 자동 업데이트(JAI): GitHub Releases 를 본다. 저장소가 비공개면 내용 읽기 토큰이 필요하다
        var upRepoField: EditText? = null; var upTokField: EditText? = null
        if (SelfUpdate.enabled) {
            box.addView(text(tr(R.string.s_up_title), 14f, c(R.color.sub), true), gap().apply { topMargin = dp(24) })
            upRepoField = field(tr(R.string.s_up_repo_hint), updateRepo); box.addView(upRepoField, gap())
            upTokField = field(tr(R.string.s_up_token_hint), updateToken, secret = true); box.addView(upTokField, gap())
            box.addView(text(tr(R.string.s_up_note), 13f, c(R.color.sub)), gap())
            box.addView(pill(tr(R.string.s_up_check), c(R.color.card), c(R.color.ink)) {
                Toast.makeText(this, tr(R.string.up_checking), Toast.LENGTH_SHORT).show()
                Thread {
                    val r = SelfUpdate.run(applicationContext, force = true)
                    runOnUiThread { if (r.isNotEmpty()) Toast.makeText(this, r, Toast.LENGTH_LONG).show() }
                }.start()
            }, gap())
        }

        if (!BuildConfig.STORE) box.addView(pill("기본 전화 앱 · 번호 입력", c(R.color.card), c(R.color.ink)) {
            startActivity(android.content.Intent().setClassName(this, "com.kekestudio.kimchi.DialActivity"))
        }, gap())

        // AI 전화는 따로 화면(AiTelActivity)
        box.addView(text("AI 전화", 14f, c(R.color.sub), true), gap().apply { topMargin = dp(24) })
        box.addView(pill(if (AiTel.apiKey(this).isNotEmpty()) "AI 전화 설정 · 연결됨" else "AI 전화 설정 열기", c(R.color.card), c(R.color.ink)) { startActivity(android.content.Intent(this, AiTelActivity::class.java)) }, gap())
        box.addView(text(tr(R.string.s_pay_limit), 14f, c(R.color.sub), true), gap().apply { topMargin = dp(24) })
        val limits = listOf(10000, 30000, 50000, 100000, 300000)
        val limit = android.widget.Spinner(this).apply {
            this.adapter = android.widget.ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, limits.map { tr(R.string.s_won, "%,d".format(Lang.locale(this@SettingsActivity), it)) })
            setSelection(limits.indexOf(autoPayLimit).coerceAtLeast(1))
        }
        box.addView(limit, gap())

        val quick = android.widget.CheckBox(this).apply {
            text = tr(R.string.s_quick)
            isChecked = with(QuickReply) { this@SettingsActivity.quickReplyOn }; textSize = 15f
        }
        box.addView(quick, gap().apply { topMargin = dp(24) })

        // 버스·지하철·영화·OTT 키 칸은 없앴다(2026-11-14 사용자 지시, 김치 데이터 서버가 대신 조회). 폰에 저장돼 있던 값도 지운다
        val tsp = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
        if (tsp.contains("seoul_api_key") || tsp.contains("data_go_kr_key")) tsp.edit().remove("seoul_api_key").remove("data_go_kr_key").apply()
        listOf("tmdb_key", "kobis_key", "kmdb_key", "omdb_key").forEach { k -> if (SecureBox.get(this, k).isNotEmpty()) SecureBox.put(this, k, "") }
        val spam = android.widget.CheckBox(this).apply { text = tr(R.string.s_spam); isChecked = tsp.getBoolean("spam_check", true); textSize = 16f }
        if (!BuildConfig.STORE) box.addView(spam, gap())

        box.addView(text(tr(R.string.s_security), 14f, c(R.color.sub), true), gap().apply { topMargin = dp(24) })
        val lock = android.widget.CheckBox(this).apply { text = tr(R.string.s_lock); isChecked = appLock; textSize = 16f }
        // 앱 잠금은 꺼 둠(화면에서 숨김)
        box.addView(text(tr(R.string.s_protect, SecureBox.hardwareInfo()), 13f, c(R.color.sub)), gap())
        // 비밀번호 자동완성은 구글로
        box.addView(text(getString(if (GoogleAutofill.isGoogle(this)) R.string.ga_ok else R.string.ga_sub), 13f, c(R.color.sub)), gap())
        if (!GoogleAutofill.isGoogle(this)) box.addView(pill(getString(R.string.ga_btn), c(R.color.card), c(R.color.ink)) { GoogleAutofill.open(this) }, gap())
        val saveBtn = pill(tr(R.string.s_save), c(R.color.brand), 0xFFFFFFFF.toInt()) {
            userName = name.text.toString().trim()
            agentName = bot.text.toString().trim().ifEmpty { tr(R.string.s_default_agent) }
            briefingOn = brief.isChecked; briefingHour = 5 + hour.selectedItemPosition
            upRepoField?.text?.toString()?.trim()?.let { updateRepo = it }
            upTokField?.text?.toString()?.trim()?.let { updateToken = it }
            BriefingWorker.schedule(this)
            ttsStyle = styles[style.selectedItemPosition]; ttsVoice = ""
            appLock = false
            autoPayLimit = limits[limit.selectedItemPosition]
            with(QuickReply) { this@SettingsActivity.quickReplyOn = quick.isChecked }
            tsp.edit().putBoolean("spam_check", spam.isChecked).apply()

            Toast.makeText(this, tr(R.string.s_saved), Toast.LENGTH_SHORT).show(); finish()
        }

        box.addView(pill(tr(R.string.s_clear_chat), c(R.color.card), c(R.color.sub)) {
            AlertDialog.Builder(this).setMessage(tr(R.string.s_clear_chat_q))
                .setPositiveButton(tr(R.string.s_delete)) { _, _ -> chatJson = "[]"; Toast.makeText(this, tr(R.string.s_deleted), Toast.LENGTH_SHORT).show() }
                .setNegativeButton(tr(R.string.s_cancel), null).show()
        }, gap().apply { topMargin = dp(32) })

        val page = Ui.vbox(this).apply { setBackgroundColor(c(R.color.bg)); fitsSystemWindows = true }
        page.addView(ScrollView(this).apply { addView(box) }, lp(MATCH, 0, 1f))
        page.addView(View(this).apply { setBackgroundColor(c(R.color.line)) }, lp(MATCH, dp(1)))
        page.addView(saveBtn, lp(MATCH, dp(52)).apply { setMargins(dp(20), dp(10), dp(20), dp(12)) })
        setContentView(page)
    }
}
