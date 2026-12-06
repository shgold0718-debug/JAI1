package com.kekestudio.kimchi

import android.content.Context

/** 키·토큰·대화 기록. 기기 안에만 보관한다. */
object Prefs {
    private const val FILE = "kimchi_prefs"
    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun Context.s(k: String, d: String = "") = sp(this).getString(k, d) ?: d
    private fun Context.put(k: String, v: String) = sp(this).edit().putString(k, v).apply()

    /** 금고에서 읽기. 옛 평문 값이 남아 있으면 금고로 옮기고 평문은 지운다 */
    private fun Context.secret(k: String): String {
        val old = sp(this).getString(k, null)
        if (!old.isNullOrEmpty()) { SecureBox.put(this, k, old); sp(this).edit().remove(k).apply() }
        return SecureBox.get(this, k)
    }
    private fun Context.setSecret(k: String, v: String) { SecureBox.put(this, k, v); sp(this).edit().remove(k).apply() }

    /** 알아서 끝까지 모드 */
    var Context.autoMode: Boolean
        get() = sp(this).getBoolean("auto_mode", false)
        set(v) { sp(this).edit().putBoolean("auto_mode", v).apply() }

    /** 끝까지 모드 1회 결제 한도(원) */
    var Context.autoPayLimit: Int
        get() = sp(this).getInt("auto_pay_limit", 30000)
        set(v) { sp(this).edit().putInt("auto_pay_limit", v).apply() }

    /** 자동 업데이트 채널: GitHub 저장소(owner/name) · 직접 meta.json 주소(비우면 Releases 를 본다) · 토큰(비공개 저장소면 필요, 금고에 보관) */
    var Context.updateRepo: String get() = s("update_repo", "shgold0718-debug/JAI1"); set(v) = put("update_repo", v)
    var Context.updateMetaUrl: String get() = s("update_meta_url"); set(v) = put("update_meta_url", v)
    var Context.updateToken: String get() = secret("update_token"); set(v) = setSecret("update_token", v)

    /** 외부 크롬(Playwright MCP) 주소 · 열쇠(금고에 보관) */
    var Context.mcpUrl: String get() = s("mcp_url"); set(v) = put("mcp_url", v)
    var Context.mcpToken: String get() = secret("mcp_token"); set(v) = setSecret("mcp_token", v)

    var Context.appLock: Boolean
        get() = sp(this).getBoolean("app_lock", true)
        set(v) { sp(this).edit().putBoolean("app_lock", v).apply() }
    /** 목소리: 엔진 목소리 이름("" = 기본), 높낮이 스타일 */
    var Context.ttsVoice: String get() = s("tts_voice"); set(v) = put("tts_voice", v)
    var Context.ttsStyle: String get() = s("tts_style", "기본"); set(v) = put("tts_style", v)

    var Context.gptKey: String get() = secret("gpt_key"); set(v) = setSecret("gpt_key", v)
    var Context.gptModel: String get() = s("gpt_model", "gpt-6.1-terra"); set(v) = put("gpt_model", v)
    var Context.userName: String get() = s("user_name"); set(v) = put("user_name", v)
    /** 비서 이름(기본 "장씨"). 옛 기본값("김치"·"김치닷"·"JAI")으로 저장돼 있으면 새 기본 이름으로 보인다 */
    var Context.agentName: String
        get() = s("agent_name").let { if (it.isEmpty() || it in setOf("김치", "김치닷", "JAI")) tr(R.string.s_default_agent) else it }
        set(v) = put("agent_name", v)
    var Context.onboarded: Boolean
        get() = sp(this).getBoolean("onboarded", false)
        set(v) { sp(this).edit().putBoolean("onboarded", v).apply() }
    var Context.briefingOn: Boolean
        get() = sp(this).getBoolean("briefing_on", true)
        set(v) { sp(this).edit().putBoolean("briefing_on", v).apply() }
    var Context.briefingHour: Int
        get() = sp(this).getInt("briefing_hour", 8)
        set(v) { sp(this).edit().putInt("briefing_hour", v).apply() }

    // 대화·기억·할 일 (JSON 배열 문자열)
    var Context.chatJson: String get() = s("chat", "[]"); set(v) = put("chat", v)
    var Context.memoryJson: String get() = s("memory", "[]"); set(v) = put("memory", v)
    var Context.taskJson: String get() = s("tasks", "[]"); set(v) = put("tasks", v)

    // ---- ChatGPT 로그인(OAuth) ----
    val Context.oauthLoggedIn: Boolean
        get() = oauthAccessToken.isNotEmpty() && oauthRefreshToken.isNotEmpty()
    var Context.oauthAccessToken: String get() = secret("oa_access"); set(v) = setSecret("oa_access", v)
    var Context.oauthRefreshToken: String get() = secret("oa_refresh"); set(v) = setSecret("oa_refresh", v)
    var Context.oauthIdToken: String get() = secret("oa_id"); set(v) = setSecret("oa_id", v)
    var Context.oauthClientId: String get() = s("oa_client"); set(v) = put("oa_client", v)
    var Context.oauthHostId: String get() = s("oa_host"); set(v) = put("oa_host", v)
    var Context.oauthEmail: String get() = s("oa_email"); set(v) = put("oa_email", v)
    var Context.oauthExpiresAt: Long
        get() = sp(this).getLong("oa_exp", 0L)
        set(v) { sp(this).edit().putLong("oa_exp", v).apply() }

    fun Context.clearOAuth() {
        listOf("oa_access", "oa_refresh", "oa_id").forEach { SecureBox.put(this, it, "") }
        sp(this).edit().remove("oa_access").remove("oa_refresh").remove("oa_id")
            .remove("oa_client").remove("oa_exp").remove("oa_email").apply()
    }
}
