package com.kekestudio.kimchi

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.Gravity
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.iconBtn
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.text
import org.json.JSONArray

/**
 * 한국AI통신 가입·자동 연결: 사이트를 앱 안에서 열고, 가입·본인 확인·결제·로그인은 사용자가 직접 한다.
 * 로그인한 콘솔 화면에 API 키와 계정 ID(AC…)가 보이면 앱이 읽어서 실제로 맞는 짝인지 서버에 확인한 뒤 폰 금고에 저장하고, 070 번호·에이전트도 받아 채운다.
 * 비밀번호 칸은 읽지 않는다. 후보는 한국AI통신 API(api.koreaaitel.com)에만 보내 확인한다.
 */
class AiTelLinkActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private val tried = HashSet<String>()
    private var probes = 0
    @Volatile private var done = false
    private val h = android.os.Handler(android.os.Looper.getMainLooper())

    private val scan = """(function(){var out=[];function add(t){if(!t)return;(''+t).split(/[\\s"'<>,;:()\\[\\]]+/).forEach(function(x){if(x.length>=10&&x.length<=200&&/^[A-Za-z0-9_\\-\\.]+${'$'}/.test(x))out.push(x)})}
document.querySelectorAll('input:not([type=password]),textarea').forEach(function(e){add(e.value)});
document.querySelectorAll('[data-clipboard-text]').forEach(function(e){add(e.getAttribute('data-clipboard-text'))});
document.querySelectorAll('code,pre,td,span,p,div,button,a').forEach(function(e){if(e.children.length==0)add(e.textContent)});
return JSON.stringify(Array.from(new Set(out)).slice(0,120))})()"""

    private val loop = object : Runnable { override fun run() {
        if (done || isFinishing) return
        web.evaluateJavascript(scan) { r -> check(r) }
        h.postDelayed(this, 2500)
    } }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.DEBUG) window.setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE, android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val root = Ui.vbox(this).apply { setBackgroundColor(c(R.color.bg)); fitsSystemWindows = true }
        val top = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(16), dp(8)) }
        top.addView(iconBtn(R.drawable.ic5_x, "닫기") { finish() }, lp(dp(44), dp(44)).apply { marginEnd = dp(10) })
        val col = Ui.vbox(this)
        col.addView(text("한국AI통신 가입·연결", 16f, c(R.color.ink), true))
        status = text("가입·로그인한 뒤 개발자 메뉴의 API 키 화면을 열어 주세요. 보이면 자동으로 저장해요.", 12f, c(R.color.sub)); col.addView(status)
        top.addView(col, lp(0, WRAP, 1f)); root.addView(top)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            loadUrl("https://koreaaitel.com")
        }
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        root.addView(web, lp(MATCH, 0, 1f))
        setContentView(root)
        if (AiTel.apiKey(this).isNotEmpty() && AiTel.accountId(this).isNotEmpty()) { done = true; status.text = "결제·요금제·잔액은 여기 내 계정 화면에서 확인해요." } else h.postDelayed(loop, 3000)
    }

    override fun onDestroy() { done = true; h.removeCallbacks(loop); runCatching { android.webkit.CookieManager.getInstance().flush(); web.destroy() }; super.onDestroy() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }

    /** 화면에서 모은 글자 덩어리 중 계정 ID(AC…)와 키 후보를 짝지어 서버에 확인. 맞으면 저장하고 번호·에이전트까지 채운다 */
    private fun check(raw: String?) {
        val arr = runCatching { JSONArray(JSONArray("[$raw]").getString(0)) }.getOrNull() ?: return
        val all = (0 until arr.length()).map { arr.getString(it) }
        val accts = (all.filter { it.startsWith("AC") && it.length >= 10 } + AiTel.accountId(this)).filter { it.isNotEmpty() }.distinct().take(3)
        val keys = all.filter { it.length >= 20 && !it.startsWith("AC") && !it.startsWith("http") && it.any { ch -> ch.isDigit() } && it.any { ch -> ch.isLetter() } }.take(20)
        if (accts.isEmpty() || keys.isEmpty()) return
        val pairs = accts.flatMap { a -> keys.map { k -> a to k } }.filter { tried.add(it.first + "|" + it.second) }
        if (pairs.isEmpty() || probes > 60) return
        status.text = "키를 확인하는 중…"
        Thread {
            for ((a, k) in pairs) {
                if (done || probes++ > 60) break
                if (!AiTel.probe(k, a)) continue
                done = true
                AiTel.setApiKey(this, k); AiTel.setAccountId(this, a)
                val nums = runCatching { AiTel.numbers(this) }.getOrDefault(emptyList()); val ags = runCatching { AiTel.agents(this) }.getOrDefault(emptyList())
                if (nums.isNotEmpty()) AiTel.setFromNumber(this, nums[0]); if (ags.isNotEmpty()) AiTel.setAgentId(this, ags[0].first)
                val made = if (ags.isEmpty()) runCatching { AiTel.createAgent(this, "JAI") }.getOrDefault("") else ""
                runOnUiThread {
                    Toast.makeText(this, "연결됐어요 · 내 번호 ${nums.firstOrNull() ?: "없음"}" + if (ags.isEmpty()) (if (made.isNotEmpty()) " · 에이전트도 만들었어요" else " · 에이전트를 만들지 못했어요") else "", Toast.LENGTH_LONG).show()
                    finish()
                }
                return@Thread
            }
            runOnUiThread { if (!done) status.text = "아직 못 찾았어요. 개발자 메뉴에서 API 키를 새로 만들거나 표시해 주세요." }
        }.start()
    }
}
