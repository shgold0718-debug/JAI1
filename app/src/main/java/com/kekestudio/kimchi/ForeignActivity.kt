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
import com.kekestudio.kimchi.Ui.icon
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

/** 한국 생활(한국에 사는 외국인 전용, 2026-11-20 사용자 "한국 사는 외국인 전용도 넣고"):
 *  언어를 고르고, 비자·외국인등록·건강보험·병원·도움 전화 같은 일을 누르면 대화에서 그 언어로 바로 해 준다.
 *  항목은 해줘의 한국 생활 묶음(assets/dolist/foreign.txt)과 같다. 한국어·일본어 화면에서는 영어로 보인다 */
class ForeignActivity : AppCompatActivity() {
    private lateinit var box: LinearLayout
    private val names = linkedMapOf("ko" to "한국어", "en" to "English", "zh-CN" to "简体中文", "zh-TW" to "繁體中文", "ja" to "日本語")

    private class Hero(val title: String, val items: List<Triple<String, String, String>>)
    /** 언어별 강조 문구: (그림, 보이는 이름, 대화로 보내는 부탁) */
    private val HERO = mapOf(
        "ko" to Hero("한국어 전화·예약·문자,\n대신 해 드려요", listOf(
            Triple("📞", "한국어로 대신 전화하기", "가게나 병원에 한국어로 대신 전화해 줘. 어디에 무엇을 물을지 알려 줄게."),
            Triple("📅", "한국어로 예약 잡기", "식당·미용실·병원 예약을 한국어로 대신 잡아 줘."),
            Triple("💬", "한국어 문자 보내기", "한국어로 문자를 대신 써서 보내 줘."))),
        "en" to Hero("I call, book and text\nin Korean for you", listOf(
            Triple("📞", "Call a shop or clinic in Korean", "Please call a place in Korean for me. I'll tell you where and what to ask."),
            Triple("📅", "Make a reservation in Korean", "Please make a reservation in Korean for me (restaurant, salon or clinic)."),
            Triple("💬", "Send a text in Korean", "Please write and send a text message in Korean for me."))),
        "zh-CN" to Hero("韩语电话、预约、短信\n我来替你办", listOf(
            Triple("📞", "用韩语替我打电话", "请用韩语替我给店铺或医院打电话，我告诉你打给谁、问什么。"),
            Triple("📅", "用韩语替我预约", "请用韩语替我预约（餐厅、美发店或医院）。"),
            Triple("💬", "用韩语替我发短信", "请用韩语替我写并发送一条短信。"))),
        "zh-TW" to Hero("韓語電話、預約、簡訊\n我來替你辦", listOf(
            Triple("📞", "用韓語替我打電話", "請用韓語替我打電話給店家或醫院，我告訴你打給誰、問什麼。"),
            Triple("📅", "用韓語替我預約", "請用韓語替我預約（餐廳、美髮店或醫院）。"),
            Triple("💬", "用韓語替我傳簡訊", "請用韓語替我寫並傳送一則簡訊。"))),
        "ja" to Hero("韓国語の電話・予約・メッセージを\n代わりにします", listOf(
            Triple("📞", "韓国語で代わりに電話する", "お店や病院に韓国語で代わりに電話してください。どこに何を聞くか伝えます。"),
            Triple("📅", "韓国語で予約する", "レストラン・美容室・病院の予約を韓国語で代わりに取ってください。"),
            Triple("💬", "韓国語でメッセージを送る", "韓国語でメッセージを書いて代わりに送ってください。"))),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        box = Ui.vbox(this).apply { setPadding(dp(18), dp(18), dp(18), dp(30)) }
        setContentView(Tabs.page(this, ScrollView(this).apply { addView(box) }, Tabs.MENU))
    }

    override fun onResume() { super.onResume(); draw() }

    private fun draw() {
        box.removeAllViews()
        val code = Lang.code(this)
        val sec = DoListData.foreign(this, code)
        box.addView(text(getString(R.string.m_menu_foreign), 28f, c(R.color.ink), true))
        // 언어: 누르면 앱 전체 언어가 바뀐다
        val langs = Ui.vbox(this); var row = Ui.hbox(this); var used = 0
        val room = resources.displayMetrics.widthPixels - dp(40)
        names.forEach { (tag, name) ->
            val on = tag == code
            val chip = pill(name, if (on) c(R.color.brand) else c(R.color.soft), if (on) 0xFFFFFFFF.toInt() else c(R.color.ink)) { if (!on) Lang.set(this, tag) }
            chip.measure(0, 0); val w = chip.measuredWidth + dp(6)
            if (used > 0 && used + w > room) { langs.addView(row, lp(WRAP, WRAP).apply { bottomMargin = dp(6) }); row = Ui.hbox(this); used = 0 }
            row.addView(chip, lp(WRAP, dp(40)).apply { marginEnd = dp(6) }); used += w
        }
        langs.addView(row)
        box.addView(langs, lp(MATCH, WRAP).apply { topMargin = dp(14) })
        // 가장 큰 쓸모: 한국어를 못해도 JAI가 한국어로 전화·예약·문자를 대신 한다(2026-11-20 사용자 "외국인에게 좋은 이유는 한국말로 전화가 가능하니까, 이걸 강조해줘")
        val h = HERO[code] ?: HERO.getValue("en")
        val hero = Ui.vbox(this).apply { background = round(c(R.color.brand), dp(24).toFloat()); setPadding(dp(20), dp(20), dp(20), dp(12)) }
        hero.addView(text(h.title, 24f, 0xFFFFFFFF.toInt(), true))
        h.items.forEach { (em, label, ask) ->
            val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; background = round(0x33000000, dp(16).toFloat()); setPadding(dp(14), dp(14), dp(12), dp(14)); contentDescription = label
                setOnClickListener {
                    startActivity(Trusted.main(this@ForeignActivity).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(DoListActivity.EXTRA_ASK, ask)); finish()
                } }
            r.addView(text(em, 22f, 0xFFFFFFFF.toInt()), lp(dp(40), WRAP))
            r.addView(text(label, 17f, 0xFFFFFFFF.toInt(), true), lp(0, WRAP, 1f))
            r.addView(icon(R.drawable.ic5_caret_right, 0xFFFFFFFF.toInt()), lp(dp(18), dp(18)))
            hero.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }
        box.addView(hero, lp(MATCH, WRAP).apply { topMargin = dp(16) })
        val card = Ui.vbox(this).apply { background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(14), dp(6), dp(14), dp(6)) }
        sec?.items?.forEach { it2 ->
            val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, dp(12)); contentDescription = it2.en
                setOnClickListener {
                    startActivity(Trusted.main(this@ForeignActivity).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(DoListActivity.EXTRA_ASK, it2.enAsk).putExtra(DoListActivity.EXTRA_SKILL, it2.key)); finish()
                } }
            r.addView(text(it2.emoji, 22f, c(R.color.ink)), lp(dp(40), WRAP))
            r.addView(text(it2.enAsk, 16f, c(R.color.ink), true), lp(0, WRAP, 1f))
            r.addView(icon(R.drawable.ic5_caret_right, c(R.color.sub)), lp(dp(18), dp(18)))
            card.addView(r)
        }
        box.addView(card, lp(MATCH, WRAP).apply { topMargin = dp(16) })
    }
}
