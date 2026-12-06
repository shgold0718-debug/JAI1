package com.kekestudio.kimchi

import android.content.Context
import android.content.Intent
import org.json.JSONObject

/**
 * 스킬 '엑사원 무료 연결'(2026-11-16 사용자 "엑사원 신청하고 api 키 발급해서 저장하는 것까지 자동화", "첨 시작할 때", "스킬로 만들어서 자동으로").
 * 앱 안 브라우저로 LG EXAONE API Platform 키 화면을 연다 → (가입·로그인은 사용자가 직접: 비밀번호·메일 인증번호는 JAI가 넣지 않는다)
 * → 로그인되면 키를 만들고(이미 있으면 사용자 확인 뒤 지우고 새로) → 읽어 폰 금고에 저장 → 엑사원을 켠다.
 * 키는 한 달마다 만료되므로(발급일+30일) 만료되면 같은 스킬로 다시 받는다. 화면 조작은 assets/js/exaone_key.js.
 */
object ExaoneSetup {
    const val KEY_URL = "https://docs.exaone.ai/ko/my-profile/api-key"
    private val active = java.util.concurrent.atomic.AtomicBoolean(false)
    val running: Boolean get() = active.get()
    /** 기다리는 동안 브라우저 위 안내 줄에 계속 띄울 글(MainActivity) */
    @Volatile var onWait: ((String) -> Unit)? = null

    fun startIntent(ctx: Context): Intent {
        sp(ctx).edit().putBoolean("exaone_setup_requested", true).apply()
        return Trusted.main(ctx)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("exaone_setup", true)
    }

    fun consumeStart(ctx: Context, intent: Intent): Boolean {
        if (!intent.getBooleanExtra("exaone_setup", false)) return false
        intent.removeExtra("exaone_setup")
        val requested = sp(ctx).getBoolean("exaone_setup_requested", false)
        sp(ctx).edit().remove("exaone_setup_requested").apply()
        return requested
    }

    private fun step(ctx: Context, s: String): String =
        com.kekestudio.kimchi.tools.content.ContentJs.call(ctx, "exaone_key.js", JSONObject().put("step", s).put("name", "kimchidot")).trim('"')

    private fun state(ctx: Context): JSONObject = runCatching { JSONObject(step(ctx, "state")) }.getOrDefault(JSONObject())

    /**
     * 끝까지 돌리고 결과 한 줄을 돌려준다. [say] 진행 안내, [confirmReplace] 이미 있는 키를 지우고 새로 만들어도 되는지(사용자에게 묻기, true=예).
     * 로그인을 15분 기다린다.
     */
    /** 엑사원 말고 다른 AI 가 연결돼 있는가(ChatGPT 로그인·GPT 키·다른 회사 키) */
    private fun otherAiConnected(ctx: Context) = com.kekestudio.kimchi.Prefs.run { ctx.oauthLoggedIn || ctx.gptKey.isNotEmpty() } ||
        listOf("gemini", "claude", "deepseek").any { AiProviders.key(ctx, it).isNotEmpty() }

    fun run(ctx: Context, say: (String) -> Unit, loginEmail: String = "", confirmReplace: () -> Boolean): String {
        if (!active.compareAndSet(false, true)) return ctx.tr(R.string.ex_busy)
        try {
            Browser.showNow(); Browser.open(KEY_URL)
            say(ctx.tr(R.string.ex_login))
            // 1) 가입·로그인 기다리기: 키 화면에 로그인된 채로 올 때까지
            val end = System.currentTimeMillis() + 15 * 60_000
            var opened = 0
            // 기다리는 동안 다른 AI(ChatGPT 로그인·키)를 연결했으면 그만둔다(2026-11-22 사용자 "gpt 로그인이 성공했는데 계속 진행중으로 표시")
            val otherAtStart = otherAiConnected(ctx)
            while (true) {
                if (System.currentTimeMillis() > end) return ctx.tr(R.string.ex_timeout)
                if (!otherAtStart && otherAiConnected(ctx)) return ctx.tr(R.string.ex_skipped)
                Thread.sleep(2000)
                onWait?.invoke(ctx.tr(R.string.ex_wait_bar))
                if (Browser.currentPageFailed()) return ctx.tr(R.string.ex_page_unavailable)
                val st = state(ctx)
                if (loginEmail.isNotEmpty() && st.optBoolean("auth")) {
                    val uri = android.net.Uri.parse(Browser.currentUrl())
                    if (uri.scheme == "https" && uri.host == "id.exaone.ai" && uri.port in listOf(-1, 443) &&
                        uri.path?.trimEnd('/') in setOf("/login", "/signup")) {
                        val script = com.kekestudio.kimchi.tools.content.ContentJs.load(ctx, "exaone_email.js")
                        Browser.evalJs(script + "(" + JSONObject.quote(loginEmail) + ")")
                    }
                }
                if (st.optBoolean("keyPage") && (st.optBoolean("canCreate") || st.optBoolean("canDelete"))) break
                // 로그인 뒤 문서 첫 화면으로 돌아가면 키 화면을 다시 연다
                if (st.optBoolean("home") && opened < 5) { opened++; Browser.open(KEY_URL) }
            }
            say(ctx.tr(R.string.ex_making)); onWait?.invoke(ctx.tr(R.string.ex_making))
            // 2) 이미 키가 있으면(계정당 하나) 사용자 확인 뒤 지우고 새로
            var st = state(ctx)
            if (!st.optBoolean("canCreate") && st.optBoolean("canDelete")) {
                if (!confirmReplace()) return ctx.tr(R.string.ex_kept)
                step(ctx, "delete"); Thread.sleep(1200); step(ctx, "confirm"); Thread.sleep(2500)
                st = state(ctx)
                if (!st.optBoolean("canCreate")) return ctx.tr(R.string.ex_fail, "delete")
            }
            // 3) 만들기 → 읽기
            if (step(ctx, "create") != "opened") return ctx.tr(R.string.ex_fail, "create")
            Thread.sleep(1500)
            if (step(ctx, "create") != "submitted") return ctx.tr(R.string.ex_fail, "submit")
            var key = ""
            repeat(6) { if (key.isEmpty()) { Thread.sleep(1000); key = step(ctx, "read") } }
            step(ctx, "close")
            if (!key.startsWith("sk-")) return ctx.tr(R.string.ex_fail, "read")
            // 4) 확인 → 저장 → 엑사원 켜기
            if (!AiProviders.check(ctx, "exaone", key)) return ctx.tr(R.string.ex_fail, "check")
            AiProviders.setKey(ctx, "exaone", key); AiProviders.setCurrent(ctx, "exaone")
            ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE).edit().putLong("exaone_key_at", System.currentTimeMillis()).putBoolean("exaone_expired", false).apply()
            return ctx.tr(R.string.ex_done)
        } finally { active.set(false) }
    }

    // ---------- 한 달 만료 자동 갱신(2026-11-16 사용자 "한 달에 한 번씩 api 키를 바꿔야 한다는 단점… 자동으로 하게") ----------
    private fun sp(ctx: Context) = ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE)
    const val NEED_LOGIN = "need_login"

    /** 갱신할 때인지: 엑사원을 쓰고 있고, 받은 지 25일이 넘었거나 '잘못된 키'를 받았고, 6시간 안에 시도한 적 없음 */
    fun dueForRenew(ctx: Context): Boolean {
        if (AiProviders.current(ctx) != "exaone" || AiProviders.key(ctx, "exaone").isEmpty() || running) return false
        val p = sp(ctx); val now = System.currentTimeMillis()
        if (now - p.getLong("exaone_renew_try", 0L) < 6 * 3600_000L) return false
        val at = p.getLong("exaone_key_at", 0L)
        return p.getBoolean("exaone_expired", false) || (at > 0 && now - at > 25L * 24 * 3600_000)
    }
    fun markExpired(ctx: Context) = sp(ctx).edit().putBoolean("exaone_expired", true).apply()

    /**
     * 뒤에서 조용히 새 키로 바꾼다(새 탭에서 하고 닫음). 로그인이 풀려 있으면 NEED_LOGIN.
     * 지울 키가 지금 쓰는 키(끝 4자리 같음)일 때만 지운다 — 다른 데서 쓰는 키는 건드리지 않는다.
     */
    fun renew(ctx: Context): String {
        if (!active.compareAndSet(false, true)) return ctx.tr(R.string.ex_busy)
        sp(ctx).edit().putLong("exaone_renew_try", System.currentTimeMillis()).apply()
        var opened = false
        try {
            Browser.sizeIfHidden()
            opened = Browser.tab("new") == null
            Browser.open(KEY_URL)
            var st = JSONObject()
            val end = System.currentTimeMillis() + 25_000
            while (System.currentTimeMillis() < end) {
                Thread.sleep(1500); st = state(ctx)
                if (st.optBoolean("auth") || (st.optBoolean("keyPage") && (st.optBoolean("canCreate") || st.optBoolean("canDelete")))) break
            }
            if (st.optBoolean("auth") || !st.optBoolean("keyPage")) return NEED_LOGIN
            if (!st.optBoolean("canCreate")) {
                val mine = AiProviders.key(ctx, "exaone").takeLast(4)
                val masked = st.optJSONArray("masked"); val list = (0 until (masked?.length() ?: 0)).map { masked!!.optString(it) }
                if (mine.isEmpty() || list.none { mine.endsWith(it.takeLast(4)) || it.endsWith(mine) }) return ctx.tr(R.string.ex_renew_other)
                step(ctx, "delete"); Thread.sleep(1200); step(ctx, "confirm"); Thread.sleep(2500)
                if (!state(ctx).optBoolean("canCreate")) return ctx.tr(R.string.ex_fail, "delete")
            }
            if (step(ctx, "create") != "opened") return ctx.tr(R.string.ex_fail, "create")
            Thread.sleep(1500)
            if (step(ctx, "create") != "submitted") return ctx.tr(R.string.ex_fail, "submit")
            var key = ""
            repeat(6) { if (key.isEmpty()) { Thread.sleep(1000); key = step(ctx, "read") } }
            step(ctx, "close")
            if (!key.startsWith("sk-") || !AiProviders.check(ctx, "exaone", key)) return ctx.tr(R.string.ex_fail, "read")
            AiProviders.setKey(ctx, "exaone", key)
            sp(ctx).edit().putLong("exaone_key_at", System.currentTimeMillis()).putBoolean("exaone_expired", false).apply()
            return ctx.tr(R.string.ex_renewed)
        } finally {
            if (opened) runCatching { Browser.tab("close") }
            active.set(false)
        }
    }
}
