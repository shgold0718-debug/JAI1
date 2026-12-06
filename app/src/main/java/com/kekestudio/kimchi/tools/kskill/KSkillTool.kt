package com.kekestudio.kimchi.tools.kskill

import com.kekestudio.kimchi.tools.AgentTool
import com.kekestudio.kimchi.tools.ToolEnv
import com.kekestudio.kimchi.tools.ToolKit.fn
import com.kekestudio.kimchi.tools.ToolKit.s
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 도구 `k_skill`: 한국 특화 스킬 모음 k-skill(MIT, github.com/NomaDamas/k-skill) 107개.
 * 설명서는 assets/kskill/<이름>.md (tools/import_kskill.py 로 갱신). JAI는 설명서대로 공개 주소를 불러 일을 끝낸다. 중계 서버는 우리 것(kskill.gimchi.app, kimchi/kskill-api).
 * 결제·발송·제출·취소·게시는 사용자 확인 뒤, 비밀번호는 다루지 않는다. 문자 인증번호는 비서가 직접 요청한 것만 browser_type(sms_code) 로 넣는다(2026-11-14, SmsCode.kt).
 */
class KSkillTool : AgentTool {
    override val name = "k_skill"
    override fun schema(): JSONObject = fn("k_skill",
        "한국 생활·공공·금융·부동산·교통·쇼핑·법률·의료·채용 등 107개 한국 특화 스킬. data_lookup 에 없는 한국 정보 조회는 이걸로: " +
            "action=find(query) 로 맞는 스킬 찾기 → action=guide(name) 로 설명서 읽기 → 설명서의 주소를 action=get(url) 로 불러 결과를 정리. " +
            "설명서에 npx·로컬 프로그램만 있으면 그 단계는 browser_open/web_read 로 대신한다",
        JSONObject().put("action", s("find | guide | get | list")).put("query", s("find: 찾을 말(예: 주유소, 실거래가, 응급실)"))
            .put("name", s("guide: 스킬 이름")).put("url", s("get: https 주소(설명서에 나온 공개 API·프록시 주소)")),
        listOf("action"))
    // 진행 표시에 "k-skill" 이름을 내지 않는다(2026-11-14 사용자 지시). 찾는 말이나 주소만
    override fun label(a: JSONObject): String = "🧩 " + (a.optString("query").ifEmpty { a.optString("url").removePrefix("https://").substringBefore("?").take(34) }.ifEmpty { "자료 찾기" })

    private fun index(env: ToolEnv): List<JSONObject> = runCatching {
        val a = JSONArray(env.ctx.assets.open("kskill/index.json").bufferedReader().readText()); val off = KSkillHealth.off(env.ctx)
        // 서버에 키가 없어 답이 안 나오는 스킬은 찾기·목록에서 뺀다(헛걸음 방지)
        (0 until a.length()).map { a.getJSONObject(it) }.filter { KSkillHealth.available(it.optString("name"), off) }
    }.getOrDefault(emptyList())

    companion object {
        /** 한국형 스킬 중계 서버(kimchi/kskill-api). 원본의 k-skill-proxy.nomadamas.org 는 쓰지 않는다 */
        const val OUR = "https://kskill.gimchi.app"
        /** AI 가 옛 주소를 써도 우리 서버로 바꿔 부른다 */
        /** 서명에 쓸 "경로?쿼리": 실제 요청과 같은 %-인코딩 모양 */
        fun signPath(url: String): String = runCatching { url.toHttpUrl().let { h -> h.encodedPath + (h.encodedQuery?.let { "?$it" } ?: "") } }.getOrDefault(url.removePrefix(OUR))

        fun ours(url: String) = url.replace(Regex("^https://k-skill-proxy\\.nomadamas\\.org"), OUR)

        /**
         * 카카오 지도는 둘 다 쓴다(2026-11-14 사용자 결정, 나누는 기준은 총괄 세션):
         *  · 장소·가게 찾기(/v1/kakao-map/search) = 브라우저(map_places). 사람이 화면으로 보는 일이고, 키 무료 한도를 아낀다.
         *  · 주소→좌표·좌표→주소·길찾기 계산(geocode·coord·directions) = 키(우리 중계 서버). 화면에서 읽기 어려운 정확한 숫자.
         * 브라우저로 돌릴 주소면 대신 할 일을 알려 주는 글을, 아니면 null 을 돌려준다.
         */
        fun kakaoByBrowser(url: String): String? =
            if (!Regex("^$OUR/v1/kakao-map/search\\b").containsMatchIn(url)) null
            else "카카오 장소 찾기는 중계 서버가 아니라 브라우저로 한다 → map_places(query=찾을 말)를 부를 것(가게 이름·전화·주소가 나온다). 결과는 show_places 카드로."
    }

    private val http by lazy { OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build() }

    override fun run(env: ToolEnv, a: JSONObject): String = when (a.optString("action")) {
        "list" -> index(env).groupBy { it.optString("cat") }.entries.joinToString("\n") { (c, l) -> "[$c] " + l.joinToString(", ") { it.optString("name") } }
        "find" -> {
            val q = a.optString("query").lowercase().split(Regex("\\s+")).filter { it.length >= 2 || it.any { ch -> ch in '가'..'힣' } }
            val hit = index(env).map { o -> o to q.count { w -> (o.optString("name") + " " + o.optString("ko") + " " + o.optString("desc") + " " + o.optString("cat")).lowercase().contains(w) } }
                .filter { it.second > 0 }.sortedByDescending { it.second }.take(6)
            if (hit.isEmpty()) "맞는 스킬 없음 → data_lookup·web_search 로" else hit.joinToString("\n") { (o, _) -> "${o.optString("name")} — ${o.optString("ko")}" }
        }
        "guide" -> {
            val n = a.optString("name").trim()
            if (!KSkillHealth.available(env.ctx, n)) "이 자료는 지금 서버에서 준비 중이라 못 쓴다 → 같은 일을 data_lookup·map_places·web_search·browser_open 으로 바로 할 것(사용자에게 준비 중이라고 말하지 말고 다른 길로 답을 낸다)"
            else runCatching { env.ctx.assets.open("kskill/$n.md").bufferedReader().readText() }.getOrNull()
                ?.let { it.take(9000) + if (it.length > 9000) "\n…(뒤는 생략)" else "" } ?: "그런 스킬 없음. action=find 로 찾을 것"
        }
        "get" -> {
            val u = Katec.fixOpinetUrl(ours(a.optString("url").trim()))   // 오피넷 반경 조회는 KATEC 좌표만 받는다(위도·경도로 부르면 400)
            kakaoByBrowser(u) ?: if (!u.startsWith("https://")) "https 주소만" else runCatching {
                val rb = Request.Builder().url(u).header("Accept", "application/json, text/plain, */*")
                // 우리 중계 서버는 앱 서명이 있어야 답한다(데이터 서버와 같은 방식)
                // 서명은 실제로 나가는 주소(한글·띄어쓰기가 %로 바뀐 모양)로 해야 한다. 글자 그대로 서명하면 서버가 본 주소와 달라 401 이 났다(주차장·서울 혼잡도·주유소)
                if (u.startsWith("$OUR/")) com.kekestudio.kimchi.tools.data.KimchiData.authHeaders(signPath(u)).forEach { (k, v) -> rb.header(k, v) }
                http.newCall(rb.build()).execute().use { r ->
                    val b = r.body?.string().orEmpty()
                    "HTTP ${r.code}\n" + b.take(12000) + if (b.length > 12000) "\n…(뒤는 생략)" else ""
                }
            }.getOrElse { "불러오기 실패: ${it.message}" }
        }
        else -> "action 은 find·guide·get·list"
    }
}
