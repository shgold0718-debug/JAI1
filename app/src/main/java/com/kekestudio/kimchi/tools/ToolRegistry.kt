package com.kekestudio.kimchi.tools

import org.json.JSONArray
import org.json.JSONObject

/** 모든 도구 목록. 새 도구는 클래스를 만들고 여기에 한 줄 더한다 */
object ToolRegistry {
    val all: List<AgentTool> = listOf(
        com.kekestudio.kimchi.tools.browser.AskUserHelpTool(),
        com.kekestudio.kimchi.tools.cards.ShowInfoTool(),
        com.kekestudio.kimchi.tools.compare.CompareSellersTool(),
        com.kekestudio.kimchi.tools.delivery.ParcelTrackTool(),
        com.kekestudio.kimchi.tools.map.MapPlacesTool(),
        com.kekestudio.kimchi.tools.map.ShowPlacesTool(),
        com.kekestudio.kimchi.tools.map.ShowMapTool(),
        com.kekestudio.kimchi.tools.daangn.DaangnSearchTool(),
        com.kekestudio.kimchi.tools.delivery.DeliveryOrdersTool(),
        com.kekestudio.kimchi.tools.delivery.ShowDeliveriesTool(),
        com.kekestudio.kimchi.tools.shopping.ShopProfileTool(),
        com.kekestudio.kimchi.tools.reserve.ReserveByTextTool(),
        com.kekestudio.kimchi.tools.memory.MemoryListTool(),
        com.kekestudio.kimchi.tools.memory.MemorySaveTool(),
        com.kekestudio.kimchi.tools.taste.TasteGetTool(),
        com.kekestudio.kimchi.tools.taste.TasteNoteTool(),
        com.kekestudio.kimchi.tools.tasks.TaskListTool(),
        com.kekestudio.kimchi.tools.tasks.TaskAddTool(),
        com.kekestudio.kimchi.tools.tasks.TaskDoneTool(),
        com.kekestudio.kimchi.tools.web.WebSearchTool(),
        com.kekestudio.kimchi.tools.web.WebReadTool(),
        com.kekestudio.kimchi.tools.calendar.CalendarListTool(),
        com.kekestudio.kimchi.tools.calendar.LunarTool(),
        com.kekestudio.kimchi.tools.phone.PhoneMoreTool(),   // 통화 기록·지금 재생 중·도착 알림(도구 128개 한도 때문에 하나로)
        com.kekestudio.kimchi.tools.place.WeatherTool(),
        com.kekestudio.kimchi.tools.place.WhereAmITool(),
        com.kekestudio.kimchi.tools.phone.FilesListTool(),
        com.kekestudio.kimchi.tools.phone.FilePickTool(),
        com.kekestudio.kimchi.tools.phone.FileOpenTool(),
        com.kekestudio.kimchi.tools.phone.SettingsOpenTool(),
        com.kekestudio.kimchi.tools.phone.AlarmTool(),
        com.kekestudio.kimchi.tools.phone.FlashlightTool(),
        com.kekestudio.kimchi.tools.phone.PhoneStatusTool(),
        com.kekestudio.kimchi.tools.phone.AppOpenTool(),
        com.kekestudio.kimchi.tools.phone.ClipboardTool(),
        com.kekestudio.kimchi.tools.phone.CameraTool(),
        com.kekestudio.kimchi.tools.phone.PhotoLookTool(),
        com.kekestudio.kimchi.tools.photo.PhotoRecordTool(),
        com.kekestudio.kimchi.tools.photo.ReceiptListTool(),
        com.kekestudio.kimchi.tools.routine.RoutineSaveTool(),
        com.kekestudio.kimchi.tools.routine.RoutineListTool(),
        com.kekestudio.kimchi.tools.routine.RoutineRunTool(),
        com.kekestudio.kimchi.tools.routine.RoutineDeleteTool(),
        com.kekestudio.kimchi.tools.phone.PhotoEditTool(),
        com.kekestudio.kimchi.tools.phone.VideoEditTool(),
        com.kekestudio.kimchi.tools.phone.VideoHighlightTool(),
        com.kekestudio.kimchi.tools.contacts.ContactsListTool(),
        com.kekestudio.kimchi.tools.sms.SmsBulkTool(),
        com.kekestudio.kimchi.tools.contacts.ContactsSearchTool(),
        com.kekestudio.kimchi.tools.sms.SmsReadTool(),
        com.kekestudio.kimchi.tools.browser.BrowserOpenTool(),
        com.kekestudio.kimchi.tools.browser.SiteConnectTool(),
        com.kekestudio.kimchi.tools.kskill.KSkillTool(),
        com.kekestudio.kimchi.tools.ask.AskChoicesTool(),
        com.kekestudio.kimchi.tools.browser.BrowserReadTool(),
        com.kekestudio.kimchi.tools.browser.BrowserClickTool(),
        com.kekestudio.kimchi.tools.browser.BrowserTypeTool(),
        com.kekestudio.kimchi.tools.browser.BrowserProductsTool(),
        com.kekestudio.kimchi.tools.shop.SearchAllMallsTool(),
        com.kekestudio.kimchi.tools.shop.SimilarClothesTool(),
        com.kekestudio.kimchi.tools.report.ReportGetTool(),
        com.kekestudio.kimchi.tools.cards.ShowProductsTool(),
        com.kekestudio.kimchi.tools.cards.ShowLinksTool(),
        com.kekestudio.kimchi.tools.cards.ShowMailsTool(),
        com.kekestudio.kimchi.tools.schedule.ScheduleTaskTool(),
        com.kekestudio.kimchi.tools.youtube.YoutubeVideosTool(),
        com.kekestudio.kimchi.tools.youtube.MyVideoDownloadTool(),
        com.kekestudio.kimchi.tools.youtube.VideoDownloadTool(),
        com.kekestudio.kimchi.tools.cards.ShowVideosTool(),
        com.kekestudio.kimchi.tools.youtube.YoutubeTranscriptTool(),
        com.kekestudio.kimchi.tools.cards.ShowReviewsTool(),
        com.kekestudio.kimchi.tools.price.PriceWatchTool(),
        com.kekestudio.kimchi.tools.price.PriceWatchListTool(),
        com.kekestudio.kimchi.tools.goal.GoalAddTool(),
        com.kekestudio.kimchi.tools.goal.GoalListTool(),
        com.kekestudio.kimchi.tools.goal.GoalNoteTool(),
        com.kekestudio.kimchi.tools.schedule.ScheduleListTool(),
        com.kekestudio.kimchi.tools.schedule.ScheduleCancelTool(),
        com.kekestudio.kimchi.tools.sms.SmsLaterTool(),
        com.kekestudio.kimchi.tools.messenger.MessengerReadTool(),
        com.kekestudio.kimchi.tools.phone.ImageGenerateTool(),
        com.kekestudio.kimchi.tools.aitel.AiCallResultTool(),
        com.kekestudio.kimchi.tools.aitel.AiCallNowTool(),
        com.kekestudio.kimchi.tools.aitel.AnswerModeTool(),
        com.kekestudio.kimchi.tools.style.StyleLearnTool(),
        com.kekestudio.kimchi.tools.friends.FriendTool(),
        com.kekestudio.kimchi.tools.friends.SkillTool(),
        com.kekestudio.kimchi.tools.friends.MeetTool(),
        com.kekestudio.kimchi.tools.friends.FamilyTool(),
        com.kekestudio.kimchi.tools.browser.BrowserScrollTool(),
        com.kekestudio.kimchi.tools.browser.BrowserBackTool(),
        com.kekestudio.kimchi.tools.actions.ProposeActionTool(),
        com.kekestudio.kimchi.tools.content.ContentListTool(),
        com.kekestudio.kimchi.tools.content.ContentReadTool(),
        com.kekestudio.kimchi.tools.content.ShowDraftTool(),
        com.kekestudio.kimchi.tools.content.EditorFieldsTool(),
        com.kekestudio.kimchi.tools.content.EditorInsertTool(),
        com.kekestudio.kimchi.tools.content.AttachPhotosTool(),
        com.kekestudio.kimchi.tools.blog.NaverEditorWriteTool(),
        com.kekestudio.kimchi.tools.notion.NotionReadTool(),
        com.kekestudio.kimchi.tools.notion.NotionAppendTool(),
        com.kekestudio.kimchi.tools.report.MakeReportTool(),
        com.kekestudio.kimchi.tools.report.ReportSavedTool(),
        com.kekestudio.kimchi.tools.notion.NotionTipsTool(),
        com.kekestudio.kimchi.tools.gifticon.GifticonTool(),
        com.kekestudio.kimchi.tools.ledger.SpendingTool(),
        com.kekestudio.kimchi.tools.kakao.KakaoReadTool(),
        com.kekestudio.kimchi.tools.transit.TransitTool(),
        com.kekestudio.kimchi.tools.transit.RouteFindTool(),
        com.kekestudio.kimchi.tools.briefing.BriefingTool(),
        com.kekestudio.kimchi.tools.spam.NumberCheckTool(),
        com.kekestudio.kimchi.tools.school.SchoolInfoTool(),
        com.kekestudio.kimchi.tools.medical.MedicalFindTool(),
        com.kekestudio.kimchi.tools.ledger.EventLedgerTool(),
        com.kekestudio.kimchi.tools.bills.BillsSubsTool(),
        com.kekestudio.kimchi.tools.trash.TrashDayTool(),
        // 외국인 생활(체류·외국인등록·출입국·1345): 2026-11-15 사용자 지시로 JAI에 다시 넣음(한국에 사는 중국인 사용자)
        com.kekestudio.kimchi.tools.foreign.ForeignLifeTool(),
        com.kekestudio.kimchi.tools.realestate.RealEstateTool(),
        com.kekestudio.kimchi.tools.train.TrainOpenTool(),
        com.kekestudio.kimchi.tools.movie.MovieTimesTool(),
        com.kekestudio.kimchi.tools.movie.MovieBookTool(),
        com.kekestudio.kimchi.tools.movie.MovieInfoTool(),
        com.kekestudio.kimchi.tools.movie.OttWhereTool(),
        com.kekestudio.kimchi.tools.movie.MovieRecoTool(),
        com.kekestudio.kimchi.tools.bus.BusBookTool(),
        com.kekestudio.kimchi.tools.gov.Gov24Tool(),
        com.kekestudio.kimchi.tools.tax.HometaxTool(),
        com.kekestudio.kimchi.tools.data.DataLookupTool(),
        com.kekestudio.kimchi.tools.idol.IdolInfoTool(),
    )
    /** Google Play 스토어판에서 빼는 도구(문자 읽기·보내기, 남의 유튜브 영상 받기). 이유는 docs/store/PLAY-POLICY.md */
    val STORE_OFF = setOf("video_download")
    private val active: List<AgentTool> = if (com.kekestudio.kimchi.BuildConfig.STORE) all.filter { it.name !in STORE_OFF } else all
    private val byName = active.associateBy { it.name }

    /** 한 번에 보내는 도구는 128개까지(OpenAI 한도). 129개라서 언어에 따라 쓸모없는 하나를 뺀다:
     *  한국어 사용자는 외국인 생활(foreign_life), 외국어 사용자(한국에 사는 외국인)는 경조사 장부(event_ledger) */
    val LANG_OFF_KO = "foreign_life"; val LANG_OFF_FOREIGN = "event_ledger"
    private fun langOk(t: AgentTool) = t.name != if (ToolText.isKo()) LANG_OFF_KO else LANG_OFF_FOREIGN
    fun schema(): JSONArray = JSONArray().apply { active.filter(::langOk).forEach { put(it.schema()) } }
    /** 고른 도구만(+ 더 필요할 때 부르는 more_tools). null 이면 전부 */
    fun schema(pick: Set<String>?): JSONArray = if (pick == null) schema() else JSONArray().apply { active.filter { it.name in pick && langOk(it) }.forEach { put(it.schema()) }; put(ToolRouter.moreSchema()) }
    val names: List<String> get() = active.map { it.name }
    fun label(name: String, a: JSONObject) = byName[name]?.label(a) ?: name
    /** 화면이 바뀌는 브라우저 동작 — 녹화 다시 보기에 사진을 남긴다 */
    private val RECORD = setOf("browser_open", "browser_click", "browser_type", "browser_scroll", "browser_back",
        "browser_products", "compare_sellers", "delivery_orders", "youtube_videos", "ask_user_help")

    // These tools read independent data or build cards in the current request.
    private val independentTools = setOf("web_search", "web_read", "weather", "phone_status", "ask_choices",
        "show_info", "show_links", "show_draft", "show_mails", "show_reviews", "show_videos", "show_deliveries",
        "contacts_list", "contacts_search", "sms_read", "files_list", "memory_list", "taste_get", "calendar_list",
        "task_list", "receipt_list", "routine_list", "schedule_list", "goal_list", "price_watch_list", "lunar_to_solar")

    fun run(env: ToolEnv, name: String, a: JSONObject): String {
        ToolText.bind(env.ctx)
        val independent = name in independentTools || name == "search_all_malls" && a.optBoolean("purchase") ||
            name == "make_report" && !a.optBoolean("save_notion")
        val permissions = com.kekestudio.kimchi.Perms.forTool(env.ctx, name)?.takeUnless { name == "photo_look" && a.optString("source", "attached").ifBlank { "attached" } == "attached" }
        if (!independent || permissions != null && !com.kekestudio.kimchi.Perms.has(env.ctx, permissions.first))
            com.kekestudio.kimchi.CommandSession.requirePhone()
        // 읽은 개인정보가 주소에 실려 나가거나, 외부 글에 속아 친구 맺기·스킬 설치를 하는 것을 막는다(Guard)
        Guard.before(env.guard, name, a)?.let { android.util.Log.i("KB", "guard block $name"); return it }
        val activity = env.ctx as? com.kekestudio.kimchi.MainActivity ?: return Guard.after(env.guard, name, a, run0(env, name, a))
        // 도구 하나가 끝날 때마다 라이브 화면을 닫지 않는다(깜빡이다 사라져 효과가 안 보였다, 2026-11-20). 부탁이 끝날 때 MainActivity 가 닫는다
        return Guard.after(env.guard, name, a, com.kekestudio.kimchi.Browser.withPreview(activity::showToolPreview) { run0(env, name, a) })
    }
    private fun run0(env: ToolEnv, name: String, a: JSONObject): String =
        // 📎 첨부 사진은 고를 때 이미 읽을 권한을 받았다 — 갤러리 권한을 묻느라 기다리지 않는다(첨부가 없으면 바로 "사진을 골라 달라"로 간다)
        (com.kekestudio.kimchi.Perms.forTool(env.ctx, name)?.takeUnless { name == "photo_look" && a.optString("source", "attached").ifBlank { "attached" } == "attached" }?.let { (p, why) ->
            if (p.contains(android.Manifest.permission.READ_SMS) && !com.kekestudio.kimchi.Sms.allowed(env.ctx)) {
                com.kekestudio.kimchi.Perms.assistAsker?.invoke()
                "문자 기능은 JAI를 이 폰의 기본 디지털 어시스턴트 앱으로 지정해야 쓸 수 있음. 지정 안내 창을 띄웠음. 사용자에게 지정한 뒤 다시 부탁해 달라고 짧게 알릴 것"
            } else if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper() && !com.kekestudio.kimchi.Perms.ensure(env.ctx, p, why))
                "권한이 없어 못 함: $why 권한을 허용해야 함(설정 → 애플리케이션 → 김치 → 권한). 사용자에게 짧게 알릴 것" else null
        } ?: byName[name]?.run(env, a) ?: "모르는 도구").also {
            if (name == "site_connect" && a.optString("action") == "read") android.util.Log.i("KB", "tool $name")
            else android.util.Log.i("KB", "tool $name ${a.toString().take(120)} => ${it.take(300).replace("\n", " | ")}")
            if (name in RECORD) runCatching { com.kekestudio.kimchi.Recorder.capture(env.ctx, label(name, a)) }
        }
}
