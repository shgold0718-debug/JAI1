package com.kekestudio.kimchi

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.iconBtn
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.text
import com.kekestudio.kimchi.friends.Friends
import com.kekestudio.kimchi.friends.MiniApps
import org.json.JSONObject

/**
 * 미니앱 한 개를 여는 화면. 코드는 가둬서 돌린다:
 * 인터넷 막음(setBlockNetworkLoads + 모든 요청에 빈 답 + CSP), 파일·콘텐츠 접근 끔, 다른 주소로 못 감,
 * 폰에 닿는 길은 KimchiApp(자기 기록 읽기·쓰기, 함께 쓰는 값)뿐.
 */
class MiniAppActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private var id = ""
    /** 이 화면에서 난 스크립트 오류(시험이 읽는다) */
    val errors = java.util.concurrent.CopyOnWriteArrayList<String>()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getStringExtra(EXTRA_ID).orEmpty()
        val app = MiniApps.byId(this, id)?.takeIf { !it.optBoolean("pending") } ?: run { finish(); return }
        MiniApps.touch(this, id); title0 = "${app.optString("emoji")} ${app.optString("name")}".trim()
        val root = Ui.vbox(this).apply { setBackgroundColor(c(R.color.bg)); fitsSystemWindows = true }
        val bar = Ui.hbox(this).apply { setPadding(dp(8), dp(6), dp(8), dp(6)) }
        bar.addView(iconBtn(R.drawable.ic5_arrow_left, tr(R.string.s_back), fill = 0) { finish() }, lp(dp(44), dp(44)))
        bar.addView(text("${app.optString("emoji")} ${app.optString("name")}".trim(), 17f, c(R.color.ink), true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
            lp(0, WRAP, 1f).apply { marginStart = dp(4) })
        bar.addView(iconBtn(R.drawable.ic5_users, tr(R.string.ma_share), fill = 0) { shareDialog(this, id) }, lp(dp(44), dp(44)))
        root.addView(bar, lp(MATCH, WRAP))
        web = WebView(this).apply {
            setBackgroundColor(c(R.color.bg))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false; settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.blockNetworkLoads = true; settings.setGeolocationEnabled(false); settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false; settings.mediaPlaybackRequiresUserGesture = true
            settings.textZoom = 100
            webChromeClient = object : WebChromeClient() {
                // 미니앱 코드의 오류를 남긴다(시험·고치기용. 개발용 빌드에서만 기록)
                override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                    if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) { errors.add("${m.message()} (${m.lineNumber()})")
                        if (BuildConfig.DEBUG) android.util.Log.i("KB", "miniapp error ${m.message().take(200)} line ${m.lineNumber()}") }
                    return true
                }
                // alert·confirm·prompt 는 주소 대신 앱 이름을 단 JAI 창으로 보여 준다
                override fun onJsAlert(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                    dialog(message).setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }.setOnCancelListener { result.cancel() }.show(); return true }
                override fun onJsConfirm(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                    dialog(message).setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }.setNegativeButton(getString(R.string.b_cancel)) { _, _ -> result.cancel() }
                        .setOnCancelListener { result.cancel() }.show(); return true }
                override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult): Boolean {
                    val e = android.widget.EditText(this@MiniAppActivity).apply { setText(defaultValue.orEmpty()) }
                    dialog(message).setView(Ui.vbox(this@MiniAppActivity).apply { setPadding(dp(20), dp(4), dp(20), 0); addView(e) })
                        .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm(e.text.toString()) }.setNegativeButton(getString(R.string.b_cancel)) { _, _ -> result.cancel() }
                        .setOnCancelListener { result.cancel() }.show(); return true }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (request.url.scheme in setOf("data", "blob", "about")) null else WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
            }
            addJavascriptInterface(Bridge(), "KimchiApp")
        }
        root.addView(web, lp(MATCH, 0, 1f))
        setContentView(root)
        web.loadDataWithBaseURL(BASE, wrap(MiniApps.html(this, id)), "text/html", "utf-8", null)
        MiniApps.onShared = { appId, v -> if (appId == id) runOnUiThread { runCatching {
            web.evaluateJavascript("window.onKimchiShared&&window.onKimchiShared(${JSONObject.quote(v)})", null) } } }
    }

    private fun dialog(message: String?) = AlertDialog.Builder(this).setTitle(title0).setMessage(message.orEmpty().take(500))
    private var title0 = ""

    override fun onDestroy() {
        MiniApps.onShared = null
        if (::web.isInitialized) runCatching { web.removeJavascriptInterface("KimchiApp"); web.destroy() }
        super.onDestroy()
    }

    /** 미니앱이 부를 수 있는 것 전부. 값은 글(보통 JSON)로만 오간다 */
    private inner class Bridge {
        @JavascriptInterface fun load(): String = MiniApps.data(this@MiniAppActivity, id)
        @JavascriptInterface fun save(v: String?): Boolean = MiniApps.saveData(this@MiniAppActivity, id, v.orEmpty())
        @JavascriptInterface fun loadShared(): String = MiniApps.shared(this@MiniAppActivity, id)
        @JavascriptInterface fun saveShared(v: String?): Boolean = MiniApps.saveShared(this@MiniAppActivity, id, v.orEmpty())
        /** 함께 쓰는 앱에서 "누가 적었나"에 쓰는 내 이름 */
        @JavascriptInterface fun me(): String = Friends.myName(this@MiniAppActivity).take(20)
        @JavascriptInterface fun lang(): String = Lang.code(this@MiniAppActivity)
    }

    companion object {
        const val EXTRA_ID = "miniapp_id"
        private const val BASE = "https://miniapp.invalid/"
        private const val HEAD = "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1,viewport-fit=cover\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'unsafe-inline' data: blob:; connect-src 'none'; form-action 'none'; base-uri 'none'\">" +
            "<style>*{box-sizing:border-box}html,body{max-width:100%;overflow-x:hidden}</style>"

        /** 맨 앞에 보안 머리글을 넣는다(앱이 무엇을 적었든 먼저 읽힌다) */
        internal fun wrap(html: String): String = "<!doctype html>$HEAD" + html.replaceFirst(Regex("(?i)^\\s*<!doctype[^>]*>"), "")

        fun open(ctx: Context, id: String) = ctx.startActivity(Intent(ctx, MiniAppActivity::class.java).putExtra(EXTRA_ID, id))

        /** 친구를 골라 보내기 */
        fun shareDialog(act: AppCompatActivity, id: String) {
            val fs = Friends.list(act)
            if (fs.isEmpty()) { com.kekestudio.kimchi.friends.FriendsActivity.open(act); return }
            AlertDialog.Builder(act).setTitle(act.tr(R.string.ma_share)).setItems(fs.map { it.label }.toTypedArray()) { _, i ->
                Thread {
                    val r = runCatching { MiniApps.share(act, fs[i], id).first }.getOrDefault(false)
                    act.runOnUiThread { android.widget.Toast.makeText(act, act.tr(if (r) R.string.ma_sent else R.string.ma_send_fail, fs[i].label), android.widget.Toast.LENGTH_SHORT).show() }
                }.start()
            }.show()
        }
    }
}
