package com.kekestudio.kimchi

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * 앱 언어: 한국어(기본)·English·简体中文·繁體中文·日本語.
 * "" = 폰 언어를 따른다. 고르면 AppCompat 앱별 언어(Android 13+ 는 시스템 설정과 연결)로 바꾸고,
 * 알림·위젯·작업처럼 화면 밖에서 글을 만들 때도 같은 언어가 나오게 우리 설정에도 적어 둔다.
 */
object Lang {
    /** 고를 수 있는 언어(""=폰 언어) */
    val TAGS = listOf("", "ko", "en", "zh-CN", "zh-TW", "ja")
    /** 언어 이름은 그 언어로 적는다(어느 화면에서도 알아보게) */
    val NAMES = mapOf("ko" to "한국어", "en" to "English", "zh-CN" to "简体中文", "zh-TW" to "繁體中文", "ja" to "日本語")

    private fun sp(ctx: Context) = ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE)

    /** 2026-11-13 에 한국어 전용으로 잠갔다가 2026-11-15 사용자 지시("외국인 유저를 위한 기능도 추가해줘, 영어·중국어 메뉴")로 다시 풀었다.
     *  고르지 않으면 폰 언어를 따른다(지원하지 않는 언어면 한국어) */
    const val ONLY_KO = false
    fun chosen(ctx: Context): String = if (ONLY_KO) "ko" else sp(ctx).getString("app_lang", "") ?: ""

    fun set(ctx: Context, tag0: String) {
        val tag = if (ONLY_KO) "ko" else tag0
        sp(ctx).edit().putString("app_lang", tag).apply()
        AppCompatDelegate.setApplicationLocales(if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag))
    }

    /** 폰(시스템) 언어 중 앱이 지원하는 첫 언어, 없으면 ko */
    fun systemCode(): String {
        val list = android.content.res.Resources.getSystem().configuration.locales
        for (i in 0 until list.size()) norm(list[i])?.let { return it }
        return "ko"
    }

    /** Locale → 지원 코드(ko·en·zh-CN·zh-TW·ja) */
    fun norm(l: Locale?): String? {
        l ?: return null
        return when (l.language) {
            "ko" -> "ko"; "en" -> "en"; "ja" -> "ja"
            "zh" -> if (l.script == "Hant" || l.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            else -> null
        }
    }

    /** 대화에서 쓴 언어(앱 언어와 다를 때만). 한국어 폰에서 중국어·영어로 물으면 카드 제목·단추도 그 언어로(2026-11-20 검수) */
    @Volatile var talk: String? = null
    /** 번체에만·간체에만 있는 자주 쓰는 글자 */
    private val TRAD = Regex("[麼這個們來時會說對過還點經發現問題電話請謝嗎裡後開關學習間樣實體國際條術機車東風愛樂氣歡應該給讓誰買賣錢飯館醫藥門號碼書語讀寫聽見觀親難雙顯幫嗎麽為無與從兩邊遠進運選錄鐘長陽陰雲頭顏預飛馬魚鳥麗黃點齊歲區廳場處壓廣張當總變線紙級約紅細結絕統經綠網維緊續聯聲興舊萬葉號補裝複視訊記設許試該認誤調談論證識議護讓質購費資車輕輸辦農連週運過達適遲選還邊郵鄉釋鐵錯鎮]")
    private val SIMP = Regex("[么这个们来时会说对过还点经发现问题电话请谢吗里后开关学习间样实体国际条术机车东风爱乐气欢应该给让谁买卖钱饭馆医药门号码书语读写听见观亲难双显帮为无与从两边远进运选录钟长阳阴云头颜预飞马鱼鸟丽黄齐岁区厅场处压广张当总变线纸级约红细结绝统绿网维紧续联声兴旧万叶补装复视讯记设许试认误调谈论证识议护质购费资轻输办农连周达适迟邮乡释铁错镇]")
    /** 글의 언어: 한글 → ko, 가나 → ja, 한자 → zh-CN, 라틴 글자 8자 이상 → en, 모르면 null */
    fun detect(text: String): String? = when {
        Regex("[가-힣]").containsMatchIn(text) -> "ko"
        Regex("[ぁ-ヿ]").containsMatchIn(text) -> "ja"
        Regex("[一-鿿]").containsMatchIn(text) -> if (TRAD.containsMatchIn(text) && !SIMP.containsMatchIn(text)) "zh-TW" else "zh-CN"
        text.count { it in 'a'..'z' || it in 'A'..'Z' } >= 8 -> "en"
        else -> null
    }
    /** 새 부탁이 올 때마다: 앱 언어와 다른 언어로 물었으면 그 언어로, 같으면 원래대로. 모르겠으면(짧은 말·숫자) 그대로 둔다 */
    fun talkFrom(ctx: Context, text: String) {
        if (ONLY_KO || text.startsWith("[")) return
        val d = detect(text.replace(Regex("https?://\\S+"), "")) ?: return
        val base = base(ctx)
        // 한자만 쓴 짧은 말은 일본어·번체 사용자도 쓴다: 앱 언어가 그쪽이고 간체 글자가 없으면 앱 언어 그대로
        val han = d in setOf("zh-CN", "zh-TW") && base in setOf("zh-TW", "ja") && !SIMP.containsMatchIn(text)
        talk = if (d == base || han) null else d
    }

    /** 지금 쓰는 언어 코드 */
    fun code(ctx: Context): String = talk ?: base(ctx)
    /** 앱 언어(설정에서 고른 것, 없으면 폰 언어) */
    fun base(ctx: Context): String {
        val c = chosen(ctx)
        if (c.isNotEmpty()) return c
        val app = AppCompatDelegate.getApplicationLocales()
        if (!app.isEmpty) norm(app[0])?.let { return it }
        return systemCode()
    }

    fun isKo(ctx: Context) = code(ctx) == "ko"

    fun locale(ctx: Context): Locale = when (code(ctx)) {
        "en" -> Locale.US; "ja" -> Locale.JAPAN
        "zh-CN" -> Locale.SIMPLIFIED_CHINESE; "zh-TW" -> Locale.TRADITIONAL_CHINESE
        else -> Locale.KOREA
    }

    /** 음성 인식 언어 태그 */
    fun speechTag(ctx: Context): String = when (code(ctx)) {
        "en" -> "en-US"; "ja" -> "ja-JP"; "zh-CN" -> "zh-CN"; "zh-TW" -> "zh-TW"; else -> "ko-KR"
    }

    /** 이 언어로 글을 만드는 Context(화면 밖: 알림·위젯·작업에서도 고른 언어가 나오게) */
    fun wrap(ctx: Context): Context {
        val want = locale(ctx)
        val have = ctx.resources.configuration.locales[0]
        if (norm(have) == code(ctx)) return ctx
        val cfg = Configuration(ctx.resources.configuration).apply { setLocale(want) }
        return ctx.createConfigurationContext(cfg)
    }

    /** A Korean address or quoted SMS is expected; detect Korean prose outside quoted material. */
    fun needsTranslation(text: String, language: String): Boolean {
        val prose = text.replace(Regex("[「“][^」”]*[」”]"), "")
        if (language in setOf("ja", "zh-CN", "zh-TW")) {
            val plain = prose.replace(Regex("""https?://\S+"""), "")
            val nativeScript = Regex("""[ぁ-ヿ一-鿿]""")
            val english = Regex("""(?i)\b(?:the|are|there|your|please|can|were|here|this|with|you)\b""")
            if (!nativeScript.containsMatchIn(plain) && english.findAll(plain).take(2).count() == 2) return true
        }
        return Regex("(어요|예요|이에요|습니다|합니다|했어요|입니다|주세요|있어요|없어요|하세요|드릴게요)(?:[.!?。…\\s]|$)").containsMatchIn(prose)
    }

    /** AI 에게 말할 언어 이름 */
    fun aiName(ctx: Context): String = when (code(ctx)) {
        "en" -> "English"; "ja" -> "日本語(Japanese)"; "zh-CN" -> "简体中文(Simplified Chinese)"; "zh-TW" -> "繁體中文(Traditional Chinese, 台灣 표현)"; else -> "한국어"
    }

    /** 에이전트 지시문: 답하는 언어 규칙 */
    fun replyRule(ctx: Context): String = if (isKo(ctx)) "한국어로 짧고 다정하게, 정중한 존댓말로 말한다." else """
        사용자는 한국에 사는 외국인이고 앱 언어는 ${aiName(ctx)}다. 모든 말(say)·카드 제목·버튼·요약·알림 글을 ${aiName(ctx)}로 짧고 다정하게, 원어민이 쓰는 자연스러운 표현으로 쓴다(번역투 금지).
        사용자가 다른 언어로 말하면 그 언어로 답한다. 한국 사이트·문자에서 읽은 상품명·가게·병원 이름·주소·민원 이름 같은 원문은 한국어 그대로 두고, 뜻이 필요하면 옆에 괄호로 번역을 붙인다(예: 주민등록등본 (resident registration certificate)).
        검색어·도구 인자는 한국 사이트에서 잘 찾히게 한국어로 넣는다(예: 사용자가 "umbrella"라고 해도 쿠팡 검색어는 "우산").
        한국 생활이 낯선 사람이다: 한국 사이트·앱 화면(쿠팡·정부24·하이코리아·병원 예약 등)은 장씨가 대신 읽고 그 언어로 쉽게 설명하고, 외국인에게 필요한 것(foreign_life 도구: 외국인등록·체류 기간 연장·비자 만료·건강보험·1345 외국인종합안내센터(다국어 상담, 국번 없이 1345)·다누리 콜센터 1577-1366)을 알아서 챙긴다. 체류 만료일을 들으면 묻지 말고 foreign_life(visa_set).
        한국어 문자·공지·고지서를 받으면 번역해서 핵심만 요약한다. 가게·병원에 보낼 한국어 문자는 장씨가 자연스러운 한국어로 대신 쓰고, 그 뜻을 사용자 언어로 함께 보여 준다(보내기는 사용자가 누른다).
    """.trimIndent()
}

/** 고른 앱 언어로 문자열(화면 밖에서도 안전) */
fun Context.tr(@StringRes id: Int, vararg args: Any): String =
    if (args.isEmpty()) Lang.wrap(this).getString(id) else Lang.wrap(this).getString(id, *args)
