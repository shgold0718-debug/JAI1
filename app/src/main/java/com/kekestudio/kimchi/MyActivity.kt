package com.kekestudio.kimchi

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.icon
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

/** 나의 JAI: AI 연결 상태 · 개인 정보 보호 · 연결된 앱 · 앱 사용 · 고객 지원. 세부 설정은 설정 화면으로 */
class MyActivity : AppCompatActivity() {
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        box = Ui.vbox(this).apply { setPadding(dp(18), dp(14), dp(18), dp(30)) }
        setContentView(Tabs.page(this, ScrollView(this).apply { addView(box) }, Tabs.MENU))
    }

    override fun onResume() { super.onResume(); draw() }

    private fun card(): LinearLayout = Ui.vbox(this).apply { background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(14), dp(4), dp(12), dp(4)) }
    /** 한 줄 = 아이콘 칸 · 이름 · 오른쪽 값 · › (설명 문장 없음) */
    private fun row(card: LinearLayout, icon: Int, title: String, right: String = "", go: () -> Unit) {
        val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(10)); setOnClickListener { go() } }
        r.addView(icon(icon, c(R.color.iconInk)).apply { background = round(c(R.color.soft), dp(11).toFloat()); setPadding(dp(8), dp(8), dp(8), dp(8)) }, lp(dp(36), dp(36)).apply { marginEnd = dp(12) })
        r.addView(text(title, 16f, c(R.color.ink), true), lp(0, WRAP, 1f))
        if (right.isNotEmpty()) r.addView(text(right, 14f, c(R.color.sub)), lp(WRAP, WRAP).apply { marginEnd = dp(4) })
        r.addView(icon(R.drawable.ic5_caret_right, c(R.color.sub)), lp(dp(18), dp(18)))
        card.addView(r, lp(MATCH, WRAP))
    }
    private fun label(t: Int) = box.addView(text(getString(t), 14f, c(R.color.sub), true), lp(MATCH, WRAP).apply { topMargin = dp(20); bottomMargin = dp(8) })

    private fun draw() {
        box.removeAllViews()
        // 머리: 얼굴 + 이름
        val head = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(DotFace(this), lp(dp(52), dp(52)).apply { marginEnd = dp(14) })
        head.addView(text(Prefs.run { agentName }, 24f, c(R.color.ink), true))   // 비서 이름(기본 장씨)
        box.addView(head, lp(MATCH, WRAP).apply { bottomMargin = dp(18) })
        val settings = { startActivity(Intent(this, SettingsActivity::class.java)) }

        // AI 연결
        val ai = card()
        val p = AiProviders.current(this); val pl = AiProviders.ALL.firstOrNull { it.id == p }?.label ?: p
        row(ai, R.drawable.ic5_robot, getString(R.string.m_my_ai), right = pl) { startActivity(Intent(this, AiModelActivity::class.java)) }
        box.addView(ai, lp(MATCH, WRAP))

        // 보호
        val safe = card()
        row(safe, R.drawable.ic5_shield_check, getString(R.string.m_my_safe)) {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle(getString(R.string.m_my_safe)).setMessage(getString(R.string.m_my_safe_long)).setPositiveButton(getString(R.string.m_ok), null).show()
        }
        box.addView(safe, lp(MATCH, WRAP).apply { topMargin = dp(10) })

        // 연결
        val conn = card()
        val n = getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getStringSet("connected", emptySet())!!.size
        row(conn, R.drawable.ic5_link, getString(R.string.m_my_conn), right = getString(R.string.m_my_count, n)) { main("open_connections") }
        row(conn, R.drawable.ic5_users, getString(R.string.m_my_scope)) { com.kekestudio.kimchi.friends.FriendsActivity.open(this) }
        box.addView(conn, lp(MATCH, WRAP).apply { topMargin = dp(10) })

        label(R.string.m_my_use)
        val use = card()
        // 가게 모드: 손님 문자로 예약 받기(자영업자용). 문자를 직접 보내는 기능이라 스토어판에는 없다
        // 예약 모드는 아래 주 메뉴로 옮겼다(Tabs)
        row(use, R.drawable.ic5_phone, getString(R.string.l_my_tel), right = if (AiTel.apiKey(this).isNotEmpty()) getString(R.string.l_connected) else "") { startActivity(Intent(this, AiTelActivity::class.java)) }
        // 걸려 오는 전화 가려내기: 모르는 번호가 오면 스팸 신고가 있는지 벨이 울리는 동안 알려 준다(막지는 않음)
        if (android.os.Build.VERSION.SDK_INT >= 29 && !BuildConfig.STORE) row(use, R.drawable.ic5_shield_check, getString(R.string.m_my_spamcall), right = getString(if (SpamScreen.roleHeld(this)) R.string.m_on else R.string.m_off)) {
            if (SpamScreen.roleHeld(this)) android.widget.Toast.makeText(this, getString(R.string.m_my_spamcall_on), android.widget.Toast.LENGTH_SHORT).show()
            else SpamScreen.roleIntent(this)?.let { i -> runCatching { @Suppress("DEPRECATION") startActivityForResult(i, 41) } }
        }
        // 늦지 않게: 배터리 절약 예외(지켜보기·예약 작업이 제때 돌게)
        if (!BuildConfig.STORE) row(use, R.drawable.ic5_alarm, getString(R.string.m_my_ontime), right = getString(if (Reliable.batteryOk(this)) R.string.m_on else R.string.m_off)) {
            if (!Reliable.batteryOk(this)) runCatching { startActivity(Reliable.batteryIntent(this)) }
            else if (!Reliable.exactOk(this)) Reliable.exactIntent(this)?.let { runCatching { startActivity(it) } }
            else android.widget.Toast.makeText(this, getString(R.string.m_my_ontime_on), android.widget.Toast.LENGTH_SHORT).show()
        }
        row(use, R.drawable.ic5_bell, getString(R.string.m_my_notif)) {
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)) }
        }
        row(use, R.drawable.ic5_squares_four, getString(R.string.m_my_widget)) {
            val am = android.appwidget.AppWidgetManager.getInstance(this)
            if (am.isRequestPinAppWidgetSupported) am.requestPinAppWidget(android.content.ComponentName(this, KimchiWidget::class.java), null, null)
        }
        row(use, R.drawable.ic5_heart, getString(R.string.m_menu_taste).removePrefix("💛").trim()) { startActivity(Intent(this, TasteActivity::class.java)) }
        row(use, R.drawable.ic5_gear_six, getString(R.string.m_my_all), go = settings)
        box.addView(use, lp(MATCH, WRAP))

        label(R.string.m_my_help_t)
        val help = card()
        row(help, R.drawable.ic5_info, getString(R.string.l_my_intro)) { startActivity(Intent(this, OnboardingActivity::class.java)) }
        row(help, R.drawable.ic5_question, getString(R.string.m_my_help)) { ask(getString(R.string.m_my_help_ask)) }
        row(help, R.drawable.ic5_flag, getString(R.string.m_my_report)) { mail(getString(R.string.m_my_report)) }
        row(help, R.drawable.ic5_chat_text, getString(R.string.m_my_feedback)) { mail(getString(R.string.m_my_feedback)) }
        row(help, R.drawable.ic5_globe, getString(R.string.m_my_sources)) { Sources.show(this) }
        row(help, R.drawable.ic5_file_text, getString(R.string.m_my_terms)) { runCatching { Browser.openInternal(this, "https://gimchi.app/privacy/") } }
        box.addView(help, lp(MATCH, WRAP))

        val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrDefault("")
        // 직접 설치판: 업데이트 확인·지금 업데이트, 와이파이 자동 업데이트 켜기·끄기
        if (SelfUpdate.enabled) {
            val up = card()
            val state = text("", 13f, c(R.color.sub)).apply { visibility = android.view.View.GONE; setPadding(dp(16), dp(4), dp(16), dp(10)) }
            fun say(t: String) = runOnUiThread { if (!isDestroyed) { state.text = t; state.visibility = if (t.isBlank()) android.view.View.GONE else android.view.View.VISIBLE } }
            row(up, R.drawable.ic5_arrow_clockwise, getString(R.string.up_row)) {
                say(getString(R.string.up_busy)); SelfUpdate.onState = { t -> say(t) }
                Thread { val r = SelfUpdate.run(applicationContext, force = true); say(r) }.start()
            }
            row(up, R.drawable.ic5_globe, getString(R.string.up_auto) + " · " + getString(if (SelfUpdate.auto(this)) R.string.s_on else R.string.s_off)) { SelfUpdate.setAuto(this, !SelfUpdate.auto(this)); recreate() }
            up.addView(text(getString(R.string.up_auto_sub), 12f, c(R.color.sub)).apply { setPadding(dp(16), 0, dp(16), dp(10)) })
            up.addView(state)
            box.addView(up, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        }
        box.addView(text(getString(R.string.m_my_ver, ver), 13f, c(R.color.sub)).apply { gravity = Gravity.CENTER }, lp(MATCH, WRAP).apply { topMargin = dp(20) })
    }

    private fun main(flag: String) { startActivity(Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(flag, true)); finish() }
    private fun ask(t: String) { startActivity(Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(DoListActivity.EXTRA_ASK, t)); finish() }
    private fun mail(subject: String) = runCatching {
        startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_EMAIL, arrayOf("support@gimchi.app")).putExtra(Intent.EXTRA_SUBJECT, "[${getString(R.string.app_name)}] $subject"))
    }
}
