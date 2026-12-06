package com.kekestudio.kimchi

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Prefs.onboarded
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.regular
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

/**
 * 공유해서 맡기기 화면: 다른 앱의 공유 목록에서 JAI를 고르면 아래에서 카드 한 장만 올라온다(뒤에는 원래 앱).
 * 카드 = 그림 + 이름 + 추천 버튼 1개 + 작은 버튼 최대 2개 + 한 줄 칸. 설명 문장 없음.
 * 읽기만 하는 일(요약)은 누르지 않아도 카드 안에서 바로 보이고, 남기는 일(알림·일정·저장)은 한 번 눌러 뒤에서 하고 알림으로 돌아온다.
 */
class ShareActivity : AppCompatActivity() {
    private lateinit var out: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 아직 시작하지 않은 폰이면 앱을 먼저 연다(소개)
        if (!onboarded) { startActivity(Trusted.main(this)); finish(); return }
        // 공유로 온 글, 또는 다른 앱에서 길게 눌러 고른 글자(PROCESS_TEXT)
        val textIn = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: intent.getStringExtra("share_text") ?: "").toString().trim()
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> listOfNotNull(@Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        }
        val hasImage = uris.isNotEmpty() && Share.attach(this, uris) > 0
        if (textIn.isEmpty() && !hasImage) { finish(); return }
        // 캡처는 폰이 먼저 글자·바코드를 읽어(1초 안팎, AI 없음) 무엇인지 가린 뒤 카드를 낸다. 읽기는 뒤에서 한다(화면을 멈추지 않게)
        if (hasImage) Thread {
            val r = com.kekestudio.kimchi.phone.Attachments.list(this).lastOrNull()?.let { a -> com.kekestudio.kimchi.phone.LocalRead.read(this, Uri.parse(a.uri), 6) }
            runOnUiThread { if (!isFinishing) show(if (r != null) Share.imageCard(r.text, r.codes) else Share.card(textIn, true), true, textIn) }
        }.start()
        else show(Share.card(textIn, false), false, textIn)
    }

    private fun show(card: Share.Card, hasImage: Boolean, textIn: String) {
        val box = Ui.vbox(this).apply { background = round(c(R.color.sheet), dp(26).toFloat()); setPadding(dp(18), dp(18), dp(18), dp(16)) }
        // 머리: 그림 + 이름
        val head = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (hasImage) head.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = round(c(R.color.soft), dp(14).toFloat())
            runCatching { com.kekestudio.kimchi.phone.Attachments.list(this@ShareActivity).lastOrNull()?.let { a -> setImageBitmap(com.kekestudio.kimchi.phone.MediaIo.loadBitmap(this@ShareActivity, Uri.parse(a.uri), 400)) } }
        }, lp(dp(64), dp(64)))
        else head.addView(text(card.emoji, 30f).apply { gravity = Gravity.CENTER; background = round(c(R.color.soft), dp(14).toFloat()) }, lp(dp(56), dp(56)))
        head.addView(text(card.title, 17f, c(R.color.ink), true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, WRAP, 1f).apply { marginStart = dp(14) })
        box.addView(head)
        // 바로 보이는 답(읽기만 하는 일)
        out = text("", 15f, c(R.color.ink)).apply { visibility = View.GONE; setLineSpacing(dp(3).toFloat(), 1f); maxLines = 8; ellipsize = android.text.TextUtils.TruncateAt.END }
        box.addView(out, lp(MATCH, WRAP).apply { topMargin = dp(14) })
        // 추천 버튼
        card.main?.let { b -> box.addView(pill(b.label, c(R.color.brand), 0xFFFFFFFF.toInt()) { press(b) }, lp(MATCH, dp(52)).apply { topMargin = dp(14) }) }
        // 작은 버튼
        if (card.small.isNotEmpty()) {
            val row = Ui.hbox(this)
            card.small.forEachIndexed { i, b -> row.addView(pill(b.label, c(R.color.soft), c(R.color.ink)) { press(b) }, lp(0, dp(44), 1f).apply { if (i > 0) marginStart = dp(8) }) }
            box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        }
        // 한 줄로 더 말하기
        val more = EditText(this).apply {
            hint = "한 줄로 맡기기"; typeface = regular(); textSize = 15f; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEND
            setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub)); background = round(c(R.color.card), dp(22).toFloat()); setPadding(dp(16), dp(11), dp(16), dp(11))
            setOnEditorActionListener { v, id, _ ->
                val t = v.text.toString().trim()
                if (id == EditorInfo.IME_ACTION_SEND && t.isNotEmpty()) { press(Share.Btn(t.take(12), t + "\n" + (if (hasImage) "(방금 붙인 캡처를 보고)" else textIn))); true } else false
            }
        }
        box.addView(more, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        setContentView(box)
        window.setGravity(Gravity.BOTTOM); window.setLayout(MATCH, WRAP)   // 내용을 넣은 뒤에 해야 가로로 꽉 찬다
        // 공유 목록 맨 윗줄 바로 가기(지켜보기·일정·요약)로 들어왔으면 그 버튼을 바로 누른다. 아니면 읽기만 하는 일을 바로 시작
        val quick = Share.quickPick(card, intent.getStringExtra(Intent.EXTRA_SHORTCUT_ID))
        if (quick != null) press(quick) else card.auto?.let { press(it) }
    }

    private fun press(b: Share.Btn) {
        if (!b.now) {   // 남기는 일: 뒤에서 하고 알림으로
            Share.later(applicationContext, b.label, b.ask)
            Toast.makeText(this, "맡았어요 · 끝나면 알려 드릴게요", Toast.LENGTH_SHORT).show(); finish(); return
        }
        out.visibility = View.VISIBLE; out.setTextColor(c(R.color.sub)); out.text = b.label + "…"
        val app = applicationContext
        Thread {
            val say = runCatching { Share.runOnce(app, b.ask).say }.getOrDefault("").ifBlank { "읽지 못했어요" }
            runOnUiThread { if (!isFinishing) { out.setTextColor(c(R.color.ink)); out.text = say.replace("**", "").trim() } }
        }.start()
    }
}
