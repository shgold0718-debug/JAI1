package com.kekestudio.kimchi

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 앱 안 브라우저. 네이버·쿠팡 등은 사용자가 이 화면에서 직접 로그인하고(쿠키는 폰에 남음),
 * 에이전트는 페이지 글자를 읽고 요소를 눌러 찾고 담는 일까지만 한다.
 * 결제·주문·송금 같은 최종 버튼은 에이전트가 누르지 못한다 — 사람이 누른다.
 */
object Browser {
    @Volatile var web: WebView? = null
    var onShow: (() -> Unit)? = null
    const val EXTRA_WEB_URL = "kimchi_web_url"

    fun openInternal(ctx: android.content.Context, url: String) {
        if (android.net.Uri.parse(url).scheme !in setOf("http", "https")) return
        if (ctx is MainActivity) { ctx.openInBrowser(url); return }
        val intent = com.kekestudio.kimchi.Trusted.main(ctx)
            .setFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_WEB_URL, url)
        if (ctx !is android.app.Activity) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }

    /** 읽기 전용 카드와 보조 화면에서는 다른 앱을 호출하지 않는다. */
    fun previewClient() = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
            request.url.scheme !in setOf("http", "https", "about")
    }

    /** 페이지를 다 읽을 때마다(로그인 성공 감지용) */
    var onPageDone: ((String) -> Unit)? = null
    /** 브라우저 칸 위 상태줄에 지금 하는 일을 보여 준다 */
    var onStatus: ((String) -> Unit)? = null
    /** 사이트 연결: 이름·로그인 주소를 받아 보이는 브라우저로 로그인 화면을 연다(로그인은 사람이). 돌려준 글은 연결 상태 */
    var onConnect: ((String, String) -> String)? = null
    /** 그 이름의 사이트가 로그인돼 있는지 / 🔗 연결 전체 열기 / 연결 카드 행(JSON 배열) */
    var isConnected: ((String) -> Boolean)? = null
    var onConnections: (() -> Unit)? = null
    var connectRows: ((String) -> org.json.JSONArray)? = null
    fun status(s: String) { main.post { onStatus?.invoke(s) } }
    /** 상태 띠 글을 앱 언어로(창이 붙기 전 appCtx 가 없으면 띠도 없으니 넘어간다) */
    private fun st(id: Int, vararg a: Any) { appCtx?.let { status(it.tr(id, *a)) } }

    /** 누르기·입력 전에 그 요소를 화면 가운데로 보내고 빨간 테두리로 보여 준다 */
    private fun highlight(id: Int) {
        js("""(function(){document.querySelectorAll('[data-kb-hl]').forEach(function(x){x.style.outline=x.getAttribute('data-kb-hl');x.removeAttribute('data-kb-hl')});
          var e=document.querySelector('[data-kb="$id"]'); if(!e) return 'x';
          e.scrollIntoView({block:'center'}); e.setAttribute('data-kb-hl', e.style.outline||'');
          e.style.outline='4px solid #FF3B30'; e.style.outlineOffset='2px'; return 'ok'})()""")
        Thread.sleep(700)
    }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var loading = false
    /** 이번 에이전트 작업이 브라우저를 열었는지(끝나면 닫기) */
    @Volatile var usedByAgent = false
    @Volatile var appCtx: android.content.Context? = null
    /** (끝까지 모드 켜짐, 1회 결제 한도 원) — MainActivity 가 채운다 */
    var policy: () -> Pair<Boolean, Int> = { false to 0 }
    /** 리뷰·글 올리기 버튼: 사용자가 카드에서 "올리기"를 누른 경우에만 그 횟수만큼 허용 */
    private val pendingPublish = ThreadLocal<Int>()
    var publishAllowed: Int
        get() = CommandSession.bound?.publishAllowance ?: pendingPublish.get() ?: 0
        set(value) {
            val session = CommandSession.bound
            if (session != null) session.publishAllowance = value else pendingPublish.set(value)
        }
    private val PUBLISH = Regex("톡톡 보내기|문의 보내기|^\\s*전송\\s*$|리뷰 등록|등록하기|작성 완료|작성완료|리뷰 올리기|후기 등록|후기 작성 완료|올리기|게시|^\\s*저장\\s*$|^\\s*save\\s*$|공개로 설정|publish|발행|임시\\s*저장|임시\\s*등록|공유하기|^\\s*등록\\s*$|^\\s*보내기\\s*$|^\\s*(share|post|send)\\s*$", RegexOption.IGNORE_CASE)

    /** 끝까지 모드여도 절대 안 누르는 것 */
    private val NEVER = Regex("송금|이체|대출|카드 등록|비밀번호|회원 ?탈퇴|탈퇴하기|탈퇴 신청|해지하기|해지 신청|계정 삭제|delete account|close account|transfer|unsubscribe", RegexOption.IGNORE_CASE)
    /** 돈이 나가는 버튼 */
    private val MONEY = Regex("결제|구매 확정|pay|checkout|place order", RegexOption.IGNORE_CASE)

    /** 주문서의 총 결제 금액(원). 못 찾으면 -1 */
    private fun pageTotal(): Int {
        val r = js("""(function(){var t=document.body.innerText.replace(/\s+/g,' ');
            var m=t.match(/(총\s*결제\s*금액|최종\s*결제\s*금액|결제\s*예정\s*금액|총\s*주문\s*금액|총\s*결제금액|결제금액)[^0-9]{0,20}([0-9,]{3,})\s*원/);
            return m?m[2].replace(/,/g,''):'-1'})()""")
        return r.trim().toIntOrNull() ?: -1
    }

    private val BLOCK = Regex("결제|구매 확정|송금|이체|충전|반품 신청|교환 신청|주문 취소|취소 신청|구독하기|동의하고|예약 신청|신청하기|예약 확정|예약 완료|확인 및 예약|pay|checkout|place order|confirm", RegexOption.IGNORE_CASE)

    /** 입력 뒤 엔터(submit)로 눌리는 제출 버튼에 쓰는 검사: 누르기(click)의 BLOCK·NEVER·PUBLISH 와 같은 낱말 */
    internal val SUBMIT_GUARD: String get() = submitGuard(publishAllowed > 0)
    /** 게시·저장 낱말은 사용자가 올려도 된다고 한 뒤(publishAllowed)에는 뺀다(누르기와 같은 규칙) */
    internal fun submitGuard(publishOk: Boolean) = (if (publishOk) listOf(BLOCK, NEVER) else listOf(BLOCK, NEVER, PUBLISH)).joinToString("|") { it.pattern }

    private var mobileUa: String? = null
    private const val DESKTOP_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    /** PC 화면이 필요한 곳(유튜브 스튜디오 등) */
    private fun wantsDesktop(url: String) = url.contains("studio.youtube.com") || url.contains("map.naver.com/p/directions")   // 길찾기: 폰 화면이면 상세 없는 검색으로 넘어간다

    private val failedPages = java.util.Collections.synchronizedMap(java.util.WeakHashMap<WebView, Boolean>())
    fun currentPageFailed(): Boolean = failedPages[web] == true

    @SuppressLint("SetJavaScriptEnabled")
    fun attach(w: WebView) {
        appCtx = w.context.applicationContext
        // 배포판에서 켜 두면 USB 디버깅이 허용된 PC 가 로그인된 탭의 쿠키·화면을 읽는다(2026-11-27 보안 점검)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        web = w
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        val checkoutGuard = w.context.assets.open("booking/checkout.js").bufferedReader().use { it.readText() }
        val earlyGuard = androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)
        if (earlyGuard) androidx.webkit.WebViewCompat.addDocumentStartJavaScript(w, checkoutGuard, setOf("*"))
        // 아이디·비밀번호는 폰 자동완성(구글 비밀번호 관리자)이 채우게 둔다 — 삼성 패스는 권하거나 쓰지 않는다(사용자 지시)(2026-11-16, JAI는 비밀번호를 보관·읽지 않음)
        if (android.os.Build.VERSION.SDK_INT >= 26) w.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_YES
        w.settings.userAgentString = w.settings.userAgentString.replace("; wv", "").replace(Regex("Version/[0-9.]+ "), "")
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        // 로그인 새 창(카카오·구글·페이스북 로그인 팝업): 김치 안의 창으로 띄워 원래 창과 이어지게 한다
        w.settings.setSupportMultipleWindows(true)
        w.settings.javaScriptCanOpenWindowsAutomatically = true
        w.webChromeClient = object : WebChromeClient() {
            // 웹페이지의 파일 올리기(블로그·인스타): 📎 첨부가 있으면 자동으로 넣고, 없으면 고르는 창을 띄운다
            override fun onShowFileChooser(v: WebView?, cb: android.webkit.ValueCallback<Array<android.net.Uri>>?, p: FileChooserParams?): Boolean =
                com.kekestudio.kimchi.phone.WebUpload.choose(w.context, cb, p)
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean =
                PopupWindow.open(w, resultMsg, isUserGesture)
            // 페이지 알림창(alert)은 닫힐 때까지 페이지를 멈춘다 → 비서가 일하다 통째로 멈춘다(네이버 호텔 "유효하지 않은 경로").
            // 알림은 창 대신 잠깐 띄우는 글로 보여 주고 바로 닫는다. 내용은 다음 읽기 때 비서에게 알려 준다
            override fun onJsAlert(v: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean {
                said(message); result?.confirm(); return true
            }
            // 확인·입력 창: 비서가 일하는 중이면 '취소'로 닫는다(삭제·결제 같은 확인을 비서가 대신 누르지 않는다). 사용자가 직접 쓰는 중이면 원래 창
            override fun onJsConfirm(v: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean {
                if (CoupangCheckout.confirm(v, url, message, result) || ShopDecision.confirm(v, url, message, result)) return true
                if (!usedByAgent) return false
                said(message, "확인 창(취소함)"); result?.cancel(); return true
            }
            override fun onJsPrompt(v: WebView?, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult?): Boolean {
                if (!usedByAgent) return false
                said(message, "입력 창(취소함)"); result?.cancel(); return true
            }
            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: android.webkit.GeolocationPermissions.Callback?) {
                if (usedByAgent) { pageSaid.add("권한 요청(거절함): 위치"); callback?.invoke(origin, false, false) } else super.onGeolocationPermissionsShowPrompt(origin, callback)
            }
            override fun onPermissionRequest(request: android.webkit.PermissionRequest?) {
                if (usedByAgent) { pageSaid.add("권한 요청(거절함): 카메라·마이크"); request?.deny() } else super.onPermissionRequest(request)
            }
            override fun onJsBeforeUnload(v: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean {
                result?.confirm(); return true
            }
            private fun said(message: String?, kind: String = "알림") {
                val m = message?.trim().orEmpty().take(300); if (m.isEmpty()) return
                pageSaid.add("$kind: $m"); while (pageSaid.size > 5) pageSaid.poll()
                runCatching { android.widget.Toast.makeText(w.context, m, android.widget.Toast.LENGTH_LONG).show() }
            }
        }
        // 다운로드 버튼(유튜브 스튜디오 내 영상, 무료 영상·사진 사이트): 갤러리에 받고 영상이면 편집기로
        w.setDownloadListener { url, ua, cd, mime, _ -> com.kekestudio.kimchi.phone.WebDownload.start(w.context, url, ua, cd, mime) }
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView?, url: String?, f: android.graphics.Bitmap?) {
                failedPages.remove(v)
                loading = true
                val s = v?.settings ?: return
                if (mobileUa == null) mobileUa = s.userAgentString
                val want = if (url != null && wantsDesktop(url)) DESKTOP_UA else mobileUa
                if (want != null && s.userAgentString != want) { s.userAgentString = want; s.useWideViewPort = want == DESKTOP_UA; s.loadWithOverviewMode = want == DESKTOP_UA }
            }
            override fun onReceivedError(v: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) failedPages[v] = true
            }
            override fun onPageFinished(v: WebView?, url: String?) {
                loading = false; CookieManager.getInstance().flush()
                v?.evaluateJavascript(checkoutGuard, null)
                AppBannerCleaner.run(v)
                ConsentCleaner.run(v)   // 쿠키·동의 창은 "거부·필수만"으로 치운다
                LoginKeep.run(v, url)
                url?.let { onPageDone?.invoke(it) }
            }
            override fun shouldOverrideUrlLoading(v: WebView?, r: android.webkit.WebResourceRequest?): Boolean =
                appLink(v, r?.url?.toString())
        }
    }

    /**
     * 앱 호출 링크(intent:, kakaotalk: 등)는 다른 앱으로 넘기지 않는다(로그인이 앱 밖으로 새면 김치에 안 남음).
     * intent: 에 웹 대체 주소(browser_fallback_url)가 있으면 그 주소를 김치 안에서 연다
     */
    fun appLink(v: WebView?, url: String?): Boolean {
        val u = url ?: return false
        val scheme = u.substringBefore(':').lowercase()
        if (scheme == "http" || scheme == "https") return false
        // 간편인증(카카오·네이버·PASS·토스 등) 앱 호출은 그 앱을 연다(인증 뒤 김치로 돌아와 '인증 완료')
        if (AuthApps.open(v?.context, u)) return true
        if (scheme == "intent") runCatching {
            val i = android.content.Intent.parseUri(u, android.content.Intent.URI_INTENT_SCHEME)
            val fb = i.getStringExtra("browser_fallback_url")
            if (!fb.isNullOrBlank() && (fb.startsWith("https://") || fb.startsWith("http://"))) { v?.loadUrl(fb); return true }
            val d = i.dataString
            if (!d.isNullOrBlank() && (d.startsWith("https://") || d.startsWith("http://"))) { v?.loadUrl(d); return true }
        }
        return true
    }

    /** 메인 스레드에서 실행하고 결과를 기다린다 */
    private class Box<T> { @Volatile var v: T? = null }

    private fun <T> onMain(timeoutSec: Long = 15, block: (CountDownLatch, Box<T>) -> Unit): T? {
        val latch = CountDownLatch(1); val box = Box<T>()
        main.post { runCatching { block(latch, box) }.onFailure { android.util.Log.w("KB", "onMain fail", it); latch.countDown() } }
        if (!latch.await(timeoutSec, TimeUnit.SECONDS)) android.util.Log.w("KB", "onMain timeout")
        return box.v
    }

    private fun waitLoad() {
        Thread.sleep(600)
        val end = System.currentTimeMillis() + 12_000
        while (loading && System.currentTimeMillis() < end) Thread.sleep(250)
        Thread.sleep(500)
    }

    /** 사용자가 조작을 가져간 동안 true: 비서의 브라우저 동작은 여기서 기다린다(에이전트 권한 뺏기·주기) */
    @Volatile var userHold = false
    /** 사용자가 잡고 있던 시간 합(ms). 비서의 시간 제한에서 뺀다 */
    @Volatile var holdTotal = 0L
    @Volatile private var holdT0 = 0L
    @Volatile private var handBack = false

    /** 조작 가져가기(true)·돌려주기(false) */
    fun hold(on: Boolean) {
        if (on == userHold) return
        if (on) holdT0 = System.currentTimeMillis() else { holdTotal += System.currentTimeMillis() - holdT0; handBack = true }
        userHold = on
    }

    /** 비서 쪽 동작 앞에서: 사용자가 잡고 있으면 돌려줄 때까지 기다린다(최대 15분) */
    private fun gate() {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return
        val end = System.currentTimeMillis() + 15 * 60_000
        while (userHold && System.currentTimeMillis() < end) Thread.sleep(250)
        if (userHold) hold(false)
    }

    // A tool can use the current WebView without opening a new URL (e.g. the next click).
    private val firstToolPageAccess = ThreadLocal<(() -> Unit)?>()

    internal fun <T> withPreview(onAccess: () -> Unit, action: () -> T): T {
        val previous = firstToolPageAccess.get()
        firstToolPageAccess.set(onAccess)
        return try { action() } finally {
            if (previous == null) firstToolPageAccess.remove() else firstToolPageAccess.set(previous)
        }
    }

    private fun js(code: String): String {
        gate()
        val onAccess = firstToolPageAccess.get()
        if (onAccess != null) firstToolPageAccess.remove()
        val r = onMain<String> { latch, box ->
            val w = web ?: run { box.v = "\"브라우저가 없음\""; latch.countDown(); return@onMain }
            onAccess?.invoke()
            w.evaluateJavascript(code) { box.v = it; latch.countDown() }
        } ?: return ""
        android.util.Log.i("KB", "js -> ${r.take(200).replace(Regex("sk-[A-Za-z0-9_\\-]{8,}"), "sk-***")}")   // API 키는 로그에 남기지 않는다
        // evaluateJavascript 는 JSON 문자열로 감싸서 준다
        return runCatching { JSONArray("[$r]").optString(0) }.getOrDefault(r)
    }

    fun open(url0: String): String {
        val url = if (url0.startsWith("http://")) "https://" + url0.removePrefix("http://") else url0   // http 는 앱이 막는다
        LoginGate.check(url)?.let { return it }
        if (!url.startsWith("https://") && !url.startsWith("http://")) return "http(s) 주소만"
        if (headless && LOGIN_URL.containsMatchIn(url)) return HEADLESS_NO
        gate()
        usedByAgent = true
        st(R.string.b_br_opening, url.removePrefix("https://").take(40))
        val before = onMain<String> { l, box -> box.v = web?.url ?: ""; l.countDown() } ?: ""
        onMain<Unit> { l, _ -> onShow?.invoke()
            // PC 화면이 필요한 곳은 첫 요청부터 PC 로 보낸다(onPageStarted 에서 바꾸면 이미 모바일로 넘어간 뒤)
            web?.settings?.let { st -> if (mobileUa == null) mobileUa = st.userAgentString
                if (wantsDesktop(url) && st.userAgentString != DESKTOP_UA) { st.userAgentString = DESKTOP_UA; st.useWideViewPort = true; st.loadWithOverviewMode = true } }
            sizeIfHidden(); web?.loadUrl(url); l.countDown() }
        loading = true
        val end = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < end) {
            val now = onMain<String> { l, box -> box.v = web?.url ?: ""; l.countDown() } ?: ""
            if (now.isNotEmpty() && now != before && now != "about:blank") break
            Thread.sleep(200)
        }
        waitLoad()
        // 화면을 자바스크립트로 늦게 그리는 사이트(캐치테이블 등): 글자가 나올 때까지 조금 더 기다린다
        val until = System.currentTimeMillis() + 7000
        while (System.currentTimeMillis() < until &&
            (js("(document.body&&document.body.innerText||'').trim().length").toIntOrNull() ?: 0) < 60) Thread.sleep(400)
        return read()
    }

    /** 브라우저 칸이 숨겨져 있으면 WebView 크기가 0×0이라 지그재그·29CM·컬리 같은 곳이 상품 칸을 그리지 않는다(2026-11-15 확인).
     *  숨겨진 동안에는 폰 화면 크기로 직접 자리를 잡아 준다. 칸이 보이면 보통 배치가 다시 맡는다. 메인 스레드에서 부른다 */
    fun sizeIfHidden() {
        val w = web ?: return
        if (w.width > 0 && w.height > 0) return
        val dm = w.resources.displayMetrics; val ww = dm.widthPixels; val hh = (dm.heightPixels * 0.8).toInt()
        w.measure(android.view.View.MeasureSpec.makeMeasureSpec(ww, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(hh, android.view.View.MeasureSpec.EXACTLY))
        w.layout(0, 0, ww, hh)
    }

    /** 화면 표시 없이 열기(가격 알림용) */
    fun openQuiet(url0: String) {
        val url = if (url0.startsWith("http://")) "https://" + url0.removePrefix("http://") else url0   // http 는 앱이 막는다(11번가·옥션 상품 주소)
        onMain<Unit> { l, _ -> sizeIfHidden(); web?.loadUrl(url); l.countDown() }
        loading = true
        val end = System.currentTimeMillis() + 10000
        while (System.currentTimeMillis() < end) {
            val now = onMain<String> { l, box -> box.v = web?.url ?: ""; l.countDown() } ?: ""
            if (now.isNotEmpty() && now != "about:blank") break
            Thread.sleep(250)
        }
        waitLoad(); Thread.sleep(1200)
    }

    fun evalJs(code: String): String = js(code)

    /** 탭 여러 개(2026-11-14 사용자 지시). 탭을 만들고 바꾸는 일은 화면(MainActivity)이 하고, 여기는 비서 쪽 문이다. 늘 `web` 이 지금 탭 */
    interface TabHost { fun add(): Boolean; fun use(i: Int): Boolean; fun close(i: Int): Boolean; fun list(): List<String>; fun active(): Int }
    @Volatile var tabHost: TabHost? = null
    const val MAX_TABS = 6

    /** 탭이 둘 이상일 때 읽기 결과 맨 앞에 붙는 한 줄: "[탭] 1 네이버 · ▶2 쿠팡" */
    fun tabsLine(): String = onMain<String> { l, box ->
        val h = tabHost; val names = h?.list().orEmpty()
        box.v = if (names.size < 2) "" else "[탭] " + names.mapIndexed { i, n -> (if (i == h!!.active()) "▶" else "") + "${i + 1} $n" }.joinToString(" · ") + "\n"
        l.countDown()
    } ?: ""

    /** 비서의 탭 조작: "new"=새 탭, 숫자=그 탭으로, "close"=지금 탭 닫기. 안 되면 까닭 글, 되면 null */
    fun tab(what: String): String? {
        gate()
        val w = what.trim().lowercase()
        return onMain<String> { l, box ->
            val h = tabHost
            box.v = when {
                h == null -> "탭을 쓸 수 없음(브라우저 화면이 없음)"
                w == "new" -> if (h.add()) "" else "탭은 ${MAX_TABS}개까지. 안 쓰는 탭을 닫거나(tab=close) 있는 탭을 다시 쓸 것"
                w == "close" -> if (h.close(h.active())) "" else "마지막 탭은 닫을 수 없음"
                w.toIntOrNull() != null -> if (h.use(w.toInt() - 1)) "" else "그 번호 탭이 없음. " + h.list().mapIndexed { i, n -> "${i + 1} $n" }.joinToString(" · ")
                else -> "tab 은 new, close, 탭 번호 가운데 하나"
            }
            l.countDown()
        }?.takeIf { it.isNotEmpty() }
    }

    /**
     * 보이지 않는 보조 화면에서 주소를 열고 스크립트 결과를 받는다(여러 사이트를 한꺼번에 읽을 때: 맛집 찾기).
     * 읽기만 한다 — 누르기·입력은 없다. ok(결과)가 참이 되거나 maxMs 가 지나면 마지막 결과를 돌려준다. 쿠키는 앱 안 브라우저와 같다.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun side(url: String, code: String, maxMs: Long = 9000, ok: (String) -> Boolean): String {
        val base = web ?: return ""
        val w = onMain<WebView> { l, box ->
            box.v = WebView(base.context).apply {
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                settings.userAgentString = mobileUa ?: base.settings.userAgentString
                webViewClient = previewClient()
                layout(0, 0, maxOf(base.width, 1080), 2200)
                loadUrl(url)
            }; l.countDown()
        } ?: return ""
        var last = ""
        try {
            Thread.sleep(900)
            val end = System.currentTimeMillis() + maxMs
            while (System.currentTimeMillis() < end) {
                val r = onMain<String>(5) { l, box -> w.evaluateJavascript(code) { box.v = it; l.countDown() } } ?: ""
                last = runCatching { JSONArray("[$r]").optString(0) }.getOrDefault(r)
                if (ok(last)) break
                Thread.sleep(400)
            }
        } finally { main.post { runCatching { w.stopLoading(); w.destroy() } } }
        return last
    }

    /** 브라우저 화면 띄우기(일하는 스레드에서 불러도 됨) */
    /** 영상 자동 재생 허용(쇼츠 계속 보기 동안만). 웹뷰는 기본으로 사람이 눌러야 재생된다 */
    fun setAutoplay(on: Boolean) { onMain<Unit> { l, _ -> runCatching { webTabsForAutoplay().forEach { it.settings.mediaPlaybackRequiresUserGesture = !on } }; l.countDown() } }
    private fun webTabsForAutoplay(): List<WebView> = listOfNotNull(web)

    fun showNow() { onMain<Unit> { l, _ -> onShow?.invoke(); l.countDown() } }

    /**
     * 실제 손가락처럼 화면을 눌러 준다(노션처럼 JS 클릭으로는 입력이 안 켜지는 칸용).
     * pickJs 는 누를 요소를 돌려주는 식. 브라우저가 화면에 없으면 false.
     */
    fun tapElement(pickJs: String): Boolean {
        val targetView = web ?: return false
        val pos = js("""(function() {
            const el = ($pickJs);
            if (!el) return '';
            el.scrollIntoView({block:'center',inline:'nearest'});
            const r = el.getBoundingClientRect();
            const viewport = window.visualViewport;
            const ox = viewport?.offsetLeft || 0, oy = viewport?.offsetTop || 0;
            const width = viewport?.width || innerWidth, height = viewport?.height || innerHeight;
            const left = Math.max(ox,r.left), right = Math.min(ox+width,r.right);
            const top = Math.max(oy,r.top), bottom = Math.min(oy+height,r.bottom);
            if (left >= right || top >= bottom) return '';
            const x = left + Math.min((right-left)/2,40), y = (top+bottom)/2;
            if (!el.contains(document.elementFromPoint(x,y))) return '';
            return [x-ox,y-oy,width].join(',');
        })()""")
        val p = pos.split(",").mapNotNull { it.toFloatOrNull() }
        if (p.size < 3 || p[2] <= 0f) return false
        return onMain<Boolean> { l, box ->
            val w = web
            if (w == null || w !== targetView || w.width <= 0 || w.height <= 0 || !w.isShown) { box.v = false; l.countDown(); return@onMain }
            val k = w.width / p[2]; val x = p[0] * k; val y = p[1] * k
            val t = android.os.SystemClock.uptimeMillis()
            val down = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
            val up = android.view.MotionEvent.obtain(t, t + 60, android.view.MotionEvent.ACTION_UP, x, y, 0)
            w.dispatchTouchEvent(down); w.dispatchTouchEvent(up); down.recycle(); up.recycle()
            box.v = true; l.countDown()
        } ?: false
    }

    fun userAgent(): String = onMain<String> { l, box -> box.v = web?.settings?.userAgentString ?: ""; l.countDown() } ?: ""

    internal fun paymentPopupVisible(): Boolean = onMain<Boolean> { latch, box ->
        box.v = web?.let(PopupWindow::waitingForPaymentAuthentication) == true
        latch.countDown()
    } == true

    fun currentUrl(): String = onMain<String> { l, box -> box.v = web?.url ?: ""; l.countDown() } ?: ""

    /** 지금 브라우저 화면을 작은 사진으로(녹화용, 폭 360) */
    fun snapshot(): android.graphics.Bitmap? = onMain<android.graphics.Bitmap> { l, box ->
        val w = web
        if (w != null && w.width > 0 && w.height > 0) {
            val full = android.graphics.Bitmap.createBitmap(w.width, w.height, android.graphics.Bitmap.Config.RGB_565)
            w.draw(android.graphics.Canvas(full))
            val sc = 360f / w.width
            box.v = android.graphics.Bitmap.createScaledBitmap(full, 360, (w.height * sc).toInt(), true)
            full.recycle()
        }
        l.countDown()
    }

    // ---- 화면 없이 돌 때(헤드리스): 로그인은 절대 하지 않는다 ----
    /** 김치 화면이 앞에 있는지(MainActivity 가 onResume/onPause 에서 바꾼다) */
    @Volatile var uiActive = false
    val headless get() = !uiActive
    private val LOGIN_URL = Regex("login|signin|sign-in|nidlogin|accounts\\.google|auth|member/login|/oauth", RegexOption.IGNORE_CASE)
    private val LOGIN_BTN = Regex("로그인|log ?in|sign ?in|인증하기|본인인증|간편인증", RegexOption.IGNORE_CASE)
    private const val HEADLESS_NO = "화면 없이 도는 작업이라 로그인은 하지 않음. 더 진행하지 말고 '○○ 로그인이 필요해요. 김치를 열어 한 번 로그인해 주세요'라고만 답할 것"

    // ---- 넘겨받기: 로그인·캡차 등에서 사용자에게 잠깐 맡기기 ----
    /** 화면 쪽이 띠를 보여 준다(이유) */
    var onHelp: ((String) -> Unit)? = null
    @Volatile private var helpLatch: java.util.concurrent.CountDownLatch? = null
    @Volatile private var helpAnswer = ""

    /** 사용자가 해결하고 "이어서 해"(true) 또는 "그만"(false)을 누를 때까지 기다린다(최대 5분) */
    fun askHelp(reason: String): String {
        if (headless) return HEADLESS_NO
        val latch = java.util.concurrent.CountDownLatch(1)
        helpLatch = latch; helpAnswer = ""
        st(R.string.b_br_help, reason)
        main.post { onShow?.invoke(); onHelp?.invoke(reason) }
        val t0 = System.currentTimeMillis()
        val ok = latch.await(5, java.util.concurrent.TimeUnit.MINUTES)
        holdTotal += System.currentTimeMillis() - t0   // 사용자가 직접 하는 시간은 비서의 시간 제한에서 뺀다
        helpLatch = null
        return when {
            !ok -> "사용자가 5분 동안 답하지 않음 → 여기서 멈추고 무엇이 필요한지 말할 것"
            helpAnswer == "go" -> "사용자가 해결함(로그인·인증 등). 지금 화면부터 browser_read 로 다시 보고 이어서 진행"
            else -> "사용자가 그만두라고 함 → 멈추고 지금까지 한 일만 짧게 말할 것"
        }
    }

    fun helpDone(go: Boolean) { helpAnswer = if (go) "go" else "stop"; helpLatch?.countDown() }

    fun back(): String {
        onMain<Unit> { l, _ -> web?.goBack(); l.countDown() }
        waitLoad(); return read()
    }

    /** 페이지 글자 + 누를 수 있는 요소 목록([번호] 종류 글자) */
    fun read(): String { st(R.string.b_br_reading); return tabsLine() + saidText() + modalText() + readRaw() }

    /** 화면을 가리는 팝업·모달 찾기(앱 유도·공지 팝업은 AppBannerCleaner 가 이미 닫는다. 여기는 남은 것을 비서에게 알린다) */
    private val MODAL_JS = """
        (function(){
          var vw=innerWidth,vh=innerHeight,best=null,ba=0;
          document.querySelectorAll('[role=dialog],[role=alertdialog],[aria-modal=true],dialog[open],[class*=modal],[class*=Modal],[class*=popup],[class*=Popup],[class*=layer],[class*=Layer],[class*=dialog],[class*=Dialog],[class*=bottom-sheet],[class*=BottomSheet],[class*=bottomSheet]').forEach(function(e){
            var st=getComputedStyle(e); if(st.display=='none'||st.visibility=='hidden'||+st.opacity<0.1) return;
            var r=e.getBoundingClientRect();
            var a=Math.max(0,Math.min(r.right,vw)-Math.max(r.left,0))*Math.max(0,Math.min(r.bottom,vh)-Math.max(r.top,0));
            if(a<vw*vh*0.12) return;
            var p=e,fx=e.tagName=='DIALOG',k=0;
            while(!fx&&p&&k<6){ var s=getComputedStyle(p); if(s.position=='fixed'||(s.position=='absolute'&&+s.zIndex>=10)) fx=true; p=p.parentElement; k++; }
            if(!fx) return;
            var t=(e.innerText||'').trim(); if(t.length<2) return;
            if(a>ba){ ba=a; best=e; }
          });
          if(!best) return '';
          var btn=[].map.call(best.querySelectorAll('button,a,[role=button],input[type=button],input[type=submit]'),function(b){
            return (b.innerText||b.value||b.getAttribute('aria-label')||b.title||'').trim().replace(/\s+/g,' ').slice(0,20)}).filter(function(x){return x});
          var uniq=[]; btn.forEach(function(x){ if(uniq.indexOf(x)<0) uniq.push(x); });
          return JSON.stringify({text:(best.innerText||'').trim().replace(/\s+/g,' ').slice(0,160),buttons:uniq.slice(0,8)});
        })()
    """.trimIndent()

    /** 팝업이 있으면 읽기 결과 맨 앞에 붙일 알림(없으면 빈 글). 대처 규칙은 Agent 지시문의 [팝업 대처] */
    internal fun modalNote(raw: String): String = runCatching {
        if (raw.isBlank()) return ""
        val o = JSONObject(raw); val b = o.optJSONArray("buttons") ?: JSONArray()
        val btns = (0 until b.length()).joinToString(", ") { b.optString(it) }
        "[화면을 가리는 팝업] \"${o.optString("text")}\"" + (if (btns.isEmpty()) "" else " · 버튼: $btns") + " → [팝업 대처] 규칙대로 치우고 하던 일을 이어서\n"
    }.getOrDefault("")
    private fun modalText(): String {
        // 읽기 직전에 쿠키·동의 창을 한 번 더 치운다(늦게 뜨는 창). 치웠으면 비서에게도 알린다
        val n = js(ConsentCleaner.JS).toIntOrNull() ?: 0
        if (n > 0) Thread.sleep(400)
        return (if (n > 0) "[쿠키·동의 창을 거부로 닫았음]\n" else "") + modalNote(js(MODAL_JS))
    }

    /** 페이지가 띄운 알림창 내용(읽으면 비운다) */
    private val pageSaid = java.util.concurrent.ConcurrentLinkedQueue<String>()
    internal fun saidText(): String {
        val out = StringBuilder()
        while (true) { val m = pageSaid.poll() ?: break; out.append("[페이지가 띄운 $m]\n") }
        if (handBack) { handBack = false; out.append("[사용자가 직접 조작한 뒤 돌려줬음 — 화면이 바뀌었을 수 있다. 아래 지금 화면을 기준으로 이어서 할 것]\n") }
        return out.toString()
    }

    private fun readRaw(): String = js("""
        (function(){
          var out=[];
          var controls=window.__kimchiBrowserControls || (window.__kimchiBrowserControls={ids:new WeakMap(),next:1});
          // 에이블리·지그재그처럼 div·li 로 만든 버튼(tabindex=0·role·옵션 칸·바텀시트 목록)도 함께 본다. 안쪽이 이미 잡힌 겉 덩어리(시트·카드)는 뺀다
          var SEL='a,button,input,textarea,select,[role=button],[role=option],[role=tab],[role=radio],[role=checkbox],[role=menuitem],[onclick],[tabindex="0"],[data-testid*=option-item],[data-testid*=option-dropdown],[data-option-id],[role=dialog] li,[role=alertdialog] li,[role=listbox] li,[role=menu] li';
          var NATIVE='a,button,input,textarea,select,[role=button],[role=option],[role=tab],[role=radio],[role=checkbox],[role=menuitem]';
          var els=[].filter.call(document.querySelectorAll(SEL),function(e){ return e.matches(NATIVE) || !e.querySelector(SEL); });
          // 화면을 다시 읽으면 보이지 않게 된 이전 버튼의 번호도 해제한다.
          document.querySelectorAll('[data-kb]').forEach(function(e){e.removeAttribute('data-kb')});
          // 긴 상품 상세에서 화면 아래 고정된 옵션 버튼이 추천 상품 120개 뒤로 밀리지 않게 한다.
          if (els.length > 120) {
            var visible=[], rest=[];
            els.forEach(function(e){
              var r=e.getBoundingClientRect();
              (r.width>=4 && r.height>=4 && r.bottom>0 && r.right>0 &&
               r.top<innerHeight && r.left<innerWidth ? visible : rest).push(e);
            });
            els=visible.concat(rest);
          }
          for (var i=0;i<els.length && out.length<120;i++){
            var e=els[i], r=e.getBoundingClientRect();
            if (r.width<4||r.height<4) continue;
            var st=getComputedStyle(e); if (st.visibility=='hidden'||st.display=='none') continue;
            var t=(e.innerText||(e.getAttribute('data-kb-secret')?'(인증번호 넣음)':(e.type=='password'?(e.value?'(비밀번호 넣음)':''):e.value))||e.placeholder||e.getAttribute('aria-label')||e.title||'').replace(/\s+/g,' ').trim().slice(0,60);
            // 글자가 숫자뿐이면(찜 5.2만 등) 이름표(data-testid·id)를 붙인다
            var tid=e.getAttribute('data-testid')||e.id||''; if(tid&&tid!=t&&tid.length<20&&(!t||/^[\d.,만천+%]+$/.test(t))) t=(t?t+' ':'')+'('+tid+')';
            if(!t && e.tagName!='INPUT' && e.tagName!='TEXTAREA') continue;
            var key=[t,e.getAttribute('href'),e.getAttribute('type')].join('\n');
            var known=controls.ids.get(e);
            if(!known || known.key!==key){
              known={key:key,id:controls.next++};
              controls.ids.set(e,known);
            }
            e.setAttribute('data-kb',known.id);
            var kind=e.tagName.toLowerCase(); if(kind=='input') kind='input:'+(e.type||'text');
            var h=(e.tagName=='A'&&t.length>=12&&e.href&&e.href.indexOf('javascript')!=0)?' →'+e.href.slice(0,160):'';
            out.push('['+known.id+'] '+kind+' '+t+h);
          }
          var body=(document.body?document.body.innerText:'').replace(/\n\s*\n+/g,'\n').slice(0,3500);
          return 'URL: '+location.href+'\n제목: '+document.title+'\n--- 본문 ---\n'+body+'\n--- 누를 수 있는 것 ---\n'+out.join('\n');
        })()
    """.trimIndent())

    internal fun click(id: Int, shopping: ShopDecision? = null): String {
        val label = js("(function(){var e=document.querySelector('[data-kb=\"$id\"]');return e?((e.innerText||(e.getAttribute('data-kb-secret')?'(인증번호 넣음)':e.value)||e.getAttribute('aria-label')||'')+''):'없음'})()")
        if (label == "없음") return "그 번호가 없음. browser_read 로 다시 볼 것"
        if (headless && LOGIN_BTN.containsMatchIn(label)) return HEADLESS_NO
        if (PUBLISH.containsMatchIn(label)) {
            if (publishAllowed <= 0) return "‘${label.take(20)}’ 은 글을 올리거나 채널에 반영하는 버튼이라 사용자 확인이 필요함. 리뷰면 show_reviews 카드를, 유튜브 스튜디오 수정이면 바꿀 내용을 보여 주고 '저장할까요?'라고 물을 것"
            publishAllowed--
        }
        if (ShopDecision.finalButton(label)) {
            return shopping?.submit(id, label, ::js) ?: "구매 또는 취소 결정이 필요해요."
        }
        // NEVER(탈퇴·해지·대출·카드 등록…)는 BLOCK 에 없는 낱말이어도 막는다(예전에는 BLOCK 에 걸린 뒤에만 봐서 그대로 눌렸다, 2026-11-27 보안 점검 B4)
        if (BLOCK.containsMatchIn(label) || NEVER.containsMatchIn(label)) {
            val (auto, limit) = policy()
            if (!auto || NEVER.containsMatchIn(label))
                return "‘${label.take(30)}’ 은 결제·주문·예약 확정 버튼이라 누를 수 없음. 여기까지 준비했다고 말하고 사용자에게 화면(🌐)에서 직접 누르라고 할 것"
            // 끝까지 모드: 총 결제 금액이 한도 이하일 때만 누른다
            val total = pageTotal()
            if (total < 0 && MONEY.containsMatchIn(label))
                return "총 결제 금액을 화면에서 못 읽어서 '${label.take(20)}'을 누르지 않음. 금액을 확인할 수 없다고 사용자에게 알릴 것"
            if (total > limit)
                return "총 결제 금액 ${"%,d".format(total)}원이 1회 한도 ${"%,d".format(limit)}원을 넘어서 멈춤. 사용자에게 한도 초과라 직접 결제해 달라고 알릴 것"
            st(R.string.b_br_finish, label.take(20) + if (total > 0) " · " + (appCtx?.tr(R.string.b_won, "%,d".format(total)) ?: "") else "")
        }
        st(R.string.b_br_tapping, label.take(30))
        if (Regex("장바구니 담기|장바구니에 담기|구매하기|주문하기|바로구매").containsMatchIn(label))
            appCtx?.let { c -> ShopPrefs.bump(c, onMain<String> { l, box -> box.v = web?.url ?: ""; l.countDown() } ?: "", if (label.contains("장바구니")) 2 else 3) }
        highlight(id)
        js("(function(){var e=document.querySelector('[data-kb=\"$id\"]');e.click();return 'ok'})()")
        waitLoad()
        return "눌렀음: ${label.take(40)}\n" + read()
    }

    /** secret=true(문자 인증번호): 값을 화면 진행 글·결과에 남기지 않는다 */
    fun type(id: Int, text: String, submit: Boolean, secret: Boolean = false): String {
        if (headless) {
            val u = currentUrl()
            val kind = js("(function(){var e=document.querySelector('[data-kb=\"$id\"]');return e?((e.type||'')+' '+(e.name||'')+' '+(e.id||'')+' '+(e.autocomplete||'')):''})()")
            if (LOGIN_URL.containsMatchIn(u) || Regex("password|email|username|userid|login|id_|tel", RegexOption.IGNORE_CASE).containsMatchIn(kind)) return HEADLESS_NO
        }
        if (secret) st(R.string.b_br_code) else st(R.string.b_br_typing, text.take(30))
        highlight(id)
        val t = JSONObject.quote(text)
        val guardJs = JSONObject.quote(SUBMIT_GUARD)
        val r = js("""
            (function(){
              var e=document.querySelector('[data-kb="$id"]'); if(!e) return '없음';
              if (e.type=='password') return '비밀번호';
              e.focus();
              if ($secret) e.setAttribute('data-kb-secret','1');
              var proto = e.tagName=='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;
              Object.getOwnPropertyDescriptor(proto,'value').set.call(e,$t);
              e.dispatchEvent(new Event('input',{bubbles:true}));
              e.dispatchEvent(new Event('change',{bubbles:true}));
              if ($submit) {
                ['keydown','keypress','keyup'].forEach(function(t){ e.dispatchEvent(new KeyboardEvent(t,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true})); });
                // 폼 제출 버튼 → 근처 "검색" 버튼 → 폼 제출 순서로 시도
                var btn = e.form ? e.form.querySelector('button[type=submit],input[type=submit],button:not([type=button])') : null;
                if (!btn) {
                  var root = e.closest('form,header,div') || document;
                  btn = Array.prototype.find.call(root.querySelectorAll('button,a,[role=button],input[type=image]'), function(x){
                    var s=((x.innerText||'')+' '+(x.getAttribute('aria-label')||'')+' '+(x.className||'')+' '+(x.title||'')+' '+(x.alt||'')).toLowerCase();
                    return s.indexOf('검색')>=0 || s.indexOf('search')>=0;
                  });
                }
                // 제출 버튼도 누르기와 같은 낱말로 검사한다(결제·송금·탈퇴·게시 버튼을 엔터로 우회하지 못하게)
                var bad = new RegExp($guardJs, 'i');
                var lab = function(x){ return ((x.innerText||'')+' '+(x.value||'')+' '+(x.getAttribute('aria-label')||'')+' '+(x.title||'')).replace(/\s+/g,' ').trim(); };
                var hit = btn && bad.test(lab(btn)) ? lab(btn) : '';
                if (!hit && !btn && e.form) { var subs = e.form.querySelectorAll('button,input[type=submit],[role=button]'); for (var i=0;i<subs.length;i++) if (bad.test(lab(subs[i]))) { hit = lab(subs[i]); break; } }
                if (hit) return 'blocked:' + hit.slice(0, 30);
                setTimeout(function(){ if (btn) btn.click(); else if (e.form) { if (e.form.requestSubmit) e.form.requestSubmit(); else e.form.submit(); } }, 150);
              }
              return 'ok';
            })()
        """.trimIndent())
        return when {
            r == "없음" -> "그 번호가 없음"
            r.startsWith("blocked:") -> "입력은 했지만 ‘${r.removePrefix("blocked:")}’ 은 결제·송금·탈퇴·신청·게시처럼 확정하는 버튼이라 누르지 않았음. 여기까지 준비했다고 말하고 사용자에게 화면(🌐)에서 직접 누르라고 할 것"
            r == "비밀번호" -> "비밀번호 칸은 김치가 입력하지 않음. ask_user_help(reason=\"○○ 로그인\") 로 사용자에게 잠깐 맡기고, 해결되면 이어서 할 것"
            else -> { if (submit) waitLoad(); if (secret) "입력함" else "입력함\n" + read() }
        }
    }

    /** 쇼핑 검색 결과에서 상품 정보를 뽑는다(쿠팡·네이버 등 공통). JSON 배열 문자열 */
    fun products(): String {
        captcha()?.let { return it }
        var raw = productsRaw()
        // 29CM·지그재그·에이블리는 가격에 '원'이 없어 공통 추출이 못 읽는다 → 상품 주소 모양으로 따로 읽는다
        if (runCatching { JSONObject(raw).optInt("count") }.getOrDefault(0) == 0) {
            repeat(3) { js("(function(){window.scrollBy(0,window.innerHeight*1.5);return 'ok'})()"); Thread.sleep(700) }
            js("(function(){window.scrollTo(0,0);return 'ok'})()")
            val alt = runCatching { JSONArray(js(FASHION_JS)) }.getOrNull()
            if (alt != null && alt.length() > 0) raw = JSONObject().put("site", runCatching { java.net.URI(currentUrl()).host }.getOrDefault("")).put("count", alt.length()).put("items", alt).toString()
        }
        // 사진이 아직 안 뜬 채로 읽었으면(절반 넘게 비었으면) 조금 기다렸다 한 번 더 읽어 사진이 더 많은 쪽을 쓴다
        // (2026-11-14 사용자 지적: 쿠팡 카드에 사진이 안 나옴 — 화면이 그려지기 전에 읽으면 사진 주소가 비어 있었다)
        fun noImg(r: String): Pair<Int, Int> = runCatching { JSONObject(r).optJSONArray("items") }.getOrNull()?.let { a ->
            a.length() to (0 until a.length()).count { !a.optJSONObject(it)?.optString("image").orEmpty().startsWith("http") } } ?: (0 to 0)
        val (n, miss) = noImg(raw)
        if (n > 0 && miss * 2 > n) {
            Thread.sleep(1300)
            val again = productsRaw(); val (n2, miss2) = noImg(again)
            if (n2 > 0 && n2 - miss2 > n - miss) raw = again
        }
        // 그래도 사진이 비면(컬리처럼 화면에 보여야만 사진 주소가 생기는 곳을 안 보이는 채로 읽을 때) 앞 6개는 상품 화면의 대표 사진(og:image)을 받아 채운다
        if (noImg(raw).let { it.first > 0 && it.second > 0 }) raw = fillImages(raw)
        return ProductImages.remember(raw)
    }

    /** Match thumbnails to the product link on the current page, even when the model only read page text. */
    fun completeProductImages(items: JSONArray) {
        val missing = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
            .filter { !it.optString("image").startsWith("http") && it.optString("url").startsWith("http") }
        if (missing.isEmpty()) return
        val targets = JSONArray(missing.map { it.optString("url") })
        val photos = js("""(function(){
            const links = Array.from(document.querySelectorAll('a[href]'));
            function key(value) {
                try { const url = new URL(value, location.href); url.hash = ''; return url.href; } catch (_) { return ''; }
            }
            return JSON.stringify(($targets).map(function(url) {
                const matching = links.filter(a => key(a.href) === key(url));
                for (const link of matching) {
                    let box = link;
                    for (let level = 0; box && level < 4; level++, box = box.parentElement) {
                        if (Array.from(box.querySelectorAll('a[href]')).some(a => key(a.href) !== key(url))) break;
                        for (const img of box.querySelectorAll('img')) {
                            const source = [img.currentSrc, img.getAttribute('data-src'), img.getAttribute('data-original'), img.src]
                                .find(v => v && !/^(data:|blob:)|placeholder|spacer|badge|delivery_info/i.test(v));
                            if (source) return new URL(source, location.href).href;
                        }
                    }
                }
                return '';
            }));
        })()""")
        val found = runCatching { JSONArray(photos) }.getOrNull() ?: return
        missing.forEachIndexed { i, product ->
            found.optString(i).takeIf { it.startsWith("https://") }?.let { product.put("image", it) }
        }
        val result = fillImages(JSONObject().put("items", items).toString())
        val enriched = JSONObject(result).getJSONArray("items")
        for (i in 0 until items.length()) enriched.optJSONObject(i)?.optString("image")?.takeIf { it.startsWith("http") }?.let {
            items.getJSONObject(i).put("image", it)
        }
        ProductImages.remember(result)
    }

    private fun fillImages(raw: String): String = runCatching {
        val o = JSONObject(raw); val a = o.optJSONArray("items") ?: return raw
        val need = (0 until a.length()).filter { !a.getJSONObject(it).optString("image").startsWith("http") && a.getJSONObject(it).optString("url").startsWith("http") }.take(6)
        if (need.isEmpty()) return raw
        val urls = JSONArray(need.map { a.getJSONObject(it).optString("url") })
        val slot = "__kimchiImages" + java.util.UUID.randomUUID().toString().replace("-", "")
        js("""(function(){window.$slot=null;var u=$urls,r=[],left=u.length;u.forEach(function(x,i){r[i]='';
          var done=function(){if(--left<=0 && Object.prototype.hasOwnProperty.call(window,'$slot'))window.$slot=JSON.stringify(r)};
          try{ if(new URL(x).host!==location.host || /(?:^search\.|\/search(?:\/|$)|\/dsearch\.php)/i.test(new URL(x).hostname + new URL(x).pathname)){done();return}
            fetch(x,{credentials:'include'}).then(function(q){return q.text()}).then(function(t){
              var m=t.match(/property=["']og:image["'][^>]*content=["']([^"']+)/)||t.match(/content=["']([^"']+)["'][^>]*property=["']og:image/);
              if(m){var v=m[1].replace(/&amp;/g,'&'); r[i]=new URL(v,x).href} done() }).catch(done) }catch(e){done()} });
          setTimeout(function(){if(window.$slot===null)window.$slot=JSON.stringify(r)},4000);return 'ok'})()""")
        var got = ""
        for (k in 0 until 24) { Thread.sleep(200); got = js("(function(){return window.$slot||''})()"); if (got.startsWith("[")) break }
        js("delete window.$slot")
        val r = JSONArray(got)
        need.forEachIndexed { k, idx -> r.optString(k).takeIf(ProductImages::isPhoto)?.let { a.getJSONObject(idx).put("image", it) } }
        o.toString()
    }.getOrDefault(raw)

    /** 패션몰 상품 칸 읽기: 상품 주소 링크 → 사진+가격(쉼표 숫자)이 있는 덩어리 → 이름·할인·가격·사진 */
    private val FASHION_JS = """
        (function(){
          var RE=/catalog\/products\/\d|product\.29cm\.co\.kr\/catalog\/\d|\/products?\/\d|\/goods\/\d/;
          var out=[],seen={},boxes=[];
          [].forEach.call(document.querySelectorAll('a[href]'),function(a){
            if(out.length>=16||!RE.test(a.href)||seen[a.href.split('?')[0]]) return;
            var b=a,k=0; while(b&&k<8&&!(b.querySelector('img')&&/\d{1,3},\d{3}/.test(b.innerText||''))){b=b.parentElement;k++}
            if(!b||k>=8||boxes.indexOf(b)>=0||(b.innerText||'').length>600) return;
            /* 사진이 이름·가격 칸 바깥(형제)에 있으면, 다른 상품 링크가 섞이지 않는 데까지 더 올라간다(에이블리) */
            var real=function(x){return [].some.call(x.querySelectorAll('img'),function(m){var u=m.currentSrc||m.src||m.getAttribute('data-src')||'';return u&&!/^data:/.test(u)})};
            var key=a.href.split('?')[0];
            while(!real(b)&&b.parentElement&&k<10){var up=b.parentElement;if([].some.call(up.querySelectorAll('a[href]'),function(x){return RE.test(x.href)&&x.href.split('?')[0]!=key}))break;b=up;k++}
            var t=(b.innerText||'').replace(/\([\d,]+\)/g,' ');
            var nums=(t.match(/\d{1,3}(?:,\d{3})+/g)||[]).map(function(x){return parseInt(x.replace(/,/g,''))}).filter(function(n){return n>=1000});
            if(!nums.length) return;
            var lines=(b.innerText||'').split('\n').map(function(x){return x.trim()}).filter(Boolean);
            var title=lines.filter(function(l){return !/^[\d,.%~·()\s+]+$/.test(l) && !(l.length<=14 && /쿠폰|배송|관심|이구위크|단독|리뷰|도착|천$|만$|^\d/.test(l))}).sort(function(x,y){return y.length-x.length})[0]||'';
            if(title.length<4) return;
            /* 진짜 사진 중 가장 큰 것(data: 자리표시·아이콘 제외, 늦게 뜨는 사진은 data-src) */
            var src='',best=-1;[].forEach.call(b.querySelectorAll('img'),function(m){
              var u=[m.currentSrc,m.src,m.getAttribute('data-src'),(m.getAttribute('srcset')||'').split(' ')[0]].filter(function(x){return x&&!/^data:|blank|pixel|spacer|placeholder|delivery_info|badge|icon/i.test(x)})[0];
              if(!u) return; var r=m.getBoundingClientRect(),s=Math.max(r.width*r.height,(m.naturalWidth||0)*(m.naturalHeight||0)/4);
              if(s>best){best=s;src=new URL(u,location.href).href}});
            boxes.push(b); seen[a.href.split('?')[0]]=1;
            out.push({title:title.slice(0,90),price:nums[0],discount:((t.match(/(\d{1,2})%/)||[])[1]||''),
              rating:((t.match(/\n([0-5]\.\d)\n/)||[])[1]||''),image:src,url:a.href,ad:/\/ad\/|광고|\bAD\b/.test(src+' '+t)});
          });
          return JSON.stringify(out);
        })()
    """.trimIndent()


    /** 보안 확인(퍼즐·로봇 확인) 화면이면 김치가 풀지 않고 사용자에게 넘긴다 */
    fun captcha(): String? {
        val t = js("(function(){return (document.body&&document.body.innerText||'').slice(0,3000)})()")
        if (!Regex("보안 확인|슬라이드하여|퍼즐을? 완성|로봇이 아닙니다|자동입력 방지|captcha|verify you are human|security check", RegexOption.IGNORE_CASE).containsMatchIn(t)) return null
        return if (headless) "보안 확인(퍼즐) 화면이 떠서 지금은 못 봄. 화면 없이 도는 작업이라 사용자에게 '김치를 열어 다시 시켜 주세요'라고만 알릴 것"
        else "보안 확인(퍼즐·로봇 확인) 화면이 떴음. 김치는 퍼즐을 풀지 않는다. ask_user_help(reason=\"보안 확인 퍼즐을 풀어 주세요\") 로 사용자에게 맡기고, 풀리면 browser_products 를 다시 할 것"
    }

    /** 안 보이는 보조 화면에서 쇼핑 검색 결과를 읽는다(여러 몰을 동시에 볼 때: search_all_malls). 결과는 products() 와 같은 모양 */
    fun sideProducts(url: String, maxMs: Long = 9000): String {
        val code = "(function(){try{var r=JSON.parse($PRODUCTS_JS);if(r&&r.count>0)return JSON.stringify(r)}catch(e){}" +
            "try{var a=JSON.parse($FASHION_JS);return JSON.stringify({count:a.length,items:a})}catch(e){}" +
            "return JSON.stringify({count:0,text:(document.body&&document.body.innerText||'').slice(0,200)})})()"
        // 11번가는 가격을 먼저 그리고 상품 사진은 화면에 들어온 뒤 붙인다.
        if (android.net.Uri.parse(url).host == "search.11st.co.kr") {
            fun hasPhotos(raw: String): Boolean {
                val rows = runCatching { JSONObject(raw).optJSONArray("items") }.getOrNull() ?: return false
                val first = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.filterNot { it.optBoolean("ad") }.take(3)
                return first.isNotEmpty() && first.all { ProductImages.isPhoto(it.optString("image")) }
            }
            val withLazyImages = """(function(){
                const result = JSON.parse($code);
                const missing = (result.items || []).filter(p => !p.ad).slice(0,3).find(p => !p.image || /no[_-]?(?:image|img)[_.-]/i.test(p.image));
                if (missing) {
                    const link = Array.from(document.links).find(a => a.href === missing.url);
                    if (link) link.scrollIntoView({block:'center'});
                }
                return JSON.stringify(result);
            })()"""
            val result = side(url, withLazyImages, maxMs, ::hasPhotos)
            return result
        }
        if (android.net.Uri.parse(url).host == "www.coupang.com") {
            return side(url, code, maxMs) { raw ->
                val rows = runCatching { JSONObject(raw).getJSONArray("items") }.getOrNull()
                rows != null && (0 until rows.length()).count {
                    val row = rows.optJSONObject(it)
                    row != null && !row.optBoolean("ad") && row.optString("reviews").isNotBlank() && row.optString("image").isNotBlank()
                } >= 3
            }
        }
        return side(url, code, maxMs) { runCatching { JSONObject(it).optInt("count") > 0 }.getOrDefault(false) }
    }

    /** 11번가 검색 카드는 스크롤 위치에 따라 사진 주소를 늦게 붙인다. 빠진 경우 그 상품 상세의 대표 사진을 확인한다. */
    fun elevenStreetPhoto(productUrl: String): String? {
        val product = android.net.Uri.parse(productUrl)
        if (product.scheme != "https" || product.host != "m.11st.co.kr") return null
        val id = Regex("""^/products/(?:m/|ma/)?(\d+)/?$""").matchEntire(product.path.orEmpty())?.groupValues?.get(1) ?: return null
        val code = """(function(){
            const image = document.querySelector('meta[property="og:image"]');
            return image ? image.content : '';
        })()"""
        fun matches(value: String): Boolean {
            val image = android.net.Uri.parse(value)
            return image.scheme == "https" && image.host == "cdn.011st.com" && image.path.orEmpty().contains("/product/$id/")
        }
        return side(MarketPurchase.productUrl(productUrl), code, 4500, ::matches).takeIf(::matches)
    }

    /** Read the same store page that the user sees in the live preview. */
    fun liveCoupangProducts(url: String, cancelled: () -> Boolean): String {
        return liveSearchProducts(url, "q", cancelled)
    }

    fun liveSearchProducts(url: String, queryKey: String, cancelled: () -> Boolean): String {
        val requested = android.net.Uri.parse(url)
        val query = requested.getQueryParameter(queryKey) ?: return ""
        val catalog = requested.host == "msearch.shopping.naver.com"
        usedByAgent = true
        onMain<Unit> { latch, _ ->
            onShow?.invoke()
            sizeIfHidden()
            web?.loadUrl(url)
            latch.countDown()
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + if (catalog) 15_000 else 9_000
        var last = ""
        while (!cancelled() && android.os.SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(300)
            val current = android.net.Uri.parse(currentUrl())
            if (current.host != requested.host || current.path != requested.path || current.getQueryParameter(queryKey) != query) continue
            last = js(PRODUCTS_JS)
            val rows = runCatching { JSONObject(last).getJSONArray("items") }.getOrNull() ?: continue
            if ((0 until rows.length()).count { i ->
                    val p = rows.optJSONObject(i)
                    p != null && !p.optBoolean("ad") && p.optString("image").isNotBlank() &&
                        (if (catalog) p.optBoolean("comparisonOnly") else p.optString("reviews").isNotBlank())
                } >= 3) break
        }
        return last
    }

    private fun productsRaw(): String {
        st(R.string.b_br_product)
        // 사진이 늦게 뜨는 페이지를 위해 한 번 내렸다 올린다
        js("(function(){window.scrollBy(0, window.innerHeight*2);return 'ok'})()"); Thread.sleep(700)
        js("(function(){window.scrollTo(0,0);return 'ok'})()"); Thread.sleep(300)
        return js(PRODUCTS_JS)
    }

    private val PRODUCTS_JS = """
        (function(){
          var PR=/(\d{1,3}(?:,\d{3})+|\d{3,})\s*원|₩\s*(\d{1,3}(?:,\d{3})+|\d{3,})/g, seen={}, out=[];
          var BAD=['N배송','오늘출발','네이버플러스멤버십','로켓배송','로켓프레시','로켓와우','판매자로켓','로켓직구','무료배송','오늘도착','내일도착','새벽도착','네이버페이','N배송','도착보장','무료반품'];
          if (/^(msearch|search)\.shopping\.naver\.com$/.test(location.hostname)) {
            document.querySelectorAll('a[data-shp-contents-type="catalog_nv_mid"][aria-label]').forEach(function(link){
              var id=link.dataset.shpContentsId, label=link.getAttribute('aria-label')||'';
              var price=label.match(/,\s*최저\s*([\d,]+)원/);
              var box=link.closest('[class*="product_item_inner"]');
              if (!box || !/^\d+$/.test(id) || !price || seen[id] || /(?:^|\n)광고(?:\n|$)/.test(box.innerText)) return;
              var name=label.slice(0,price.index).trim(), image=box.querySelector('img');
              if (!name) return;
              seen[id]=true;
              out.push({title:name,price:Number(price[1].replace(/,/g,'')),image:(image && (image.currentSrc||image.src))||'',
                url:'https://search.shopping.naver.com/catalog/'+id,comparisonOnly:true,ad:false});
            });
          }
          var as=[].slice.call(document.querySelectorAll('a[href]')), boxes=[];
          // 링크가 없는 상품 칸(올리브영 등 앱처럼 만든 화면): 상품 칸 이름표가 붙은 덩어리도 함께 본다
          [].forEach.call(document.querySelectorAll('[class*=ProductItem],[class*=product-item],[class*=productItem],[class*=prd_item],[class*=prd-item],[class*=goods_item],[class*=goodsItem]'),function(el){
            if(el.querySelector('a[href]')) return;
            var no=el.getAttribute('data-goods-no')||el.getAttribute('data-goodsno')||((el.querySelector('[data-goods-no],[data-goodsno]')||{}).getAttribute||function(){return ''}).call(el.querySelector('[data-goods-no],[data-goodsno]')||el,'data-goods-no');
            if(!no && /oliveyoung/.test(location.hostname)){ var mm=(el.outerHTML||'').match(/A\d{12}/); if(mm) no=mm[0]; }
            el.__kh = no && /oliveyoung/.test(location.hostname) ? 'https://m.oliveyoung.co.kr/m/goods/getGoodsDetail.do?goodsNo='+no : location.href.split('#')[0]+'#item'+as.length;
            as.push(el);
          });
          for (var i=0;i<as.length && out.length<24;i++){
            var a=as[i], href=(a.__kh||a.href||'').replace(/^http:\/\//,'https://'); if(!href||seen[href]||href.indexOf('javascript')==0) continue;
            if(/\/report\/|\/search\/all|#$|login|cart/.test(href) || /\.adoffice\.11st\.co\.kr$/.test(a.hostname || '')) continue;
            // 링크에서 위로 올라가며 "사진 + 가격"이 함께 있는 가장 작은 덩어리를 상품 칸으로 본다(네이버 덮개 링크 대응)
            var box=a, k=0;
            while(box && k<8){ PR.lastIndex=0; if(PR.test(box.innerText||'') && box.querySelector('img')) break; box=box.parentElement; k++; }
            PR.lastIndex=0;
            if(!box || k>=8 || boxes.indexOf(box)>=0) continue;
            if((box.innerText||'').length>900) continue;
            var PH=/\/products\/|\/goods\/|\/product\/|itemNo=|\/vp\/|\/item\/|goodsNo=|prdNo=/;
            var phs={}; [].forEach.call(box.querySelectorAll('a[href]'),function(x){ if(PH.test(x.href)) phs[x.href.split('?')[0].split('#')[0]]=1 }); if(Object.keys(phs).length>1) continue;
            if(!PH.test(href)){ var pa=[].find.call(box.querySelectorAll('a[href]'),function(x){return PH.test(x.href)}); if(pa) href=pa.href.replace(/^http:\/\//,'https://'); if(seen[href]) continue; }
            /* 상자 안 그림 중 가장 큰 것이 상품 사진(배지·아이콘 그림 제외) */
            var img=null, best=0; [].forEach.call(box.querySelectorAll('img'),function(m){var r=m.getBoundingClientRect(),s=Math.max(r.width*r.height,(m.naturalWidth||0)*(m.naturalHeight||0)/4); if(s>best){best=s;img=m}});
            var text=(box.innerText||'').trim(); if(!img || !PR.test(text)) continue; PR.lastIndex=0;
            var alts=Array.prototype.map.call(box.querySelectorAll('img[alt],[aria-label],[data-badge]'),function(x){return (x.alt||x.getAttribute('aria-label')||x.getAttribute('data-badge')||'')}).join(' ');
            var srcs=Array.prototype.map.call(box.querySelectorAll('img'),function(x){return x.src||''}).join(' ');
            if(/rocket/i.test(srcs) && alts.indexOf('로켓')<0) alts+=' 로켓배송';
            var lines=text.split('\n').map(function(s){return s.trim()}).filter(Boolean);
            // 적립금·캐시·배송비·'최저○원', 단위 가격('100g당 692원', '1개당 830원') 같은 숫자는 가격이 아니다
            [].slice.call(box.querySelectorAll('[class*="deliver"],[class*="Deliver"],[class*="shipping"],[class*="Shipping"]')).forEach(function(d){ var dt=(d.innerText||'').trim(); if(dt && dt.length<60) text=text.replace(dt,' ') });
            var ptext=text.replace(/[0-9a-zA-Z가-힣]{0,6}당\s*[\d,]+\s*원|[\d,]+\s*원\s*첫구매|(최대\s*)?[\d,]+\s*원\s*(캐시\s*)?적립|[\d,]+\s*원\s*캐시|배송비\s*[\d,]+\s*원|최저\s*[\d,]+\s*원|[\d,]+\s*원\s*(쿠폰|할인쿠폰|이상\s*무료)/g,' ');
            var prices=(ptext.match(PR)||[]).map(function(s){return parseInt(s.replace(/[^\d]/g,''))}).filter(function(n){return n>=100});
            // 네이버 가격비교 칸은 값이 '최저 11,670원' 하나뿐이다: 위에서 다 걸러졌으면 '최저'는 살려서 다시 읽는다
            if(!prices.length) prices=(text.replace(/[0-9a-zA-Z가-힣]{0,6}당\s*[\d,]+\s*원|배송비\s*[\d,]+\s*원|[\d,]+\s*원\s*(캐시\s*)?적립/g,' ').match(PR)||[]).map(function(s){return parseInt(s.replace(/[^\d]/g,''))}).filter(function(n){return n>=100});
            if(!prices.length) continue;
            var two=prices.slice(0,2), price=Math.min.apply(null,two), orig=Math.max.apply(null,two);
            // 두 값 가운데 싼 쪽이 절반도 안 되는데 할인율 표시가 없으면 할인가가 아니라 배송비 같은 딴 숫자다(옥션 '7,300원 … 3,000원'에서 배송비를 값으로 읽었다) → 앞 값을 쓴다
            if(two.length==2 && price<orig*0.5 && !/\d\s*%/.test(ptext)){ price=two[0]; orig=two[0]; }
            boxes.push(box);
            var label=a.getAttribute('aria-label')||a.title||'';
            // '상품 상세로 이동' 같은 이름표는 상품 이름이 아니다(무신사). 네이버 이름표는 '광고, 이름, 4,600원 …' 이라 앞뒤를 뗀다
            if(/이동$|바로가기$|상세\s*보기|자세히/.test(label.trim())) label='';
            label=label.replace(/^광고,\s*/,'').replace(/,\s*(최저\s*)?[\d,]+\s*원.*$/,'').trim();
            var title=(label.length>5)?label:(img.alt&&img.alt.length>5)?img.alt:(lines.filter(function(l){return !/원|₩|%|★|^\(|도착|배송|리뷰|쿠폰|적립|판매|sold/i.test(l)}).sort(function(x,y){return y.length-x.length})[0]||'');
            title=title.replace(/\s+이미지$/,'').trim();   // 사진 설명글이 이름으로 올 때 붙는 군말(에누리)
            if(title.length<4) continue;
            var disc=(text.match(/(\d{1,2})%/)||[])[1]||'';
            var rating=(text.match(/(?:★|별점|평점)\s*([0-5](?:\.\d)?)/)||[])[1]||'';
            if (/(^|\.)coupang\.com$/.test(location.hostname)) {
              var nameNode=box.querySelector('[class*="ProductUnit_productName"]');
              if(nameNode && nameNode.textContent.trim()) title=nameNode.textContent.trim();
              var star=box.querySelector('[class*="ProductRating_productRating"] [aria-label]');
              var score=star && star.getAttribute('aria-label');
              if(score && /^(?:[0-4](?:\.\d+)?|5(?:\.0+)?)$/.test(score)) rating=score;
            }
            var reviews=((text.match(/\(([\d,]{1,9})\)/)||text.match(/리뷰\s*([\d,]+)/)||[])[1]||'').replace(/,/g,'');
            var arrive=((text.match(/[^\n]{0,12}도착[^\n]{0,10}/)||[])[0]||'').trim();
            var src='';[img.currentSrc,img.src,img.getAttribute('data-src'),img.getAttribute('data-img-src'),img.getAttribute('data-original'),img.getAttribute('data-lazy-src'),(img.getAttribute('srcset')||img.getAttribute('data-srcset')||'').split(' ')[0]].some(function(u){if(u&&!/^data:|blank|pixel|spacer|loading|placeholder/i.test(u)){src=u;return true}return false}); if(src) src=new URL(src,location.href).href;
            if(src.indexOf('//')==0) src='https:'+src;
            var key=title.slice(0,30)+price; if(seen[key]) continue;
            seen[href]=1; seen[key]=1;
            out.push({id:out.length+1,title:title.slice(0,90),price:price,original:orig>price?orig:0,discount:disc,
              badges:BAD.filter(function(b){return (text+' '+alts).indexOf(b)>=0}).slice(0,4),rating:rating,reviews:reviews,
              arrive:arrive,image:src,url:href,ad:/광고|AD\b/.test(text)||/sourceType=srp_product_ads|mlp-landing|trafficSplit|ader\.naver\.|loadingBridgeAd|AdSmart|\/adlanding|[?&]adid=/.test(href)||!!(box.getAttribute&&(box.getAttribute('data-moloco')||box.querySelector('[data-moloco]')))});
          }
          return JSON.stringify({site:location.hostname,count:out.length,items:out});
        })()
    """.trimIndent()

    /** 유튜브 목록 화면(검색·채널·인기)에서 영상 정보 뽑기 */
    fun videos(): String {
        st(R.string.b_br_video)
        js("(function(){window.scrollBy(0, window.innerHeight*1.5);return 'ok'})()"); Thread.sleep(900)
        return js(VIDEOS_JS)
    }

    private val VIDEOS_JS = """
        (function(){
          var out=[], seen={};
          var links=document.querySelectorAll('a[href*="/watch?v="], a[href*="/shorts/"]');
          for (var i=0;i<links.length && out.length<20;i++){
            var a=links[i], u=a.href.split('&')[0]; if(seen[u]) continue;
            var box=a.closest('ytm-video-with-context-renderer,ytm-compact-video-renderer,ytm-rich-item-renderer,ytm-shorts-lockup-view-model,ytm-reel-item-renderer,ytm-media-item')||a.parentElement||a;
            var t=(box.innerText||'').split('\n').map(function(s){return s.trim()}).filter(Boolean);
            var title=(a.getAttribute('aria-label')||'').split(' - ')[0]||t.find(function(s){return s.length>8})||'';
            if(!title) continue;
            var dur=(t.find(function(s){return /^\d{1,2}:\d{2}(:\d{2})?$/.test(s)})||'');
            var meta=t.filter(function(s){return /조회수|views|전$|ago|구독자/.test(s)}).join(' · ');
            var chan=t.find(function(s){return s!==title && !/조회수|views|전$|ago|^\d{1,2}:\d{2}/.test(s) && s.length<40})||'';
            var img=box.querySelector('img'); var src=img?(img.src||img.getAttribute('data-src')||''):'';
            var id=(u.match(/v=([\w-]{6,})/)||u.match(/shorts\/([\w-]{6,})/)||[])[1]||'';
            if((!src||src.indexOf('data:')==0) && id) src='https://i.ytimg.com/vi/'+id+'/mqdefault.jpg';
            seen[u]=1; out.push({id:out.length+1,title:title.slice(0,100),channel:chan.slice(0,40),meta:meta.slice(0,60),duration:dur,
              url:u.indexOf('http')==0?u:'https://m.youtube.com'+u, image:src, shorts:u.indexOf('/shorts/')>0});
          }
          return JSON.stringify({count:out.length,items:out});
        })()
    """.trimIndent()

    /** 유튜브 영상 화면: 설명 펼치고 자막(스크립트) 패널을 열어 글자를 읽는다. 없으면 설명·인기 댓글 */
    /** 유튜브 주소의 영상 ID(youtu.be/ID, watch?v=ID, shorts/ID) */
    fun youtubeId(url: String): String? =
        Regex("(?:youtu\\.be/|[?&]v=|/shorts/|/embed/)([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)

    fun transcript(url: String): String {
        val before = js("document.title")
        open(url)
        // 유튜브는 앞 영상 화면이 남은 채로 새 주소를 그린다 → 주소에 그 영상 ID가 들고 제목이 바뀔 때까지 기다린다
        // (2026-11-20 실기: 둘째 영상을 읽었는데 첫 영상 제목·설명이 돌아왔다)
        youtubeId(url)?.let { id ->
            val end = System.currentTimeMillis() + 10_000
            fun ready() = js("location.href.indexOf('$id')>=0").toBoolean() && js("document.title").let { it.isNotBlank() && it != before && it != "YouTube" }
            while (System.currentTimeMillis() < end && !ready()) Thread.sleep(400)
            if (!js("location.href.indexOf('$id')>=0").toBoolean()) return "영상($id) 화면을 열지 못했어요. 이 영상은 요약하지 못했다고 말하기"
        }
        st(R.string.b_br_subs)
        js("(function(){var m=document.querySelector('ytm-expandable-video-description-body-renderer button,button[aria-label*=\"더보기\"],#expand');if(m)m.click();return 'ok'})()")
        Thread.sleep(900)
        // 다른 영상으로 가는 링크(관련 영상)는 누르지 않는다
        js("(function(){var b=[].find.call(document.querySelectorAll('button,a,ytm-button-renderer'),function(x){if(/watch|shorts|youtu\\.be/.test(x.getAttribute('href')||''))return false;return /스크립트|transcript/i.test(x.innerText||x.getAttribute('aria-label')||'')});if(b)b.click();return b?'ok':'none'})()")
        Thread.sleep(2500)
        // 누르다가 다른 영상으로 넘어갔으면(2026-11-20 실기: 둘째 영상 요약에 첫 영상 제목이 왔다) 다시 열어 누르지 않고 읽는다
        val id = youtubeId(url)
        if (id != null && !js("location.href.indexOf('$id')>=0").toBoolean()) {
            open(url)
            val end = System.currentTimeMillis() + 8_000
            while (System.currentTimeMillis() < end && !js("location.href.indexOf('$id')>=0").toBoolean()) Thread.sleep(400)
            if (!js("location.href.indexOf('$id')>=0").toBoolean()) return "영상($id) 화면을 열지 못했어요. 이 영상은 요약하지 못했다고 말하기"
        }
        val page = js(TRANSCRIPT_JS)
        // 모바일 유튜브는 자막 패널이 없을 때가 많다 → 화면이 들고 있는 영상 정보에서 자막 주소·설명을 직접 읽는다
        // (2026-11-20 실기: 자막이 있는 요리 영상인데 "자막·설명 없음"으로 요약 실패)
        if (id == null || page.contains("자막: ")) return page
        js(CAPTION_FETCH_JS.replace("__ID__", id))
        val end = System.currentTimeMillis() + 8_000
        var got = ""
        while (System.currentTimeMillis() < end) { got = js("window.__kimchiCap||''"); if (got.isNotEmpty()) break; Thread.sleep(400) }
        // 자막 주소를 직접 부르면 빈 답이 온다(재생기만 아는 값이 붙어야 한다) → 재생기에 자막을 켜게 하고, 재생기가 부른 주소를 그대로 다시 받는다(2026-11-20)
        if (got.length <= 20 || got.startsWith("NONE") || got.startsWith("ERR")) {
            setAutoplay(true)
            js(CAPTION_PLAYER_JS)
            val end2 = System.currentTimeMillis() + 14_000
            got = ""
            while (System.currentTimeMillis() < end2) { got = js("window.__kimchiCap||''"); if (got.isNotEmpty()) break; Thread.sleep(400) }
            android.util.Log.i("KimchiBrowser", "transcript $id: player cap ${got.length} dbg ${js("window.__kimchiDbg||''")}")
            js("(function(){try{var p=document.getElementById('movie_player');if(p&&p.pauseVideo)p.pauseVideo();var v=document.querySelector('video');if(v)v.pause()}catch(e){}return 'ok'})()")
            setAutoplay(false)
        }
        val desc = js("(function(){try{var d=window.ytInitialPlayerResponse.videoDetails;return d.videoId==='$id'?(d.shortDescription||'').slice(0,1500):''}catch(e){return ''}})()")
        android.util.Log.i("KimchiBrowser", "transcript $id: page ${page.length} cap ${got.length} desc ${desc.length}")
        var out = page
        if (got.length > 20 && !got.startsWith("NONE") && !got.startsWith("ERR")) out = out.replace("자막 없음", "자막: " + got.take(8000))
        if (desc.isNotBlank() && !out.substringAfter("설명: ", "").substringBefore("\n인기 댓글").trim().let { it.length > 40 }) out = out.replace("설명: ", "설명: $desc ")
        // 못 읽은 것이지 영상에 자막이 없다는 뜻이 아니다(2026-11-20 검수: 자막 있는 영상에 "자막이 없어"라고 답함)
        return out.replace("자막 없음", "자막을 읽지 못함(영상에 자막이 없다는 뜻이 아님. '자막이 없다'고 말하지 말고, 설명으로 요약했으면 '영상 설명 기준'이라고만 밝히기)")
    }

    /** 화면이 들고 있는 영상 정보(ytInitialPlayerResponse)의 자막 주소를 같은 화면에서 받아 글자만 모은다 → window.__kimchiCap */
    private val CAPTION_FETCH_JS = """
        (function(){
          window.__kimchiCap='';
          try{
            var p=window.ytInitialPlayerResponse;
            if(!p||!p.videoDetails||p.videoDetails.videoId!=='__ID__'){window.__kimchiCap='NONE';return 'stale'}
            var t=(((p.captions||{}).playerCaptionsTracklistRenderer||{}).captionTracks)||[];
            if(!t.length){window.__kimchiCap='NONE';return 'none'}
            var pick=t.filter(function(x){return x.languageCode==='ko'&&x.kind!=='asr'})[0]||t.filter(function(x){return x.languageCode==='ko'})[0]||t.filter(function(x){return x.kind!=='asr'})[0]||t[0];
            fetch(pick.baseUrl+'&fmt=json3',{credentials:'include'}).then(function(r){return r.text()}).then(function(x){
              var out='';
              try{var j=JSON.parse(x);out=(j.events||[]).map(function(e){return (e.segs||[]).map(function(s){return s.utf8||''}).join('')}).join(' ').replace(/\s+/g,' ').trim()}catch(e){}
              window.__kimchiCap=out||'NONE';
            }).catch(function(){window.__kimchiCap='ERR'});
            return 'go';
          }catch(e){window.__kimchiCap='ERR';return 'err'}
        })()
    """.trimIndent()

    /** 재생기에 자막을 켜고(소리는 끔) 재생기가 부른 자막 주소(/api/timedtext)를 찾아 같은 주소로 글자를 받는다 → window.__kimchiCap */
    private val CAPTION_PLAYER_JS = """
        (function(){
          window.__kimchiCap=''; window.__kimchiDbg='';
          try{
            var pl=document.getElementById('movie_player')||document.querySelector('.html5-video-player');
            var dbg=[pl?'pl':'nopl'], done=false, n=0;
            var parse=function(x){var out='';try{var j=JSON.parse(x);out=(j.events||[]).map(function(e){return (e.segs||[]).map(function(s){return s.utf8||''}).join('')}).join(' ')}catch(e){out=x.charAt(0)==='<'?x.replace(/<[^>]+>/g,' ').replace(/&#39;/g,"'").replace(/&quot;/g,'"').replace(/&amp;/g,'&'):''}return out.replace(/\s+/g,' ').trim()};
            var grab=function(){var e=performance.getEntriesByType('resource').filter(function(x){return x.name.indexOf('/api/timedtext')>=0&&/[?&]pot=/.test(x.name)});return e.length?e[e.length-1].name:''};
            if(pl){try{pl.mute&&pl.mute()}catch(e){} try{pl.loadModule&&pl.loadModule('captions')}catch(e){dbg.push('lm!')} try{pl.playVideo&&pl.playVideo()}catch(e){dbg.push('pv!')}}
            var v=document.querySelector('video'); if(v){try{v.muted=true;var pr=v.play();if(pr&&pr.catch)pr.catch(function(){dbg.push('play!')})}catch(e){}}
            var t=setInterval(function(){
              n++;
              try{ if(pl&&n%3===1){ var tl=(pl.getOption&&pl.getOption('captions','tracklist'))||[]; dbg.push('tl'+tl.length);
                var pick=tl.filter(function(x){return x.languageCode==='ko'&&x.kind!=='asr'})[0]||tl.filter(function(x){return x.languageCode==='ko'})[0]||tl[0];
                if(pick&&pl.setOption) pl.setOption('captions','track',{languageCode:pick.languageCode}); else if(pl.toggleSubtitlesOn) pl.toggleSubtitlesOn(); } }catch(e){dbg.push('so!')}
              var u=grab();
              if(u&&!done){ done=true; clearInterval(t); dbg.push('url');
                u=/[?&]fmt=/.test(u)?u.replace(/fmt=[^&]*/,'fmt=json3'):u+'&fmt=json3';
                fetch(u,{credentials:'include'}).then(function(r){return r.text()}).then(function(x){dbg.push('len'+x.length);window.__kimchiDbg=dbg.join(',');window.__kimchiCap=parse(x)||'NONE'}).catch(function(){window.__kimchiCap='ERR'});
              } else if(n>30&&!done){ done=true; clearInterval(t); window.__kimchiCap='NONE' }
              window.__kimchiDbg=dbg.join(',');
            },400);
            return 'go';
          }catch(e){window.__kimchiCap='ERR';return 'err'}
        })()
    """.trimIndent()

    private val TRANSCRIPT_JS = """
        (function(){
          var segs=document.querySelectorAll('ytm-transcript-segment-renderer, .segment-text, transcript-segment-view-model');
          var tr=[].map.call(segs,function(s){return (s.innerText||'').replace(/\s+/g,' ').trim()}).filter(Boolean).join(' ');
          var title=document.title.replace(' - YouTube','');
          var info=((document.querySelector('ytm-slim-video-information-renderer,ytm-video-description-header-renderer')||{}).innerText||'').replace(/\s+/g,' ').slice(0,300);
          var desc=((document.querySelector('ytm-expandable-video-description-body-renderer,#description')||{}).innerText||'').slice(0,1500);
          var cm=[].map.call(document.querySelectorAll('ytm-comment-renderer, ytm-comment-view-model'),function(c){return (c.innerText||'').replace(/\s+/g,' ').slice(0,160)}).slice(0,8).join(' | ');
          return '제목: '+title+'\n정보: '+info+'\n'+(tr?('자막: '+tr.slice(0,8000)):'자막 없음')+'\n설명: '+desc+'\n인기 댓글: '+cm;
        })()
    """.trimIndent()

    /** 가격비교(다나와·에누리) 상품 화면에서 판매처별 가격 뽑기.
     *  다나와 m.danawa.com 은 "쇼핑몰별 최저가" 줄(productBlog-summary-priceCompare-item), 에누리 m.enuri.com 은 table.box_tb 줄을 읽는다.
     *  구매 링크는 줄을 누를 때 열리는 주소를 window.open 을 잠깐 가로채 얻는다(실제 이동 없음). 확인 예시 docs/PLAYWRIGHT-CHECKS.md */
    fun sellers(): String {
        st(R.string.b_br_prices)
        js("(function(){window.scrollBy(0, window.innerHeight*1.5);return 'ok'})()"); Thread.sleep(1200)
        // 다나와·에누리가 아닌 화면만 "판매처 더보기"를 펼친다(다나와 "가격비교 더보기"는 다른 화면으로 간다)
        js("(function(){if(/danawa|enuri/.test(location.hostname)) return 'skip';var b=[].find.call(document.querySelectorAll('a,button'),function(x){return /판매처\\s*더보기|쇼핑몰\\s*더보기/.test((x.innerText||'').trim())&&(x.innerText||'').length<20});if(b)b.click();return 'ok'})()")
        Thread.sleep(800)
        return ProductImages.remember(js(SELLERS_JS))
    }

    private val SELLERS_JS = """
        (function(){
          var num=function(s){var m=String(s||'').replace(/\s+/g,'').match(/(\d{1,3}(?:,\d{3})+|\d+)/);return m?parseInt(m[1].replace(/,/g,'')):0};
          var txt=function(e){return e?(e.innerText||e.textContent||'').replace(/\s+/g,' ').trim():''};
          var abs=function(u){try{return new URL(u,location.href).href}catch(e){return ''}};
          var meta=function(p){var m=document.querySelector('meta[property="'+p+'"]');return m?m.content:''};
          var host=location.hostname, out=[];
          var title=''; ['#productBlog-productName','.prodTit','meta[property="og:title"]'].some(function(q){var e=document.querySelector(q);title=e?(e.content||txt(e)):'';return title.length>3}); if(!title) title=document.title;
          title=title.replace(/\s*-\s*에누리 가격비교\s*$/,'').replace(/\s*:\s*다나와.*$/,'');
          var image=meta('og:image'); if(image.indexOf('//')==0) image='https:'+image;
          /* 누르면 쇼핑몰로 가는 주소: window.open 을 잠깐 가로채고 눌러 본다(실제로 이동하지 않음) */
          var grab=function(el){if(!el) return '';var got='',o=window.open;
            window.open=function(u){got=String(u||'');return {focus:function(){},close:function(){},closed:false,location:{}}};
            try{el.click()}catch(e){} window.open=o; return got?abs(got):''};
          if(/danawa\.com/.test(host)){
            var pcode=(location.search.match(/[?&]code=(\d+)/)||[])[1]||'';
            document.querySelectorAll("div[id^='productBlog-summary-priceCompare-item']").forEach(function(r){
              var info=(r.getAttribute('data-mallminpriceinfo')||'').split('|');
              var logo=r.querySelector('.cmpny_unit img[alt]');
              var mall=logo?logo.alt:txt(r.querySelector('.cmpny_unit .tx_low01'));
              var price=num(txt(r.querySelector('.tx_low03 strong,.tx_low03')))||num(info[4]);
              var shipT=txt(r.querySelector('.tx_delivery .tx_low04'));
              var ship=/무료/.test(shipT)?0:(num(shipT)||'');
              var card=r.querySelector('.prow_kprice');
              var url=grab(r.querySelector('a'));
              if(!url&&info.length>3) url='https://m.danawa.com/product/loadingBridge.html?pcode='+pcode+'&cmpnyc='+info[0]+'&link_pcode='+info[1]+'&fee_type='+info[2]+'&safe_trade='+info[3];
              if(!mall||!price) return;
              out.push({mall:mall,price:price,ship:ship,total:price+(ship||0),card_discount:!!card,
                card_price:card?num(txt(card.querySelector('strong'))):0,card_name:card?txt(card.querySelector('.text__card')):'',
                npay:!!r.querySelector('.icon__npay'),fast:!!r.querySelector('.icon_fast_delivery'),url:url});
            });
          } else if(/enuri\.com/.test(host)){
            var incl=true; var tg=[].find.call(document.querySelectorAll('input[type=checkbox]'),function(c){return /배송비/.test(txt(c.closest('label')||c.parentElement))});
            if(tg) incl=tg.checked;
            document.querySelectorAll('table.box_tb tbody tr').forEach(function(r){
              var mall=txt(r.querySelector('.tx--mall'));
              var shown=num(txt(r.querySelector('.info__price .price strong,.info__price .price')));
              var dT=txt(r.querySelector('.info__delivery'));
              var ship=/무료/.test(dT)?0:(num(dT)||'');
              var price=(incl&&ship&&/포함/.test(dT))?shown-ship:shown;
              var sp=txt(r.querySelector('.info__special'));
              var url=grab(r.querySelector('a.tx--info')||r.querySelector('a'));
              if(!mall||!price) return;
              out.push({mall:mall.replace(/\s*(네이버페이|플러스)\s*/g,' ').trim(),price:price,ship:ship,total:price+(ship||0),card_discount:/카드/.test(sp),
                card_name:/카드/.test(sp)?sp:'',npay:/네이버페이/.test(mall),url:url});
            });
          }
          if(!out.length){
            /* 다른 가격비교 화면: 줄마다 쇼핑몰 이름 + 가장 큰 "원" 값(배송비 줄 제외) */
            var MALLS=['쿠팡','11번가','G마켓','지마켓','옥션','SSG','신세계','이마트','롯데ON','롯데온','네이버','스마트스토어','인터파크','하이마트','위메프','티몬','GS SHOP','CJ온스타일','현대Hmall','홈플러스','SK스토아','오늘의집','컬리','무신사','올리브영','다이소'];
            var seen={};
            document.querySelectorAll('li,tr').forEach(function(r){
              if(out.length>=20) return; var t=txt(r); if(t.length<5||t.length>260) return;
              var alt=[].map.call(r.querySelectorAll('img[alt]'),function(i){return i.alt}).join(' ');
              var mall=MALLS.find(function(x){return (alt+' '+t).indexOf(x)>=0}); if(!mall) return;
              var ps=[],re=/(배송비?\s*)?(\d{1,3}(?:,\d{3})+)\s*원/g,m;
              while((m=re.exec(t))){ if(!m[1]) ps.push(parseInt(m[2].replace(/,/g,''))) }
              if(!ps.length) return; var price=Math.max.apply(null,ps); if(price<1000) return;
              var sm=t.match(/배송비?\s*(\d{1,3}(?:,\d{3})*)\s*원/); var ship=/무료/.test(t)?0:(sm?num(sm[1]):'');
              var key=mall+price; if(seen[key]) return; seen[key]=1;
              var a=r.querySelector('a[href]');
              out.push({mall:mall,price:price,ship:ship,total:price+(ship||0),card_discount:/카드\s*할인|청구할인/.test(t),url:a?a.href:''});
            });
          }
          out.sort(function(x,y){return x.total-y.total});
          return JSON.stringify({product:String(title).trim().slice(0,80),image:image,site:host,page:location.href,count:out.length,
            note:'price=상품가, ship=배송비(0 무료, 빈칸 모름), total=합계. url 은 쇼핑몰로 넘어가는 링크',sellers:out.slice(0,15)});
        })()
    """.trimIndent()

    /** 주문목록 화면에서 주문·배송 상태 뽑기(쿠팡·네이버페이 등 공통) */
    fun orders(): String {
        st(R.string.b_br_delivery)
        // 주문 목록은 내려야 더 불러온다: 끝까지 몇 번 내렸다가 다시 위로
        repeat(4) { js("(function(){window.scrollTo(0, document.body.scrollHeight);return 'ok'})()"); Thread.sleep(900) }
        js("(function(){window.scrollTo(0,0);return 'ok'})()"); Thread.sleep(300)
        return js(ORDERS_JS)
    }

    internal val ORDERS_JS = """
        (function(){
          var ST=/배송완료|도착\s*완료|배송중|배송 중|배송시작|출고완료|상품준비중|결제완료|주문접수|도착\s*예정|도착예정|오늘 도착|내일 도착|구매확정|반품|교환|취소완료/;
          var out=[], boxes=[];
          document.querySelectorAll('li,article,section,div').forEach(function(b){
            if(out.length>=15) return;
            var t=(b.innerText||'').trim(); if(t.length<10||t.length>700||!ST.test(t)) return;
            // 배송 배지·로고 같은 작은 그림 말고 상품 사진
            var img=[].find.call(b.querySelectorAll('img'),function(i){var s=(i.currentSrc||i.src||'');return !/badge|logo|icon|rds\//i.test(s)&&!/^[A-Z0-9_]+$/.test(i.alt||'')&&(i.naturalWidth||i.width||60)>=40});
            if(!img) return;
            for(var i=0;i<boxes.length;i++){ if(boxes[i].contains(b)||b.contains(boxes[i])) { if(b.contains(boxes[i])) return; boxes.splice(i,1); out.splice(i,1); break; } }
            var lines=t.split('\n').map(function(s){return s.trim()}).filter(Boolean);
            var title=(img.alt&&img.alt.length>4&&!/^[A-Z0-9_]+$/.test(img.alt))?img.alt:(lines.filter(function(l){return !ST.test(l)&&!/원$|^\d|주문번호|배송조회|문의|리뷰|장바구니|다시 구매|주문\s*관리|상세\s*보기/.test(l)}).sort(function(x,y){return y.length-x.length})[0]||'');
            var status=(t.match(ST)||[''])[0];
            var arrive=((t.match(/[^\n]{0,14}(도착|배송완료|출발)[^\n]{0,14}/)||[])[0]||'').trim();
            var date=((t.match(/\d{1,2}\/\d{1,2}\([월화수목금토일]\)|\d{1,2}월\s*\d{1,2}일|\d{4}\.\s*\d{1,2}\.\s*\d{1,2}/)||[])[0]||'');
            var link=[].find.call(b.querySelectorAll('a'),function(a){return /배송조회|배송 조회|tracking|delivery/i.test((a.innerText||'')+a.href)});
            var any=b.querySelector('a[href]');
            boxes.push(b);
            out.push({title:title.slice(0,80),status:status,arrive:arrive.slice(0,40),date:date,image:img.currentSrc||img.src||'',
              track:link?link.href:'', url:any?any.href:location.href});
          });
          return JSON.stringify({site:location.hostname,count:out.length,items:out});
        })()
    """.trimIndent()

    fun scroll(): String {
        st(R.string.b_br_scroll)
        js("(function(){window.scrollBy(0, window.innerHeight*0.8);return 'ok'})()")
        Thread.sleep(500); return read()
    }
}
