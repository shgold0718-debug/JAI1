package com.kekestudio.kimchi

import com.kekestudio.kimchi.tools.map.MealLookup
import android.content.Context
import com.kekestudio.kimchi.Prefs.gptKey
import com.kekestudio.kimchi.Prefs.gptModel
import com.kekestudio.kimchi.Prefs.oauthLoggedIn
import com.kekestudio.kimchi.Prefs.userName
import com.kekestudio.kimchi.Prefs.agentName
import com.kekestudio.kimchi.Prefs.autoMode
import com.kekestudio.kimchi.Prefs.mcpUrl
import com.kekestudio.kimchi.Prefs.mcpToken
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** 에이전트 한 턴의 결과: 최종 말 + 승인 카드 + 진행 기록 */
data class Reply(val say: String, val actions: JSONArray, val steps: List<String>, var replay: String = "")

/**
 * Codex 식 에이전트 루프.
 *  1) ChatGPT 로그인(Sign in with ChatGPT) 또는 API 키로 Responses API 호출
 *  2) 모델이 도구(function call)를 부르면 앱이 실행해 결과를 돌려준다
 *  3) 도구 호출이 없을 때까지 반복(최대 MAX_STEPS)
 * 밖으로 나가는 행동(문자·메일·일정)은 propose_action 으로 '승인 카드'만 만든다.
 * 카드는 사용자가 누를 때만 실행된다 — 몰래 문자를 보내지 않는다.
 */
class Agent(private val ctx: Context, private val store: Store) {

    companion object {
        const val MAX_STEPS = 30
        /** 사용자에게 보여 주고 끝내는 도구(카드·묻기). 이것만 부른 응답에 한 줄 말이 같이 있으면 거기서 끝낸다 */
        val FINISH = setOf("show_info", "show_places", "show_products", "show_map", "show_links", "show_videos", "show_mails", "show_reviews", "show_deliveries", "show_draft", "ask_choices", "propose_action")
        /** 화면을 직접 조작한 도구(이런 일을 해냈을 때만 '스킬로 저장'을 권한다) */
        val HANDS = setOf("browser_click", "browser_type", "naver_editor_write", "editor_insert", "bus_book", "train_open", "movie_book", "reserve_by_text")
        /** 진행 중 알림의 [그만]: 어느 화면에서 돌던 지금 단계가 끝나는 대로 멈춘다 */
        private val stopGeneration = java.util.concurrent.atomic.AtomicLong()
        private val startedAt = ThreadLocal<Long>()
        val stopAll get() = startedAt.get()?.let { it != stopGeneration.get() } ?: false
        fun stopRunning() { stopGeneration.incrementAndGet() }
        /** 새로 찾아보는 도구(시간이 많이 지나면 막는다). 누르기·입력 같은 조작은 막지 않는다 */
        val CALL_ASK = Regex("(에|한테|께|에게) ?전화(해서|해 ?줘|해 ?봐|걸어)|전화로 (물어|알아|예약)|대신 전화")
        val REORDER = Regex("다시 ?(주문|담아|사|시켜)|재주문|또 ?(주문|시켜)|지난번에? ?(산|시킨|주문한)|reorder|再次购买|再買", RegexOption.IGNORE_CASE)
        val CHEAPEST = Regex("いちばん安|一番安|最安値|比價|最低價|최저가|제일 ?싼|가장 ?싼|싼 ?(곳|데|거)|가격 ?비교|최저 ?가격|最低价|最便宜|比价|最安|lowest price|cheapest|compare prices", RegexOption.IGNORE_CASE)
        val CLAIM = Regex("(켜|꺼|맞춰|설정|예약|등록|저장|보내|담아|추가|바꿔|만들어|걸어|넣어|적어) ?(뒀|두었|놨|놓았|드렸|했|었)어요|(켰|껐|보냈|담았|넣었|저장했|등록했|예약했|설정했|추가했)어요|완료(했어요|됐어요)|\\b[Ss]aved\\b|I(.ve| have) (set|added|sent|scheduled|saved|booked|turned)|已(经|經)?(保存|儲存|记住|記住|设置|設定|添加|新增|发送|發送|预约|預約)|(记|記)住了|(保存|設定|登録|予約|追加|送信)しました|覚えま?した|覚えたよ")
        val MALL_SIDE = setOf("search_all_malls", "shop_profile", "taste_get", "memory_list", "memory_search", "contacts_search")
        val SEARCHY = setOf("web_search", "web_read", "search_all_malls", "compare_sellers", "browser_open")

        private val OPEN_Q = Regex("어디|어느|언제|몇|무엇|뭐|뭘|누구|어떤|어떻게|얼마")
        private val YES_NO = Regex("(까요|나요|래요|ㄹ까요|세요|가요|죠)\\?$")

        /**
         * 답 다듬기(AI 에게 시켜도 자주 어겨서 앱이 직접 한다).
         *  1) 카드가 있으면 말은 짧게: 출처 줄은 두고, 본문은 문장 단위로 110자까지만.
         *  2) "~할까요?"로 끝나는데 선택 카드가 없으면 [네 / 아니요] 카드를 붙인다(무엇·어디를 묻는 열린 질문은 그대로).
         */
        /** search_all_malls 결과로 앱이 직접 쓰는 한 줄 답. 카드가 없으면 null(AI 가 이어서 답한다) */
        fun bestLine(ctx: android.content.Context, result: String, cards: JSONArray): String? {
            val card = (0 until cards.length()).mapNotNull { cards.optJSONObject(it) }.lastOrNull { it.optString("type") == "products" } ?: return null
            val items = card.optJSONArray("items") ?: return null
            val best = (0 until items.length()).mapNotNull { items.optJSONObject(it) }.filter { it.optInt("price") > 0 }.minByOrNull { it.optInt("price") } ?: return null
            val miss = runCatching { JSONObject(result.substringBefore("\n→")).optJSONArray("못_본_곳") }.getOrNull()
            val m = (0 until (miss?.length() ?: 0)).map { miss!!.optString(it).substringBefore("(") }.filter { it.isNotBlank() }
            var line = ctx.tr(R.string.sam_best, best.optString("mall").ifBlank { best.optString("source") }, "%,d".format(best.optInt("price")))
            if (m.isNotEmpty()) line += "\n" + ctx.tr(R.string.sam_miss, m.joinToString(", "))
            return line
        }
        /** 상품을 읽고도 상품 카드 없이 끝났으면(엑사원이 show_products 를 건너뜀) 읽은 상품 앞 5개로 카드를 직접 붙인다 */
        fun autoProducts(cards: JSONArray, items: JSONArray?, places: JSONArray?, text: String): String {
            if (places != null && (0 until cards.length()).none { cards.optJSONObject(it)?.optString("type") in setOf("places", "map", "links") }) {
                val pick = com.kekestudio.kimchi.tools.map.PlaceResults.destinations(text, places)
                if (pick.isNotEmpty()) cards.put(JSONObject().put("type", "places").put("title", "").put("items", JSONArray(pick.map { JSONObject(it.toString()) })))
            }
            if (items == null || items.length() == 0) return text
            for (i in 0 until cards.length()) if (cards.optJSONObject(i)?.optString("type") == "products") return text
            val top = JSONArray()
            for (i in 0 until items.length()) { val p = items.optJSONObject(i) ?: continue
                if (p.optBoolean("ad") || p.optString("title").isBlank()) continue
                if (p.optString("source").isBlank() && p.has("mall")) p.put("source", p.optString("mall"))
                runCatching { ProductImages.fill(p) }; top.put(p); if (top.length() >= 5) break }
            if (top.length() == 0) return text
            cards.put(JSONObject().put("type", "products").put("title", "").put("items", top))
            return text
        }
        fun polish(text: String, cards: JSONArray): String {
            // 안쪽 이름(k-skill·도구 이름)이 답에 새어 나오면 지운다(2026-11-14 사용자 지시: 화면에 k-skill 표시 금지)
            // 지난 대화의 카드 표시를 흉내 낸 글("[카드] choices", "[보여 준 … 카드]")은 지운다(엑사원이 카드 대신 글로 쓰던 것, 2026-11-16)
            var t0 = text.replace(Regex("\\[(카드|보여 준[^\\]]*카드)\\][^\\n]*"), "").replace(Regex("\\(이전에 [^)]*카드를 보여 줬음[^)]*\\)"), "").trim()
            var t = t0.replace(Regex("(?i)\\s*\\(?k[-_ ]?skill(s|[-_ ]?proxy)?\\)?(\\s*(스킬|도구|설명서))?(으로|로|를|을|은|는|의|에서)?"), "").replace(Regex("[ \\t]{2,}"), " ").trim()
            val types = (0 until cards.length()).map { cards.optJSONObject(it)?.optString("type").orEmpty() }
            if (types.isNotEmpty() && "places" !in types && "map" !in types) {
                val lines = t.lines(); val src = lines.filter { it.trim().startsWith("출처") }
                val body = lines.filter { !it.trim().startsWith("출처") }.joinToString(" ").replace(Regex("\\s+"), " ").trim()
                if (body.length > 110) {
                    val sb = StringBuilder()
                    for (sen in Regex("[^.!?…]+[.!?…]*\\s*").findAll(body).map { it.value }) {
                        if (sb.isNotEmpty() && sb.length + sen.trimEnd().length > 110) break
                        sb.append(sen)
                    }
                    val cut = sb.toString().trim().let { if (it.length > 118) it.take(115).trimEnd() + "…" else it }
                    t = (listOf(cut) + src).joinToString("\n")
                }
            }
            val last = t.lines().lastOrNull { it.isNotBlank() && !it.trim().startsWith("출처") }?.trim().orEmpty()
            val q = Regex("[^.!…\\n]*\\?$").find(last)?.value?.trim().orEmpty()
            if (q.isNotEmpty() && "choices" !in types && "places" !in types && YES_NO.containsMatchIn(q) && !OPEN_Q.containsMatchIn(q))
                cards.put(JSONObject().put("type", "choices").put("question", q.take(60)).put("options", JSONArray().put("네").put("아니요")).put("recommend", -1))
            return t
        }

        /** 결과의 값(가격·날짜·시세)을 중간에 보여 줘도 되는 도구 */
        val VALUE_TOOLS = setOf("search_all_malls", "compare_sellers", "data_lookup", "map_places", "lunar_to_solar", "price_watch", "bills_subs", "spending", "medical_find")

        /** 도구 결과에서 화면에 보여 줄 한 줄: 페이지 제목, 없으면 값이 든 짧은 줄. AI 에게 하는 지시문·오류는 보여 주지 않는다 */
        fun found(name: String, r: String): String {
            if (r.isBlank() || r.startsWith("오류") || r.startsWith("(")) return ""
            val lines = r.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(40).toList()
            lines.firstOrNull { it.startsWith("제목:") }?.removePrefix("제목:")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.take(40) }
            if (name !in VALUE_TOOLS) return ""   // 부탁과 상관없는 값(내 취향·기억)은 보여 주지 않는다
            val ok = lines.filter { !it.startsWith("URL:") && !it.startsWith("---") && !it.contains("할 것") && !it.contains("사용자에게") && it.length <= 60 }
            return (ok.firstOrNull { Regex("\\d.*(원|:)|(원|:).*\\d").containsMatchIn(it) } ?: ok.firstOrNull { Regex("\\d").containsMatchIn(it) } ?: "").take(40)
        }
    }

    private val http = OkHttpClient.Builder().callTimeout(180, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
    private val json = "application/json".toMediaType()
    private val env = com.kekestudio.kimchi.tools.ToolEnv(ctx, store)

    /** 스토어(Google Play)판: 빠진 도구와 문자 처리 방식 */
    private val STORE_NOTE = if (!BuildConfig.STORE) "" else "\n\n[이 버전] video_download 도구는 없다. ${if (BuildConfig.SMS_NEEDS_ASSISTANT) "문자 읽기·보내기는 JAI가 기본 디지털 어시스턴트 앱으로 지정돼 있을 때만 된다. " else ""}남의 유튜브 영상은 받지 않고 youtube_transcript 요약이나 유튜브 앱 보기를 제안한다."

    /** 해줘 리스트에서 시작한 부탁이면 그 스킬 절차(이번 부탁 한 번만) */
    @Volatile var skill: String? = null
    /** 사용자가 '그만'을 누름: 지금 단계가 끝나는 대로 멈춘다(새 도구·새 AI 호출을 하지 않는다) */
    @Volatile var cancel = false
    /** 방금 끝낸 일에서 쓴 도구 이름들(스킬 저장을 권할지 가릴 때 쓴다) */
    @Volatile var lastTools: List<String> = emptyList()
    /** 이번 부탁에 AI 에 보낼 도구(부탁 글로 고른 것). null 이면 전부 */
    @Volatile private var toolPick: Set<String>? = null
    /** 이번 부탁에 지시문에 넣을 서비스 안내(부탁 글·지금 주소로 고른 것). null 이면 전부 */
    @Volatile private var guidePick: Set<com.kekestudio.kimchi.services.ServiceGuide>? = null
    /** 이번 부탁 글(최근 사용자 말 세 개): 맞는 내 스킬을 고를 때 쓴다 */
    @Volatile private var askText = ""
    @Volatile private var hereNote = ""
    @Volatile private var setupNote = ""
    private val NEAR = Regex("근처|주변|가까운|이 근방|여기서|내 위치|동네")
    /** 일하는 중에 찾은 것 한 줄(페이지 제목·값)과 지금까지 만든 카드를 화면에 바로 알려 준다 */
    @Volatile var onFound: ((String) -> Unit)? = null
    @Volatile var onCards: ((JSONArray) -> Unit)? = null

    private fun instructions(): String = baseInstructions() + (skill?.let { "\n" + it } ?: "")

    /** 지시문은 AgentPrompt 에서: 핵심 + 이번에 고른 도구의 분야 블록 + 맞는 서비스 안내·내 스킬 */
    private fun baseInstructions(): String =
        AgentPrompt.build(ctx, toolPick, com.kekestudio.kimchi.services.ServiceRegistry.text(guidePick)) +
            STORE_NOTE + setupNote + Capability.prompt(ctx) + WritingStyle.prompt(ctx) + com.kekestudio.kimchi.friends.Skills.prompt(ctx, askText) + hereNote

    /** history: 앞선 대화(user/assistant 텍스트). onStep: 진행 표시용 */
    fun run(history: List<Msg>, onStep: (String) -> Unit): Reply {
        // 좋아하는 가수를 말했으면 묻지 않고 취향에 저장(폰 안에만)
        runCatching { com.kekestudio.kimchi.tools.idol.IdolFans.notice(ctx, history.lastOrNull { it.role == "user" }?.text) }
        startedAt.set(stopGeneration.get())
        env.shopping = ShopDecision.fromMessages(history)
        env.guard.userText = history.lastOrNull { it.role == "user" }?.text.orEmpty()
        val own = if (CommandSession.bound == null) CommandSession { cancel || stopAll } else null
        var result: Reply? = null
        try {
            val work = { localizeReply(runInner(history, onStep)) }
            return (own?.run(work) ?: work()).also { result = it }
        } finally {
            val replay = runCatching { Recorder.end(ctx) }.getOrDefault("")
            result?.replay = replay
            com.kekestudio.kimchi.phone.Vision.clear()
            startedAt.remove()
            own?.release()
            skill = null
            env.shopping = null
        }
    }

    private fun localizeReply(reply: Reply): Reply {
        if (Lang.isKo(ctx) || !Lang.needsTranslation(reply.say, Lang.code(ctx))) return reply
        val instruction = "Translate this assistant reply into " + Lang.aiName(ctx) +
            ". Return only the translation. Keep names, addresses, quoted Korean messages, amounts, dates and URLs exactly as given. Do not add facts or perform actions."
        val input = JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray().put(
            JSONObject().put("type", "input_text").put("text", reply.say))))
        val translated = runCatching { text(instruction, input) }.getOrNull()?.trim()
        return if (translated.isNullOrEmpty() || Lang.needsTranslation(translated, Lang.code(ctx))) reply else reply.copy(say = translated)
    }

    internal var attachments: List<com.kekestudio.kimchi.phone.Att>? = null

    private fun runInner(history: List<Msg>, onStep: (String) -> Unit): Reply {
        if (!Browser.headless && Browser.web != null && Lang.isKo(ctx)) {
            val request = history.lastOrNull()?.takeIf { it.role == "user" }
            val ask = request?.text.orEmpty()
            if (GasNearby.wants(ask)) {
                lastTools = listOf("k_skill")
                GasNearby.run(env, ask, onStep)?.let { return it }
            }
            if (MealLookup.choosing(ask)) {
                val card = JSONObject().put("type", "choices").put("question", "어떤 음식을 찾을까요?")
                    .put("options", JSONArray(MealLookup.cuisines))
                return Reply("종류를 고르면 가까운 식당을 찾아볼게요.", JSONArray().put(card), emptyList())
            }
            MealLookup.request(ask, history.dropLast(1))?.let { meal ->
                val area = meal.area.ifBlank {
                    Device.locationOrAsk(ctx)?.let { (lat, lon) ->
                        com.kekestudio.kimchi.tools.data.PublicKr.region(ctx, lat, lon)?.second
                    }.orEmpty()
                }
                if (area.isBlank()) return Reply("어느 동네에서 ${meal.cuisine} 식당을 찾을까요?", JSONArray(), emptyList())
                val query = "$area ${meal.cuisine} 맛집"
                val step = "$query 지도 검색"
                lastTools = listOf("map_places")
                onStep(step)
                val args = JSONObject().put("query", query)
                com.kekestudio.kimchi.tools.ToolRegistry.run(env, "map_places", args)
                val items = JSONArray()
                for (i in 0 until minOf(5, env.places.length())) items.put(env.places.getJSONObject(i))
                if (items.length() == 0) {
                    // 못 찾았다고 지도 링크로 넘기지 않는다: 동네를 바꿔 다시 찾을지 묻는다
                    val again = JSONObject().put("type", "choices").put("question", "다시 찾아볼까요?").put("options", JSONArray().put("$area 근처 식당 아무거나 찾아줘").put("괜찮아")).put("recommend", 0)
                    return Reply("지도에서 $area ${meal.cuisine} 식당을 찾지 못했어요. 범위를 넓혀 다시 찾아볼까요?", JSONArray().put(again), listOf(step))
                }
                val card = JSONObject().put("type", "places").put("title", query).put("items", items)
                return Reply("지도에서 찾은 ${area} 식당 ${items.length()}곳이에요.", JSONArray().put(card), listOf(step))
            }
        BookingModeDesk.parse(request?.text.orEmpty(), Shop.on(ctx))?.let { ask ->
            lastTools = emptyList()
            return BookingModeDesk.run(ctx, ask, onStep)
        }
        AiCallDesk.parse(request?.text.orEmpty())?.let { ask ->
            lastTools = emptyList()
            return AiCallDesk.run(ctx, ask, onStep)
        }
        WifiDesk.parse(request?.text.orEmpty())?.let { ask ->
            lastTools = emptyList()
            return WifiDesk.run(ctx, ask, onStep)
        }
            OrderHistory.parse(request?.text.orEmpty())?.let { market ->
            lastTools = emptyList()
            CommandSession.requirePhone()
            return OrderHistory.run(market, onStep) { cancel || stopAll }
        }
        OrderCancel.parse(request?.text.orEmpty())?.let { ask ->
                lastTools = emptyList()
                CommandSession.requirePhone()
                return OrderCancel.run(request?.text.orEmpty(), ask, onStep) { cancel || stopAll }
            }
            MarketPurchase.parse(request?.text.orEmpty())?.let { search ->
                val query = search.product
                val name = "search_all_malls"
                val args = JSONObject().put("query", query).put("purchase", true).put("malls", JSONArray(search.stores))
                val step = "여러 마켓에서 ${query} 상품 비교"
                onStep(step)
                lastTools = listOf(name)
                com.kekestudio.kimchi.tools.ToolRegistry.run(env, name, args)
                val card = env.cards.optJSONObject(0)
                val offers = card?.takeIf { it.optString("type") == "products" }?.optJSONArray("items") ?: JSONArray()
                val stores = (0 until offers.length()).map { offers.getJSONObject(it).optString("source") }.distinct()
                val say = if (stores.isEmpty()) "구매 가능한 상품을 확인하지 못했어요."
                    else if ((0 until offers.length()).any { offers.getJSONObject(it).optBoolean("comparisonOnly") })
                        "${stores.joinToString("·")}에서 ${offers.length()}개를 찾았어요. 네이버 최저가는 판매처별 배송비를 확인해 주세요."
                    else "${stores.joinToString("·")}에서 ${offers.length()}개를 찾았어요. 주문할 상품을 골라 주세요."
                return Reply(say, env.cards, listOf(step))
            }
            CoupangQuickBuy.query(request?.text.orEmpty())?.let { query ->
                lastTools = emptyList()
                CommandSession.requirePhone()
                return CoupangQuickBuy.run(query, onStep) { cancel || stopAll }
            }
        }
        val input = JSONArray()
        val recent = history.takeLast(20)
        // 한국어가 아니면 이번 부탁 끝에 답 언어를 한 번 더 못박는다(엑사원이 한국어·다른 언어를 섞어 답했다, 2026-11-18 전수 시험)
        val langTail = if (Lang.isKo(ctx)) "" else "\n[Reply ONLY in ${Lang.aiName(ctx)} — every sentence, card title and button. Keep Korean only for names/addresses/original text to send.]"
        recent.forEachIndexed { idx, it ->
            val type = if (it.role == "user") "input_text" else "output_text"
            // 카드(상품·결과·메일·리뷰) 내용도 번호와 주소째 넘겨서 "1번"을 알아듣게 한다
            val cardText = cardsText(it.actions)
            val body = listOf(it.text, cardText).filter { s -> s.isNotBlank() }.joinToString("\n") + (if (idx == recent.lastIndex && it.role == "user") langTail else "")
            if (body.isNotBlank()) input.put(JSONObject().put("role", it.role)
                .put("content", JSONArray().put(JSONObject().put("type", type).put("text", body))))
        }
        // 📎 새로 붙인 사진·영상은 이번 부탁과 함께 AI 가 보게 한다(phone/Vision)
        com.kekestudio.kimchi.phone.Vision.queueFreshAttachments(ctx, attachments ?: com.kekestudio.kimchi.phone.Attachments.takeFresh(ctx)).takeIf { it.isNotEmpty() }?.let { input.put(JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("type", "input_text").put("text", it)))) }
        com.kekestudio.kimchi.phone.Vision.drain()?.let { input.put(it) }
        env.cards = JSONArray()
        env.places = JSONArray()
        env.placeResults = com.kekestudio.kimchi.tools.map.PlaceResults()
        // 부탁에 맞는 도구만 보낸다: 최근 사용자 말 세 개 + 스킬 절차 글로 고른다(끝까지 모드는 전부)
        askText = history.filter { it.role == "user" }.takeLast(3).joinToString("\n") { it.text }
        // "근처·주변" 부탁은 위치를 미리 넣어 준다(where_am_i 를 부르느라 AI 를 한 번 더 도는 3초를 줄인다). 위치가 꺼져 있거나 모르면 넣지 않는다
        hereNote = if (NEAR.containsMatchIn(history.lastOrNull { it.role == "user" }?.text.orEmpty()))
            runCatching { Device.locationOrAsk(ctx); Device.hereQuick(ctx) }.getOrNull()?.let { "\n\n[지금 위치] $it — 근처·주변을 찾을 때 where_am_i 를 다시 부르지 말고 이 위치를 쓸 것" }.orEmpty() else ""
        toolPick = if (ctx.autoMode) null else com.kekestudio.kimchi.tools.ToolRouter.pick(askText, skill.orEmpty(), com.kekestudio.kimchi.tools.ToolRegistry.names)
        // 처음 설정 안내 중이면 설정 도구(phone_more)와 고르기 카드는 늘 있게
        setupNote = SetupGuide.prompt(ctx)
        if (setupNote.isNotEmpty()) toolPick = toolPick?.plus(setOf("phone_more", "ask_choices"))
        // 서비스 안내도 맞는 것만: 부탁 글·스킬 절차의 낱말과 지금 브라우저 주소로 고른다(끝까지 모드는 전부). 일하는 동안은 바꾸지 않는다
        guidePick = if (ctx.autoMode) null else runCatching { com.kekestudio.kimchi.services.ServiceRegistry.pick(askText + "\n" + skill.orEmpty(), if (CommandSession.onPhone) Browser.currentUrl() else "") }.getOrNull()
        val guideSent = HashSet<com.kekestudio.kimchi.services.ServiceGuide>()   // 사이트를 열었을 때 결과에 붙여 준 안내
        // 최저가·가격 비교는 한 도구로 바로(엑사원이 검색·다나와·판매처를 차례로 돌며 2~4분 걸렸다, 2026-11-16)
        if (toolPick != null && !ExecutionRequest.matches(askText) && CHEAPEST.containsMatchIn(askText) && !Regex("담아|장바구니|주문|결제|알려 ?줘.*(떨어|내려)|되면").containsMatchIn(askText))
            toolPick = setOf("search_all_malls", "shop_profile", "taste_get", "ask_choices", "show_products", com.kekestudio.kimchi.tools.ToolRouter.MORE)
        // "OO에 전화해서 물어봐"는 찾기 → 전화 카드만(엑사원이 지난 통화 결과를 먼저 보고, 건 뒤에도 옛 실패 기록을 읽어 4분 걸렸다, 2026-11-16)
        if (toolPick != null && CALL_ASK.containsMatchIn(askText))
            toolPick = setOf("map_places", "ai_call_now", "contacts_search", "web_search", "ask_choices", "propose_action", com.kekestudio.kimchi.tools.ToolRouter.MORE)
        // 다시 주문은 정해진 순서로(엑사원이 연결 카드·스크롤·마이쿠팡 누르기를 돌며 2~3분 걸렸다, 2026-11-16)
        if (toolPick != null && REORDER.containsMatchIn(askText))
            toolPick = setOf("browser_open", "delivery_orders", "browser_click", "browser_read", "browser_products", "search_all_malls", "show_products", "ask_choices", "site_connect", com.kekestudio.kimchi.tools.ToolRouter.MORE)
        val latestAsk = history.lastOrNull { it.role == "user" }?.text.orEmpty()
        val executing = ExecutionRequest.matches(latestAsk.substringBefore("\n- "))
        if (Regex("스마트스토어|스스(?:에서|\\s|$)|네이버페이|주문.{0,16}취소|취소.{0,16}주문").containsMatchIn(latestAsk)) {
            toolPick = toolPick?.plus(setOf("browser_open", "browser_read", "browser_click", "browser_products",
                "show_products", "delivery_orders", "ask_user_help"))
            hereNote += "\n[주문 관리] 취소 요청은 판매처 구매 내역에서 해당 주문 상세를 연다. 대상이 여럿이면 선택을 받는다. 앱 확인창으로 한 번만 제출하고 결과를 확인한다."
        }
        if (executing) {
            hereNote += "\n[실행 요청] 검색 결과는 중간 단계다. 요청한 동작을 수행한 뒤 파일, 저장 기록, 상대 회신 또는 주문 확인 화면으로 결과를 검증한다. " +
                "최종 승인이나 실제 인증이 필요할 때만 해당 단계와 버튼을 보여 준다. 발송·결제 결과가 불분명하면 중복 실행하지 말고 내역만 확인한다."
        }
        if (Regex("정부\\s*24|gov\\s*24", RegexOption.IGNORE_CASE).containsMatchIn(latestAsk)) {
            toolPick = toolPick?.plus("gov24")
            hereNote += "\n[정부24] 민원 안내 요청은 gov24(action=find)로 실제 공식 안내를 읽는다. 카드가 이미 있으면 다시 만들지 말고 앱 언어로 한 줄만 설명한다. '신청 화면까지 진행해줘'는 gov24(action=apply)."
        }
        if (Regex("크림|\\bKREAM\\b", RegexOption.IGNORE_CASE).containsMatchIn(latestAsk) &&
            Regex("가격|시세|상품|덩크|운동화|스니커|price", RegexOption.IGNORE_CASE).containsMatchIn(latestAsk)) {
            hereNote += "\n[KREAM] 상품 검색은 kream.co.kr/search?keyword=검색어 에서 browser_products 로 이름·가격·사진·주소를 실제로 읽고 show_products 카드를 낸다. 다른 몰 가격을 대신 쓰지 않는다."
        }
        val currentMedical = !executing && com.kekestudio.kimchi.tools.medical.Medical.currentLookup(history.lastOrNull { it.role == "user" }?.text.orEmpty())
        val nearbyMap = !executing && com.kekestudio.kimchi.tools.map.MapPlacesTool.isSimpleNearbyMap(latestAsk)
        if (nearbyMap) {
            toolPick = setOf("map_places", "ask_choices")
            hereNote += "\n[지도 요청] 위치와 업종을 국내 지도 검색어로 옮겨 map_places로 찾는다. 목록은 앱이 지도에 표시한다."
        }
        if (Regex("pdf|docx|xlsx|pptx|powerpoint|spreadsheet|excel|word document|피디에프|워드|엑셀|파워포인트|발표 자료|슬라이드", RegexOption.IGNORE_CASE).containsMatchIn(latestAsk)) {
            toolPick = toolPick?.plus("make_report")
            hereNote += "\n[문서 파일] When asked to create, export or attach a PDF, Word, Excel or PowerPoint file, call make_report with format pdf/docx/xlsx/pptx and the finished content. For existing files use reading tools."
        }
        if (currentMedical) toolPick = setOf("medical_find", "where_am_i", "ask_choices")
        android.util.Log.i("KB", "tools picked ${toolPick?.size ?: -1}")
        android.util.Log.i("KB", "guides picked ${guidePick?.size ?: -1}/${com.kekestudio.kimchi.services.ServiceRegistry.all.size} ${guidePick?.joinToString(",") { it.title }.orEmpty()}")
        if (BuildConfig.DEBUG) runCatching { android.util.Log.i("KB", "prompt ${instructions().length}") }
        env.onFound = { f -> onFound?.invoke(f) }
        Recorder.begin()
        val steps = mutableListOf<String>(); val used = ArrayList<String>(); lastTools = used
        com.kekestudio.kimchi.tools.shop.SearchAllMallsTool.explicitPriceQuery(latestAsk)?.takeUnless { executing }?.let { (mall, product) ->
            val args = JSONObject().put("malls", JSONArray().put(mall)).put("query", product)
            val name = "search_all_malls"
            val label = com.kekestudio.kimchi.tools.ToolRegistry.label(name, args)
            steps.add(label); onStep(label); used.add(name)
            val result = runCatching { com.kekestudio.kimchi.tools.ToolRegistry.run(env, name, args) }.getOrDefault("")
            val line = bestLine(ctx, result, env.cards) ?: ctx.tr(R.string.mall_price_unavailable, mall)
            onCards?.invoke(JSONArray(env.cards.toString()))
            return Reply(line, env.cards, steps)
        }
        // 몰과 첫 상품이 지정됐으면 실제 검색 결과에서 상품 상세를 연 뒤 옵션 선택을 이어 간다.
        val fashionCart = com.kekestudio.kimchi.tools.shop.SearchAllMallsTool.firstCartQuery(latestAsk)
        if (fashionCart != null) {
            val (mall, query) = fashionCart
            toolPick = setOf("browser_open", "browser_read", "browser_click", "browser_scroll", "browser_back",
                "browser_products", "ask_choices", "ask_user_help", "show_links")
            hereNote += "\n[장바구니] 요청한 몰에서 옵션을 선택하고 장바구니에 담기까지만 진행한다. " +
                "결제·주문 확정은 누르지 않는다. 추가 성공 안내나 장바구니의 일치하는 상품·옵션을 확인해야 완료라고 답한다. " +
                "로그인이나 앱 전용 화면이면 해당 단계와 실제 상품 링크를 알린다."
            fun runStep(name: String, args: JSONObject): String {
                val label = com.kekestudio.kimchi.tools.ToolRegistry.label(name, args)
                steps.add(label); onStep(label); used.add(name)
                return com.kekestudio.kimchi.tools.ToolRegistry.run(env, name, args)
            }
            runCatching {
                runStep("search_all_malls", JSONObject().put("query", query).put("malls", JSONArray().put(mall)))
                val products = (0 until env.cards.length()).mapNotNull { env.cards.optJSONObject(it) }
                    .lastOrNull { it.optString("type") == "products" }?.optJSONArray("items")
                val first = products?.optJSONObject(0)
                val url = first?.optString("url").orEmpty()
                if (com.kekestudio.kimchi.tools.shop.SearchAllMallsTool.isFashionProduct(mall, url) && !cancel && !stopAll) {
                    onCards?.invoke(JSONArray(env.cards.toString()))
                    val args = JSONObject().put("url", url)
                    val page = runStep("browser_open", args)
                    val callId = "cart_" + java.util.UUID.randomUUID().toString()
                    input.put(JSONObject().put("type", "function_call").put("name", "browser_open").put("arguments", args.toString()).put("call_id", callId))
                    input.put(JSONObject().put("type", "function_call_output").put("call_id", callId).put("output", page))
                }
            }
        }
        // 다시 주문(쿠팡): 주문목록은 앱이 먼저 열어 읽어 둔다 — AI 를 두 번 덜 부른다
        if (fashionCart == null && toolPick != null && REORDER.containsMatchIn(latestAsk) && !Regex("네이버|11번가|G마켓|지마켓|알리|테무|컬리|올리브영|다이소").containsMatchIn(askText)) runCatching {
            val lab = com.kekestudio.kimchi.tools.ToolRegistry.label("delivery_orders", JSONObject()); steps.add(lab); onStep(lab); used.add("delivery_orders")
            CommandSession.requirePhone()
            Browser.open("https://mc.coupang.com/ssr/mobile/order/list")
            val r = com.kekestudio.kimchi.tools.ToolRegistry.run(env, "delivery_orders", JSONObject())
            input.put(JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("type", "input_text")
                .put("text", "[앱이 미리 열어 읽은 쿠팡 주문목록 — browser_open·delivery_orders 를 다시 부르지 말 것]\n" + r.take(3000)))))
        }
        // 시간 제한: 오래 찾기만 하면 사용자는 멈춘 줄 안다. 60초에 "찾은 것으로 답하라", 150초부터 새로 찾기 막기, 210초에 그대로 마무리(끝까지 모드는 3배)
        val t0 = System.currentTimeMillis(); val k = if (ctx.autoMode) 3 else 1
        // 시간이 다 돼도 일이 나아가고 있으면 알아서 두 번까지 더 준다(막힌 방법을 되풀이하는 중이면 안 준다). 그래도 못 끝내면 '이어서 할까요?'로 묻는다(2026-12-04 사용자 지시)
        var limit = 210L * k; var extended = 0
        var nudged = false; var shownCards = 0
        var claimRetried = false
        var promptedExecution = false
        fun stillLooking() = executing && used.all(ExecutionRequest::isLookup)
        val partial = "요청한 작업의 실행 결과를 아직 확인하지 못했어요."

        var mallsResult: String? = null   // 이번 턴 search_all_malls 결과(앱이 한 줄 답을 쓸 때)
        var readItems: JSONArray? = null   // 마지막으로 읽은 상품(browser_products·search_all_malls)
        var placesRead: JSONArray? = null             // 이번 부탁에서 map_places 로 장소를 찾았는지
        val repeats = RepeatGuard()
        val h0 = Browser.holdTotal   // 사용자가 조작을 가져간 시간은 시간 제한에서 뺀다
        fun sec() = (System.currentTimeMillis() - t0 - (Browser.holdTotal - h0)) * TestFlags.timeDiv / 1000
        try {
            repeat(if (ctx.autoMode) MAX_STEPS * 2 else MAX_STEPS) {
                if (cancel || stopAll) return Reply("그만했어요.", env.cards, steps)
                if (sec() > limit && extended < 2 && repeats.takeHits() == 0) {
                    extended++; limit += 210L * k; onStep(ctx.tr(R.string.agent_time_more))
                }
                if (sec() > limit) {
                    // 멈췄다는 것을 바로 알린다. 마무리 한 줄은 40초만 기다린다(예전엔 안내 없이 최대 3분을 더 기다렸다, 2026-12-02 사용자 제보)
                    onStep(ctx.tr(R.string.agent_time_up))
                    val say = if (stillLooking()) partial else wrapUp(instructions() + "\n\n시간이 다 됐다. 도구 없이, 지금까지 찾은 것만으로 한두 줄로 답하라. 못 찾은 것은 못 찾았다고 말하라. 개수·시각 같은 숫자는 도구 결과에 그대로 있는 것만 쓰고 지어내지 말 것.", input)
                    // 시간 때문에 멈춘 일은 한 번 눌러 이어 가게 한다(2026-12-04 사용자 제보: 복잡한 일을 시키면 시간 제한으로 못 했다고만 함)
                    val reply = polish(autoProducts(env.cards, readItems, placesRead, say.ifBlank { "시간이 오래 걸려 여기까지만 했어요." }), env.cards)
                    if (!hasChoices(env.cards)) env.cards.put(JSONObject().put("type", "choices").put("question", "이어서 할까요?").put("options", JSONArray().put("이어서 해 줘").put("그만")).put("recommend", 0))
                    return Reply(reply, env.cards, steps)
                }
                shrink(input)
                val out = try { call(input) } catch (e: java.io.InterruptedIOException) { shrink(input, keep = 1, max = 300); call(input) }
                val calls = mutableListOf<JSONObject>()
                val text = StringBuilder()
                for (i in 0 until out.length()) {
                    val item = out.getJSONObject(i)
                    when (item.optString("type")) {
                        "function_call" -> { calls.add(item); input.put(item) }
                        "message" -> {
                            val c = item.optJSONArray("content") ?: JSONArray()
                            for (k in 0 until c.length()) text.append(c.getJSONObject(k).optString("text"))
                            input.put(item)
                        }
                        // reasoning 등 다른 항목은 store=false 라 되돌려 보내지 않는다
                    }
                }
                // 도구를 하나도 안 부르고 '켜 뒀어요·예약했어요·보냈어요'처럼 해냈다고 말하면 한 번 되돌려 실제로 하게 한다
                // (2026-11-16 시험: 엑사원이 응답원 모드를 안 켜고 "켜 뒀어요"라고 답함 — 피클도 거짓 완료 보고로 지적받았다)
                if (calls.isEmpty() && used.isEmpty() && !claimRetried && CLAIM.containsMatchIn(text)) {
                    claimRetried = true; android.util.Log.i("KB", "false claim retry: ${text.take(60)}")
                    input.put(JSONObject().put("role", "assistant").put("content", JSONArray().put(JSONObject().put("type", "output_text").put("text", text.toString()))))
                    input.put(JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("type", "input_text").put("text", "[앱 확인] 방금 도구를 하나도 부르지 않고 해냈다고 말했다. 실제로 하려면 지금 알맞은 도구를 불러라. 할 수 없는 일이면 '못 했어요'라고 정직하게 말해라."))))
                    return@repeat
                }
                if (calls.isEmpty() && stillLooking()) {
                    if (promptedExecution) {
                        // 정직하게 "못 했어요·골라 주세요"라고 한 답은 그대로 보여 준다. 해냈다는 말만 막는다
                        val honest = text.toString().trim().takeIf { it.isNotBlank() && !CLAIM.containsMatchIn(it) }
                        return Reply(honest?.let { polish(it, env.cards) } ?: partial, env.cards, steps)
                    }
                    promptedExecution = true
                    toolPick = null
                    input.put(JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("type", "input_text")
                        .put("text", "[앱 검수] 아직 조회만 했다. 현재 결과에서 실제 요청을 수행하라. 필요한 선택이나 권한이 있으면 선택·승인 카드로 넘긴다. 실행 결과가 없으면 완료라고 쓰지 않는다."))))
                    return@repeat
                }
                if (calls.isEmpty() && currentMedical && env.cards.length() == 0)
                    return Reply(ctx.tr(R.string.medical_no_verified), env.cards, steps)
                if (calls.isEmpty() && claimRetried && used.isEmpty() && CLAIM.containsMatchIn(text))
                    return Reply(ctx.tr(R.string.action_unverified), env.cards, steps)
                if (calls.isEmpty()) return Reply(polish(autoProducts(env.cards, readItems, placesRead, text.toString().trim()), env.cards), env.cards, steps)
                for (fc in calls) {
                    if (cancel || stopAll) return Reply("그만했어요.", env.cards, steps)
                    val name = fc.optString("name")
                    val args = runCatching { JSONObject(fc.optString("arguments", "{}")) }.getOrElse { JSONObject() }
                    if (name == com.kekestudio.kimchi.tools.ToolRouter.MORE) {   // 고른 것에 없는 도구가 필요하다 → 다음부터 전부 연다
                        toolPick = null; guidePick = null
                        input.put(JSONObject().put("type", "function_call_output").put("call_id", fc.optString("call_id")).put("output", "전체 도구를 열었음. 이제 필요한 도구를 바로 쓸 것"))
                        continue
                    }
                    if (currentMedical && name == "medical_find") args.put("open_only", true)
                    val label = com.kekestudio.kimchi.tools.ToolRegistry.label(name, args)
                    steps.add(label); onStep(label); used.add(name)
                    val dry = TestFlags.dry || (BuildConfig.DEBUG && ctx.getSharedPreferences("kimchi_prefs", android.content.Context.MODE_PRIVATE).getBoolean("test_dry", false))
                    TestFlags.onTool?.invoke(name)
                    val late = sec() > limit - 60 * k && name in SEARCHY
                    val cardsBefore = env.cards.length()
                    var result = if (dry && name in setOf("ai_call_now", "sms_later", "answer_mode", "phone_alarm", "phone_timer")) "(시험 중이라 실제로 걸거나 보내지 않았음 — 성공한 것으로 치고 다음으로)"
                        else if (late) "(시간이 너무 걸려 더 찾지 않았음. 지금까지 찾은 것으로 카드와 한 줄 답을 낼 것. 모자라면 ask_choices 로 물을 것)"
                        else runCatching { com.kekestudio.kimchi.tools.ToolRegistry.run(env, name, args) }.getOrElse { "오류: ${it.message}" }
                    if (name == "make_report" && env.cards.length() > cardsBefore && !args.optBoolean("save_notion") && !result.startsWith("오류") && env.cards.optJSONObject(env.cards.length() - 1)?.optString("format") in ReportFiles.mime.keys) {
                        onCards?.invoke(JSONArray(env.cards.toString()))
                        return Reply(result, env.cards, steps)
                    }
                    if (nearbyMap && name == "map_places" && env.places.length() > 0) {
                        val places = env.places
                        val title = ctx.tr(R.string.map_nearby_title)
                        env.cards.put(JSONObject().put("type", "map").put("title", title)
                            .put("query", args.optString("query")).put("items", places))
                        onCards?.invoke(JSONArray(env.cards.toString()))
                        return Reply(ctx.tr(R.string.map_nearby_result, places.length()), env.cards, steps)
                    }
                    if (currentMedical && name == "medical_find") {
                        val places = env.places
                        val say = if (places.length() == 0) ctx.tr(R.string.medical_no_verified)
                            else ctx.tr(R.string.medical_verified)
                        if (places.length() > 0) env.cards.put(JSONObject().put("type", "places")
                            .put("title", ctx.tr(R.string.medical_open_map)).put("query", args.optString("area"))
                            .put("items", places).put("note", say))
                        else env.cards.put(JSONObject().put("type", "links").put("title", ctx.tr(R.string.medical_official))
                            .put("items", JSONArray().put(JSONObject().put("title", "E-Gen").put("url", "https://www.e-gen.or.kr/"))))
                        onCards?.invoke(JSONArray(env.cards.toString()))
                        return Reply(say, env.cards, steps)
                    }
                    if (name == "browser_products" || name == "search_all_malls") runCatching {
                        val o = JSONObject(result.trim()); val a = o.optJSONArray("items") ?: o.optJSONArray("products")
                        if (a != null && a.length() > 0) readItems = a
                    }
                    // 상품을 읽었으면 저장된 사이즈를 같이 알려 준다(엑사원이 사이즈를 빼먹고 답했다, 2026-11-18 전수 시험 taste_size_shoe)
                    if (name == "browser_products" && readItems != null) Taste.sizeLine(ctx).takeIf { it.isNotEmpty() }?.let { result += "\n[저장된 사이즈] $it — 옷·신발이면 답 첫 줄에 그 사이즈 기준이라고 말할 것" }
                    if (!late && name == "map_places" && env.places.length() > 0 && !result.startsWith("오류")) {
                        placesRead = env.placeResults.all
                        result += "\n추천 결과에는 목적지의 id를 show_places(picks)에 넣어 지도·길안내를 제공하세요. 출발역 id를 쓰지 마세요. 목적지가 목록에 없으면 목적지 이름으로 다시 검색하세요."
                    }
                    if (dry && name in setOf("ai_call_now", "sms_later", "answer_mode", "phone_alarm", "phone_timer")) android.util.Log.i("KB", "tool $name $args => (시험 모드라 실행 안 함)")
                    if (!late) found(name, result).takeIf { it.isNotEmpty() }?.let { f -> onFound?.invoke(f) }
                    // 최저가 비교는 도구가 카드를 이미 띄웠으니 AI 를 다시 부르지 않고 앱이 한 줄로 끝낸다
                    // (엑사원이 상품 목록을 통째로 다시 쓰느라 2분 걸렸다, 2026-11-16 사용자 "왜 이리 오래 걸려")
                    // 전화 카드는 사용자가 눌러야 걸린다 — AI 를 다시 부르지 않고 한 줄로 끝낸다(지난 통화 결과를 읽고 '실패'라 하던 것)
                    if ((name == "ai_call_now" && (result.contains("카드를 냈음") || result.startsWith("(시험 중"))) || (name == "propose_action" && args.optString("type") == "ai_call" && !result.startsWith("오류"))) {
                        onCards?.invoke(JSONArray(env.cards.toString())); return Reply(ctx.tr(R.string.ac_card_ready), env.cards, steps) }
                    if (name == "search_all_malls") mallsResult = result
                    if (env.cards.length() != shownCards) { shownCards = env.cards.length(); onCards?.invoke(JSONArray(env.cards.toString())) }
                    result = result.take(6000)
                    // 지시문에 없는 서비스의 사이트를 열었으면 그 안내를 결과에 한 번 붙여 준다
                    guidePick?.let { gp -> if (name.startsWith("browser_")) runCatching {
                        com.kekestudio.kimchi.services.ServiceRegistry.forUrl(Browser.currentUrl()).filter { it !in gp && guideSent.add(it) }
                            .forEach { g -> result += "\n\n[이 사이트 안내]\n" + g.guide; android.util.Log.i("KB", "guide added ${g.title}") }
                    } }
                    if (!nudged && sec() > 60 * k && fc === calls.last()) { nudged = true
                        result += "\n\n[시간 알림] 벌써 ${sec()}초가 지났다. 찾아보기(검색·비교·다른 사이트 열기)는 여기서 멈추고, 지금까지 찾은 것으로 카드와 한 줄 답을 내라. 모자란 값은 지어내지 말고 ask_choices 로 물어라. 단, 사용자가 시킨 조작(담기·예약·입력)을 하는 중이면 그 조작만 마저 끝내라." }
                    if (!late) result += repeats.note(name, args.toString(), result)
                    input.put(JSONObject().put("type", "function_call_output")
                        .put("call_id", fc.optString("call_id")).put("output", com.kekestudio.kimchi.tools.Guard.mark(name, args, result)))
                }
                // 최저가 비교를 했고 같이 부른 건 읽기만 하는 조회뿐이면 앱이 한 줄로 끝낸다
                mallsResult?.let { mr -> if (!executing && CHEAPEST.containsMatchIn(askText) && calls.all { it.optString("name") in MALL_SIDE }) bestLine(ctx, mr, env.cards)?.let { line ->
                    onCards?.invoke(JSONArray(env.cards.toString())); return Reply(line, env.cards, steps) } }
                mallsResult = null
                // 빠르게: 이번 응답이 카드 도구만 불렀고 한 줄 말도 같이 왔으면 그 말로 끝낸다(AI 를 한 번 덜 부른다)
                if (text.isNotBlank() && !stillLooking() && calls.all { it.optString("name") in FINISH }) return Reply(polish(autoProducts(env.cards, readItems, placesRead, text.toString().trim()), env.cards), env.cards, steps)
                // 도구가 꺼낸 사진(카메라·photo_look)을 다음 호출에 보여 준다
                com.kekestudio.kimchi.phone.Vision.drain()?.let { input.put(it) }
            }
            env.cards.put(JSONObject().put("type", "choices").put("question", "이어서 할까요?").put("options", JSONArray().put("이어서 해 줘").put("그만")).put("recommend", 0))
            return Reply("여기까지 준비했어요.", env.cards, steps)
        } catch (e: Exception) {
            val m = e.message.orEmpty()
            // 오류 글은 짧게(JSON 기호 빼고)
            val short = Regex("\"message\"\\s*:\\s*\"([^\"]+)").find(m)?.groupValues?.get(1) ?: m.replace(Regex("[\\[\\]{}\"\\n]+"), " ").replace(Regex("\\s+"), " ")
            // AI 서버가 붐벼서 못 받은 것이면 까닭과 할 일을 말해 주고, 다시 하기를 단추로 준다(영문 오류 글을 그대로 보여 주지 않는다)
            if (AiProviders.busy(m)) {
                val free = AiProviders.current(ctx) == "exaone"
                env.cards.put(JSONObject().put("type", "choices").put("question", "다시 해 볼까요?").put("options", JSONArray().put("다시 해 줘").put("괜찮아")).put("recommend", 0))
                // 2026-11-26 사용자: "엑사원에서 나온 거고 엑사원은 무료라서 그런 거라고, GPT 나 다른 걸로 바꾸라고 얘기해 줘"
                return Reply(if (free) "이 오류는 엑사원(LG 무료 AI)에서 나온 거예요. 엑사원은 무료라서 쓰는 사람이 몰리면 이렇게 답을 못 줄 때가 있어요. 메뉴 > AI 연결에서 ChatGPT(GPT)나 다른 AI로 바꾸면 이런 일이 거의 없어요. 지금은 잠시 뒤 다시 해 보셔도 돼요."
                    else "지금 AI 서버가 붐벼서 답을 못 받았어요. 잠시 뒤 다시 해 주세요.", env.cards, steps)
            }
            return Reply(if (m.contains("로그인") || m.contains("API 키")) m else "연결이 잠깐 끊겼어요. 다시 말해 주세요. (${short.trim().take(70)})", env.cards, steps)
        }
    }

    private fun hasChoices(cards: JSONArray) = (0 until cards.length()).any { cards.optJSONObject(it)?.optString("type") == "choices" }

    /** 시간이 다 됐을 때의 마무리 한 줄. 정해진 시간 안에 못 받으면 빈 글(그러면 앱이 정해 둔 말로 끝낸다) */
    private fun wrapUp(instructions: String, input: JSONArray, waitSec: Long = 40L / TestFlags.timeDiv): String {
        val f = java.util.concurrent.FutureTask { runCatching { text(instructions, input) }.getOrDefault("") }
        Thread(f).apply { isDaemon = true }.start()
        return runCatching { f.get(waitSec, TimeUnit.SECONDS) }.getOrDefault("")
    }

    /** Responses API 한 번 호출 → output 항목 배열 */
    /** 도구 없이 글만 받는 한 번 호출(AI 통화 대사·요약용) */
    fun text(instructions: String, input: JSONArray): String {
        val out = call(input, instructions, withTools = false)
        val sb = StringBuilder()
        for (i in 0 until out.length()) {
            val it = out.getJSONObject(i)
            if (it.optString("type") == "message") {
                val c = it.optJSONArray("content") ?: continue
                for (k in 0 until c.length()) sb.append(c.getJSONObject(k).optString("text"))
            }
        }
        return sb.toString().trim()
    }

    private fun call(input: JSONArray, instr: String? = null, withTools: Boolean = true): JSONArray {
        TestFlags.fakeAi?.let { return it(input, withTools) }
        // GPT 말고 다른 AI(제미나이·클로드·딥시크)를 골랐으면 변환기로
        if (AiProviders.current(ctx) != "openai")
            return AiProviders.call(ctx, instr ?: instructions(), input, if (withTools) com.kekestudio.kimchi.tools.ToolRegistry.schema(toolPick) else null)
        val bearer = when {
            ctx.oauthLoggedIn -> OAuthManager.validAccessToken(ctx) ?: error("로그인이 만료됐어요. 설정에서 다시 로그인")
            ctx.gptKey.isNotEmpty() -> ctx.gptKey
            else -> error("설정에서 ChatGPT 로그인을 해 주세요")
        }
        val payload = JSONObject()
            .put("model", ctx.gptModel)
            .put("instructions", instr ?: instructions())
            .put("input", input)
            .put("store", false)
            .put("stream", true)
        if (withTools) {
            val tools = com.kekestudio.kimchi.tools.ToolRegistry.schema(toolPick)
            // 외부 크롬이 살아 있으면 MCP 도구로 붙인다. 없거나 응답 없으면 앱 안 브라우저만 쓴다(자동 전환)
            if (ExternalChrome.alive(ctx)) tools.put(JSONObject().put("type", "mcp").put("server_label", "chrome")
                .put("server_url", ctx.mcpUrl).put("headers", JSONObject().put("Authorization", "Bearer " + ctx.mcpToken))
                .put("require_approval", "never"))
            payload.put("tools", tools).put("tool_choice", "auto").put("parallel_tool_calls", true)
        }
        if (ReasoningFlag.on) payload.put("reasoning", JSONObject().put("effort", "low"))

        val req = Request.Builder().url("https://api.openai.com/v1/responses")
            .addHeader("Authorization", "Bearer $bearer")
            .post(payload.toString().toRequestBody(json)).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val b = resp.body?.string().orEmpty()
                if (ReasoningFlag.on && resp.code == 400 && b.contains("reasoning")) {
                    ReasoningFlag.on = false; return call(input, instr, withTools)
                }
                error("응답 ${resp.code}: ${b.take(160)}")
            }
            val src = resp.body?.source() ?: error("빈 응답")
            val items = JSONArray()
            while (!src.exhausted()) {
                val line = src.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val ev = runCatching { JSONObject(line.removePrefix("data:").trim()) }.getOrNull() ?: continue
                when (ev.optString("type")) {
                    "response.output_item.done" -> ev.optJSONObject("item")?.let { items.put(clean(it)) }
                    "response.completed" -> break
                    "response.failed", "error" -> error(
                        ev.optJSONObject("response")?.optJSONObject("error")?.optString("message")
                            ?: ev.optString("message", "모델 오류"))
                }
            }
            return items
        }
    }

    private fun cardsText(actions: JSONArray): String {
        val out = StringBuilder()
        for (k in 0 until actions.length()) {
            val c = actions.optJSONObject(k) ?: continue
            val items = c.optJSONArray("items")
            if (items != null) {
                out.append("[보여 준 ${c.optString("type")} 카드]\n")
                for (i in 0 until items.length()) {
                    val p = items.getJSONObject(i)
                    out.append("${i + 1}) ${p.optString("title").ifEmpty { p.optString("product") }.ifEmpty { p.optString("name") }}")
                    if (p.optInt("price") > 0) out.append(" · ${p.optInt("price")}원")
                    // 장소(영업 여부·시간·주소·전화)·일정(날짜)·영화(볼 곳): "거기 몇 시까지 해?"처럼 이어 물을 때 다시 찾지 않고 답하게(2026-11-20 검수)
                    for (k2 in listOf("date", "open", "hours", "address", "phone", "channel", "duration")) p.optString(k2).takeIf { it.isNotBlank() && it != "null" }?.let { out.append(" · $it") }
                    p.optJSONArray("providers")?.let { pr -> (0 until pr.length()).mapNotNull { pr.optJSONObject(it)?.let { o -> o.optString("name") + (o.optString("kind").takeIf { it.isNotBlank() }?.let { "($it)" } ?: "") } }.takeIf { it.isNotEmpty() }?.let { out.append(" · 볼 곳: ${it.joinToString(", ")}") } }
                    p.optString("source").takeIf { it.isNotBlank() }?.let { out.append(" · $it") }
                    out.append(" · ${p.optString("url")}\n")
                }
            } else if (c.optString("type") == "report") out.append("[보여 준 보고서 카드 id=${c.optString("id")}] ${c.optString("title")}\n${c.optString("markdown").take(3000)}\n")
            else if (c.optString("type").isNotEmpty()) out.append("(이전에 ${c.optString("type")} 카드를 보여 줬음: ${c.optString("question").ifEmpty { c.optString("title") }}${c.optString("text")} ${c.optString("status")})\n")
        }
        if (out.contains(" 카드]")) out.append("(위 목록의 영업시간·주소·전화·날짜·볼 곳은 이미 아는 값이다. '거기·그 집·첫 번째'처럼 이어 물으면 다시 찾거나 어느 곳인지 되묻지 말고 이 값으로 바로 답한다. 어느 곳인지 모호하면 곳마다 한 줄씩 다 알려 준다)\n")
        return out.toString().trim()
    }

    /** 오래된 도구 결과(웹페이지 글자)는 짧게 줄여 요청이 너무 커지지 않게 한다. 최근 keep 개만 전체 */
    private fun shrink(input: JSONArray, keep: Int = 2, max: Int = 600) {
        val outs = (0 until input.length()).filter { input.getJSONObject(it).optString("type") == "function_call_output" }
        outs.dropLast(keep).forEach { i ->
            val o = input.getJSONObject(i); val s = o.optString("output")
            if (s.length > max) o.put("output", s.take(max) + " …(줄임)")
        }
    }

    /** 다시 입력으로 보낼 때 서버 전용 필드(id, status)를 뺀다 */
    private fun clean(item: JSONObject): JSONObject {
        val o = JSONObject(item.toString())
        o.remove("id"); o.remove("status"); o.remove("raw_call")
        return o
    }
}

object ReasoningFlag { @Volatile var on = true }
