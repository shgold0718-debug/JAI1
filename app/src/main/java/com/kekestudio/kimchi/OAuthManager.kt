package com.kekestudio.kimchi

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.kekestudio.kimchi.Prefs.clearOAuth
import com.kekestudio.kimchi.Prefs.oauthAccessToken
import com.kekestudio.kimchi.Prefs.oauthClientId
import com.kekestudio.kimchi.Prefs.oauthEmail
import com.kekestudio.kimchi.Prefs.oauthExpiresAt
import com.kekestudio.kimchi.Prefs.oauthHostId
import com.kekestudio.kimchi.Prefs.oauthIdToken
import com.kekestudio.kimchi.Prefs.oauthRefreshToken
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Sign in with ChatGPT (SIWC) — PKCE OAuth.
 * 공식 문서(developers.openai.com/siwc) 대로:
 * - 클라이언트 시크릿 없음, 127.0.0.1 루프백 리다이렉트
 * - 첫 로그인은 client_id=dynamic_agent_client 로 등록, 콜백이 발급 client_id 반환
 * - 토큰은 Responses API(/v1/responses) 호출에 Bearer 로 사용
 * 오픈소스·로컬·개인 프로젝트용. Plus 는 5시간 사용량 한도가 앱 전체에 공유됨.
 */
object OAuthManager {
    private const val AUTH_URL = "https://auth.openai.com/api/accounts/authorize"
    private const val TOKEN_URL = "https://auth.openai.com/api/accounts/oauth/token"
    private const val RESOURCE = "https://api.openai.com/v1"
    private const val SCOPE = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
    private val PORTS = listOf(1455, 1456, 1457, 1458, 1459)

    private val http = OkHttpClient()

    /** 설치 고유 host id. 없으면 만들어 저장. */
    private fun hostId(ctx: Context): String {
        if (ctx.oauthHostId.isEmpty()) ctx.oauthHostId = "urn:uuid:" + UUID.randomUUID()
        return ctx.oauthHostId
    }

    /**
     * 로그인 플로우. 백그라운드 스레드에서 돈다.
     * 루프백 서버를 띄우고 시스템 브라우저로 로그인 페이지를 연 뒤 콜백을 받는다.
     */
    /** 지금 기다리는 로그인(한 번에 하나). 새로 누르면 앞선 시도를 끝내고 같은 포트를 다시 쓴다. */
    @Volatile private var waiting: ServerSocket? = null
    private val attempt = java.util.concurrent.atomic.AtomicInteger()
    /** 마지막으로 로그인에 성공한 때. 화면이 그사이 다시 만들어졌어도 돌아왔을 때 이 값으로 다시 그린다. */
    @Volatile var doneAt = 0L; private set

    fun login(ctx: Context, onResult0: (Boolean, String) -> Unit) {
        val my = attempt.incrementAndGet()
        // 로그인을 다시 누른 경우: 앞선 시도는 조용히 끝낸다(안 그러면 그 시도가 10분 뒤 끝나면서 새 시도의 서비스를 꺼 버린다)
        runCatching { waiting?.close() }
        // 앞선(취소된) 시도는 결과를 알리지 않는다
        val onResult: (Boolean, String) -> Unit = { ok, msg -> if (attempt.get() == my) { if (ok) doneAt = System.currentTimeMillis(); onResult0(ok, msg) } }
        thread {
            var server: ServerSocket? = null
            try {
                server = bindLoopback() ?: return@thread onResult(false, "로컬 포트 바인드 실패")
                waiting = server
                val port = server.localPort
                val redirect = "http://127.0.0.1:$port/auth/callback"

                val verifier = randomUrlSafe(64)
                val challenge = s256(verifier)
                val state = randomUrlSafe(24)
                val nonce = randomUrlSafe(24)
                val firstTime = ctx.oauthClientId.isEmpty()
                val clientId = if (firstTime) "dynamic_agent_client" else ctx.oauthClientId

                val url = buildString {
                    append(AUTH_URL)
                    append("?response_type=code")
                    append("&client_id=").append(enc(clientId))
                    if (firstTime) append("&agent_name_hint=").append(enc("김치"))
                    append("&ext_agent_host_id=").append(enc(hostId(ctx)))
                    append("&redirect_uri=").append(enc(redirect))
                    append("&scope=").append(enc(SCOPE))
                    append("&resource=").append(enc(RESOURCE))
                    append("&state=").append(enc(state))
                    append("&nonce=").append(enc(nonce))
                    append("&code_challenge_method=S256")
                    append("&code_challenge=").append(enc(challenge))
                }

                // 브라우저가 앞에 있는 동안에도 앱이 살아 있고 인터넷을 쓰도록 앞 서비스를 켠다(끝나면 finally 에서 끈다)
                OAuthLoginService.start(ctx)
                openBrowser(ctx, url)

                // 처음 로그인은 메일 인증·2단계 인증·동의까지 3분을 넘기기 쉽다(2026-11-26 사용자 "연결했는데 로그인 시간 초과") → 10분까지 기다린다
                val cb = awaitCallback(server, 600) ?: return@thread onResult(false, ctx.tr(R.string.oauth_err_timeout))
                // 브라우저가 못 넘겨도 앱이 스스로 앞으로 나오게 한 번 더 시도(막혀 있으면 조용히 넘어간다)
                runCatching { ctx.startActivity(Intent(ctx, OAuthReturnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                if (cb.error != null) return@thread onResult(false, "거부됨: ${cb.error}")
                if (cb.state != state) return@thread onResult(false, "state 불일치(보안)")

                val issuedClient = cb.clientId ?: ctx.oauthClientId
                if (firstTime && cb.clientId.isNullOrEmpty())
                    return@thread onResult(false, "등록 미완료(client_id 없음)")
                if (!firstTime && cb.clientId != null && cb.clientId != ctx.oauthClientId)
                    return@thread onResult(false, "client_id 불일치(보안)")

                // 발급 client_id 를 교환 전에 저장(실패해도 재등록 안 하도록)
                ctx.oauthClientId = issuedClient

                // 브라우저가 앞에 있는 동안 뒤에 있는 앱은 인터넷이 막히는 폰이 있다(절전·데이터 절약). 그때 바로 교환하면
                // "Unable to resolve host auth.openai.com" 으로 실패한다(2026-11-26 사용자 화면) → 앱이 앞으로 나와 연결될 때까지 다시 시도
                val err = retryNet(NET_WAITS) { exchangeCode(ctx, issuedClient, cb.code!!, verifier, redirect) }
                onResult(err == null, err ?: ctx.oauthEmail.ifEmpty { "로그인 완료" })
            } catch (e: java.io.IOException) {
                onResult(false, ctx.tr(R.string.oauth_err_net))
            } catch (e: Exception) {
                onResult(false, "오류: ${e.message}")
            } finally {
                runCatching { server?.close() }
                if (attempt.get() == my) { waiting = null; OAuthLoginService.stop(ctx) }
            }
        }
    }

    /** 교환을 다시 시도할 때 사이에 쉬는 시간(밀리초). 모두 합쳐 약 45초. */
    private val NET_WAITS = longArrayOf(700, 1000, 1500, 2000, 3000, 4000, 5000, 6000, 7000, 7000, 8000)

    /** 인터넷 오류(IOException)면 쉬었다가 다시 한다. 마지막에도 안 되면 그 오류를 그대로 던진다. 서버가 답한 거절은 다시 하지 않는다. */
    internal fun <T> retryNet(waits: LongArray, block: () -> T): T {
        for (w in waits) {
            try { return block() } catch (e: java.io.IOException) { Thread.sleep(w) }
        }
        return block()
    }

    private fun bindLoopback(): ServerSocket? {
        val lo = InetAddress.getByName("127.0.0.1")
        for (p in PORTS) {
            runCatching { return ServerSocket(p, 16, lo) }   // 브라우저가 미리 여는 빈 연결이 줄을 다 차지하지 않게 넉넉히
        }
        return null
    }

    internal data class Callback(val code: String?, val state: String?, val clientId: String?, val error: String?)

    /** 루프백 서버에서 /auth/callback 요청 하나를 받는다. */
    /**
     * 브라우저가 로그인 결과를 가지고 돌아오기를 기다린다.
     * 브라우저는 주소를 열기 전에 빈 연결을 미리 열어 두기도 한다(preconnect). 그런 연결에서 글을 무한히 기다리면 진짜 요청을 못 받고
     * 시간 초과가 된다 → 연결마다 4초만 읽고, 로그인 결과가 아닌 것은 넘기고 계속 기다린다.
     */
    internal fun awaitCallback(server: ServerSocket, timeoutSec: Int): Callback? {
        val deadline = System.currentTimeMillis() + timeoutSec * 1000L
        while (true) {
            val left = deadline - System.currentTimeMillis(); if (left <= 0) return null
            server.soTimeout = left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
            val sock = try { server.accept() } catch (e: java.net.SocketTimeoutException) { return null } catch (e: Exception) { if (server.isClosed) return null else continue }
            val got: Callback? = runCatching {
                sock.use { s ->
                    s.soTimeout = 4000
                    val line = BufferedReader(InputStreamReader(s.getInputStream())).readLine() ?: return@use null
                    // 예: GET /auth/callback?code=..&state=..&client_id=.. HTTP/1.1
                    if (!line.startsWith("GET /auth/callback")) { runCatching { writeHtml(s, "다른 요청입니다.") }; return@use null }
                    val params = parseQuery(line.substringAfter("?", "").substringBefore(" "))
                    runCatching { writeBack(s, params["error"] == null) }
                    Callback(code = params["code"], state = params["state"], clientId = params["client_id"], error = params["error"])
                }
            }.getOrNull()
            if (got != null) return got
        }
    }

    private fun exchangeCode(
        ctx: Context, clientId: String, code: String, verifier: String, redirect: String
    ): String? {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", clientId)
            .add("code", code)
            .add("code_verifier", verifier)
            .add("redirect_uri", redirect)
            .add("resource", RESOURCE)
            .build()
        val req = Request.Builder().url(TOKEN_URL).post(form).build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                android.util.Log.w("KB", "token exchange ${resp.code}: ${body.take(300)}")
                // 등록된 client 가 거절되면 다음 로그인 때 새로 등록하도록 지운다
                if (resp.code in 400..401) ctx.oauthClientId = ""
                return "토큰 교환 실패(${resp.code}): ${JSONObject(body.ifEmpty { "{}" }).optString("error_description", body.take(80))}"
            }
            saveTokens(ctx, JSONObject(body))
            return null
        }
    }

    /** 유효한 access token 반환. 만료 임박하면 refresh. 없으면 null. */
    @Synchronized
    fun validAccessToken(ctx: Context): String? {
        if (ctx.oauthRefreshToken.isEmpty()) return null
        if (System.currentTimeMillis() < ctx.oauthExpiresAt - 60_000 && ctx.oauthAccessToken.isNotEmpty())
            return ctx.oauthAccessToken
        // refresh
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", ctx.oauthClientId)
            .add("refresh_token", ctx.oauthRefreshToken)
            .add("resource", RESOURCE)
            .build()
        val req = Request.Builder().url(TOKEN_URL).post(form).build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                val body = resp.body?.string() ?: return null
                if (!resp.isSuccessful) return null
                saveTokens(ctx, JSONObject(body))
                ctx.oauthAccessToken
            }
        }.getOrNull()
    }

    private fun saveTokens(ctx: Context, o: JSONObject) {
        ctx.oauthAccessToken = o.optString("access_token", ctx.oauthAccessToken)
        if (o.has("refresh_token")) ctx.oauthRefreshToken = o.getString("refresh_token")
        if (o.has("id_token")) {
            ctx.oauthIdToken = o.getString("id_token")
            emailFromIdToken(ctx.oauthIdToken)?.let { ctx.oauthEmail = it }
        }
        val expiresIn = o.optLong("expires_in", 3600)
        ctx.oauthExpiresAt = System.currentTimeMillis() + expiresIn * 1000
    }

    fun logout(ctx: Context) = ctx.clearOAuth()

    // ---- 유틸 ----

    private fun emailFromIdToken(jwt: String): String? = runCatching {
        val payload = jwt.split(".")[1]
        val json = String(android.util.Base64.decode(payload, android.util.Base64.URL_SAFE))
        JSONObject(json).optString("email").ifEmpty { null }
    }.getOrNull()

    /** 로그인 창을 띄운 화면. 로그인이 끝나면 이 화면으로 돌아오면서 위에 떠 있던 로그인 창을 닫는다(OAuthReturnActivity). */
    @Volatile internal var launcher: Class<out android.app.Activity>? = null

    /**
     * 로그인 주소를 연다. 화면(Activity)에서 부르면 브라우저를 앱 안의 창(커스텀 탭)으로 띄운다: JAI 위에 얹히는 창이라
     * 로그인이 끝나 JAI로 돌아올 때 창이 같이 닫힌다(2026-11-27 사용자 "127.0.0.1 이 뜨면 브라우저를 닫아야 하는 거 아냐").
     * 커스텀 탭을 모르는 브라우저는 평소처럼 열리고, 그때는 예전 방식(돌아가기 링크)으로 돌아온다.
     */
    private fun openBrowser(ctx: Context, url: String) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        if (ctx is android.app.Activity) {
            launcher = ctx.javaClass
            i.putExtras(android.os.Bundle().apply {
                putBinder("android.support.customtabs.extra.SESSION", null)
                putInt("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF0E0F12.toInt())
            })
        } else { launcher = null; i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        ctx.startActivity(i)
    }

    private fun randomUrlSafe(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return android.util.Base64.encodeToString(
            b, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP
        )
    }

    private fun s256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return android.util.Base64.encodeToString(
            digest, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP
        )
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    private fun parseQuery(q: String): Map<String, String> {
        if (q.isEmpty()) return emptyMap()
        return q.split("&").mapNotNull {
            val i = it.indexOf("="); if (i < 0) return@mapNotNull null
            val k = URLDecoder.decode(it.substring(0, i), "UTF-8")
            val v = URLDecoder.decode(it.substring(i + 1), "UTF-8")
            k to v
        }.toMap()
    }

    /** 로그인이 끝나면 브라우저가 JAI로 바로 돌아오게 한다(자동으로 안 넘어가면 누를 단추). */
    // 패키지는 지금 깔린 판의 것(원스토어·직접 설치판은 .one). 고정해 두면 그 판에서 브라우저가 Play 스토어 "항목을 찾을 수 없습니다"로 간다(2026-11-26 사용자 화면)
    private const val BACK = "intent://oauth-done#Intent;scheme=kimchidot;package=" + BuildConfig.APPLICATION_ID + ";end"
    private fun writeBack(sock: java.net.Socket, ok: Boolean) {
        val msg = if (ok) "로그인 완료. JAI로 돌아가는 중…" else "로그인이 취소됐어요."
        val html = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
            "<body style='font-family:sans-serif;padding:40px 24px;text-align:center;background:#0e0f12;color:#f4f5f7'><p style='font-size:20px'>$msg</p>" +
            "<a href='$BACK' style='display:block;margin-top:28px;padding:18px;border-radius:28px;background:#f2452e;color:#fff;font-size:18px;text-decoration:none'>JAI로 돌아가기</a>" +
            "<script>location.href='$BACK'</script></body>"
        val body = html.toByteArray()
        val out = sock.getOutputStream()
        // 302 로 바로 넘기고(로그인 단추를 누른 흐름이 이어져 브라우저가 앱을 연다), 안 넘어가는 브라우저는 본문의 단추를 쓴다
        out.write(("HTTP/1.1 302 Found\r\nLocation: $BACK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(body); out.flush()
    }

    private fun writeHtml(sock: java.net.Socket, msg: String) {
        val html = "<!doctype html><meta charset=utf-8><body style='font-family:sans-serif;padding:40px'>$msg</body>"
        val out = sock.getOutputStream()
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${html.toByteArray().size}\r\nConnection: close\r\n\r\n$html").toByteArray())
        out.flush()
    }
}
