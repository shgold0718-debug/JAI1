package com.kekestudio.kimchi

import androidx.core.view.doOnNextLayout
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.kekestudio.kimchi.Prefs.gptKey
import com.kekestudio.kimchi.Prefs.oauthLoggedIn
import com.kekestudio.kimchi.Prefs.userName
import com.kekestudio.kimchi.Prefs.agentName
import com.kekestudio.kimchi.Prefs.onboarded
import com.kekestudio.kimchi.Prefs.appLock
import com.kekestudio.kimchi.Prefs.autoMode
import com.kekestudio.kimchi.Prefs.autoPayLimit
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.bold
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.icon
import com.kekestudio.kimchi.Ui.iconBtn
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.regular
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity(), com.kekestudio.kimchi.cards.CardHost {

    /** 다른 언어 답에서 결제·직접 누르기 넘김 알아보기(en·ja·zh) */
    private val PAY_INTL = Regex("(?i)\\b(pay|payment|checkout|order|purchase|book(ing)?)\\b|決済|支払|注文|購入|予約|付款|支付|结账|結帳|订单|訂單|购买|購買|预订|預訂")
    private val HANDOFF_INTL = Regex("(?i)(pay|checkout|order|purchase|confirm|log ?in|sign ?in)[^.!?\\n]{0,40}\\b(yourself|tap|press)\\b|\\b(tap|press)[^.!?\\n]{0,30}(pay|checkout|order|confirm)|(決済|支払|注文|購入|確定|ログイン)[^。！？\\n]{0,20}(ご自身|押して|タップ)|(付款|支付|结账|結帳|下单|下單|确认|確認|登录|登入)[^。！？\\n]{0,20}(自己|亲自|親自|点击|點擊|按)")
    private lateinit var store: Store
    private data class Command(val request: Msg, val agent: Agent, val session: CommandSession)
    private val commands = linkedMapOf<String, Command>()
    private val msgs = mutableListOf<Msg>()
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendBtn: View
    private var tabs: View? = null
    private var statusLine: TextView? = null
    private var dotFace: DotFace? = null
    private var autoBtnView: View? = null
    private var thinkT0 = 0L
    private val busy get() = commands.isNotEmpty()
    private lateinit var autoBand: TextView
    private lateinit var chatBand: TextView
    private fun paintChatBand() {
        if (!::chatBand.isInitialized) return
        val n = runCatching { SmsChat.active(this).count { it.optBoolean("auto") } }.getOrDefault(0)
        chatBand.text = getString(R.string.m_chat_band, n)
        chatBand.visibility = if (n > 0) View.VISIBLE else View.GONE
    }
    /** 김치가 일하는 중에 보낸 부탁(끝나면 차례로 보낸다) */
    private val waiting by lazy { WaitingRequests(this) }
    private var recoveryPending = false

    private fun startNextWaiting() {
        waiting.snapshot().forEach { send(it.message, it.solo, it.skill, it.title, queued = it) }
    }

    private fun showWaiting(redraw: () -> Unit) {
        val snapshot = waiting.snapshot()
        if (snapshot.isEmpty()) return
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(getString(R.string.queue_list))
            .setItems(snapshot.map { it.message }.toTypedArray()) { _, i ->
                val item = snapshot[i]
                if (waiting.snapshot().none { it.id == item.id }) { toast(getString(R.string.queue_started)); return@setItems }
                val field = android.widget.EditText(this).apply { setText(item.message); setSelection(length()) }
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle(getString(R.string.queue_edit)).setView(field)
                    .setPositiveButton("저장") { _, _ ->
                        val edited = field.text.toString().trim()
                        if (edited.isNotEmpty() && !waiting.edit(item.id, edited)) toast(getString(R.string.queue_started))
                    }.setNeutralButton(getString(R.string.queue_remove)) { _, _ ->
                        if (!waiting.remove(item.id)) toast(getString(R.string.queue_started))
                        recoveryPending = waiting.snapshot().isNotEmpty()
                        redraw()
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }.setNegativeButton("닫기", null).show()
    }
    private lateinit var voiceBot: Voice
    private lateinit var talkBtn: View
    private lateinit var micBtn: View
    private lateinit var browserPane: LinearLayout
    private lateinit var webView: android.webkit.WebView
    /** 브라우저 탭들(webView 가 지금 탭). 탭 줄은 둘 이상일 때만 보인다 */
    private val webTabs = ArrayList<android.webkit.WebView>()
    private lateinit var webWrapBox: android.widget.FrameLayout
    private lateinit var tabStrip: LinearLayout
    private lateinit var tabScroll: android.widget.HorizontalScrollView
    private var holoOn = false
    private lateinit var browserStatus: TextView
    private lateinit var titleView: TextView
    private lateinit var inputArea: LinearLayout
    private lateinit var showInputBtn: View
    private lateinit var floatMic: TextView
    private lateinit var liveCap: TextView
    private var listening = false

    private var chatSmall = false
    /** 브라우저가 열려 대화 칸이 작으면 떠 있는 ⌨·🎤 버튼이 글을 가리지 않게 숨긴다 */
    private fun fitFloating() {
        if (!::floatMic.isInitialized) return
        // 떠 있는 ⌨·🎤 는 쓰지 않는다(입력칸이 늘 보임)
        val want = View.GONE
        if (showInputBtn.visibility != want) showInputBtn.visibility = want
        if (floatMic.visibility != want) floatMic.visibility = want
        if (want == View.GONE) liveCap.visibility = View.GONE
        // 떠 있는 ⌨·🎤 가 마지막 카드를 가리지 않게 아래 여백
        list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, if (want == View.VISIBLE) dp(140) else dp(16))
    }

    /** 아래 입력 영역(빠른 부탁 + 입력칸) 숨기기·보이기, 다음에 열 때도 기억 */
    private fun setInputShown(show: Boolean) {
        inputArea.visibility = if (show) View.VISIBLE else View.GONE
        showInputBtn.visibility = if (show) View.GONE else View.VISIBLE
        if (::floatMic.isInitialized) floatMic.visibility = showInputBtn.visibility
        fitFloating()
        getSharedPreferences("kimchi_prefs", MODE_PRIVATE).edit().putBoolean("input_shown", show).apply()
        if (!show) (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
    }
    private val smsPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { ensureLocationOn() }
    /** 안드로이드 공식 "위치 켜기" 창 결과 */
    private val locationOnLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }

    /** 위치가 꺼져 있으면 공식 "위치 켜기" 창(확인 한 번) */
    private fun ensureLocationOn() {
        if (!Device.locationOff(this)) return
        val req = com.google.android.gms.location.LocationSettingsRequest.Builder()
            .addLocationRequest(com.google.android.gms.location.LocationRequest.Builder(
                com.google.android.gms.location.Priority.PRIORITY_BALANCED_POWER_ACCURACY, 10_000).build())
            .setAlwaysShow(true).build()
        com.google.android.gms.location.LocationServices.getSettingsClient(this).checkLocationSettings(req)
            .addOnFailureListener { e ->
                if (e is com.google.android.gms.common.api.ResolvableApiException)
                    runCatching { locationOnLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(e.resolution).build()) }
                else startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
    }

    private val micPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pendingMic?.invoke(); pendingMic = null
    }
    private var pendingMic: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // 2026-11-13~15 한국어 전용 때 앱 언어를 ko 로 박아 두었다. 언어를 다시 열면서 한 번만 풀어 폰 언어를 따르게 한다(사용자가 직접 고른 언어는 그대로)
        getSharedPreferences("kimchi_prefs", MODE_PRIVATE).let { sp ->
            if (!sp.getBoolean("lang_unlocked", false)) {
                sp.edit().putBoolean("lang_unlocked", true).apply()
                if (sp.getString("app_lang", "").isNullOrEmpty() || sp.getString("app_lang", "") == "ko") {
                    sp.edit().putString("app_lang", "").apply()
                    if (!androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().isEmpty)
                        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.getEmptyLocaleList())
                }
            }
        }
        super.onCreate(savedInstanceState)
        pendingGoogleService = savedInstanceState?.getString("pending_workspace")?.let(GoogleWorkspace::valueOf)
        pendingWorkspaceRead = savedInstanceState?.getBundle("pending_workspace_read")
        EdgeInsets.install(application)
        com.kekestudio.kimchi.tools.data.KimchiData.bind(this)
        store = Store(this)
        recoveryPending = waiting.snapshot().isNotEmpty()
        com.kekestudio.kimchi.phone.PhoneHub.bind(this)
        msgs.addAll(store.messages())
        waiting.adoptLastUnanswered(msgs)
        BriefingWorker.schedule(this)
        com.kekestudio.kimchi.tools.data.DataWatch.schedule(this)   // 알아서 챙기기: 1시간마다(관심 목록이 없어도)
        com.kekestudio.kimchi.tools.movie.MovieWatch.schedule(this)   // 영화·OTT 소식 먼저 챙기기
        com.kekestudio.kimchi.tools.idol.IdolWatch.schedule(this)   // 좋아하는 가수 일정 먼저 챙기기
        ImageLoad.init(cacheDir)
        if (savedInstanceState == null) runCatching { SmsLater.restore(this) }
        com.kekestudio.kimchi.phone.MediaEditorActivity.onAsk = { t -> runOnUiThread { send(t) } }
        com.kekestudio.kimchi.friends.FriendHub.schedule(this)
        AiTel.scheduleInbound(this)
        Thread { runCatching { AiTel.checkInbound(this) } }.start()
        Thread { runCatching { AiProviders.autoUpdate(this) }; runCatching { com.kekestudio.kimchi.tools.kskill.KSkillHealth.refresh(applicationContext) } }.start()
        Device.requestLocationOn = { runOnUiThread { ensureLocationOn() } }
        voiceBot = Voice(this, onHeard = { send(it) }, onState = { voiceState(it) })
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)   // 막대·키보드 여백은 build() 의 루트가 직접
        setContentView(build())
        render()
        setInputShown(true)
        if (!onboarded) { startActivity(Intent(this, OnboardingActivity::class.java)); finish(); return }
        testAsk(intent)
        launchExtras(intent)
        Share.publishShortcuts(applicationContext)   // 공유 목록 맨 윗줄 바로 가기(지켜보기·일정·요약)
        // 처음엔 알림만 묻는다. 문자·연락처·일정·위치·사진은 그 기능을 처음 쓸 때 이유와 함께(Perms)
        if (!exaoneConnecting && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            notifPerm.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        Perms.asker = { p, why, cb -> runOnUiThread { askPerm(p, why, cb) } }
        Perms.assistAsker = { runOnUiThread { askAssistant() } }
    }

    private var permCb: ((Boolean) -> Unit)? = null
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    private val toolPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val ok = r.values.all { it }; permCb?.invoke(ok); permCb = null
        if (ok && r.containsKey(Manifest.permission.ACCESS_COARSE_LOCATION)) ensureLocationOn()
    }
    /** 김치가 기능을 쓰려는 순간에만: "왜" 한 줄 + 허용 */
    /** 스토어판: 문자 기능은 기본 어시스턴트 앱일 때만. 지정 화면으로 안내한다 */
    private var assistAsked = 0L
    private fun askAssistant() {
        if (isFinishing || System.currentTimeMillis() - assistAsked < 3000) return
        assistAsked = System.currentTimeMillis()
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.m_assist_title))
            .setMessage(getString(R.string.m_assist_msg))
            .setPositiveButton(getString(R.string.m_assist_open)) { _, _ ->
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                    .onFailure { runCatching { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } }
            }
            .setNegativeButton(getString(R.string.m_perm_deny), null)
            .show()
    }

    private fun askPerm(p: Array<String>, why: String, cb: (Boolean) -> Unit) {
        if (isFinishing) { cb(false); return }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.m_perm_title, Perms.label(this, why)))
            .setMessage(getString(if (p.contains(Manifest.permission.READ_SMS) || p.contains(Manifest.permission.SEND_SMS)) R.string.m_perm_sms_msg else if (p.contains(Manifest.permission.ACCESS_COARSE_LOCATION)) R.string.m_perm_loc_msg else R.string.m_perm_msg))
            .setPositiveButton(getString(R.string.m_perm_allow)) { _, _ -> permCb?.invoke(false); permCb = cb; toolPerm.launch(p) }
            .setNegativeButton(getString(R.string.m_perm_deny)) { _, _ -> cb(false) }
            .setOnCancelListener { cb(false) }
            .show()
    }

    /**
     * 시험 통로(개발용 빌드만): adb 로 부탁 넣기.
     * 켜려면 run-as 로 kimchi_prefs 의 test_hook=true 를 써야 하므로 USB 로 연결된 컴퓨터만 켤 수 있다.
     *   adb shell am start -n com.kekestudio.kimchi/.MainActivity --es ask "부탁"
     */
    private fun testAsk(i: Intent?) {
        if (!BuildConfig.DEBUG) return
        if (!getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getBoolean("test_hook", false)) return
        if (i?.hasExtra("demo_capture") == true) { getSharedPreferences("kimchi_prefs", MODE_PRIVATE).edit().putBoolean("demo_capture", i.getBooleanExtra("demo_capture", false)).apply(); i.removeExtra("demo_capture") }
        i?.getStringExtra("open_editor")?.let { u -> i.removeExtra("open_editor"); com.kekestudio.kimchi.phone.MediaEditorActivity.open(this, u, true); return }
        i?.getStringExtra("ftest")?.let { j -> i.removeExtra("ftest"); val app = applicationContext; Thread { com.kekestudio.kimchi.friends.TestHook.run(app, j) }.start(); return }
        // 시험: 먼저 추천 하나를 시각과 상관없이 바로 준비(--es nudge_test lunch|dinner|restock|season|weekend|trip)
        i?.getStringExtra("nudge_test")?.let { k -> i.removeExtra("nudge_test"); val app = applicationContext; Thread { TasteNudge.choose(app, force = k)?.let { TasteNudge.run(app, it) } }.start(); return }
        i?.getStringExtra("sms_test")?.let { j -> i.removeExtra("sms_test"); val app = applicationContext; Thread { SmsTestHook.run(app, j) }.start(); return }
        i?.getStringExtra("call_guide_test")?.let { j -> i.removeExtra("call_guide_test"); val app = applicationContext; Thread { CallGuideHook.run(app, j) }.start(); return }
        if (i?.getBooleanExtra("open_call_guide", false) == true) { i.removeExtra("open_call_guide"); startActivity(Intent(this, CallGuideActivity::class.java)); return }
        i?.getStringExtra("open_friend")?.let { label ->
            i.removeExtra("open_friend")
            val fr = com.kekestudio.kimchi.friends.Friends.list(this).firstOrNull { it.label == label } ?: return@let
            startActivity(android.content.Intent(this, com.kekestudio.kimchi.friends.FriendChatActivity::class.java).putExtra("friend", fr.id)
                .putExtra("draft", i.getStringExtra("draft")).putExtra("agent", i.getBooleanExtra("agent", false)).putExtra("send", i.getBooleanExtra("send", false)))
            return
        }
        // 카톡 알림 흉내(시험용): --es seed_kakao "방|보낸 사람|글"
        i?.getStringExtra("seed_kakao")?.let { s ->
            i.removeExtra("seed_kakao"); val p = s.split("|")
            if (p.size >= 3) {
                val sp = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
                val a = runCatching { org.json.JSONArray(sp.getString("messenger_log", "[]")) }.getOrDefault(org.json.JSONArray())
                a.put(org.json.JSONObject().put("app", "카톡").put("conv", p[0]).put("from", p[1]).put("text", p.drop(2).joinToString("|")).put("at", System.currentTimeMillis()))
                sp.edit().putString("messenger_log", a.toString()).apply()
                Messengers.seedReply(this, "카톡", p[0])
            }
        }
        if (i?.hasExtra("wake_on") == true) { WakeWordService.set(this, i.getBooleanExtra("wake_on", false)); i.removeExtra("wake_on") }
        i?.getStringExtra("wake_said")?.let { t -> i.removeExtra("wake_said"); runCatching { startService(Intent(this, WakeWordService::class.java).putExtra("test_said", t)) } }
        // 알아서 챙기기 시험: --es data_watch "2026-12-24T19" (그 시각인 척 한 번 돌리고 알림)
        i?.getStringExtra("data_watch")?.let { t -> i.removeExtra("data_watch")
            com.kekestudio.kimchi.tools.data.Proactive.testNow = runCatching { java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Seoul")).apply {
                val m = Regex("(\\d{4})-(\\d{2})-(\\d{2})T(\\d{1,2})").find(t)!!.groupValues; set(m[1].toInt(), m[2].toInt() - 1, m[3].toInt(), m[4].toInt(), 0, 0) } }.getOrNull()
            getSharedPreferences("kimchi_prefs", MODE_PRIVATE).edit().remove("data_follow_seen").apply()
            androidx.work.WorkManager.getInstance(this).enqueue(androidx.work.OneTimeWorkRequestBuilder<com.kekestudio.kimchi.tools.data.DataWatchWorker>().build())
        }
        // 가수 알림 시험: --es idol_watch "2026-11-20" (그날인 척 한 번 돌기) · --es idol_ticket "제목|링크" (티켓 10분 전 알림 바로)
        i?.getStringExtra("idol_watch")?.let { d -> i.removeExtra("idol_watch"); val app = applicationContext
            com.kekestudio.kimchi.tools.idol.IdolWatch.testToday = runCatching { java.time.LocalDate.parse(d) }.getOrNull()
            Thread { runCatching { com.kekestudio.kimchi.tools.idol.IdolWatch.runOnce(app) }.onFailure { android.util.Log.w("KB", "idol test: ${it.message}") }; runOnUiThread { msgs.clear(); msgs.addAll(store.messages()); render() } }.start() }
        i?.getStringExtra("idol_ticket")?.let { t -> i.removeExtra("idol_ticket"); val app = applicationContext; val p = t.split("|")
            Thread { com.kekestudio.kimchi.tools.idol.IdolWatch.fireTicket(app, "test:" + System.currentTimeMillis(), "🎟 ${p[0]} 10분 뒤 티켓 오픈", p.getOrElse(1) { "" }, p.getOrElse(2) { "" }); runOnUiThread { msgs.clear(); msgs.addAll(store.messages()); render() } }.start() }
        // 시험: 앱 언어 바꾸기(--es set_lang en|ja|zh-CN|zh-TW|ko|system)
        if (i?.hasExtra("test_dry") == true) { getSharedPreferences("kimchi_prefs", MODE_PRIVATE).edit().putBoolean("test_dry", i.getBooleanExtra("test_dry", false)).apply(); i.removeExtra("test_dry") }
        // 시험(디버그판만): AI 바꾸기(--es ai_set gemini[|모델]). 키는 명령줄에 남지 않게 앱 files/ai_test_key 파일로 받고 읽은 뒤 지운다
        if (BuildConfig.DEBUG) i?.getStringExtra("ai_set")?.let { v -> i.removeExtra("ai_set"); val id = v.substringBefore("|")
            val f = java.io.File(filesDir, "ai_test_key"); if (f.exists()) { AiProviders.setKey(this, id, f.readText().trim()); f.delete() }
            AiProviders.setCurrent(this, id); v.substringAfter("|", "").takeIf { it.isNotEmpty() }?.let { AiProviders.setModel(this, id, it) }
            android.util.Log.i("KB", "ai_set " + AiProviders.label(this)) }
        i?.getStringExtra("set_lang")?.let { l -> i.removeExtra("set_lang"); Lang.set(this, if (l == "system") "" else l); return }
        // 시험: 화면 열기(언어별 캡처) --es open_screen settings|friends|phone|taste|connect|tasks|memory|schedules|callguide
        i?.getStringExtra("open_screen")?.let { w -> i.removeExtra("open_screen"); when (w) {
            "settings" -> startActivity(Intent(this, SettingsActivity::class.java))
            "friends" -> showFriends()
            "phone" -> com.kekestudio.kimchi.phone.PhonePanel(this).show()
            "taste" -> startActivity(Intent(this, TasteActivity::class.java))
            "connect" -> showConnections()
            "tasks" -> showTasks()
            "memory" -> showMemory()
            "schedules" -> showSchedules()
            "callguide" -> startActivity(Intent(this, CallGuideActivity::class.java))
            "dolist" -> startActivity(Intent(this, DoListActivity::class.java))
            "booking" -> startActivity(Intent(this, ShopActivity::class.java))
            "menu" -> startActivity(Intent(this, MenuActivity::class.java))
            "chongmu" -> startActivity(Intent(this, ChongmuActivity::class.java))
            "foreign" -> startActivity(Intent(this, ForeignActivity::class.java))
            "onboarding" -> startActivity(Intent(this, OnboardingActivity::class.java).putExtra("preview_noai", true))
            "meeting" -> startActivity(Intent(this, com.kekestudio.kimchi.meeting.MeetingActivity::class.java).apply { i.getStringExtra("meeting_file")?.let { putExtra("test_import", it) } })
        }; return }
        // 시험용: 연결 화면의 사이트 로그인을 바로 연다(이름 앞부분으로 찾음)
        i?.getStringExtra("connect_site")?.let { n -> i.removeExtra("connect_site"); sites.firstOrNull { it.name.startsWith(n) }?.let { s -> scroll.post { connectSite(s) } } }
        if (i?.getBooleanExtra("connect_all", false) == true) { i.removeExtra("connect_all"); scroll.post { startLoginQueue() } }
        if (i?.getBooleanExtra("open_browser", false) == true) { i.removeExtra("open_browser"); browserPinned = true; browserAutoShow = true; showBrowser(); if (browserMini) setBrowserMini(false) }
        if (i?.getBooleanExtra("clear_chat", false) == true && helpBar != null) endHelp(false)
        if (i?.getBooleanExtra("clear_chat", false) == true) { i.removeExtra("clear_chat"); msgs.clear(); store.saveMessages(msgs); render() }
        // 시험용: 카드 JSON 을 그대로 대화에 그린다(시험 빌드에서만) → 카드 단추를 실제 서비스 호출 없이 눌러 볼 수 있다
        if (BuildConfig.DEBUG) i?.getStringExtra("test_card")?.let { j -> i.removeExtra("test_card")
            runCatching { org.json.JSONArray(j) }.getOrNull()?.let { msgs.add(Msg("assistant", "시험 카드", it)); store.saveMessages(msgs); render() } }
        val ask = i?.getStringExtra("ask")?.replace("\\n", "\n")?.takeIf { it.isNotBlank() } ?: return
        val solo = i.getBooleanExtra("solo", false)
        // 시험: 해줘 리스트 스킬로 보내기(--es skill "<한국어 부탁 문장>")
        val skill = i.getStringExtra("skill")?.let { k -> i.removeExtra("skill"); DoListSkills.playbook(k.substringBefore("\n")) + if (i.getBooleanExtra("form", false)) DoForms.RULE else "" }
        i.removeExtra("ask")
        scroll.post { send(ask, solo, skill) }
    }

    /** 홈 화면 위젯에서 들어옴: 🎤 바로 말하기 · 할 일 · 루틴 버튼 */
    private fun launchExtras(i: Intent?) {
        i ?: return
        if (ExaoneSetup.consumeStart(this, i)) startExaoneSetup()
        // 다른 앱이 보낸 신호면(JAI 표시가 없으면) 일을 시키는 값은 쓰지 않는다: 부탁 글·스킬·제안 표시·주소 열기·말로 듣기·루틴(2026-11-27 보안 점검)
        // 부탁 글은 버리지 않고 입력칸에 넣어만 둔다(보내기는 사용자가 누른다)
        if (!Trusted.ok(this, i)) {
            val typed = i.getStringExtra(DoListActivity.EXTRA_ASK)?.takeIf { it.isNotBlank() }
            listOf(DoListActivity.EXTRA_ASK, DoListActivity.EXTRA_SKILL, DoListActivity.EXTRA_TITLE, DoListActivity.EXTRA_FORM, Browser.EXTRA_WEB_URL, "idol_open", "w_voice", "w_routine", "self_update",
                ArchiveActivity.EXTRA_MESSAGE_TIME, ArchiveActivity.EXTRA_MESSAGE_ROLE).forEach { i.removeExtra(it) }
            if (typed != null) scroll.post { runCatching { input.setText(typed.take(2000)); input.setSelection(input.text.length) } }
        }
        // 바로 가기(앱 아이콘 길게 누르기)·빠른 설정 칸·기본 도우미(홈/전원 길게 누르기)로 열렸을 때
        val open = i.getStringExtra("open") ?: if (i.action == Intent.ACTION_ASSIST || i.action == Intent.ACTION_VOICE_COMMAND) "talk" else null
        if (open != null) {
            i.removeExtra("open"); if (i.action == Intent.ACTION_ASSIST || i.action == Intent.ACTION_VOICE_COMMAND) i.action = Intent.ACTION_MAIN
            scroll.post { when (open) {
                "talk" -> if (!busy) toggleTalk()
                "dolist" -> startActivity(Intent(this, DoListActivity::class.java))
                "booking" -> startActivity(Intent(this, ShopActivity::class.java))
                "menu" -> startActivity(Intent(this, MenuActivity::class.java))
                "foreign" -> startActivity(Intent(this, ForeignActivity::class.java))
                "browser" -> { browserPinned = true; browserAutoShow = true; showBrowser(); if (browserMini) setBrowserMini(false); browserTabPaint?.invoke(true) }
            } }
        }
        if (i.hasExtra(ArchiveActivity.EXTRA_MESSAGE_TIME)) {
            val time = i.getLongExtra(ArchiveActivity.EXTRA_MESSAGE_TIME, -1)
            val role = i.getStringExtra(ArchiveActivity.EXTRA_MESSAGE_ROLE)
            i.removeExtra(ArchiveActivity.EXTRA_MESSAGE_TIME)
            i.removeExtra(ArchiveActivity.EXTRA_MESSAGE_ROLE)
            if (role != null) pendingArchiveMessage = time to role
        }
        // 해줘 리스트에서 [부탁하기]: 그 부탁을 바로 시작
        i.getStringExtra(DoListActivity.EXTRA_ASK)?.takeIf { it.isNotBlank() }?.let { a ->
            val key = i.getStringExtra(DoListActivity.EXTRA_SKILL).orEmpty()
            val title = i.getStringExtra(DoListActivity.EXTRA_TITLE).orEmpty()
            val form = i.getBooleanExtra(DoListActivity.EXTRA_FORM, false)
            i.removeExtra(DoListActivity.EXTRA_ASK); i.removeExtra(DoListActivity.EXTRA_SKILL); i.removeExtra(DoListActivity.EXTRA_TITLE); i.removeExtra(DoListActivity.EXTRA_FORM)
            scroll.post {
                // 내 스킬(s:이름)은 저장해 둔 방법을 그대로 지시문에 붙인다
                val selectedSkill = if (key.startsWith("s:")) DoListSkills.COMMON + "\n[이 일의 절차 — 내 스킬. 그대로 따르고, 이번 답에는 skill suggest 를 내지 않는다]\n" + com.kekestudio.kimchi.friends.Skills.use(this, key.removePrefix("s:"))
                    else if (key.isNotEmpty()) DoListSkills.playbook(key) + if (form) DoForms.RULE else "" else null
                send(a, selectedSkill = selectedSkill, title = title)
            }
        }
        // 가수 알림(티켓 오픈 등)을 누름: 예매 화면을 앱 안 브라우저로 열기까지만(예매·결제는 사용자)
        i.getStringExtra(Browser.EXTRA_WEB_URL)?.let { url ->
            i.removeExtra(Browser.EXTRA_WEB_URL)
            if (android.net.Uri.parse(url).scheme in setOf("http", "https")) scroll.post { openInBrowser(url) }
        }
        i.getStringExtra("idol_open")?.takeIf { it.startsWith("https://") }?.let { u -> i.removeExtra("idol_open"); scroll.post { openInBrowser(u) } }
        if (i.getBooleanExtra("w_voice", false)) { i.removeExtra("w_voice"); scroll.post { withMic { voiceBot.listen() } } }
        if (i.getBooleanExtra("w_tasks", false)) { i.removeExtra("w_tasks"); scroll.post { showTasks() } }
        i.getStringExtra("w_routine")?.let { id ->
            i.removeExtra("w_routine")
            val r = Routines.find(this, id) ?: return@let
            scroll.post { send(getString(R.string.m_routine_ask, r.optString("name"), r.optString("prompt"))) }
        }
    }

    /** QR 로 외부 크롬 연결: kimchi://pair?u=…&t=… → 저장하고 바로 확인 */
    private fun pair(i: Intent?) {
        val d = i?.data ?: return
        if (d.scheme != "kimchi" || d.host != "pair") return
        val u = d.getQueryParameter("u").orEmpty(); val t = d.getQueryParameter("t").orEmpty()
        i.data = null
        if (!u.startsWith("https://") || t.length < 32) { android.widget.Toast.makeText(this, getString(R.string.m_qr_bad), android.widget.Toast.LENGTH_LONG).show(); return }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.m_pair_title))
            .setMessage(getString(R.string.m_pair_msg, android.net.Uri.parse(u).host.orEmpty()))
            .setPositiveButton(getString(R.string.m_pair_ok)) { _, _ ->
                com.kekestudio.kimchi.Prefs.run { mcpUrl = u; mcpToken = t }
                ExternalChrome.reset()
                Thread { val ok = ExternalChrome.alive(this)
                    runOnUiThread { android.widget.Toast.makeText(this, getString(if (ok) R.string.m_pair_done else R.string.m_pair_fail), android.widget.Toast.LENGTH_LONG).show() } }.start()
            }.setNegativeButton(getString(R.string.m_cancel), null).show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent); testAsk(intent); launchExtras(intent)
        if (intent.getBooleanExtra("open_connections", false)) { intent.removeExtra("open_connections"); showConnections() }
        if (intent.getBooleanExtra("open_drawer", false)) { intent.removeExtra("open_drawer"); showDrawer() }
        openChongmuSheet(intent)
    }
    /** 김치총무 화면에서 넘어온 관리 시트 열기 */
    private fun openChongmuSheet(i: Intent?) {
        val w = i?.getStringExtra(ChongmuActivity.EXTRA_SHEET) ?: return
        i.removeExtra(ChongmuActivity.EXTRA_SHEET)
        scroll.post { when (w) {
            "tasks" -> showTasks(); "schedules" -> showSchedules(); "connections" -> showConnections(); "memory" -> showMemory()
            "phone" -> com.kekestudio.kimchi.phone.PhonePanel(this).show()
        } }
    }

    override fun onDestroy() {
        com.kekestudio.kimchi.pc.PcLink.runner = null
        commands.forEach { (id, command) -> command.agent.cancel = true; waiting.release(id) }
        WorkService.stop(this)
        inputSession?.release()
        inputSession = null
        voiceBot.release()
        super.onDestroy()
    }

    override fun onStop() { Browser.uiActive = false; super.onStop() }

    /** 폰을 돌려도 화면을 새로 만들지 않는다(새로 만들면 하던 일이 끊긴다). 크기에 맞춰 다시 그리기만 한다 */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        rootLayout?.post { if (!isDestroyed) runCatching { render(); applyPaneHeight() } }
    }

    private var shown = false   // 앱 화면을 보고 있는가(안 보고 있을 때만 진행 중 알림을 띄운다)
    override fun onPause() {
        shown = false
        AiKeyAssist.detach(this)
        // 로그인 쿠키를 바로 저장(앱이 바로 꺼지거나 다시 깔려도 로그인이 풀리지 않게)
        runCatching { android.webkit.CookieManager.getInstance().flush() }
        if (voiceBot.talkMode) toggleTalk()
        WakeWordService.pause(this, false)
        friendHandler.removeCallbacks(friendLoop); com.kekestudio.kimchi.friends.FriendHub.onChat = null
        CallLearn.onCard = null
        super.onPause()
    }

    private var unlockedAt: Long
        get() = getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getLong("unlocked_at", 0L)
        set(v) { getSharedPreferences("kimchi_prefs", MODE_PRIVATE).edit().putLong("unlocked_at", v).apply() }
    private var locking = false

    /** 보안 3: 앱 잠금(지문·얼굴·화면잠금). 5분 안에 다시 열면 묻지 않음 */
    private fun checkLock() {
        return   // 앱 잠금은 사용자 지시로 꺼 둠(2026-11-12). 다시 쓰려면 이 줄을 지운다
        @Suppress("UNREACHABLE_CODE")
        if (!appLock || locking || System.currentTimeMillis() - unlockedAt < 5 * 60_000) return
        val bm = androidx.biometric.BiometricManager.from(this)
        val auth = androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (bm.canAuthenticate(auth) != androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS) return  // 화면잠금 없는 폰
        locking = true
        window.decorView.alpha = 0f
        val prompt = androidx.biometric.BiometricPrompt(this, androidx.core.content.ContextCompat.getMainExecutor(this), object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                locking = false; unlockedAt = System.currentTimeMillis(); window.decorView.alpha = 1f
            }
            override fun onAuthenticationError(code: Int, msg: CharSequence) { locking = false; finish() }
        })
        prompt.authenticate(androidx.biometric.BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.m_unlock, agentName)).setAllowedAuthenticators(auth).build())
    }

    private val friendLoop = object : Runnable {
        override fun run() {
            if (com.kekestudio.kimchi.friends.Friends.myId(this@MainActivity).isNotEmpty())
                Thread { runCatching { com.kekestudio.kimchi.friends.FriendHub.poll(this@MainActivity) } }.start()
            if (!busy) runCatching { checkLoginsLost() }
            // 실시간 연결이 살아 있으면 2분마다 확인만(요청 수·서버비 절약), 끊겨 있으면 20초마다
            friendHandler.postDelayed(this, if (com.kekestudio.kimchi.friends.RtcSignal.connected) 120_000 else 20_000)
        }
    }
    private val friendHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private var pendingArchiveMessage: Pair<Long, String>? = null

    override fun onPostResume() {
        super.onPostResume()
        val target = pendingArchiveMessage ?: return
        pendingArchiveMessage = null
        // onResume이 기기 기록을 다시 그린 뒤, 실제 배치된 말풍선으로 이동한다.
        scroll.post {
            val index = msgs.indexOfFirst { it.ts == target.first && it.role == target.second }
            val bubble = if (index >= 0) list.getChildAt(index) else null
            if (bubble != null) scroll.scrollTo(0, (bubble.top - dp(8)).coerceAtLeast(0))
            else toast(getString(R.string.history_missing))
        }
    }

    override fun onResume() {
        super.onResume()
        maybeStartSetup()
        maybeRenewExaone()
        window.decorView.post { AiKeyAssist.attach(this) }   // AI 키 쉽게 연결: 키 화면에서 복사하면 알아채 묻는다
        shown = true; WorkNotice.done(this)
        com.kekestudio.kimchi.friends.FriendHub.onChat = { t -> runOnUiThread { msgs.add(Msg("assistant", t)); store.saveMessages(msgs); render() } }
        ShortsAuto.onState = { on -> runOnUiThread {
            updateBrowserControl()
            if (on) { agentOpenedPreview = true; showBrowser() } else {
                if (expandedCommand == "shorts") expandedCommand = null
                finishToolPreview()
            }
        } }
        updateBrowserControl()
        CallLearn.onCard = { m -> runOnUiThread { msgs.add(m); store.saveMessages(msgs); render() } }
        friendHandler.removeCallbacks(friendLoop); friendHandler.post(friendLoop)
        runCatching { checkLoginsLost() }
        if (intent?.getBooleanExtra("open_connections", false) == true) { intent.removeExtra("open_connections"); showConnections() }
        openChongmuSheet(intent)
        // 💛 내 취향 화면 열기 · 먼저 추천 알림을 열었으면 그 종류는 '받아들임'(무시 횟수 0) · 1시간마다 먼저 추천
        if (intent?.getBooleanExtra("open_taste", false) == true) { intent.removeExtra("open_taste"); startActivity(Intent(this, TasteActivity::class.java)) }
        intent?.getStringExtra("nudge_kind")?.let { intent.removeExtra("nudge_kind"); TasteNudge.accepted(this, it) }
        TasteNudge.schedule(this)
        SelfUpdate.onAppOpen(this)   // 직접 설치판 자동 업데이트
        com.kekestudio.kimchi.friends.RtcSignal.keepOpen(this, true)
        com.kekestudio.kimchi.pc.PcLink.runner = { t -> runOnUiThread { if (!isDestroyed) send(t) } }   // PC 웹 화면에서 온 부탁도 이 대화에서 실행
        com.kekestudio.kimchi.friends.CallListenService.start(this)
        Browser.uiActive = true
        // "김치야" 듣기: 앱이 보일 때 켜 두고(마이크 서비스는 앱이 보일 때만 시작 가능), 앱 화면 음성과 겹치지 않게 쉰다
        if (WakeWordService.on(this) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            runCatching { startForegroundService(Intent(this, WakeWordService::class.java).putExtra("pause", true)) }
        KimchiWidget.refresh(this)
        checkLock()
        titleView.text = agentName
        if (!busy) { msgs.clear(); msgs.addAll(store.messages()); render() }
        if (!oauthLoggedIn && gptKey.isEmpty() && msgs.isEmpty()) render()
    }

    // ---------- 화면 ----------

    /** 키보드 보조 처리 상태(build 의 화면 높이 재기) */
    private var barsBottom = 0
    private var kbFallback = false

    private fun build(): View {
        val root = Ui.vbox(this).apply { setBackgroundColor(c(R.color.bg)) }
        // 안드로이드 15+ 는 화면이 막대·키보드 밑까지 그려져서 직접 여백을 준다(키보드가 대화를 가리지 않게)
        // 아래 여백은 "키보드 높이"를 그대로 믿지 않고, 이 화면이 실제로 키보드·아래 막대에 가려진 만큼만 준다.
        // 기기·OS 에 따라 창이 이미 키보드만큼 줄어든 채로 키보드 높이도 같이 알려 줘서(안드로이드 16, 갤럭시 A55) 여백이 두 번 들어가
        // 대화와 입력칸이 모두 사라지고 위 막대만 남았다(2026-11-26 테스터 보고). 반대로 높이를 안 알려 주는 기기에서는 입력칸이 키보드에 가렸다.
        val fitBottom = {
            val r = android.graphics.Rect(); root.getWindowVisibleDisplayFrame(r)
            val loc = IntArray(2); root.getLocationOnScreen(loc)
            if (root.height > 0 && r.bottom > 0) {
                val overlap = (loc[1] + root.height - r.bottom).coerceAtLeast(0)          // 이 화면 아래쪽이 가려진 높이(막대 또는 키보드)
                val screen = resources.displayMetrics.heightPixels.coerceAtLeast(root.rootView.height)
                val kbUp = screen - r.bottom > screen * 0.15f                             // 붙어 있는 키보드가 올라와 있나(떠 있는 키보드는 아님)
                val want = if (overlap > root.height * 0.7f) barsBottom else overlap     // 말이 안 되는 값이면 막대 여백만
                if (root.paddingBottom != want) root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, want)
                val tabsWant = if (kbUp) View.GONE else View.VISIBLE
                if (tabs != null && tabs?.visibility != tabsWant) tabs?.visibility = tabsWant
                if (kbUp && !kbFallback) scroll.post { scroll.scrollTo(0, list.height) }
                kbFallback = kbUp
            }
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
            val bars = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            barsBottom = bars.bottom
            if (v.paddingLeft != bars.left || v.paddingTop != bars.top || v.paddingRight != bars.right) v.setPadding(bars.left, bars.top, bars.right, v.paddingBottom)
            if (v.paddingBottom == 0 && !kbFallback) v.setPadding(bars.left, bars.top, bars.right, bars.bottom)   // 첫 배치 전 기본값
            v.post(fitBottom)
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        root.viewTreeObserver.addOnGlobalLayoutListener { fitBottom() }

        // 위: 이름 + 기억 / 할 일 / 설정
        val top = android.widget.FrameLayout(this).apply { setPadding(dp(12), dp(8), dp(12), dp(6)) }
        titleView = text(getString(R.string.app_name), 20f, c(R.color.ink), true).apply { visibility = View.GONE }
        talkBtn = imgBtn(R.drawable.ic3_t_voice, getString(R.string.m_cd_talk)) { toggleTalk() }
        // 왼쪽 ☰: 모든 메뉴
        top.addView(iconBtn(R.drawable.ic5_list_bold, getString(R.string.m_cd_more)) { showDrawer() },
            android.widget.FrameLayout.LayoutParams(dp(44), dp(44), Gravity.START or Gravity.CENTER_VERTICAL))
        // 가운데: JAI 얼굴(깜빡임·일하는 중 움직임) + 이름 알약(누르면 나의 JAI)
        val face = Ui.vbox(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setOnClickListener { startActivity(Intent(this@MainActivity, MyActivity::class.java)) } }
        dotFace = DotFace(this); face.addView(dotFace, lp(dp(48), dp(48)))
        agentCaption = text(getString(R.string.app_name), 12f, c(R.color.ink), true).apply {
            setOnClickListener {
                val jobs = commands.values.toList()
                if (jobs.isNotEmpty()) androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle(getString(R.string.m_stop)).setItems(jobs.map { it.request.text.take(60) }.toTypedArray()) { _, i ->
                        val job = jobs[i]
                        job.agent.cancel = true
                        if (job.session.ownsPhone && helpBar != null) endHelp(false)
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
            isClickable = false
            setPadding(dp(10), dp(2), dp(10), dp(3)); background = round(c(R.color.soft), dp(12).toFloat(), c(R.color.bg), dp(2))
        }
        face.addView(agentCaption, lp(WRAP, WRAP).apply { topMargin = -dp(7) })
        top.addView(face, android.widget.FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        // 오른쪽: 친구
        top.addView(text(getString(R.string.m_top_friends), 14f, c(R.color.ink), true).apply {
            gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0); background = round(c(R.color.card), dp(22).toFloat()); setOnClickListener { showFriends() }
        }, android.widget.FrameLayout.LayoutParams(WRAP, dp(44), Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(top)
        // 🚀 끝까지 켜져 있는 동안 늘 보이는 띠(누르면 끔)
        autoBand = text("", 13f, 0xFFFFFFFF.toInt(), true).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(c(R.color.brand)); visibility = View.GONE
        }
        root.addView(autoBand, lp(MATCH, WRAP))
        // 💬 내 이름으로 자동 답장 중인 문자 대화가 있으면 늘 보이는 띠(누르면 모두 그만)
        chatBand = text("", 13f, c(R.color.ink), true).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8))
            setBackgroundColor(c(R.color.help)); visibility = View.GONE
            setOnClickListener {
                SmsChat.active(this@MainActivity).forEach { SmsChat.stop(this@MainActivity, it.optString("number")) }
                android.widget.Toast.makeText(this@MainActivity, getString(R.string.m_chat_stopped), android.widget.Toast.LENGTH_SHORT).show(); paintChatBand()
            }
        }
        root.addView(chatBand, lp(MATCH, WRAP))

        // 대화
        list = Ui.vbox(this).apply { setPadding(dp(14), dp(6), dp(14), dp(16)); setOnClickListener { hideKb() } }
        scroll = ScrollView(this).apply { addView(list); isFillViewport = true
            // 대화를 만지거나 끌면 키보드 내리기
            setOnTouchListener { _, e -> if (e.action == android.view.MotionEvent.ACTION_DOWN) hideKb(); false } }
        // 대화 칸 + 맨 아래로 버튼
        val chatArea = android.widget.FrameLayout(this)
        chatArea.addOnLayoutChangeListener { _, _, top, _, bottom, _, ot, _, ob ->
            if (bottom - top == ob - ot) return@addOnLayoutChangeListener
            val small = bottom - top < dp(300)
            if (small != chatSmall) { chatSmall = small; chatArea.post { fitFloating() } }
        }
        chatArea.addView(scroll, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        val down = iconBtn(R.drawable.ic5_caret_down, "", c(R.color.soft), c(R.color.ink), 12) { scroll.smoothScrollTo(0, list.height) }.apply {
            visibility = View.GONE; elevation = dp(6).toFloat()
        }
        chatArea.addView(down, android.widget.FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(0, 0, 0, dp(12)) })
        // 입력칸이 숨었을 때 다시 꺼내는 버튼
        showInputBtn = text("⌨️", 22f).apply {
            gravity = Gravity.CENTER; visibility = View.GONE
            background = round(c(R.color.card), dp(26).toFloat(), c(R.color.line), dp(1)); elevation = dp(6).toFloat()
            setOnClickListener { setInputShown(true) }
        }
        chatArea.addView(showInputBtn, android.widget.FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(16), dp(70)) })
        // ⌨ 아래 바로 녹음: 누르면 듣고, 말하는 대로 옆에 글자가 뜨고, 끝나면 바로 보낸다
        floatMic = text("🎤", 22f).apply {
            gravity = Gravity.CENTER; visibility = View.GONE
            background = round(c(R.color.me), dp(26).toFloat(), c(R.color.line), dp(1)); elevation = dp(6).toFloat()
            setOnClickListener { if (listening) voiceBot.stopListening() else withMic { voiceBot.listen() } }
        }
        chatArea.addView(floatMic, android.widget.FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(16), dp(12)) })
        liveCap = text("", 15f, c(R.color.ink)).apply {
            visibility = View.GONE; maxLines = 3
            background = round(c(R.color.card), dp(20).toFloat()); elevation = dp(6).toFloat()
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        chatArea.addView(liveCap, android.widget.FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(16), 0, dp(78), dp(14)) })
        scroll.viewTreeObserver.addOnScrollChangedListener {
            val gap = list.height - (scroll.scrollY + scroll.height)
            down.visibility = if (gap > dp(200)) View.VISIBLE else View.GONE
        }
        root.addView(chatArea, lp(MATCH, 0, 1f))

        commandTitles = Ui.vbox(this).apply { tag = "command_titles" }
        commandTitleScroll = ScrollView(this).apply {
            visibility = View.GONE
            addView(commandTitles)
        }
        root.addView(commandTitleScroll, lp(MATCH, WRAP))

        // 앱 안 브라우저(네이버·쿠팡 로그인은 여기서 사용자가 직접)
        browserPane = Ui.vbox(this).apply { visibility = View.GONE; setBackgroundColor(c(R.color.card)) }
        val bbar = Ui.hbox(this).apply { minimumHeight = dp(32); setPadding(dp(6), dp(2), dp(6), dp(2)); setBackgroundColor(c(R.color.card)) }
        // 뒤로·앞으로·새로고침(못 가는 쪽은 흐리게) · 크게 · 접기 · 닫기
        val backBtn = topBtn(R.drawable.ic5_arrow_left, getString(R.string.m_cd_back)) { if (webView.canGoBack()) webView.goBack() }
        val fwdBtn = topBtn(R.drawable.ic5_arrow_right, getString(R.string.m_cd_fwd)) { if (webView.canGoForward()) webView.goForward() }
        manualNavigation = Ui.hbox(this)
        manualNavigation.addView(backBtn); manualNavigation.addView(fwdBtn)
        manualNavigation.addView(topBtn(R.drawable.ic5_arrow_clockwise, getString(R.string.m_cd_reload)) { webView.reload() })
        manualNavigation.addView(topBtn(R.drawable.ic5_plus_bold, getString(R.string.m_cd_newtab)) { if (addTab()) webView.loadUrl("https://m.naver.com") else android.widget.Toast.makeText(this, getString(R.string.m_tab_max, Browser.MAX_TABS), android.widget.Toast.LENGTH_SHORT).show() })
        navPaint = { backBtn.alpha = if (webView.canGoBack()) 1f else 0.3f; fwdBtn.alpha = if (webView.canGoForward()) 1f else 0.3f }
        bbar.addView(manualNavigation)
        liveBrowserLabel = text("미리보기", 12f, c(R.color.sub), true).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(8), 0, 0, 0); isSingleLine = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        bbar.addView(liveBrowserLabel, lp(0, MATCH, 1f))

        // 크게/보통: 한 번 누르면 화면 거의 전부, 다시 누르면 원래 크기(끌어서 맞춘 크기가 있으면 그 크기)
        bbar.addView(topBtn(R.drawable.ic5_arrows_out_simple, getString(R.string.m_cd_resize)) {
            if (browserMini) setBrowserMini(false)
            paneBig = !paneBig; applyPaneHeight()
        })
        miniBtn = topBtn(R.drawable.ic5_caret_down, "") { setBrowserMini(!browserMini) }
        bbar.addView(miniBtn)
        closePreviewBtn = topBtn(R.drawable.ic5_x, getString(R.string.m_close)) { browserPinned = false; closeBrowser(); browserTabPaint?.invoke(false) }
        bbar.addView(closePreviewBtn)
        // 손잡이: 위아래로 끌어 브라우저 창 크기를 맞춘다(2026-11-26 테스터 "브라우저 창 크기 조절이 되면 좋겠어요"). 맞춘 크기는 기억한다
        val grip = android.widget.FrameLayout(this).apply {
            setBackgroundColor(c(R.color.card)); contentDescription = getString(R.string.m_cd_resize)
            addView(View(context).apply { background = Ui.round(c(R.color.sub), dp(2).toFloat()); alpha = 0.6f }, android.widget.FrameLayout.LayoutParams(dp(44), dp(4), Gravity.CENTER))
        }
        var gripY = 0f; var gripH = 0
        grip.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { if (browserMini) setBrowserMini(false); gripY = e.rawY; gripH = browserPane.height; v.parent?.requestDisallowInterceptTouchEvent(true); true }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val avail = rootLayout?.height?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
                    val h = (gripH + (gripY - e.rawY)).toInt().coerceIn(dp(140), (avail * 0.88f).toInt())
                    paneBig = false; paneUser = h.toFloat() / avail
                    (browserPane.layoutParams as LinearLayout.LayoutParams).let { l -> if (l.height != h) { l.height = h; browserPane.layoutParams = l } }
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    getSharedPreferences("kimchi_prefs", MODE_PRIVATE).edit().putFloat("browser_pane_frac", paneUser).apply(); v.performClick(); true
                }
                else -> false
            }
        }
        browserPane.addView(grip, lp(MATCH, dp(18)))
        browserPane.addView(bbar)
        browserStatus = text("", 13f, c(R.color.sub), true).apply {
            setBackgroundColor(c(R.color.card)); setPadding(dp(16), dp(4), dp(16), dp(8)); visibility = View.GONE; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        browserPane.addView(browserStatus, lp(MATCH, WRAP))
        tabStrip = Ui.hbox(this).apply { setPadding(dp(8), 0, dp(8), dp(6)) }
        tabScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; visibility = View.GONE; setBackgroundColor(c(R.color.card)); addView(tabStrip) }
        browserPane.addView(tabScroll, lp(MATCH, WRAP))
        webView = android.webkit.WebView(this)
        webTabs.add(webView)
        // 웹 화면 + 작업 표시(SF 풍 덧씌우기·자세한 기록): 비서가 일하는 동안만 덧씌운다
        val webWrap = object : android.widget.FrameLayout(this) {
            override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean =
                agentControlsBrowser || super.dispatchTouchEvent(event)
            override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean =
                agentControlsBrowser || super.dispatchGenericMotionEvent(event)
            override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
                agentControlsBrowser || super.dispatchKeyEvent(event)
        }.apply { setBackgroundColor(0xFF05070A.toInt()) }
        webWrap.addView(webView, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        webWrapBox = webWrap
        hud = WorkHud(this).apply { visibility = View.GONE }
        webWrap.addView(hud, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        hudLog = TextView(this).apply {
            visibility = View.GONE; typeface = android.graphics.Typeface.MONOSPACE; textSize = 11f; setTextColor(0xFFEAF2FF.toInt())
            setLineSpacing(dp(2).toFloat(), 1f); setPadding(dp(14), dp(8), dp(14), dp(10)); maxLines = 6
            setShadowLayer(dp(3).toFloat(), 0f, 0f, 0xFF000000.toInt())
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xD9000000.toInt(), 0xB3000000.toInt(), 0x66000000))
            isClickable = false
        }
        // 기록은 웹 화면에 겹쳐서(오버레이) 아래쪽에 띄운다(2026-11-14 사용자 지시)
        webWrap.addView(hudLog, android.widget.FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        browserPane.addView(webWrap, lp(MATCH, 0, 1f))
        Browser.attach(webView)
        // 페이지가 바뀔 때마다 뒤로·앞으로 상태를 다시 칠한다
        webView.viewTreeObserver.addOnGlobalLayoutListener { navPaint(); tabNames() }
        Browser.tabHost = object : Browser.TabHost {
            override fun add() = addTab()
            override fun use(i: Int) = useTab(i)
            override fun close(i: Int) = closeTab(i)
            override fun list() = webTabs.map { tabName(it) }
            override fun active() = webTabs.indexOf(webView)
        }
        // 비서가 브라우저를 쓰면(해줘·스킬·검색·장소 찾기 어느 것이든) 반쪽 화면에 반투명으로 보여 준다. 사용자 도움을 기다리는 중만 빼고
        Browser.onShow = {
            updateBrowserControl()
            if (browserAutoShow && !hideThisRun) {
                if (browserInUse) agentOpenedPreview = true
                showBrowser()
                if (browserMini) setBrowserMini(false)
                updateBrowserControl()   // 방금 켠 라이브 화면을 바로 펼치고 효과를 켠다(위 호출은 켜기 전 상태였다)
            }
        }
        // 예전 버전에서 닫기를 눌러 꺼진 '작업 화면 보기'를 한 번 되살린다
        getSharedPreferences("kimchi_prefs", MODE_PRIVATE).let { sp -> if (!sp.getBoolean("work_view_v2", false)) sp.edit().putBoolean("work_view_v2", true).putBoolean("browser_auto_show", true).apply() }
        Browser.onHelp = { reason -> showHelpBar(reason) }
        Browser.policy = { false to autoPayLimit }   // 결제·주문·예약 확정은 끝까지 모드여도 항상 사용자가 누른다(2026-11-14 사용자 지시)
        Browser.onPageDone = { url -> checkConnections(url) }
        Browser.onConnect = { n, u -> connectByChat(n, u) }
        Browser.isConnected = { n -> sites.firstOrNull { it.name == n }?.let { isOn(it) } == true }
        Browser.onConnections = { showConnections() }
        Browser.connectRows = { n -> connectRowsFor(if (n == "@last") lastConnected else n) }
        Browser.onStatus = { s -> browserStatus.text = s; browserStatus.visibility = if (helpBar == null && !agentControlsBrowser) View.VISIBLE else View.GONE; hudLine(s) }
        root.addView(browserPane, lp(MATCH, if (resources.configuration.smallestScreenWidthDp >= 600) (resources.displayMetrics.heightPixels * 0.45f).toInt() else minOf(dp(220), (resources.displayMetrics.heightPixels * 0.32f).toInt())))
        browserPinned = false   // 켤 때는 닫힌 채로(네이버 첫 화면이 화면 반을 가리지 않게). 열어 두는 것은 켜 있는 동안만
        // 키보드가 올라와 화면이 줄면 브라우저 높이도 줄여서 위쪽(입력칸·제목)이 잘리지 않게
        rootLayout = root
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop && browserPane.visibility == View.VISIBLE && !browserMini) root.post { applyPaneHeight() }
        }

        // 빠른 부탁
        val chips = Ui.hbox(this).apply { setPadding(dp(12), dp(4), dp(12), dp(4)) }
        val autoBtn = text("", 14f, c(R.color.ink), true).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        fun paintAuto() {
            autoBtn.text = getString(if (autoMode) R.string.m_auto_on else R.string.m_auto_off)
            autoBtn.setTextColor(if (autoMode) 0xFFFFFFFF.toInt() else c(R.color.ink))
            autoBtn.background = round(if (autoMode) c(R.color.brand) else c(R.color.card), dp(20).toFloat(), c(R.color.line), if (autoMode) 0 else dp(1))
        }
        fun paintAll() {
            paintAuto()
            autoBand.text = getString(R.string.m_auto_band, "%,d".format(autoPayLimit))
            autoBand.visibility = if (autoMode) View.VISIBLE else View.GONE
        }
        paintAll(); autoBtnView = autoBtn
        autoBand.setOnClickListener { autoMode = false; paintAll() }
        autoBtn.setOnClickListener {
            if (autoMode) { autoMode = false; paintAll(); return@setOnClickListener }
            // 켜기 전에 무엇까지 하는지 확인
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.m_auto_title))
                .setMessage(getString(R.string.m_auto_msg, "%,d".format(autoPayLimit)))
                .setPositiveButton(getString(R.string.m_auto_turn_on)) { _, _ -> autoMode = true; paintAll() }
                .setNeutralButton(getString(R.string.m_auto_limit)) { _, _ -> startActivity(Intent(this, SettingsActivity::class.java)) }
                .setNegativeButton(getString(R.string.m_cancel), null).show()
        }
        chips.addView(autoBtn, lp(WRAP, WRAP).apply { marginEnd = dp(8); topMargin = dp(4); bottomMargin = dp(4) })
        chips.addView(text(getString(R.string.m_chip_friends), 14f, c(R.color.ink), true).apply { setPadding(dp(14), dp(10), dp(14), dp(10)); background = round(c(R.color.card), dp(20).toFloat()); setOnClickListener { showFriends() } }, lp(WRAP, WRAP).apply { marginEnd = dp(8); topMargin = dp(4); bottomMargin = dp(4) })
        chips.addView(text(getString(R.string.m_chip_phone), 14f, c(R.color.ink), true).apply { setPadding(dp(14), dp(10), dp(14), dp(10)); background = round(c(R.color.card), dp(20).toFloat()); setOnClickListener { com.kekestudio.kimchi.phone.PhonePanel(this@MainActivity).show() } }, lp(WRAP, WRAP).apply { marginEnd = dp(8); topMargin = dp(4); bottomMargin = dp(4) })
        listOf(
            // 특정 예시가 아니라 누구나 쓰는 말머리: 눌러서 채운 뒤 뒤를 이어 쓴다
            // 글·부탁 문장은 앱 언어로(AI 가 그 언어로 답함). 외국인에겐 네이버 예약 대신 한국어 문자 번역
            Triple(R.drawable.ic3_cart, R.string.m_chip_coupang, R.string.m_ask_coupang),
            Triple(R.drawable.ic3_cart, R.string.m_chip_lowest, R.string.m_ask_lowest),
            Triple(R.drawable.ic3_restaurant, R.string.m_chip_restaurant, R.string.m_ask_restaurant),
            Triple(R.drawable.ic3_sms, R.string.m_chip_sms, R.string.m_ask_sms),
            if (Lang.isKo(this)) Triple(R.drawable.ic3_salon, R.string.m_chip_naver, R.string.m_ask_naver)
            else Triple(R.drawable.ic3_sms, R.string.m_chip_translate, R.string.m_ask_translate),
            Triple(R.drawable.ic3_hospital, R.string.m_chip_hospital, R.string.m_ask_hospital),
            Triple(R.drawable.ic3_train, R.string.m_chip_train, R.string.m_ask_train),
            Triple(R.drawable.ic3_meeting, R.string.m_chip_meeting, R.string.m_ask_meeting),
            Triple(R.drawable.ic3_alarm, R.string.m_chip_alarm, R.string.m_ask_alarm),
            Triple(R.drawable.ic3_code, R.string.m_chip_code, R.string.m_ask_code),
            Triple(R.drawable.ic3_cart, R.string.m_chip_parcel, R.string.m_ask_parcel),
            Triple(R.drawable.ic3_weather, R.string.m_chip_weather, R.string.m_ask_weather),
        ).map { (icon, l, a) -> Triple(icon, getString(l), getString(a)) }.forEach { (icon, label, ask) ->
            val chip = Ui.hbox(this).apply {
                background = round(c(R.color.card), dp(20).toFloat())
                setPadding(dp(8), dp(6), dp(14), dp(6))
                // 바로 보내지 않고 입력칸에 채워 고칠 틈을 준다
                setOnClickListener {
                    setInputShown(true); input.setText(ask); input.setSelection(ask.length); input.requestFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(input, 0)
                }
            }
            chip.addView(img(icon), lp(dp(28), dp(28)).apply { marginEnd = dp(6) })
            chip.addView(text(label, 14f, c(R.color.ink), true))
            chips.addView(chip, lp(WRAP, WRAP).apply { marginEnd = dp(8); topMargin = dp(4); bottomMargin = dp(4) })
        }
        inputArea = Ui.vbox(this)
        val chipRow = Ui.hbox(this)
        // 입력칸은 늘 아래에 보인다(접기·떠 있는 버튼 없음)
        chipRow.setPadding(dp(8), 0, 0, 0)
        chipRow.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, lp(0, WRAP, 1f))
        // 지금 상태 줄: 입력칸 바로 위에 늘 보인다(일하는 중이면 지금 단계·걸린 초, 아니면 대기·방금 끝난 것)
        statusLine = text("", 13f, c(R.color.sub)).apply {
            setPadding(dp(24), dp(4), dp(24), dp(2)); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE; setOnClickListener { scroll.post { scroll.scrollTo(0, list.height) } }
        }
        root.addView(statusLine, lp(MATCH, WRAP))
        paintStatus()
        root.addView(inputArea, lp(MATCH, WRAP))
        tabs = tabBar(0); root.addView(tabs, lp(MATCH, WRAP))

        // 입력: 둥근 칸 하나 안에 첨부 · 글 · 마이크 · 보내기
        // 입력칸은 바탕과 확실히 구분되게: 더 밝은 칸 + 테두리(2026-11-26 테스터 "쓰는 글자가 안 보여요")
        val bar = Ui.hbox(this).apply { setPadding(dp(4), dp(4), dp(6), dp(4)); background = round(c(R.color.soft), dp(28).toFloat(), 0xFF4A4F5A.toInt(), dp(1)) }
        bar.addView(com.kekestudio.kimchi.phone.AttachButton.make(this) { com.kekestudio.kimchi.phone.PhonePanel(this).show() }, lp(dp(44), dp(44)))
        input = EditText(this).apply {
            hint = getString(R.string.m_hint)
            typeface = regular(); textSize = 17f
            // 글자는 순백, 안내 글은 밝은 회색, 깜박이는 줄은 빨강: 기기 테마·글꼴 설정과 상관없이 어두운 칸 위에서 보이게 색을 못 박는다
            setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xFFB4BAC4.toInt()); setLinkTextColor(0xFFFFFFFF.toInt())
            highlightColor = 0x66F2452E
            if (android.os.Build.VERSION.SDK_INT >= 29) textCursorDrawable = android.graphics.drawable.GradientDrawable().apply { setColor(c(R.color.brand)); setSize(dp(2), dp(22)) }
            background = null
            setPadding(dp(4), dp(10), dp(8), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            // 가로 화면에서 키보드가 화면 전체를 덮는 검은 입력 화면(전체 화면 편집)을 쓰지 않는다(2026-11-26 테스터 "질문할 때 써지는 화면이 검정화면으로 보여요")
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { sendTyped(); true } else false }
            // 쓰는 동안 입력칸 테두리를 밝게: 어두운 화면에서 어디에 쓰는지 바로 보이게
            setOnFocusChangeListener { _, has -> bar.background = round(c(R.color.soft), dp(28).toFloat(), if (has) c(R.color.brand) else 0xFF4A4F5A.toInt(), dp(if (has) 2 else 1)) }
        }
        bar.addView(input, lp(0, WRAP, 1f))
        // 듣는 중에 다시 누르면 지금까지 들은 말로 끝내고 보낸다
        micBtn = iconBtn(R.drawable.ic5_microphone, getString(R.string.m_cd_mic), 0, c(R.color.iconInk), 10) { if (listening) voiceBot.stopListening() else withMic { voiceBot.listen() } }
        bar.addView(micBtn, lp(dp(44), dp(44)))
        sendBtn = iconBtn(R.drawable.ic5_arrow_up_bold, getString(R.string.m_cd_send), c(R.color.ink), c(R.color.bg), 11) { sendTyped() }
        bar.addView(sendBtn, lp(dp(40), dp(40)).apply { marginStart = dp(2) })
        inputArea.addView(bar, lp(MATCH, WRAP).apply { setMargins(dp(16), dp(4), dp(16), dp(8)) })
        return root
    }

    // ---- 카드가 쓰는 것(CardHost) ----
    override val act get() = this
    override fun save() = store.saveMessages(msgs)
    override fun refresh() = render()
    override fun send(text: String) = send(text, false)
    private lateinit var manualNavigation: LinearLayout
    private lateinit var liveBrowserLabel: TextView
    private lateinit var agentCaption: TextView
    private lateinit var closePreviewBtn: View
    private var paymentInput = false
    private var preparingOrder: kotlinx.coroutines.Job? = null
    private lateinit var commandTitles: LinearLayout
    private lateinit var commandTitleScroll: ScrollView
    private var expandedCommand: String? = null
    private var checkoutTitle: String? = null
    private var inputSession: CommandSession? = null
    private val browserCommand: String? get() = when {
        checkoutOwnsPhone -> "checkout"
        ShortsAuto.running -> "shorts"
        else -> commands.entries.firstOrNull { it.value.session.ownsPhone }?.key
    }

    private fun paintCommandTitles() {
        if (!::commandTitles.isInitialized) return
        val owner = browserCommand.takeIf { agentOpenedPreview && browserPane.visibility == View.VISIBLE }
        val rows = commands.map { it.key to it.value.request.text }.toMutableList()
        checkoutTitle?.let { rows.add("checkout" to it) }
        if (ShortsAuto.running) rows.add("shorts" to "쇼츠 계속 보기")
        commandTitles.removeAllViews()
        for ((id, request) in rows) {
            val title = request.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                .substringBefore(" (https://").trim().take(36)
            val canExpand = id == owner && helpBar == null && !paymentInput
            val expanded = canExpand && id == expandedCommand
            commandTitles.addView(text(title, 12f, c(R.color.ink)).apply {
                gravity = Gravity.CENTER_VERTICAL
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(14), 0, dp(14), 0)
                if (canExpand) {
                    val action = if (expanded) "접기" else "크게 보기"
                    text = (if (expanded) "▾ " else "▸ ") + title
                    contentDescription = "$title · $action"
                    setOnClickListener {
                        expandedCommand = if (expandedCommand == id) null else id
                        updateBrowserControl()
                    }
                }
            }, lp(MATCH, dp(28)))
        }
        commandTitleScroll.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        val params = commandTitleScroll.layoutParams
        val height = dp(28 * minOf(3, rows.size))
        if (params.height != height) { params.height = height; commandTitleScroll.layoutParams = params }
    }
    private var checkoutOwnsPhone = false
    private val browserInUse get() = commands.values.any { it.session.ownsPhone } || checkoutOwnsPhone || ShortsAuto.running
    private val agentControlsBrowser get() = browserInUse && helpBar == null && !paymentInput

    private fun paymentInputVisible(show: Boolean) {
        if (paymentInput == show) return
        paymentInput = show
        updateBrowserControl()
        applyPaneHeight()
    }

    /** 라이브 화면을 알아서 펼쳐 준 부탁(사용자가 접으면 그 부탁 동안은 다시 펼치지 않는다) */
    private var autoExpanded: String? = null

    private fun updateBrowserControl() {
        if (!::webWrapBox.isInitialized) return
        // 비서가 브라우저를 쓰기 시작하면 라이브 화면을 바로 펼친다. 제목 줄만 남기고 접어 둔 탓에
        // 홀로그램·LIVE 효과가 한 번도 보이지 않았다(2026-11-20 사용자 "라이브 기능 애니메이션 효과가 다 없어졌어")
        val running = browserCommand.takeIf { agentOpenedPreview }
        if (running == null) autoExpanded = null
        else if (running != autoExpanded) { autoExpanded = running; expandedCommand = running }
        val locked = agentControlsBrowser
        val status = getString(R.string.agent_working)
        agentCaption.text = if (locked || busy) status else getString(R.string.app_name)
        agentCaption.isClickable = busy
        liveBrowserLabel.text = when {
            paymentInput -> "✋ 직접 조작 · 쿠페이 인증"
            helpBar != null -> "✋ 직접 조작 · 끝나면 비서가 이어서 해요"
            locked -> "● 라이브 · $status"
            else -> "미리보기"
        }
        // 비서가 움직일 때(붉은 홀로그램·LIVE)와 사람이 직접 할 때(원래 화면 + 초록 테두리)를 다르게 보여 준다
        val byHand = browserInUse && !locked
        liveBrowserLabel.setTextColor(c(if (locked) R.color.brand else if (byHand) R.color.ok else R.color.sub))
        webWrapBox.foreground = if (byHand) android.graphics.drawable.GradientDrawable().apply { setColor(0); setStroke(dp(3), c(R.color.ok)) } else null
        manualNavigation.visibility = if (browserInUse) View.GONE else View.VISIBLE
        miniBtn.visibility = if (browserInUse) View.GONE else View.VISIBLE
        closePreviewBtn.visibility = if (browserInUse && !ShortsAuto.running) View.GONE else View.VISIBLE
        tabScroll.visibility = if (!browserInUse && webTabs.size > 1) View.VISIBLE else View.GONE
        webWrapBox.importantForAccessibility = if (locked) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        webWrapBox.descendantFocusability = if (locked) android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS else android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        if (locked && webWrapBox.hasFocus()) webWrapBox.clearFocus()
        val effects = locked && expandedCommand != null && expandedCommand == browserCommand
        if (holoOn != effects) holo(effects)
        hud.visibility = if (effects) View.VISIBLE else View.GONE
        hudLog.visibility = if (effects && hudLines.isNotEmpty()) View.VISIBLE else View.GONE
        if (locked) browserStatus.visibility = View.GONE
        if (!browserInUse) hudLines.clear()
        paintCommandTitles()
        applyPaneHeight()
    }

    override fun prepareProductOrder(offer: JSONObject, onAccepted: () -> Unit) {
        if (preparingOrder?.isActive == true || ShortsAuto.running) { toast(getString(R.string.agent_working)); return }
        onAccepted()
        checkoutTitle = offer.optString("title").ifBlank { "선택한 상품" } + " 주문"
        paintCommandTitles()
        val session = CommandSession()
        preparingOrder = lifecycleScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val result = try {
                kotlinx.coroutines.runInterruptible(Dispatchers.IO) { session.acquire() }
                checkoutOwnsPhone = true
                thinkT0 = System.currentTimeMillis()
                updateBrowserControl()
                agentOpenedPreview = true
                hudLine("선택한 상품의 주문서 준비")
                val url = offer.optString("url")
                val seller = MarketPurchase.seller(url)
                when {
                    seller == "쿠팡" -> CoupangCheckout.prepare(webView, offer, ::loadPreview, onAuthentication = ::paymentInputVisible)
                    seller != null && seller == offer.optString("source") -> {
                        loadPreview(MarketPurchase.productUrl(url))
                        kotlinx.coroutines.runInterruptible(Dispatchers.IO) { MarketCheckout.prepare(offer) }
                    }
                    else -> "판매처 상품 주소를 확인하지 못했어요."
                }
            } finally {
                if (helpBar != null && checkoutOwnsPhone) endHelp(false)
                checkoutTitle = null
                if (expandedCommand == "checkout") expandedCommand = null
                checkoutOwnsPhone = false
                preparingOrder = null
                paymentInputVisible(false)
                updateBrowserControl()
                if (session.ownsPhone) finishToolPreview()
                session.release()
                if (!isDestroyed && !recoveryPending) list.post { if (!busy) startNextWaiting() }
            }
            if (result == CoupangCheckout.COMPLETE) LearnedWorkflows.purchase(this@MainActivity)
            val cards = JSONArray()
            if (result == CoupangCheckout.UNCONFIRMED) {
                val link = JSONObject().put("title", "쿠팡 주문 내역 확인").put("url", CoupangCheckout.HISTORY)
                cards.put(JSONObject().put("type", "links").put("title", "주문 확인").put("items", JSONArray().put(link)))
            }
            msgs.add(Msg("assistant", result, cards)); store.saveMessages(msgs); render(appendOnly = true)
        }
        preparingOrder?.start()
    }

    override fun openInBrowser(url: String) {
        if (browserInUse || inputSession != null) { toast(getString(R.string.agent_working)); return }
        agentOpenedPreview = false
        loadPreview(url)
    }

    private fun loadPreview(url: String) { browserAutoShow = true; if (browserMini) setBrowserMini(false); showBrowser(); webView.loadUrl(url) }

    override fun img(res: Int) = android.widget.ImageView(this).apply {
        setImageResource(res); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
    }

    private fun imgBtn(res: Int, name: String, on: () -> Unit) = img(res).apply {
        contentDescription = name; tooltipText = name
        setPadding(dp(10), dp(11), dp(10), dp(11))
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x22F2553F), null,
            android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape()))
        setOnClickListener { on() }
        layoutParams = lp(dp(48), dp(48))
    }

    private var navPaint: () -> Unit = {}
    private fun topBtn(res: Int, name: String, on: () -> Unit) = icon(res, c(R.color.iconInk)).apply {
        contentDescription = name; setPadding(dp(11), dp(12), dp(11), dp(12))
        setOnClickListener { on(); postDelayed({ navPaint() }, 600) }
        layoutParams = lp(dp(44), dp(46))
    }

    private fun render(appendOnly: Boolean = false) {
        paintChatBand()
        var kept = 0
        if (appendOnly) {
            while (kept < msgs.size && kept < list.childCount && list.getChildAt(kept).tag === msgs[kept]) kept++
        }
        if (kept < list.childCount) list.removeViews(kept, list.childCount - kept)
        if (msgs.isEmpty()) list.addView(welcome())
        for (i in kept until msgs.size) list.addView(bubble(msgs[i], i).apply { tag = msgs[i] })
        val latest = msgs.lastOrNull()
        val resultView = latest?.takeIf { it.role == "assistant" && it.actions.length() > 0 }
            ?.let { list.getChildAt(msgs.lastIndex) }
        // Keep the start of a tall result visible after layout.
        list.doOnNextLayout {
            if (msgs.lastOrNull() === latest)
                scroll.scrollTo(0, resultView?.let { (it.top - dp(6)).coerceAtLeast(0) } ?: list.height)
        }
        list.requestLayout()
    }

    private fun welcome(): View {
        val box = Ui.vbox(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(60), 0, dp(20)) }
        box.addView(DotFace(this), lp(dp(88), dp(88)).apply { bottomMargin = dp(20) })
        box.addView(text(getString(R.string.m_welcome, userName.ifEmpty { getString(R.string.m_sir) }), 22f, c(R.color.ink), true).apply { gravity = Gravity.CENTER })
        // 핵심: 맡길 수 있는 일 목록으로 바로
        box.addView(pill(getString(R.string.m_dolist_open), c(R.color.ink), c(R.color.bg)) {
            startActivity(Intent(this, DoListActivity::class.java))
        }, lp(WRAP, WRAP).apply { topMargin = dp(20) })
        box.addView(connCard(), lp(MATCH, WRAP).apply { topMargin = dp(22); marginStart = dp(16); marginEnd = dp(16) })
        if (!oauthLoggedIn && gptKey.isEmpty() && AiProviders.ALL.none { it.id != "openai" && AiProviders.key(this, it.id).isNotEmpty() }) {
            box.addView(pill(getString(R.string.l_ob_exa_auto), c(R.color.brand), 0xFFFFFFFF.toInt()) {
                startExaoneSetup()
            }, lp(WRAP, WRAP).apply { topMargin = dp(20) })
        }
        return box
    }

    /** 말풍선의 **굵게**·*기울임* 을 실제 글씨로(기호는 지움). 2026-11-20 검수: 영어 답에 *Parasite* 별표가 그대로 보였다 */
    private val MD = Regex("\\*\\*(.+?)\\*\\*|(?<![\\w*])\\*([^*\\s][^*\\n]*?)(?<!\\s)\\*(?![\\w*])")
    private fun boldMd(t: String): CharSequence {
        val sb = android.text.SpannableStringBuilder(); var i = 0
        MD.findAll(t).forEach { r ->
            val bold = r.groupValues[1].isNotEmpty()
            sb.append(t, i, r.range.first); val st = sb.length; sb.append(r.groupValues[1].ifEmpty { r.groupValues[2] })
            sb.setSpan(android.text.style.StyleSpan(if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.ITALIC), st, sb.length, 0); i = r.range.last + 1
        }
        sb.append(t.substring(i)); return sb
    }

    private fun bubble(m: Msg, index: Int): View {
        val mine = m.role == "user"
        val wrap = Ui.vbox(this).apply { gravity = if (mine) Gravity.END else Gravity.START }
        if (!mine && m.requestTime > 0 && msgs.getOrNull(index - 1)?.ts != m.requestTime) {
            msgs.firstOrNull { it.role == "user" && it.ts == m.requestTime }?.let {
                wrap.addView(text(it.text.replace(Regex("""\s+"""), " ").take(60), 12f, c(R.color.sub)))
            }
        }
        if (m.steps.isNotBlank()) {
            val st = m.steps.trim()
            if (mine) wrap.addView(text(st, 12f, c(R.color.sub)).apply { setPadding(dp(6), 0, dp(6), dp(4)) })
            else {
                // 지나온 단계는 "n단계" 한 줄로 접어 두고 누르면 펼친다
                val n = st.lines().count { it.isNotBlank() && !it.startsWith("AI: ") }
                val full = text(st, 12f, c(R.color.sub)).apply { setPadding(dp(8), 0, dp(6), dp(6)); visibility = View.GONE }
                if (n > 0) wrap.addView(text(getString(R.string.m_steps_n, n), 12f, c(R.color.sub)).apply {
                    setPadding(dp(8), dp(2), dp(8), dp(6)); setOnClickListener { full.visibility = if (full.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
                })
                wrap.addView(full)
            }
        }
        if (m.replay.isNotBlank()) wrap.addView(text(getString(R.string.m_replay_link), 12f, c(R.color.sub)).apply {
            setPadding(dp(6), 0, dp(6), dp(8)); setOnClickListener { showReplay(m.replay) }
        })
        if (m.text.isNotBlank()) {
            // 카드가 붙은 답은 카드가 주인공: 말은 틀 없이 카드 위 한두 줄
            val caption = !mine && m.actions.length() > 0
            // 내 말풍선에는 주소를 보여 주지 않는다(카드에서 고르면 주소가 딸려 온다)
            val shown = if (mine) m.text.replace(Regex("\\s*\\(?https?://[^\\s)]+\\)?"), "").trim().ifEmpty { m.text } else m.text
            val b = text(shown, if (caption) 15f else 16f, if (mine) 0xFFFFFFFF.toInt() else c(R.color.ink)).apply {
                if (caption) { setPadding(dp(6), dp(2), dp(6), 0); maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; setOnClickListener { maxLines = if (maxLines == 3) 99 else 3 } }
                else { background = round(c(if (mine) R.color.me else R.color.card), dp(20).toFloat()); setPadding(dp(14), dp(10), dp(14), dp(10)) }
                if (!caption) setTextIsSelectable(true)
                maxWidth = (resources.displayMetrics.widthPixels * (if (caption) 0.92 else 0.8)).toInt()
                if (!mine && m.text.contains("*")) text = boldMd(m.text)
            }
            wrap.addView(b, lp(WRAP, WRAP))
            if (!mine && !caption) {
                // ⚑ 신고(Play AI 생성 콘텐츠 정책)
                val said = m.text
                wrap.addView(text("⚑", 11f, c(R.color.line)).apply {
                    contentDescription = getString(R.string.m_cd_report); setPadding(dp(10), dp(2), dp(10), dp(2))
                    setOnClickListener { AiReport.ask(this@MainActivity, said) }
                })
            }
        }
        for (k in 0 until m.actions.length()) wrap.addView(actionCard(m.actions.getJSONObject(k), index), lp(MATCH, WRAP).apply { topMargin = dp(8) })
        return wrap.apply { layoutParams = lp(MATCH, WRAP).apply { topMargin = dp(10) } }
    }


    /** 객관식 상품 카드: 사진·가격·배지·별점, "이걸로"/"보기" */


    private fun isYoutube(u: String) = u.contains("youtube.com") || u.contains("youtu.be")

    /** 영상 보기: 유튜브는 로그인된 유튜브 앱에서, 앱이 없거나 다른 영상이면 이 화면 위의 재생 창에서(브라우저 칸을 열지 않는다) */
    override fun openUrl(u: String) {
        if (browserInUse || inputSession != null) { toast(getString(R.string.agent_working)); return }
        if (isYoutube(u)) {
            val ok = runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).setPackage("com.google.android.youtube")) }.isSuccess
            if (ok) return
        }
        viewer(u)
    }

    /**
     * 영상·예고편처럼 "보는 것"은 브라우저 칸을 열지 않고 이 화면 위의 큰 창에서 바로 본다. 닫으면 대화로 돌아온다.
     * (글·상품·배송 같은 "읽는 것"은 카드가 대화로 부탁을 보내 답을 카드로 받는다 → cards/CardAsk)
     */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private fun viewer(url: String) {
        val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = android.widget.FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        val web = android.webkit.WebView(this).apply {
            webViewClient = Browser.previewClient(); webChromeClient = android.webkit.WebChromeClient()
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.mediaPlaybackRequiresUserGesture = false
            loadUrl(url)
        }
        root.addView(web, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(text("✕  " + getString(R.string.c_close), 15f, 0xFFFFFFFF.toInt(), true).apply {
            background = round(0xE6000000.toInt(), dp(22).toFloat()); setPadding(dp(18), dp(11), dp(18), dp(11)); contentDescription = getString(R.string.c_close)
            setOnClickListener { dlg.dismiss() }
        // 위 오른쪽: 아래쪽은 유튜브 작은 재생 창(PIP)이 덮는다(2026-11-20 실기 화면)
        }, android.widget.FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.TOP).apply { topMargin = dp(40); marginEnd = dp(14) })
        dlg.setOnDismissListener { runCatching { web.loadUrl("about:blank"); web.destroy() } }
        dlg.setContentView(root); dlg.show()
    }

    /** 배송 카드: 사진·상품·상태·도착 예정, 배송 조회 */


    /** 여러 곳 문자 예약 문의 카드 */


    /** 단체 문자 확인 카드 */


    /** 유튜브 영상 카드: 썸네일·길이·채널·조회수, ▶ 유튜브 앱 / 요약 */


    /** 리뷰 초안 카드: 올리기를 눌러야만 김치가 등록 버튼을 누를 수 있다 */


    /** 검색·뉴스 결과 카드 */


    /** 🔔 가격 알림 만들기 */
    override fun watchDialog(p: JSONObject) {
        val now = p.optInt("price")
        val box = Ui.vbox(this).apply { setPadding(dp(22), dp(8), dp(22), 0) }
        box.addView(text(p.optString("title").take(50), 14f, c(R.color.ink), true))
        val target = EditText(this).apply {
            hint = getString(R.string.m_watch_hint); inputType = InputType.TYPE_CLASS_NUMBER
            if (now > 0) setText(((now * 0.9).toInt() / 10 * 10).toString())
        }
        box.addView(target)
        val hours = listOf(1, 3, 6, 12, 24)
        val every = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, hours.map { getString(R.string.m_watch_every, it) })
            setSelection(2)
        }
        box.addView(every)
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(getString(R.string.m_watch_title)).setView(box)
            .setPositiveButton(getString(R.string.m_add)) { _, _ ->
                val msg = PriceWatch.add(this, p.optString("title"), p.optString("url"), target.text.toString().toIntOrNull() ?: 0, now, hours[every.selectedItemPosition])
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
            }.setNegativeButton(getString(R.string.m_cancel), null).show()
    }

    /** 승인 카드: 누르기 전에는 아무것도 밖으로 나가지 않는다 */
    /** 카드 종류별 그리기(cards/). 새 카드는 클래스를 만들고 여기에 더한다 */
    private val cardRenderers: Map<String, com.kekestudio.kimchi.cards.CardRenderer> by lazy {
        val h = this
        listOf(com.kekestudio.kimchi.cards.SkillSaveCard(h), com.kekestudio.kimchi.cards.MiniAppCard(h), com.kekestudio.kimchi.cards.ProductsCard(h), com.kekestudio.kimchi.cards.LinksCard(h),
            com.kekestudio.kimchi.cards.VideosCard(h), com.kekestudio.kimchi.cards.ReviewsCard(h),
            com.kekestudio.kimchi.cards.BulkSmsCard(h), com.kekestudio.kimchi.cards.ReserveCampaignCard(h),
            com.kekestudio.kimchi.cards.DeliveriesCard(h), com.kekestudio.kimchi.cards.InfoCard(h),
            com.kekestudio.kimchi.cards.PlacesCard(h), com.kekestudio.kimchi.cards.MapCard(h), com.kekestudio.kimchi.cards.PlaneCard(h), com.kekestudio.kimchi.cards.RouteCard(h),
            com.kekestudio.kimchi.cards.FilesCard(h), com.kekestudio.kimchi.cards.DraftCard(h), com.kekestudio.kimchi.cards.ReportCard(h),
            com.kekestudio.kimchi.cards.MoviesCard(h), com.kekestudio.kimchi.cards.GuideSuggestCard(h), com.kekestudio.kimchi.cards.ConnectCard(h), com.kekestudio.kimchi.cards.ChoicesCard(h), com.kekestudio.kimchi.cards.IdolCard(h))
            .associateBy { it.type } + ("mails" to com.kekestudio.kimchi.cards.LinksCard(h))
    }

    private fun actionCard(a: JSONObject, msgIndex: Int): View {
        cardRenderers[a.optString("type")]?.let { return it.render(a) }
        val card = Ui.vbox(this).apply {
            background = round(c(R.color.card), dp(20).toFloat())
            elevation = 0f
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val head = Ui.hbox(this)
        val icon = Actions.image(a)
        if (icon != 0) head.addView(img(icon).apply { background = round(c(R.color.soft), dp(12).toFloat()); setPadding(dp(6), dp(6), dp(6), dp(6)) }, lp(dp(40), dp(40)).apply { marginEnd = dp(10) })
        else head.addView(text(Actions.icon(a), 20f).apply { gravity = Gravity.CENTER; background = round(c(R.color.soft), dp(12).toFloat()) }, lp(dp(40), dp(40)).apply { marginEnd = dp(10) })
        head.addView(text(Actions.title(a, this), 16f, c(R.color.ink), true), lp(0, WRAP, 1f))
        card.addView(head)
        val d = Actions.detail(a, this)
        if (d.isNotBlank()) card.addView(text(d, 14f, c(R.color.ink)).apply { setTextIsSelectable(true); background = round(c(R.color.soft), dp(14).toFloat()); setPadding(dp(12), dp(10), dp(12), dp(10)) },
            lp(MATCH, WRAP).apply { topMargin = dp(10) })

        val status = a.optString("status")
        if (status.isNotEmpty()) {
            card.addView(text(if (status == "cancel") getString(R.string.m_canceled) else "✔ ${a.optString("result", getString(R.string.m_done))}", 14f,
                c(if (status == "cancel") R.color.sub else R.color.ok), true), lp(MATCH, WRAP).apply { topMargin = dp(10) })
            card.alpha = if (status == "cancel") 0.5f else 1f
            return card
        }
        val row = Ui.hbox(this)
        row.addView(pill(Actions.buttonLabel(a, this), c(R.color.brand), 0xFFFFFFFF.toInt()) {
            val r = Actions.run(this, a, store)
            a.put("status", "done").put("result", r); store.saveMessages(msgs); render()
        }, lp(0, WRAP, 1f))
        if (a.optString("type") == "sms_chat") row.addView(pill(getString(R.string.m_confirm_each), c(R.color.ink), c(R.color.bg)) {
            a.put("auto", false)
            val r = Actions.run(this, a, store)
            a.put("status", "done").put("result", r); store.saveMessages(msgs); render()
        }, lp(0, WRAP, 1f).apply { marginStart = dp(8) })
        row.addView(pill(getString(R.string.m_cancel), c(R.color.soft), c(R.color.ink)) {
            a.put("status", "cancel"); store.saveMessages(msgs); render()
        }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
        card.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        return card
    }

    // ---------- 보내기 ----------

    private fun sendTyped() {
        val s = input.text.toString().trim()
        if (s.isNotEmpty()) { input.setText(""); send(s) }
    }

    private val OUTBOUND = setOf("sms", "sms_chat", "sms_bulk", "sms_later", "reserve_campaign", "ai_call", "call", "email", "messenger_reply", "kakao_send")

    /** 해줘 리스트에서 시작한 부탁이면 말풍선 위에 「JAI의 제안 · 제목」 */
    /** 상태 줄 다시 그리기 */
    /** 지금 하는 단계(찾는 중·검색 중 등). 비어 있으면 "생각하는 중…" */
    private var nowStep = ""
    private val statusTick = object : Runnable {
        override fun run() { if (busy && !isDestroyed) { paintStatus(); statusLine?.postDelayed(this, 1000) } }
    }
    private fun paintStatus(now: String = "") {
        val t = statusLine ?: return
        if (now.isNotEmpty()) nowStep = now.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
        dotFace?.working = busy
        // 일하는 동안 입력칸 위에 지금 단계와 걸린 초를 늘 보여 준다(2026-11-22 사용자 "진행중·검색중·생각중 표시가 안 나고 있어")
        if (!busy) { nowStep = ""; t.visibility = View.GONE; t.removeCallbacks(statusTick); return }
        val sec = (System.currentTimeMillis() - thinkT0) / 1000
        t.text = nowStep.ifEmpty { getString(R.string.m_thinking) } + " · " + getString(R.string.m_status_sec, sec)
        if (t.visibility != View.VISIBLE) { t.visibility = View.VISIBLE; t.removeCallbacks(statusTick); t.postDelayed(statusTick, 1000) }
    }

    /** 키보드 내리기(보내고 나서·대화 영역을 누를 때·창을 열 때) */
    private fun hideKb() {
        val v = currentFocus ?: input
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
        v.clearFocus()
    }

    private fun send(s: String, solo: Boolean = false, selectedSkill: String? = null, title: String = "", queued: WaitingAsk? = null) {
        hideKb()
        // AI 가 연결돼 있지 않으면 부탁을 돌리지 않고 연결부터 안내한다(쓴 글은 입력칸에 그대로 둔다)
        if (!TestFlags.dry && !AiProviders.connected(this)) { needAi(s); return }
        Lang.talkFrom(this, s)
        val item = queued ?: WaitingAsk(s, solo, selectedSkill, title)
        val requestTime = maxOf(System.currentTimeMillis(), (msgs.lastOrNull { it.role == "user" }?.ts ?: 0L) + 1)
        if (!waiting.begin(item, queued != null, requestTime)) { toast("부탁을 시작할 수 없어요. 대기 상태를 다시 확인해 주세요."); return }
        // 처음 설정 단계 카드의 답(7시·나중에 등)은 AI 를 거치지 않고 바로 반영(SetupGuide.quick)
        SetupGuide.quick(this, s)?.let { (say, card) ->
            val request = Msg("user", s, ts = requestTime)
            msgs.add(request)
            msgs.add(Msg("assistant", say, if (card != null) org.json.JSONArray().put(card) else org.json.JSONArray(), requestTime = request.ts))
            store.saveMessages(msgs); waiting.finish(item.id); render(appendOnly = true); list.post { if (!busy && !recoveryPending) startNextWaiting() }; return
        }
        if (!browserInUse) hideThisRun = false
        // 김치가 "저장할까요?"류로 물었고 사용자가 "응"이라고 하면 그때만 저장·게시 버튼 허용
        val lastAsk = msgs.lastOrNull { it.role == "assistant" }?.text.orEmpty()
        if (Regex("저장할까요|바꿀까요|반영할까요|올릴까요|게시할까요|수정할까요|보낼까요").containsMatchIn(lastAsk) &&
            Regex("^\\s*(응|네|예|좋아|그래|ㅇㅇ|ok|오케이|저장해|바꿔|올려|해줘|진행)").containsMatchIn(s.lowercase())) Browser.publishAllowed += 3
        val agent = Agent(this, store)
        agent.skill = selectedSkill
        val session = CommandSession { agent.cancel || Agent.stopAll }
        session.publishAllowance = Browser.publishAllowed
        Browser.publishAllowed = 0
        val request = Msg("user", s, ts = requestTime, steps = if (title.isNotEmpty()) "JAI의 제안 · $title" else "")
        val unfinished = commands.values.mapTo(hashSetOf()) { it.request.ts }
        val history = if (solo) listOf(request) else msgs.filterNot { it.role == "user" && it.ts in unfinished } + request
        agent.attachments = com.kekestudio.kimchi.phone.Attachments.takeFresh(this)
        if (commands.isEmpty() && !checkoutOwnsPhone) thinkT0 = System.currentTimeMillis()
        commands[item.id] = Command(request, agent, session)
        WorkService.start(this)   // 다른 앱으로 가도 하던 일이 끊기지 않게(일하는 동안만)
        com.kekestudio.kimchi.pc.PcLink.claim(this, s, request.ts, agent)   // PC 에서 보낸 부탁이면 진행·카드를 PC 로도
        msgs.add(request)
        store.saveMessages(msgs)
        updateBrowserControl()
        paintStatus()
        render(appendOnly = true)
        lifecycleScope.launch {
            try {
                val reply = try {
                    kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                        session.run {
                            agent.run(history) { step -> waiting.checkpoint(item.id, step); com.kekestudio.kimchi.pc.PcLink.step(this@MainActivity, request.ts, step); runOnUiThread { if (!isDestroyed) paintStatus(step) } }
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Reply(if (agent.cancel) "그만했어요." else "부탁을 마치지 못했어요. 처리 결과를 확인해 주세요.", JSONArray(), emptyList())
                }
                // 어느 AI 가 답했는지 답마다 남긴다(AI: 딥시크 · deepseek-flash). 단계 수에는 넣지 않는다
                val steps = (if (reply.steps.isEmpty()) "" else reply.steps.joinToString("\n") + "\n") + "AI: " + AiProviders.label(this@MainActivity) + "\n\n"
                if (autoMode) for (k in 0 until reply.actions.length()) {
                    val ac = reply.actions.getJSONObject(k)
                    // ⛔ 남에게 가는 것(문자·전화·메일·메신저·예약 문의)은 끝까지 모드여도 절대 자동으로 보내지 않는다. 사용자가 카드에서 받는 곳·내용을 보고 누를 때만
                    val t = ac.optString("type")
                    if (t in OUTBOUND || t.contains("sms") || t.contains("call") || t.contains("mail") || t.contains("messenger") || t.contains("reserve")) continue
                    // 링크 카드는 https 주소일 때만 스스로 연다. 다른 앱을 여는 주소(app:·임의 scheme)는 사용자가 카드를 눌러야 한다(2026-11-27 보안 점검 B11)
                    if (t == "link" && !ac.optString("url").startsWith("https://")) continue
                    if (!ac.optBoolean("confirm") && t !in setOf("report", "places", "map", "products", "links", "mails", "videos", "movies", "reviews", "deliveries", "contact", "ledger")) {
                        val r = Actions.run(this@MainActivity, ac, store)
                        ac.put("status", "done").put("result", getString(R.string.m_auto_result, r))
                    }
                }
                // 스킬 만들기: 여러 단계를 거쳐 카드로 끝낸 새 일이면 "방금 한 순서"를 스킬로 굳히는 카드를 앱이 직접 붙인다(AI 에 맡기지 않음)
                LearnedWorkflows.record(this@MainActivity, reply.actions)
                if (selectedSkill == null && !solo) skillCard(s, reply, agent.lastTools)?.let { reply.actions.put(it) }
                msgs.add(Msg("assistant", reply.say, reply.actions, steps = steps, replay = reply.replay, requestTime = request.ts))
                store.saveMessages(msgs)
                com.kekestudio.kimchi.pc.PcLink.finish(this@MainActivity, request.ts, reply.say, reply.actions)
                waiting.finish(item.id)
                if (!shown) WorkNotice.result(this@MainActivity, item.id, s, reply.say)
                if (session.ownsPhone) {
                    helpBar?.let { browserPane.removeView(it) }
                    helpBar = null
                    browserStatus.visibility = View.GONE
                    // 사람이 누를 차례(결제·주문·예매·로그인)로 끝났으면 브라우저를 크게 둔 채 띠로 알린다
                    val pay = Regex("(결제|주문|예매|구매)").containsMatchIn(reply.say) || PAY_INTL.containsMatchIn(reply.say)
                    val handoff = Browser.usedByAgent && (Regex("(결제|주문|예매|구매|확정|로그인)[^.!?\\n]{0,30}(직접|눌러|누르|해 주세요|하세요)|직접[^.!?\\n]{0,20}(결제|누르|눌러)").containsMatchIn(reply.say) || HANDOFF_INTL.containsMatchIn(reply.say))
                    if (handoff && !hideThisRun) {
                        agentOpenedPreview = false
                        Browser.usedByAgent = false
                        browserPane.visibility = View.VISIBLE
                        val won = Regex("([0-9][0-9,]{2,})\\s*원").findAll(reply.say).lastOrNull()?.value
                        browserStatus.text = if (pay) getString(R.string.m_pay_self) + (won?.let { getString(R.string.m_total, it) } ?: "") else getString(R.string.m_tap_self)
                        inputSession = session
                        showHelpBar(browserStatus.text.toString())
                    }
                    // 그 밖에 에이전트가 연 브라우저는 일이 끝나면 접는다(🌐 로 다시 볼 수 있음)
                    // 결과를 보여 줬으면(카드가 있으면) 고정 여부와 상관없이 닫는다(2026-11-16 사용자 "결과를 보여 줬으면 브라우저는 닫아야지")
                    else if (ShortsAuto.justStopped) { ShortsAuto.justStopped = false; Browser.usedByAgent = false; finishToolPreview() }
                    else if (ShortsAuto.running) { Browser.usedByAgent = false; browserPane.visibility = View.VISIBLE; if (browserMini) setBrowserMini(false) }   // 쇼츠 계속 보기 중엔 크게
                    else {
                        Browser.usedByAgent = false
                        finishToolPreview()
                    }
                }
                if (voiceBot.talkMode) {
                    val cards = (0 until reply.actions.length()).joinToString(". ") { Actions.title(reply.actions.getJSONObject(it), this@MainActivity) }
                    voiceBot.speak(listOf(reply.say, if (cards.isEmpty()) "" else getString(R.string.m_speak_cards, cards)).filter { it.isNotBlank() }.joinToString(". "))
                }
            } finally {
                commands.remove(item.id)
                if (commands.isEmpty()) WorkService.stop(this@MainActivity)
                if (expandedCommand == item.id) expandedCommand = null
                if (inputSession !== session) session.release()
                waiting.release(item.id)
                if (!isDestroyed && !isFinishing) {
                    updateBrowserControl()
                    paintStatus()
                    render(appendOnly = true)
                    if (!recoveryPending) startNextWaiting()
                }
            }
        }
    }

    /** 방금 끝낸 일을 스킬로 굳히는 카드. 조건: 2단계 이상 · 결과 카드 있음 · 되묻기 아님 · 남에게 가는 일 아님 · 개인정보 없음 · 같은 이름 없음 */
    private fun skillCard(ask: String, reply: Reply, tools: List<String>): JSONObject? {
        if (reply.steps.size < 4 || reply.actions.length() == 0 || ask.startsWith("[") || ask.length > 80) return null
        // 날씨·맛집 같은 단순 조회에는 붙이지 않는다. 화면을 눌러 가며 해낸 일(담기·예약·글 올리기)일 때만
        if (tools.none { it in Agent.HANDS }) return null
        val types = (0 until reply.actions.length()).map { reply.actions.getJSONObject(it).optString("type") }
        if (types.any { it == "choices" || it == "skill_save" || it == "connect" || it in OUTBOUND }) return null
        val first = reply.actions.getJSONObject(0)
        val name = first.optString("title").ifBlank { ask }.replace(Regex("\\s+"), " ").trim().take(16)
        if (name.length < 2 || com.kekestudio.kimchi.friends.Skills.byName(this, name) != null) return null
        val how = "부탁: $ask\n" + reply.steps.joinToString("\n")
        if (com.kekestudio.kimchi.friends.Skills.privacyIssue(how) != null) return null
        return JSONObject().put("type", "skill_save").put("name", name).put("desc", ask.take(100)).put("steps", how)
            .put("emoji", first.optString("icon").ifBlank { "🧩" }.take(4)).put("ask", ask)
    }

    private var helpBar: View? = null

    /** 넘겨받기 띠: 사용자가 해결하고 "이어서 해" 또는 "그만" */
    private fun showHelpBar(reason: String) {
        helpBar?.let { browserPane.removeView(it) }
        showBrowser(); if (browserMini) setBrowserMini(false)

        val bar = Ui.vbox(this).apply { setBackgroundColor(c(R.color.card)); setPadding(dp(16), dp(6), dp(16), dp(12)) }
        bar.addView(text(reason, 15f, c(R.color.ink), true).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
        val r = Ui.hbox(this)
        r.addView(pill(getString(R.string.m_resume), c(R.color.brand), 0xFFFFFFFF.toInt()) { endHelp(true) }, lp(0, WRAP, 1f))
        r.addView(pill(getString(R.string.m_stop), c(R.color.soft), c(R.color.ink)) { endHelp(false) }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
        bar.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        browserStatus.visibility = View.GONE
        browserPane.addView(bar, 1, lp(MATCH, WRAP)); helpBar = bar
        applyPaneHeight(); updateBrowserControl()
        hudLine("✋ $reason")
        android.widget.Toast.makeText(this, getString(R.string.m_help_toast), android.widget.Toast.LENGTH_SHORT).show()
    }

    /** 넘겨받기 끝: 이어서(true)면 비서가 지금 화면에서 계속하고 작업 표시를 되돌린다. 그만(false)이면 멈춘다 */
    private fun endHelp(go: Boolean) {
        helpBar?.let { browserPane.removeView(it) }; helpBar = null
        applyPaneHeight(); updateBrowserControl()
        Browser.helpDone(go)
        inputSession?.let {
            inputSession = null
            browserPane.visibility = View.GONE
            it.release()
            updateBrowserControl()
        }
        if (go && busy) { hudLine("▶ " + getString(R.string.m_take_back)) }
    }

    private var browserMini = false
    private var browserTabPaint: ((Boolean) -> Unit)? = null
    fun setBrowserTabPaint(p: (Boolean) -> Unit) { browserTabPaint = p }
    private lateinit var hud: WorkHud
    private lateinit var hudLog: TextView
    private val hudLines = ArrayDeque<String>()

    /** 웹 화면을 홀로그램처럼(밝기 뒤집기 + 붉은 빛 + 반투명) 바꾸거나 되돌린다 */
    /** 새 탭을 만들어 그 탭으로 간다(빈 화면). 6개까지 */
    private fun addTab(): Boolean {
        if (webView.url.isNullOrEmpty() || webView.url == "about:blank") return true   // 지금 탭이 비어 있으면 그 탭을 쓴다
        if (webTabs.size >= Browser.MAX_TABS) return false
        val w = android.webkit.WebView(this)
        webWrapBox.addView(w, webTabs.size, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))   // 작업 표시·기록보다 아래에
        webTabs.add(w)
        Browser.attach(w)
        w.viewTreeObserver.addOnGlobalLayoutListener { navPaint(); tabNames() }
        return useTab(webTabs.size - 1)
    }

    private fun useTab(i: Int): Boolean {
        val w = webTabs.getOrNull(i) ?: return false
        webTabs.forEach { if (it !== w) { it.visibility = View.GONE; it.setLayerType(View.LAYER_TYPE_NONE, null); it.alpha = 1f } }
        webView = w; Browser.web = w
        w.visibility = if (browserMini) View.GONE else View.VISIBLE
        holo(holoOn); paintTabs(); navPaint()
        return true
    }

    private fun closeTab(i: Int): Boolean {
        if (webTabs.size <= 1) return false
        val w = webTabs.getOrNull(i) ?: return false
        val cur = webTabs.indexOf(webView)
        webTabs.removeAt(i); webWrapBox.removeView(w); runCatching { w.stopLoading(); w.destroy() }
        return useTab(if (i == cur) minOf(i, webTabs.size - 1) else if (i < cur) cur - 1 else cur)
    }

    private fun tabName(w: android.webkit.WebView): String {
        val t = w.title.orEmpty().trim()
        val host = runCatching { android.net.Uri.parse(w.url.orEmpty()).host.orEmpty().removePrefix("www.").removePrefix("m.") }.getOrDefault("")
        return (if (t.isEmpty() || t.startsWith("http") || t == "about:blank") host else t).ifEmpty { getString(R.string.m_cd_newtab) }.take(12)
    }

    /** 탭 줄 다시 그리기: 탭마다 이름과 닫기(×). 지금 탭은 밝게 */
    private fun paintTabs() {
        tabScroll.visibility = if (!browserInUse && webTabs.size > 1) View.VISIBLE else View.GONE
        tabStrip.removeAllViews()
        if (webTabs.size < 2) return
        webTabs.forEachIndexed { i, w ->
            val on = w === webView
            val chip = Ui.hbox(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(6), dp(6), dp(6))
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(if (on) c(R.color.brand) else 0x22FFFFFF) }
                setOnClickListener { useTab(i) }
            }
            chip.addView(text(tabName(w), 12f, if (on) 0xFFFFFFFF.toInt() else c(R.color.sub), on).apply { maxLines = 1; tag = "name" })
            chip.addView(text("×", 14f, if (on) 0xFFFFFFFF.toInt() else c(R.color.sub), false).apply {
                setPadding(dp(8), 0, dp(6), 0); contentDescription = getString(R.string.m_cd_closetab); setOnClickListener { closeTab(i) } })
            tabStrip.addView(chip, lp(WRAP, WRAP).apply { rightMargin = dp(6) })
        }
        // 지금 탭이 줄 밖에 있으면 보이게 옮긴다(탭이 많으면 새 탭이 오른쪽 밖에 생긴다)
        showActiveTab()
    }

    /** 지금 탭이 탭 줄 안에 보이게 옮긴다. 칸이 숨겨져 있을 때는 배치가 없어 못 옮기므로 칸을 보일 때도 부른다 */
    private fun showActiveTab() {
        tabScroll.postDelayed({ tabStrip.getChildAt(webTabs.indexOf(webView))?.let { c -> tabScroll.smoothScrollTo(maxOf(0, c.left - dp(40)), 0) } }, 250)
    }

    /** 페이지가 바뀌면 탭 이름만 고친다(줄을 새로 그리지 않는다) */
    private fun tabNames() {
        if (webTabs.size < 2 || tabStrip.childCount != webTabs.size) return
        webTabs.forEachIndexed { i, w -> (tabStrip.getChildAt(i) as? android.view.ViewGroup)?.findViewWithTag<TextView>("name")?.let { tv -> val n = tabName(w); if (tv.text.toString() != n) tv.text = n } }
    }

    private fun holo(on: Boolean) {
        holoOn = on
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, if (on) WorkHud.hologram() else null)
        webView.alpha = if (on) 0.9f else 1f
    }

    /** 자세한 기록 한 줄(지난 시간 + 한 일). 마지막 6줄을 웹 화면 아래에 겹쳐 보여 준다 */
    private fun hudLine(s: String) {
        if (!browserInUse || s.isBlank() || !::hudLog.isInitialized) return
        val sec = (System.currentTimeMillis() - thinkT0) / 1000
        val line = "%02d:%02d  %s".format(sec / 60, sec % 60, s.replace("\n", " ").take(46))
        if (hudLines.lastOrNull()?.substringAfter("  ") == line.substringAfter("  ")) return
        hudLines.addLast(line); while (hudLines.size > 6) hudLines.removeFirst()
        hudLog.text = hudLines.joinToString("\n")
        if (hud.visibility == View.VISIBLE) hudLog.visibility = View.VISIBLE
    }
    private lateinit var miniBtn: android.widget.ImageView
    /** 닫기를 누르면 김치가 브라우저를 써도 화면에 다시 띄우지 않는다(🌐 로 다시 열면 풀림) */
    private var browserAutoShow: Boolean
        get() = getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getBoolean("browser_auto_show", true)
        set(v) { getSharedPreferences("kimchi_prefs", MODE_PRIVATE).edit().putBoolean("browser_auto_show", v).apply() }

    /** 숨기기: 웹 화면은 접고 위 막대(진행 상황)만 남긴다. 김치는 뒤에서 계속 일한다 */
    private fun setBrowserMini(mini: Boolean) {
        browserMini = mini
        webView.visibility = if (mini) View.GONE else View.VISIBLE
        miniBtn.setImageResource(if (mini) R.drawable.ic5_caret_up else R.drawable.ic5_caret_down)
        if (mini) {
            browserPane.layoutParams = (browserPane.layoutParams as LinearLayout.LayoutParams).apply { height = LinearLayout.LayoutParams.WRAP_CONTENT }
            browserPane.requestLayout()
        } else applyPaneHeight()
    }

    /** 닫기: 브라우저 칸을 없애고, 김치가 일할 때도 다시 띄우지 않는다 */
    /** 닫기: 브라우저 칸을 접는다. 비서가 다음에 브라우저를 쓰면 작업 화면은 다시 뜬다.
     *  (예전에는 닫으면 '작업 화면 보기'까지 꺼져서 그 뒤로 일하는 모습이 아예 안 보였다 — 2026-11-14 사용자 지적. 끄는 것은 ☰ 메뉴의 '작업 화면 보기'로만) */
    private fun closeBrowser() {
        // 한 번에 로그인 중에 창을 닫으면 거기서 끝낸다(다음 곳이 또 뜨지 않게)
        if (loginQueue.isNotEmpty()) { loginQueue.clear(); pendingLogin = null; paintSkip() }
        if (inputSession != null) endHelp(false)
        if (ShortsAuto.running) { ShortsAuto.stop(); ShortsAuto.justStopped = false }
        browserPane.visibility = View.GONE
        if (busy) hideThisRun = true   // 일하는 중에 닫았으면 이번 일 동안만 숨긴다
    }
    private var hideThisRun = false
    private var agentOpenedPreview = false

    /** Called on the UI thread before a foreground tool uses the current page. */
    internal fun showToolPreview() {
        if (!busy || !browserAutoShow || hideThisRun || isDestroyed || !shown || Browser.web !== webView) return
        agentOpenedPreview = true
        showBrowser()
        if (browserMini) setBrowserMini(false)
    }

    internal fun finishToolPreview() {
        if (!agentOpenedPreview || helpBar != null || paymentInput || checkoutOwnsPhone ||
            ShortsAuto.running || exaoneConnecting || PopupWindow.waitingForPaymentAuthentication(webView)) return
        agentOpenedPreview = false
        browserPane.visibility = View.GONE
        paintCommandTitles()
        browserPinned = false
        browserTabPaint?.invoke(false)
    }

    private fun showBrowser() {
        browserPane.visibility = View.VISIBLE
        paintCommandTitles()
        applyPaneHeight()
        if (webView.url == null) webView.loadUrl("https://m.naver.com")
        showActiveTab()
    }

    /** 화면 높이에 맞춰 라이브 미리보기를 배치한다 */
    private var rootLayout: View? = null
    private fun applyPaneHeight() {
        if (browserMini || browserPane.layoutParams == null) return
        val avail = rootLayout?.height?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val owner = browserCommand
        val directInput = paymentInput || helpBar != null
        val compact = agentOpenedPreview && owner != null && expandedCommand != owner && !directInput
        // Keep a real viewport for DOM measurement and native agent taps behind the clipped title-only view.
        val body = webWrapBox.layoutParams as LinearLayout.LayoutParams
        val pageHeight = if (compact) minOf(dp(400), avail / 2) else 0
        val weight = if (compact) 0f else 1f
        if (body.height != pageHeight || body.weight != weight) {
            body.height = pageHeight
            body.weight = weight
            webWrapBox.layoutParams = body
        }
        val h = when {
            compact -> 0
            directInput -> (avail * 0.70f).toInt()
            // 로그인 화면은 입력 칸과 구글 자동완성 제안이 보이게 크게(2026-11-20: 반쪽 창에 가려 하나하나 입력하게 됨)
            pendingLogin != null || ExaoneSetup.running -> (avail * 0.80f).toInt()
            owner != null && expandedCommand == owner -> (avail * 0.58f).toInt()
            // 패드·펼친 폴드처럼 큰 화면은 220dp 로 묶으면 창이 띠처럼 좁다(2026-11-26 테스터 "패드에 깔았는데 브라우저 창이 잘 안 보이네요")
            resources.configuration.smallestScreenWidthDp >= 600 -> (avail * 0.45f).toInt()
            else -> minOf(dp(220), (avail * 0.32f).toInt())
        }
        // 사용자가 '크게'를 눌렀으면 거의 전부, 끌어서 맞춘 크기가 있으면 그 크기(로그인·가입 화면은 그보다 작아지지 않게)
        val want = when {
            compact -> h
            paneBig -> (avail * 0.88f).toInt()
            paneUser > 0f -> maxOf((avail * paneUser).toInt().coerceIn(dp(140), (avail * 0.88f).toInt()), if (directInput || pendingLogin != null || ExaoneSetup.running) h else 0)
            else -> h
        }
        val lpN = browserPane.layoutParams as LinearLayout.LayoutParams
        if (lpN.height != want) { lpN.height = want; browserPane.layoutParams = lpN }
    }
    /** 브라우저 창 크기: 끌어서 맞춘 비율(0 = 안 맞춤), '크게' 단추 상태 */
    private var paneUser = -1f
        get() { if (field < 0f) field = getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getFloat("browser_pane_frac", 0f); return field }
    private var paneBig = false

    /** 아래 메뉴의 브라우저 버튼: 누르면 열린 채로(일이 끝나도 안 닫힘), 다시 누르면 닫힌 채로(비서가 일해도 안 열림) */
    private var browserPinned: Boolean
        get() = getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getBoolean("browser_pinned", false)
        set(v) { getSharedPreferences("kimchi_prefs", MODE_PRIVATE).edit().putBoolean("browser_pinned", v).apply() }

    private fun toggleBrowser(): Boolean {
        browserCommand?.takeIf { agentOpenedPreview && helpBar == null && !paymentInput }?.let { owner ->
            expandedCommand = if (expandedCommand == owner) null else owner
            updateBrowserControl()
            return expandedCommand == owner
        }
        if (browserInUse && !ShortsAuto.running) return browserPane.isShown
        if (browserPane.visibility == View.VISIBLE && !browserMini) { browserPinned = false; closeBrowser() }
        else { browserPinned = true; browserAutoShow = true; showBrowser(); if (browserMini) setBrowserMini(false) }
        return browserPinned
    }

    private fun withMic(go: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) go()
        else { pendingMic = go; micPerm.launch(Manifest.permission.RECORD_AUDIO) }
    }

    /** 대화 모드: 듣기 → 답하기 → 읽어 주기 → 다시 듣기. "그만" 하면 끝 */
    private fun toggleTalk() {
        if (voiceBot.talkMode) { voiceBot.setTalkMode(false); talkBtn.background = null; return }
        withMic {
            talkBtn.background = round(c(R.color.me), dp(22).toFloat())
            voiceBot.setTalkMode(true)
        }
    }

    private fun voiceState(st: String) {
        if (::floatMic.isInitialized) {
            listening = st == "listening" || st.startsWith("partial:")
            floatMic.background = round(c(if (listening) R.color.brand else R.color.me), dp(26).toFloat(), c(R.color.line), dp(1))
            when {
                st == "listening" -> if (floatMic.visibility == View.VISIBLE) { liveCap.text = getString(R.string.m_listening); liveCap.visibility = View.VISIBLE }
                st.startsWith("partial:") -> if (floatMic.visibility == View.VISIBLE) { liveCap.text = st.removePrefix("partial:"); liveCap.visibility = View.VISIBLE }
                st == "thinking" -> {}
                else -> liveCap.visibility = View.GONE
            }
        }
        when {
            st == "listening" -> { micBtn.background = round(c(R.color.brand), dp(24).toFloat()); input.hint = getString(R.string.m_listening) }
            st.startsWith("partial:") -> input.hint = st.removePrefix("partial:")
            st == "speaking" -> input.hint = "🔊"
            st == "unavailable" -> input.hint = getString(R.string.m_no_stt)
            st == "noperm" -> { micBtn.background = null; input.hint = getString(R.string.m_need_mic) }
            else -> {
                micBtn.background = null
                input.hint = tr(R.string.m_hint)
            }
        }
    }

    // ---------- 처음 시작 ----------

    private fun onboarding() {
        val box = Ui.vbox(this).apply { setPadding(dp(22), dp(10), dp(22), 0) }
        val me = EditText(this).apply { hint = getString(R.string.m_my_name_hint); typeface = regular() }
        val bot = EditText(this).apply { hint = getString(R.string.m_bot_name_hint); setText(agentName); typeface = regular() }
        box.addView(me); box.addView(bot)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.m_hello)).setView(box).setCancelable(false)
            .setPositiveButton(getString(R.string.m_start)) { _, _ ->
                userName = me.text.toString().trim()
                agentName = bot.text.toString().trim().ifEmpty { getString(R.string.s_default_agent) }
                onboarded = true; titleView.text = agentName; render()
            }.show()
    }

    // ---------- 계정 연결(앱 안 브라우저 로그인) ----------

    private data class Site(val icon: String, val name: String, val url: String, val cookieHost: String, val cookieKey: String)

    private val sites get() = baseSites + customSites()
    private val baseSites = listOf(
        Site("📅", "캘린더", "device:calendar", "", ""),
        Site("🗓️", "Google Calendar", "https://calendar.google.com/", "", ""),
        Site("✉️", "지메일", "https://mail.google.com/", "", ""),
        Site("📁", "Google Drive", "https://drive.google.com/", "", ""),
        Site("📄", "Google Docs", "https://docs.google.com/", "", ""),
        Site("☑️", "Google Tasks", "https://tasks.google.com/", "", ""),
        Site("🟢", "네이버 (쇼핑·예약·메일·페이)", "https://nid.naver.com/nidlogin.login?url=https%3A%2F%2Fm.naver.com", "https://naver.com", "NID_AUT"),
        Site("🛒", "쿠팡", "https://login.coupang.com/login/login.pang", "https://coupang.com", "CT_AT"),
        Site("▶️", "유튜브 (구글 로그인)", "https://accounts.google.com/ServiceLogin?continue=https://m.youtube.com/", "https://youtube.com", "LOGIN_INFO"),
        Site("👟", "무신사", "https://www.musinsa.com/auth/login", "https://musinsa.com", "app_rtk"),
        Site("👗", "지그재그", "https://zigzag.kr/login", "https://zigzag.kr", ""),
        Site("👚", "에이블리", "https://m.a-bly.com/login", "https://m.a-bly.com https://mobile.a-bly.com https://a-bly.com", ""),
        Site("💄", "올리브영", "https://m.oliveyoung.co.kr/m/login/loginForm.do", "https://oliveyoung.co.kr", "OY_RT"),
        Site("🧺", "다이소몰", "https://prdm.daisomall.co.kr/mb/mbb/SCR_MBB_0027A", "https://www.daisomall.co.kr https://prdm.daisomall.co.kr", ""),
        Site("🟩", "G마켓", "https://signinssl.gmarket.co.kr/login/login?url=https%3A%2F%2Fm.gmarket.co.kr%2F", "https://gmarket.co.kr", "user%5Finfo"),
        Site("🔴", "11번가", "https://m.11st.co.kr/MW/Login/login.tmall", "https://11st.co.kr", "TMALL_AUTH"),
        Site("🧧", "알리익스프레스", "https://login.aliexpress.com/", "https://aliexpress.com", ""),
        Site("🧡", "테무", "https://www.temu.com/kr/login.html", "https://www.temu.com", "user_uin"),
        Site("👟", "KREAM", "https://kream.co.kr/login", "https://kream.co.kr", "_token."),
        Site("🍽️", "캐치테이블 (식당 예약)", "https://app.catchtable.co.kr/ct/login", "https://catchtable.co.kr", ""),
        Site("🛵", "요기요 (배달)", "https://www.yogiyo.co.kr/mobile/#/login/", "https://yogiyo.co.kr", ""),
        Site("🏛️", "정부24 (민원·증명서·혜택)", "https://plus.gov.kr/login/", "https://plus.gov.kr https://www.gov.kr", ""),
        Site("🧾", "홈택스 (연말정산·세금 신고·증명)", "https://mob.hometax.go.kr/jsonAction.do?actionId=UTBMPBAA01F001", "https://hometax.go.kr https://mob.hometax.go.kr https://mob.tbht.hometax.go.kr", ""),
        Site("🚅", "SRT (수서고속철도)", "https://etk.srail.kr/cmc/01/selectLoginForm.do", "https://etk.srail.kr", ""),
        Site("🚄", "코레일 (한국철도)", "https://www.korail.com/ticket/login", "https://korail.com", ""),
        Site("🚌", "코버스 (고속버스 예매)", "https://www.kobus.co.kr/mbrs/lgn/loginMain.do", "https://www.kobus.co.kr", ""),
        Site("🚍", "티머니 시외버스 (비회원 예매)", "https://txbus.t-money.co.kr/main.do", "https://txbus.t-money.co.kr", ""),
        Site("🎬", "메가박스 (영화 예매)", "https://m.megabox.co.kr/login", "https://www.megabox.co.kr https://m.megabox.co.kr", ""),
        Site("🎬", "롯데시네마 (영화 예매)", "https://www.lottecinema.co.kr/NLCMW/Member/Login", "https://www.lottecinema.co.kr", ""),
        Site("🎬", "CGV (영화 예매)", "https://cgv.co.kr/", "https://cgv.co.kr https://www.cgv.co.kr", ""),
        Site("📝", "노션 (이메일로 로그인)", "https://www.notion.so/login", "https://app.notion.com https://www.notion.so", "token_v2"),
        Site("📸", "인스타그램", "https://www.instagram.com/accounts/login/", "https://www.instagram.com", "sessionid"),
        Site("🧵", "스레드 (인스타 계정)", "https://www.threads.com/login", "https://www.threads.com https://www.threads.net", "sessionid"),
        // 메신저: 로그인 없이 폰에 깔린 앱의 알림으로 연결(알림 접근 허용)
        Site("💼", "슬랙 (알림으로 연결)", "notif:com.Slack", "", ""),
        Site("🎮", "디스코드 (알림으로 연결)", "notif:com.discord", "", ""),
        Site("🟢", "왓츠앱 (알림으로 연결)", "notif:com.whatsapp", "", ""),
        Site("💌", "인스타 DM (알림으로 연결)", "notif:com.instagram.android", "", ""),
        Site("🧵", "스레드 알림 (알림으로 연결)", "notif:com.instagram.barcelona", "", ""),
    )

    /**
     * 로그인 풀림 알림: 로그인 쿠키가 있는 사이트(네이버·쿠팡·구글·노션·인스타·스레드·테무)를 지켜보다가
     * 로그인돼 있던 곳이 풀리면 바로 대화창과 알림에 띄운다. 누르면(🔗 연결) 그 사이트 로그인 화면.
     */
    /** 연결 사이트의 보이는 이름(앱 언어). s.name 은 저장 키·비교용이라 한국어 그대로 둔다 */
    private val siteLabels: Map<String, Int> by lazy { mapOf(
        "네이버 (쇼핑·예약·메일·페이)" to R.string.m_site_naver, "쿠팡" to R.string.m_site_coupang, "유튜브 (구글 로그인)" to R.string.m_site_youtube,
        "지메일" to R.string.m_site_gmail, "무신사" to R.string.m_site_musinsa, "지그재그" to R.string.m_site_zigzag, "에이블리" to R.string.m_site_ably,
        "올리브영" to R.string.m_site_oliveyoung, "다이소몰" to R.string.m_site_daiso, "G마켓" to R.string.m_site_gmarket, "11번가" to R.string.m_site_11st,
        "알리익스프레스" to R.string.m_site_ali, "테무" to R.string.m_site_temu, "캐치테이블 (식당 예약)" to R.string.m_site_catchtable,
        "요기요 (배달)" to R.string.m_site_yogiyo, "정부24 (민원·증명서·혜택)" to R.string.m_site_gov24, "홈택스 (연말정산·세금 신고·증명)" to R.string.m_site_hometax,
        "코레일 (한국철도)" to R.string.m_site_korail, "SRT (수서고속철도)" to R.string.m_site_srt, "코버스 (고속버스 예매)" to R.string.m_site_kobus, "티머니 시외버스 (비회원 예매)" to R.string.m_site_tmoney,
        "메가박스 (영화 예매)" to R.string.m_site_megabox, "롯데시네마 (영화 예매)" to R.string.m_site_lotte, "CGV (영화 예매)" to R.string.m_site_cgv,
        "노션 (이메일로 로그인)" to R.string.m_site_notion, "인스타그램" to R.string.m_site_instagram, "스레드 (인스타 계정)" to R.string.m_site_threads,
        "슬랙 (알림으로 연결)" to R.string.m_site_slack, "디스코드 (알림으로 연결)" to R.string.m_site_discord, "왓츠앱 (알림으로 연결)" to R.string.m_site_whatsapp,
        "인스타 DM (알림으로 연결)" to R.string.m_site_instadm, "스레드 알림 (알림으로 연결)" to R.string.m_site_threads_notif) }
    private fun siteLabel(s: Site) = if (s.name == "캘린더") getString(R.string.workspace_device_calendar) else siteLabels[s.name]?.let { getString(it) } ?: s.name
    private fun siteShort(s: Site) = siteLabel(s).substringBefore(" (")

    private fun checkLoginsLost() {
        val sp = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
        val watch = sites.filter { it.cookieKey.isNotEmpty() }
        val wasOn = sp.getStringSet("login_watch", null)
        val nowOn = watch.filter { isOn(it) }.map { it.name }.toSet()
        if (wasOn != null) {
            val lost = watch.filter { it.name in wasOn && it.name !in nowOn }
            if (lost.isNotEmpty()) {
                val names = lost.joinToString(", ") { siteShort(it) }
                val t = getString(R.string.m_login_lost_chat, names)
                msgs.add(Msg("assistant", t)); store.saveMessages(msgs); render()
                val nm = getSystemService(android.app.NotificationManager::class.java)
                nm.createNotificationChannel(android.app.NotificationChannel("login_lost", getString(R.string.m_ch_login_lost), android.app.NotificationManager.IMPORTANCE_DEFAULT))
                val pi = android.app.PendingIntent.getActivity(this, 13, Trusted.main(this).putExtra("open_connections", true),
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
                runCatching { nm.notify(4401, androidx.core.app.NotificationCompat.Builder(this, "login_lost").setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle(getString(R.string.m_login_lost_title, names)).setContentText(getString(R.string.m_login_lost_text)).setContentIntent(pi).setAutoCancel(true).build()) }
            }
        }
        sp.edit().putStringSet("login_watch", nowOn).apply()
    }

    private fun cookieNames(s: Site): Set<String> {
        val cm = android.webkit.CookieManager.getInstance()
        return s.cookieHost.split(" ").flatMap { h -> cm.getCookie(h).orEmpty().split(";")
            // 로그아웃 상태에서도 남는 빈 토큰(값이 false·null)은 로그인으로 치지 않는다 — KREAM 을 구경만 해도 "연결됐어요"가 떴다
            .filter { it.substringAfter("=", "").trim().trim('"').lowercase() !in setOf("", "false", "null", "undefined") }
            .map { it.substringBefore("=").trim() } }.filter { it.isNotEmpty() }.toSet()
    }
    /** 로그인할 때 새로 생긴 쿠키 이름(사이트별로 배움) */
    private fun learnedKeys(s: Site): List<String> = runCatching {
        val o = org.json.JSONObject(getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getString("login_keys", "{}")!!)
        val a = o.optJSONArray(s.name) ?: return emptyList(); (0 until a.length()).map { a.getString(it) } }.getOrDefault(emptyList())

    /** 로그인돼 있는지: 정해 둔 로그인 쿠키(또는 로그인할 때 배운 쿠키)가 있을 때만. 모르면 '연결됨'이라 하지 않는다 */
    private fun isOn(s: Site): Boolean {
        if (s.name == "캘린더") return Perms.has(this, arrayOf(Manifest.permission.READ_CALENDAR))
        GoogleWorkspace.named(s.name)?.let { return it.linked(this) }
        if (s.url.startsWith("notif:")) return Messengers.enabled(this) && Messengers.installed(this, s.url.removePrefix("notif:"))
        val names = cookieNames(s)
        // 짧게 끝나는 로그인 토큰(크림 등)은 함께 있는 갱신 토큰(_refresh…)도 로그인으로 본다
        if (s.cookieKey.isNotEmpty()) return if (s.cookieKey.endsWith(".")) names.any { it.startsWith(s.cookieKey) || it.startsWith("_refresh" + s.cookieKey) } else s.cookieKey in names || ("_refresh" + s.cookieKey) in names
        val learned = learnedKeys(s)
        return learned.isNotEmpty() && learned.any { it in names }
    }

    // 🔗 연결에서 로그인을 시작할 때 쿠키 이름을 찍어 두고, 로그인 화면을 벗어나면 새로 생긴 것을 그 사이트의 로그인 쿠키로 배운다
    private var pendingLogin: Pair<Site, Set<String>>? = null
    private val NOISE = Regex("^(_ga|_gid|_gcl|_fbp|_fcOM|_tt|_ttp|ttcsid|cto_|__rtbh|amp_|ab\\.storage|_hj|_pin|airbridge|AWSALB|XSRF|charset|PCID|cguid|pguid|sguid|mguid|ssguid|mont_|crto|_clck|_clsk|wcs_|NNB|_dd_s|_ga_|__cf|cf_|_ce\\.|_uetsid|_uetvid)", RegexOption.IGNORE_CASE)
    private fun learnLogin(url: String) {
        val (s, before) = pendingLogin ?: return
        if (url.contains("login", true) || url.contains("signin", true) || url.contains("auth", true) || url.contains("nidlogin")) return
        val fresh = (cookieNames(s) - before).filter { !NOISE.containsMatchIn(it) }
        if (fresh.isEmpty()) return
        val sp = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
        val o = runCatching { org.json.JSONObject(sp.getString("login_keys", "{}")!!) }.getOrDefault(org.json.JSONObject())
        o.put(s.name, org.json.JSONArray(fresh.take(6))); sp.edit().putString("login_keys", o.toString()).apply()
        runCatching { android.webkit.CookieManager.getInstance().flush() }
        pendingLogin = null; applyPaneHeight()
        android.widget.Toast.makeText(this, getString(R.string.m_connected_toast, siteShort(s)), android.widget.Toast.LENGTH_LONG).show()
    }

    /** 로그인 화면이 뜨면 아이디 칸에 커서를 둬서 구글 비밀번호 관리자 제안이 바로 뜨게 한다(값은 넣지 않는다) */
    private fun focusLogin() {
        if (pendingLogin == null) return
        webView.requestFocus()
        webView.evaluateJavascript("""(function(){
            if(!document.querySelector('input[type=password],input[type=email],input[autocomplete=username]')) return;
            var a=document.activeElement; if(a&&a.tagName=='INPUT') return;
            var c=[].slice.call(document.querySelectorAll('input')).filter(function(e){return /^(text|email|tel|)$/.test(e.type||'')&&e.getClientRects().length&&!e.value&&!e.readOnly&&!e.disabled});
            if(c[0]){ c[0].scrollIntoView({block:'center'}); c[0].focus(); }
        })()""", null)
    }

    // 한 번에 로그인: 자주 쓰는 곳의 로그인 화면을 차례로 띄운다. 구글 제안을 한 번씩만 누르면 다음 곳으로 넘어간다(비밀번호는 구글에만 있다)
    private val QUICK = listOf("네이버", "쿠팡", "무신사", "올리브영", "G마켓", "11번가", "지그재그", "에이블리", "캐치테이블", "인스타그램")
    private val loginQueue = mutableListOf<Site>()
    private var queueTotal = 0; private var queueDone = 0
    private var skipPill: android.widget.TextView? = null
    private fun quickLeft() = QUICK.mapNotNull { n -> sites.firstOrNull { it.name.startsWith(n) } }.filter { !isOn(it) }
    private fun startLoginQueue() {
        loginQueue.clear(); loginQueue.addAll(quickLeft()); queueTotal = loginQueue.size; queueDone = 0
        if (loginQueue.isEmpty()) { toast(getString(R.string.m_conn_all_none)); return }
        connectSite(loginQueue.first()); paintSkip()
    }
    private fun paintSkip() {
        val on = loginQueue.isNotEmpty()
        if (skipPill == null && on) skipPill = text("", 13f, 0xFFFFFFFF.toInt(), true).apply {
            background = round(0xE6000000.toInt(), dp(16).toFloat()); setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { nextInQueue(false) }
            webWrapBox.addView(this, android.widget.FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { topMargin = dp(8); marginEnd = dp(8) })
        }
        skipPill?.apply { visibility = if (on) View.VISIBLE else View.GONE; bringToFront()
            if (on) this.text = getString(R.string.m_conn_skip, siteShort(loginQueue.first()), queueTotal - loginQueue.size + 1, queueTotal) }
    }
    private fun nextInQueue(done: Boolean) {
        if (loginQueue.isEmpty()) return
        val cur = loginQueue.removeAt(0); if (done) { queueDone++; toast(getString(R.string.m_connected_toast, siteShort(cur))) }
        while (loginQueue.isNotEmpty() && isOn(loginQueue.first())) loginQueue.removeAt(0)
        if (loginQueue.isNotEmpty()) { connectSite(loginQueue.first()); paintSkip(); return }
        pendingLogin = null; paintSkip(); browserPane.visibility = View.GONE
        // 하나도 연결하지 않고 다 건너뛰었으면 "0곳 연결"이라고 말하지 않는다
        if (queueDone > 0) { msgs.add(Msg("assistant", getString(R.string.m_conn_all_done, queueDone))); store.saveMessages(msgs) }
        render()
    }
    /** 한 번에 로그인 중이면 true(낱개 연결 안내를 띄우지 않는다). 지금 곳이 로그인됐으면 다음으로 */
    private fun queueStep(url: String): Boolean {
        val cur = loginQueue.firstOrNull() ?: return false
        if (isOn(cur) && !url.contains("login", true) && !url.contains("signin", true) && !url.contains("nidlogin")) {
            val sp = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
            sp.edit().putStringSet("connected", sp.getStringSet("connected", emptySet())!! + cur.name).apply()
            nextInQueue(true)
        }
        return true
    }

    /** 로그인 페이지를 벗어났고 로그인 쿠키가 새로 생기면 → 연결됨 안내 */
    /** 🔗 연결로 연 로그인 화면에 '네이버로 로그인'이 있고 네이버가 이미 로그인돼 있으면 그 버튼을 눌러 준다(비밀번호 입력 없이) */
    private val naverTried = mutableSetOf<String>()
    private fun naverLogin(url: String) {
        val s = pendingLogin?.first ?: return
        if (s.name.startsWith("네이버") || url.contains("naver.com") || s.name in naverTried) return
        if (!android.webkit.CookieManager.getInstance().getCookie("https://naver.com").orEmpty().contains("NID_AUT=")) return
        naverTried.add(s.name)
        // 로그인 화면이 뜨면 '네이버로 로그인' 버튼 위치를 찾아 실제 손가락처럼 누른다(스크립트 클릭은 로그인 창이 막힘)
        val find = """
            (function(){
              var isLogin=document.querySelector('input[type=password]') || /간편\s*로그인|SNS\s*로그인|소셜\s*로그인|다른\s*방법으로\s*로그인/.test(document.body?document.body.innerText:'');
              if(!isLogin) return '';
              var RE=/네이버\s*(아이디)?\s*(로|으로)?\s*(로그인|시작|계속|간편\s*로그인)|^네이버$|naver\s*(login|로그인)|sign\s*in\s*with\s*naver/i;
              // 맞는 것 중 가장 작은 칸(옆 카카오 버튼까지 감싼 큰 칸을 누르지 않게)
              var best=null, area=1e12;
              var els=document.querySelectorAll('a,button,[role=button],img,span,div,li,i,svg');
              for(var i=0;i<els.length;i++){
                var e=els[i], r=e.getBoundingClientRect(); if(r.width<8||r.height<8||r.width>window.innerWidth*0.95) continue;
                var t=((e.innerText||'')+' '+(e.getAttribute('aria-label')||'')+' '+(e.getAttribute('alt')||'')+' '+(e.title||'')).replace(/\s+/g,' ').trim();
                var cls=((typeof e.className=='string'?e.className:(e.className&&e.className.baseVal)||'')+' '+(e.id||'')+' '+(e.getAttribute('src')||'')+' '+(e.getAttribute('href')||'')+' '+(e.getAttribute('onclick')||'')+' '+(e.getAttribute('data-type')||'')).toLowerCase();
                var ok=(t.length<=16 && RE.test(t) && !/카카오|kakao|apple|애플|구글|google/i.test(t)) || (/naver|네이버/.test(cls) && !/kakao|apple|google|footer|banner|blog|cafe|pay\.naver/.test(cls) && t.length<=16);
                if(ok && r.width*r.height<area){ best=e; area=r.width*r.height; }
              }
              if(best){
                var b=best.closest('a,button,[role=button]'); if(!b || b.getBoundingClientRect().width>best.getBoundingClientRect().width*3) b=best;
                b.scrollIntoView({block:'center'}); var q=b.getBoundingClientRect();
                return (q.left+q.width/2)+','+(q.top+q.height/2)+','+window.innerWidth;
              }
              return '';
            })()
        """.trimIndent()
        var tries = 0
        fun poll() {
            if (tries++ > 45 || pendingLogin?.first?.name != s.name) return
            webView.evaluateJavascript(find) { r ->
                val p = r.trim('"').split(",").mapNotNull { it.toFloatOrNull() }
                if (p.size == 3 && p[2] > 0 && webView.isShown) {
                    val k = webView.width / p[2]; val x = p[0] * k; val y = p[1] * k
                    val t = android.os.SystemClock.uptimeMillis()
                    val down = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
                    val up = android.view.MotionEvent.obtain(t, t + 70, android.view.MotionEvent.ACTION_UP, x, y, 0)
                    webView.dispatchTouchEvent(down); webView.dispatchTouchEvent(up); down.recycle(); up.recycle()
                } else webView.postDelayed({ poll() }, 700)
            }
        }
        webView.postDelayed({ poll() }, 600)
        android.widget.Toast.makeText(this, getString(R.string.m_naver_try), android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun checkConnections(url: String) {
        runCatching { naverLogin(url) }
        if (busy || preparingOrder?.isActive == true) return   // 연결 알림이 진행 중인 주문서를 가리지 않게 한다
        runCatching { learnLogin(url) }
        runCatching { focusLogin() }
        if (queueStep(url)) return
        val sp = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
        val known = sp.getStringSet("connected", emptySet())!!.toMutableSet()
        val newly = sites.filter { it.cookieKey.isNotEmpty() && it.name !in known && isOn(it) }
        if (newly.isEmpty() || url.contains("login", true) || url.contains("nidlogin")) return
        known.addAll(newly.map { it.name }); sp.edit().putStringSet("connected", known).apply()
        val names = newly.joinToString(", ") { siteShort(it) }
        android.widget.Toast.makeText(this, getString(R.string.m_connected_toast, names), android.widget.Toast.LENGTH_LONG).show()
        val tip = when {
            newly.any { it.name.startsWith("네이버") } -> getString(R.string.m_tip_naver)
            newly.any { it.name == "쿠팡" } -> getString(R.string.m_tip_coupang)
            else -> getString(R.string.m_tip_other)
        }
        msgs.add(Msg("assistant", getString(R.string.m_connected_chat, names, tip)))
        store.saveMessages(msgs)

        browserPane.visibility = View.GONE
        render()
    }

    /** 대화로 연결한 사이트(site_connect): 이름·로그인 주소·쿠키 주인 */
    private fun customSites(): List<Site> = runCatching {
        val a = org.json.JSONArray(getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getString("custom_sites", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Site("🔗", it.getString("name"), it.getString("url"), it.getString("host"), "") }
    }.getOrDefault(emptyList())

    /** site_connect 도구: 아는 사이트면 그걸, 아니면 새로 목록에 넣고 로그인 화면을 크게 연다 */
    @Volatile private var lastConnected = ""
    private fun connectByChat(name: String, url: String): String {
        val host = runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("")
        val root = host.split(".").takeLast(2).joinToString(".")
        val googleService = GoogleWorkspace.named(name)
        val known = baseSites.firstOrNull { site ->
            site.name.equals(name, true) || site.name.substringBefore(" (").equals(name, true) ||
                siteShort(site).equals(name, true) || (googleService != null && GoogleWorkspace.named(site.name) == googleService)
        } ?: baseSites.firstOrNull { site ->
            root.length > 4 && site.cookieHost.split(" ").any { cookieUrl ->
                android.net.Uri.parse(cookieUrl).host?.let { it == host || host.endsWith(".$it") } == true
            }
        } ?: baseSites.firstOrNull { !isWorkspace(it) && name.length >= 2 && it.name.contains(name, true) }
        if (known == null && !url.startsWith("https://")) return "연결할 사이트의 https 주소가 필요함"
        val s = known ?: customSites().firstOrNull { it.name == name || (host.isNotEmpty() && it.cookieHost.split(" ").any { origin -> android.net.Uri.parse(origin).host == host }) } ?: run {
            val sp = getSharedPreferences("kimchi_prefs", MODE_PRIVATE)
            val a = runCatching { org.json.JSONArray(sp.getString("custom_sites", "[]")) }.getOrDefault(org.json.JSONArray())
            a.put(org.json.JSONObject().put("name", name).put("url", url).put("host", "https://$host" + (if (root != host) " https://$root" else "")))
            sp.edit().putString("custom_sites", a.toString()).apply()
            customSites().last()
        }
        lastConnected = s.name
        if (isOn(s)) return "${siteShort(s)} 이미 연결돼 있음(로그인 상태)"
        connectSite(s, fromAgent = true)
        return if (isWorkspace(s) || s.url.startsWith("notif:")) "${siteShort(s)} 연결 절차를 열었음" else "${siteShort(s)} 로그인 화면을 열었음"
    }

    private var pendingGoogleService: GoogleWorkspace? = null
    private var pendingWorkspaceRead: Bundle? = null
    private var authorizingGoogle = false
    override fun readWorkspace(service: GoogleWorkspace, query: String, days: Int) {
        val site = baseSites.first { GoogleWorkspace.named(it.name) == service }
        if (service.linked(this)) showWorkspaceData(site, query, days)
        else connectGoogle(service, Bundle().apply { putString("query", query); putInt("days", days) })
    }
    private val googleConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val service = pendingGoogleService ?: return@registerForActivityResult
        pendingGoogleService = null
        val read = pendingWorkspaceRead
        pendingWorkspaceRead = null
        if (result.resultCode == RESULT_OK) runCatching {
            val auth = com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this)
                .getAuthorizationResultFromIntent(result.data)
            finishGoogleLink(service, auth, read)
        }.onFailure { showGoogleFailure(service, it, read) }
        else {
            val failure = result.data?.let { data -> runCatching {
                com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data)
            }.exceptionOrNull() }
            showGoogleFailure(service, failure, read)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBundle("pending_workspace_read", pendingWorkspaceRead)
        outState.putString("pending_workspace", pendingGoogleService?.name)
        super.onSaveInstanceState(outState)
    }

    private fun finishGoogleLink(service: GoogleWorkspace, auth: com.google.android.gms.auth.api.identity.AuthorizationResult, read: Bundle?) {
        val granted = !auth.accessToken.isNullOrBlank() && service.hasScopes(auth.grantedScopes)
        service.setLinked(this, granted)
        render()
        if (granted && read != null) {
            val site = baseSites.first { GoogleWorkspace.named(it.name) == service }
            showWorkspaceData(site, read.getString("query").orEmpty(), read.getInt("days", 7), auth.accessToken)
            return
        }
        if (granted) {
            val site = baseSites.first { GoogleWorkspace.named(it.name) == service }
            showWorkspaceData(site, grantedToken = auth.accessToken)
        } else showGoogleFailure(service, null, read)
    }

    private fun connectGoogle(service: GoogleWorkspace, read: Bundle? = null) {
        if (authorizingGoogle || pendingGoogleService != null) return
        authorizingGoogle = true
        com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).authorize(service.request())
            .addOnSuccessListener { auth ->
                authorizingGoogle = false
                if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return@addOnSuccessListener
                val consent = auth.pendingIntent
                if (auth.hasResolution() && consent != null) {
                    pendingWorkspaceRead = read
                    pendingGoogleService = service
                    googleConsent.launch(androidx.activity.result.IntentSenderRequest.Builder(consent.intentSender).build())
                } else {
                    finishGoogleLink(service, auth, read)
                }
            }.addOnFailureListener { error ->
                authorizingGoogle = false
                if (!isFinishing && !isDestroyed) showGoogleFailure(service, error, read)
            }
    }

    private val pickDriveFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode != RESULT_OK || uri?.scheme != "content") return@registerForActivityResult
        val name = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.workspace_selected_file).setMessage(name.orEmpty())
            .setPositiveButton(R.string.workspace_open_file) { _, _ ->
                val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching { startActivity(view) }.onFailure { toast(getString(R.string.workspace_file_unavailable)) }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun openDriveFilePicker() {
        val drive = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").setPackage("com.google.android.apps.docs")
        try {
            pickDriveFile.launch(drive)
        } catch (_: android.content.ActivityNotFoundException) {
            val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            runCatching { pickDriveFile.launch(picker) }.onFailure { toast(getString(R.string.workspace_file_unavailable)) }
        }
    }

    private fun showGoogleFailure(service: GoogleWorkspace, error: Throwable?, read: Bundle?) {
        val code = (error as? com.google.android.gms.common.api.ApiException)?.statusCode
        val message = when (code) {
            com.google.android.gms.common.api.CommonStatusCodes.DEVELOPER_ERROR, 12500 ->
                getString(R.string.workspace_oauth_setup, service.label)
            com.google.android.gms.common.api.CommonStatusCodes.NETWORK_ERROR ->
                getString(R.string.workspace_read_failed, service.label)
            else -> getString(R.string.workspace_not_connected, service.label)
        }
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this).setTitle(service.label).setMessage(message)
            .setPositiveButton(R.string.ex_retry) { _, _ -> connectGoogle(service, read) }
            .setNegativeButton(android.R.string.cancel, null)
        if (service == GoogleWorkspace.DRIVE) dialog.setNeutralButton(R.string.workspace_pick_file) { _, _ ->
            openDriveFilePicker()
        }
        dialog.show()
    }

    private fun showWorkspaceData(s: Site, query: String = "", days: Int = 7, grantedToken: String? = null) {
        val filesService = GoogleWorkspace.named(s.name)
        if (filesService == GoogleWorkspace.DRIVE || filesService == GoogleWorkspace.DOCS) {
            showGoogleFiles(filesService, query, grantedToken)
            return
        }
        bg({
            if (s.name == "캘린더") Device.events(this, 7)
            else GoogleWorkspace.named(s.name)!!.read(this, query, days, grantedToken)
        }) { result ->
            if (!isFinishing && !isDestroyed) {
                render()
                // 기본 알림 창 대신 앱의 아래 시트로: 단추 줄 + 항목마다 카드(2026-11-20 사용자 "디자인이 하나도 안 돼 있어")
                val service = GoogleWorkspace.named(s.name)
                sheet(siteShort(s)) { box, _ ->
                    val chips = Ui.hbox(this)
                    fun chip(label: String, on: Boolean = false, go: () -> Unit) = chips.addView(
                        pill(label, c(if (on) R.color.brand else R.color.soft), if (on) 0xFFFFFFFF.toInt() else c(R.color.ink)) { sheetDialog?.dismiss(); go() }, lp(WRAP, dp(40)).apply { marginEnd = dp(6) })
                    if (service != null && !service.linked(this)) chip(getString(R.string.m_cd_connect), true) { readWorkspace(service, query, days) }
                    else if (service != null) chip(if (query.isBlank()) getString(android.R.string.search_go) else "‘$query’", query.isNotBlank()) {
                        askLine(siteShort(s), pre = query) { term -> showWorkspaceData(s, term, days) } }
                    if (service == GoogleWorkspace.CALENDAR && service.linked(this)) {
                        listOf(7, 30, 90).forEach { d -> chip(getString(R.string.workspace_days, d), d == days) { showWorkspaceData(s, query, d) } }
                        chip(getString(R.string.workspace_new_event)) { openCalendarEditor() }
                    }
                    if (chips.childCount > 0) box.addView(flow(chips), lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
                    // 결과 글은 빈 줄로 나뉜 덩어리마다(없으면 줄마다) 카드 한 장
                    val text = result.orEmpty().trim()
                    val parts = (if (text.contains("\n\n")) text.split(Regex("\n{2,}")) else text.lines()).map { it.trim() }.filter { it.isNotEmpty() }
                    if (parts.isEmpty()) box.addView(text(getString(R.string.workspace_empty), 15f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(18); bottomMargin = dp(10) })
                    parts.take(40).forEach { part ->
                        val l = WorkspaceText.line(part)
                        val card = Ui.vbox(this).apply { background = round(c(R.color.card), dp(14).toFloat()); setPadding(dp(14), dp(12), dp(14), dp(12)) }
                        card.addView(text(l.title, 15f, c(R.color.ink), true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                        if (l.sub.isNotEmpty()) card.addView(text(l.sub, 13f, c(R.color.sub)).apply { maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(MATCH, WRAP).apply { topMargin = dp(4) })
                        box.addView(card, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                    }
                }
            }
        }
    }

    /** 한 줄에 담아 둔 단추들을 화면 너비에 맞춰 여러 줄로 다시 놓는다(옆으로 밀려 잘리지 않게) */
    private fun flow(row: LinearLayout): LinearLayout {
        val items = (0 until row.childCount).map { row.getChildAt(it) }; row.removeAllViews()
        val col = Ui.vbox(this); var line = Ui.hbox(this); var used = 0
        val room = resources.displayMetrics.widthPixels - dp(44)
        items.forEach { v ->
            v.measure(0, 0); val w = v.measuredWidth + dp(6)
            if (used > 0 && used + w > room) { col.addView(line, lp(WRAP, WRAP).apply { bottomMargin = dp(6) }); line = Ui.hbox(this); used = 0 }
            line.addView(v, lp(WRAP, dp(40)).apply { marginEnd = dp(6) }); used += w
        }
        col.addView(line); return col
    }

    private fun calendarOptions(site: Site, query: String) {
        val periods = listOf(7, 30, 90)
        val options = periods.map { getString(R.string.workspace_days, it) } + getString(R.string.workspace_new_event)
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(siteShort(site))
            .setItems(options.toTypedArray()) { _, i ->
                if (i < periods.size) showWorkspaceData(site, query, periods[i])
                else openCalendarEditor()
            }.show()
    }

    private fun openCalendarEditor() {
        val insert = Intent(Intent.ACTION_INSERT, android.provider.CalendarContract.Events.CONTENT_URI)
        try {
            startActivity(Intent(insert).setPackage("com.google.android.calendar"))
        } catch (_: android.content.ActivityNotFoundException) {
            runCatching { startActivity(insert) }.onFailure { toast(getString(R.string.workspace_calendar_unavailable)) }
        }
    }

    private fun showGoogleFiles(service: GoogleWorkspace, query: String, grantedToken: String?,
                                view: GoogleWorkspace.FileView = GoogleWorkspace.FileView.RECENT) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { service.files(this@MainActivity, query, grantedToken, view) } }
            if (isFinishing || isDestroyed) return@launch
            val files = result.getOrNull()
            if (files == null) {
                val read = Bundle().apply { putString("query", query) }
                if (result.isSuccess) showGoogleFailure(service, null, read)
                else androidx.appcompat.app.AlertDialog.Builder(this@MainActivity).setTitle(service.label)
                    .setMessage(result.exceptionOrNull()?.localizedMessage ?: getString(R.string.workspace_read_failed, service.label))
                    .setPositiveButton(R.string.ex_retry) { _, _ -> readWorkspace(service, query, 7) }
                    .setNegativeButton(android.R.string.cancel, null).show()
                return@launch
            }
            // 기본 알림 창(긴 파일 이름이 겹쳐 보이던 것) 대신 앱의 아래 시트로: 보기 단추 줄 + 한 줄 카드 목록(2026-11-20 사용자 "이상한 팝업이 보여")
            sheet(service.label) { box, _ ->
                val chips = Ui.hbox(this@MainActivity)
                GoogleWorkspace.FileView.values().forEach { v ->
                    val on = v == view && query.isBlank()
                    chips.addView(pill(getString(v.labelId), c(if (on) R.color.brand else R.color.soft), if (on) 0xFFFFFFFF.toInt() else c(R.color.ink)) {
                        sheetDialog?.dismiss(); showGoogleFiles(service, "", null, v) }, lp(WRAP, dp(40)).apply { marginEnd = dp(6) })
                }
                val searching = query.isNotBlank()
                chips.addView(pill(if (searching) "‘$query’" else getString(android.R.string.search_go), c(if (searching) R.color.brand else R.color.soft), if (searching) 0xFFFFFFFF.toInt() else c(R.color.ink)) {
                    sheetDialog?.dismiss(); askLine(service.label, pre = query) { term -> showGoogleFiles(service, term, null, view) } }, lp(WRAP, dp(40)))
                box.addView(flow(chips), lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
                if (service == GoogleWorkspace.DOCS) box.addView(pill(getString(R.string.workspace_new_doc), c(R.color.soft), c(R.color.ink)) {
                    sheetDialog?.dismiss()
                    askLine(getString(R.string.workspace_new_doc), getString(R.string.workspace_doc_title)) { title -> if (title.isNotBlank()) createGoogleDocument(title) }
                }, lp(MATCH, dp(44)).apply { topMargin = dp(4) })
                if (files.isEmpty()) box.addView(text(getString(R.string.workspace_empty), 15f, c(R.color.sub)), lp(MATCH, WRAP).apply { topMargin = dp(18); bottomMargin = dp(10) })
                files.forEach { file ->
                    val r = Ui.hbox(this@MainActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL; background = round(c(R.color.card), dp(14).toFloat()); setPadding(dp(14), dp(14), dp(12), dp(14))
                        contentDescription = file.name
                        setOnClickListener {
                            sheetDialog?.dismiss()
                            if (service == GoogleWorkspace.DOCS && file.authorized && file.editable && file.id.isNotBlank()) {
                                androidx.appcompat.app.AlertDialog.Builder(this@MainActivity).setTitle(file.name)
                                    .setItems(arrayOf(getString(R.string.workspace_open_file), getString(R.string.workspace_append))) { _, action ->
                                        if (action == 0) openGoogleFile(file.link) else appendGoogleParagraph(file)
                                    }.show()
                            } else openGoogleFile(file.link)
                        }
                    }
                    r.addView(Ui.run { icon(R.drawable.ic5_file_text, c(R.color.sub)) }, lp(dp(22), dp(22)).apply { marginEnd = dp(12) })
                    r.addView(text(file.name, 15f, c(R.color.ink)).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, lp(0, WRAP, 1f))
                    r.addView(Ui.run { icon(R.drawable.ic5_caret_right, c(R.color.sub)) }, lp(dp(16), dp(16)))
                    box.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                }
            }
        }
    }

    private fun appendGoogleParagraph(file: GoogleWorkspace.DriveFile) {
        askLine(file.name, getString(R.string.workspace_append)) { paragraph ->
            if (paragraph.isBlank()) return@askLine
            lifecycleScope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching { GoogleWorkspace.DOCS.appendParagraph(this@MainActivity, file, paragraph) }.getOrDefault(false)
                }
                if (!isFinishing && !isDestroyed) {
                    androidx.appcompat.app.AlertDialog.Builder(this@MainActivity).setTitle(file.name)
                        .setMessage(if (saved) R.string.workspace_appended else R.string.workspace_edit_unconfirmed)
                        .setPositiveButton(android.R.string.ok, null)
                        .setNeutralButton(R.string.workspace_open_file) { _, _ -> openGoogleFile(file.link) }.show()
                }
            }
        }
    }

    private fun openGoogleFile(link: String) {
        val uri = android.net.Uri.parse(link)
        if (uri.scheme != "https" || uri.host !in setOf("drive.google.com", "docs.google.com", "sheets.google.com", "slides.google.com")) {
            toast(getString(R.string.workspace_file_unavailable))
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, uri)
        val app = if (uri.host == "docs.google.com" && uri.path.orEmpty().startsWith("/document/"))
            "com.google.android.apps.docs.editors.docs" else "com.google.android.apps.docs"
        try {
            startActivity(intent.setPackage(app))
        } catch (_: android.content.ActivityNotFoundException) {
            openInBrowser(link)
        }
    }

    private fun createGoogleDocument(title: String) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { GoogleWorkspace.DOCS.createDocument(this@MainActivity, title) } }
            if (isFinishing || isDestroyed) return@launch
            val link = result.getOrNull()
            if (link != null) {
                androidx.appcompat.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle(R.string.workspace_doc_created).setMessage(title)
                    .setPositiveButton(R.string.workspace_open_file) { _, _ -> openGoogleFile(link) }
                    .setNeutralButton(R.string.workspace_show_results) { _, _ ->
                        showGoogleFiles(GoogleWorkspace.DOCS, title, null)
                    }.show()
            } else if (!GoogleWorkspace.DOCS.linked(this@MainActivity)) showGoogleFailure(GoogleWorkspace.DOCS, null, null)
            else androidx.appcompat.app.AlertDialog.Builder(this@MainActivity).setTitle(GoogleWorkspace.DOCS.label)
                .setMessage(listOfNotNull(getString(R.string.workspace_doc_failed), result.exceptionOrNull()?.localizedMessage).joinToString("\n"))
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private fun connectSite(s: Site, fromAgent: Boolean = false) {
        if (s.name == "캘린더") {
            if (isOn(s)) showWorkspaceData(s)
            else askPerm(arrayOf(Manifest.permission.READ_CALENDAR), "📅 일정 보기") { ok ->
                render()
                if (ok && isOn(s)) toast(getString(R.string.m_connected_toast, siteShort(s)))
            }
            return
        }
        GoogleWorkspace.named(s.name)?.let { service ->
            if (service.linked(this)) showWorkspaceData(s) else connectGoogle(service)
            return
        }
        if (s.url.startsWith("notif:")) {
            val pkg = s.url.removePrefix("notif:")
            if (!Messengers.installed(this, pkg)) {
                android.widget.Toast.makeText(this, getString(R.string.m_install_first, siteShort(s)), android.widget.Toast.LENGTH_LONG).show()
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$pkg"))) }
            } else {
                android.widget.Toast.makeText(this, getString(R.string.m_notif_enable, getString(R.string.app_name)), android.widget.Toast.LENGTH_LONG).show()
                Messengers.openSettings(this)
            }
        } else if (!browserInUse || fromAgent && preparingOrder?.isActive != true) { agentOpenedPreview = false; pendingLogin = s to cookieNames(s); showBrowser(); webView.loadUrl(s.url) } else toast(getString(R.string.agent_working))
    }

    private fun isWorkspace(s: Site) = s.name == "캘린더" || GoogleWorkspace.named(s.name) != null

    /** 대화 카드용 행: 이름이 있으면 그 사이트, 없으면 연결된 곳 먼저 3개 */
    private fun connectRowsFor(name: String): org.json.JSONArray {
        val pool = sites.filter { !it.url.startsWith("notif:") }
        val pick = if (name.isNotBlank()) pool.filter { it.name == name }.take(1)
            else pool.filter(::isWorkspace).take(3)
        return org.json.JSONArray(pick.map { org.json.JSONObject().put("icon", it.icon).put("name", it.name).put("url", it.url).put("label", siteShort(it)) })
    }

    /** 첫 화면 카드: 연결된 앱 및 서비스(연결된 곳 먼저, 3개) + 더보기 */
    private fun connCard(): View {
        val card = Ui.vbox(this).apply { background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(6), dp(6), dp(6), dp(6)) }
        val head = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(10), dp(8)) }
        head.addView(text(getString(R.string.m_conn_title), 18f, c(R.color.ink), true), lp(0, WRAP, 1f))
        head.addView(text(getString(R.string.m_conn_more), 15f, c(R.color.sub)).apply { setPadding(dp(10), dp(6), dp(4), dp(6)); setOnClickListener { showConnections() } })
        card.addView(head, lp(MATCH, WRAP))
        val pool = sites.filter { !it.url.startsWith("notif:") }
        val pick = pool.filter(::isWorkspace).take(3)
        pick.forEach { s ->
            val on = isOn(s)
            val r = Ui.hbox(this).apply {
                gravity = Gravity.CENTER_VERTICAL; background = round(c(R.color.bg), dp(16).toFloat()); setPadding(dp(14), dp(14), dp(14), dp(14))
                setOnClickListener { if (on && !isWorkspace(s)) showConnections() else connectSite(s) }
            }
            r.addView(text(s.icon, 22f), lp(dp(36), WRAP))
            r.addView(text(siteShort(s), 17f, c(R.color.ink), true), lp(0, WRAP, 1f))
            r.addView(text(getString(if (on) R.string.m_on else R.string.m_conn_do), 16f, if (on) c(R.color.ok) else c(R.color.brand), true))
            card.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(4) })
        }
        return card
    }

    /** 아래 탭: 대화 · 해줘 · 보관함 · 나의 JAI(지금 화면은 sel) */
    private fun tabBar(sel: Int): View = Tabs.bar(this, sel, browserPinned) { toggleBrowser() }

    /** ☰ 메뉴: 화면 이동 + 자주 쓰는 기능 */
    private fun showDrawer() = sheet(getString(R.string.app_name)) { box, _ ->
        // 탭(대화·해줘·보관함·나의 JAI)과 겹치는 줄은 두지 않는다. 자주 쓰는 기능을 3칸 카드로
        val items = listOf<Triple<Int, Int, () -> Unit>>(
            Triple(R.drawable.ic5_rocket_launch, if (autoMode) R.string.m_auto_on_plain else R.string.m_auto_off_plain) { autoBtnView?.performClick(); Unit },
            Triple(R.drawable.ic5_waveform, R.string.m_cd_talk) { toggleTalk() },
            Triple(R.drawable.ic5_globe, R.string.m_cd_browser) { toggleBrowser() },
            Triple(R.drawable.ic5_eye, if (browserAutoShow) R.string.m_watch_on else R.string.m_watch_off) { browserAutoShow = !browserAutoShow; android.widget.Toast.makeText(this, getString(if (browserAutoShow) R.string.m_watch_on else R.string.m_watch_off), android.widget.Toast.LENGTH_SHORT).show(); if (browserAutoShow && busy) showBrowser() else if (!browserAutoShow) browserPane.visibility = View.GONE; Unit },
            Triple(R.drawable.ic5_link, R.string.m_sheet_connect) { showConnections(); Unit },
            Triple(R.drawable.ic5_list_checks, R.string.m_cd_tasks) { showTasks(); Unit },
            Triple(R.drawable.ic5_alarm, R.string.m_menu_schedule) { showSchedules(); Unit },
            Triple(R.drawable.ic5_brain, R.string.m_menu_memory) { showMemory(); Unit },
            Triple(R.drawable.ic5_map_pin, R.string.m_menu_places) { com.kekestudio.kimchi.tools.transit.MyPlaces.dialog(this); Unit },
            Triple(R.drawable.ic5_heart, R.string.m_menu_taste) { startActivity(Intent(this, TasteActivity::class.java)) },
            Triple(R.drawable.ic5_users, R.string.m_top_friends) { showFriends() },
            Triple(R.drawable.ic5_gear_six, R.string.m_menu_settings) { startActivity(Intent(this, SettingsActivity::class.java)) },
        )
        items.chunked(3).forEach { line ->
            val r = Ui.hbox(this)
            for (k in 0 until 3) {
                val it = line.getOrNull(k)
                if (it == null) { r.addView(View(this), lp(0, 1, 1f).apply { marginStart = dp(if (k == 0) 0 else 8) }); continue }
                val on = (it.first == R.drawable.ic5_rocket_launch && autoMode) || (it.first == R.drawable.ic5_eye && browserAutoShow)
                val t = Ui.vbox(this).apply {
                    gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(6), dp(16), dp(6), dp(14)); background = round(c(if (on) R.color.me else R.color.soft), dp(18).toFloat())
                    setOnClickListener { _ -> sheetDialog?.dismiss(); it.third() }
                }
                t.addView(icon(it.first, c(R.color.ink)), lp(dp(26), dp(26)))
                t.addView(text(plain(getString(it.second)), 13f, c(R.color.ink), true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
                r.addView(t, lp(0, WRAP, 1f).apply { marginStart = dp(if (k == 0) 0 else 8) })
            }
            box.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    private fun showConnections() = sheet(getString(R.string.m_sheet_connect)) { box, _ ->
        box.addView(pill(getString(R.string.m_friends_skills), c(R.color.brand), 0xFFFFFFFF.toInt()) { sheetDialog?.dismiss(); showFriends() }, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
        // 한 번에 로그인: 아직 연결 안 된 자주 쓰는 곳을 차례로
        quickLeft().size.takeIf { it > 1 }?.let { n ->
            box.addView(pill(getString(R.string.m_conn_all, n), c(R.color.soft), c(R.color.ink)) { sheetDialog?.dismiss(); startLoginQueue() }, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
        }
        val search = EditText(this).apply { hint = getString(R.string.service_search); setSingleLine() }
        box.addView(search, lp(MATCH, WRAP))
        val rows = mutableListOf<Pair<Site, View>>()
        sites.forEach { s ->
            val on = isOn(s)
            val r = Ui.hbox(this).apply {
                background = round(c(R.color.card), dp(14).toFloat())
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = lp(MATCH, WRAP).apply { topMargin = dp(8) }
                setOnClickListener { sheetDialog?.dismiss(); connectSite(s) }
            }
            r.addView(text("${s.icon}  ${siteLabel(s)}", 16f), lp(0, WRAP, 1f))
            if (GoogleWorkspace.named(s.name) == GoogleWorkspace.DRIVE) {
                r.addView(pill(getString(R.string.workspace_pick_file), c(R.color.leafSoft), c(R.color.ink)) {
                    sheetDialog?.dismiss()
                    openDriveFilePicker()
                }, lp(WRAP, WRAP).apply { marginEnd = dp(6) })
            }
            r.addView(text(getString(if (on) R.string.m_on else if (isWorkspace(s)) R.string.m_conn_do else R.string.m_login), 13f, if (on) c(R.color.ok) else 0xFFFFFFFF.toInt(), true).apply {
                background = round(c(if (on) R.color.leafSoft else R.color.brand), dp(14).toFloat())
                setPadding(dp(12), dp(5), dp(12), dp(5))
            })
            rows += s to r
            box.addView(r)
        }
        val empty = pill("연결 요청", c(R.color.soft), c(R.color.ink)) {
            val name = search.text.toString().trim()
            if (name.isNotEmpty()) {
                sheetDialog?.dismiss()
                send("‘$name’ 서비스를 연결하고 싶어.")
            }
        }.apply { visibility = View.GONE }
        box.addView(empty, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        search.doAfterTextChanged { value ->
            val query = value.toString().trim()
            rows.forEach { (site, row) ->
                val match = listOf(site.name, siteLabel(site), site.url).any { it.contains(query, ignoreCase = true) }
                row.visibility = if (match) View.VISIBLE else View.GONE
            }
            empty.text = getString(R.string.connection_request_name, query.take(48))
            empty.visibility = if (query.isNotEmpty() && rows.none { it.second.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
        }
    }

    // ---------- 기억 · 할 일 ----------

    private var sheetDialog: BottomSheetDialog? = null

    // ---------- 친구 김치 ----------
    private fun bg(work: () -> String, done: (String) -> Unit) { Thread { val r = runCatching(work).getOrElse { getString(R.string.m_error, it.message.orEmpty()) }; runOnUiThread { done(r) } }.start() }

    private fun askLine(title: String, hint: String = "", pre: String = "", ok: (String) -> Unit) {
        val e = EditText(this).apply { this.hint = hint; setText(pre); setPadding(dp(20), dp(12), dp(20), dp(12)) }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(title).setView(e)
            .setPositiveButton(getString(R.string.m_ok)) { _, _ -> ok(e.text.toString().trim()) }.setNegativeButton(getString(R.string.m_cancel), null).show()
    }

    private fun showFriends() = com.kekestudio.kimchi.friends.FriendsActivity.open(this)

    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    /** 이름 앞에 붙은 이모지를 뗀다(아이콘이 따로 있는 곳에서) */
    private fun plain(t: String) = t.replace(Regex("^[^\\p{L}\\p{N}]+"), "")

    private fun sheet(title: String, fill: (LinearLayout, () -> Unit) -> Unit) {
        hideKb()
        val dlg = BottomSheetDialog(this)
        val box = Ui.vbox(this).apply { setPadding(dp(20), dp(18), dp(20), dp(28)); background = Ui.sheetBg(this@MainActivity) }
        lateinit var redraw: () -> Unit
        sheetDialog = dlg
        redraw = {
            box.removeAllViews()
            // 손잡이(작은 둥근 막대)
            box.addView(View(this).apply { background = round(c(R.color.line), dp(3).toFloat()) },
                lp(dp(40), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
            // 제목 + 오른쪽 닫기(✕): 아래로 끌어내리는 걸 모르는 사람도 닫을 수 있게
            val head = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
            head.addView(text(plain(title), 20f, c(R.color.ink), true), lp(0, WRAP, 1f))
            head.addView(iconBtn(R.drawable.ic5_x, getString(R.string.m_close_sheet), c(R.color.soft), c(R.color.ink), 11) { dlg.dismiss() }, lp(dp(40), dp(40)))
            box.addView(head, lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
            fill(box, redraw)
        }
        redraw()
        dlg.setContentView(ScrollView(this).apply { addView(box) })
        dlg.show()
    }

    private fun row(content: View, onDelete: () -> Unit): View {
        val r = Ui.hbox(this).apply {
            background = round(c(R.color.card), dp(14).toFloat())
            setPadding(dp(14), dp(6), dp(6), dp(6))
            layoutParams = lp(MATCH, WRAP).apply { topMargin = dp(8) }
        }
        r.addView(content, lp(0, WRAP, 1f))
        r.addView(text("✕", 18f, c(R.color.sub)).apply {
            gravity = Gravity.CENTER; setOnClickListener { onDelete() }
        }, lp(dp(44), dp(44)))
        return r
    }

    private fun showMemory() = sheet(getString(R.string.m_sheet_memory)) { box, redraw ->
        val mem = store.memories()
        if (mem.isEmpty()) box.addView(text("0", 16f, c(R.color.sub)))
        mem.forEach { f ->
            box.addView(row(text(f, 15f)) { store.saveMemories(store.memories().filter { it != f }); redraw() })
        }
        val add = EditText(this).apply {
            hint = getString(R.string.m_mem_hint); typeface = regular(); textSize = 15f
            imeOptions = EditorInfo.IME_ACTION_DONE; inputType = InputType.TYPE_CLASS_TEXT
            setOnEditorActionListener { v, _, _ -> store.remember(v.text.toString()); redraw(); true }
        }
        box.addView(add, lp(MATCH, WRAP).apply { topMargin = dp(10) })
    }

    /** 예약 메뉴: 목록·지우기·새로 만들기 */
    private fun showSchedules() = sheet(getString(R.string.m_sheet_sched)) { box, redraw ->
        // 💬 예약 문자 · ⏰ 알림: 보낼·울릴 것을 보고 지울 수 있게
        val later = SmsLater.all(this); val rem = Actions.reminders(this)
        if (later.length() + rem.length() > 0) {
            box.addView(text(getString(R.string.m_sched_count, later.length(), rem.length()), 15f, c(R.color.sub), true), lp(MATCH, WRAP).apply { bottomMargin = dp(4) })
            fun row(title: String, sub: String, del: () -> Unit) {
                val rr = Ui.hbox(this).apply { background = round(c(R.color.card), dp(14).toFloat()); setPadding(dp(12), dp(8), dp(4), dp(8)); gravity = Gravity.CENTER_VERTICAL }
                rr.addView(Ui.vbox(this).apply {
                    addView(text(title, 15f, c(R.color.ink), true).apply { maxLines = 1 })
                    addView(text(sub, 12f, c(R.color.sub)).apply { maxLines = 2 })
                }, lp(0, WRAP, 1f))
                rr.addView(text("✕", 18f, c(R.color.sub)).apply { gravity = Gravity.CENTER; contentDescription = getString(R.string.m_delete); setOnClickListener { del(); redraw() } }, lp(dp(48), dp(48)))
                box.addView(rr, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
            }
            (0 until later.length()).map { later.getJSONObject(it) }.sortedBy { it.optLong("t") }.forEach { o ->
                row("💬 ${o.optString("at").drop(5)} → ${o.optString("to").ifEmpty { o.optString("number") }}", o.optString("body")) { SmsLater.cancel(this, o.optString("id")) }
            }
            (0 until rem.length()).map { rem.getJSONObject(it) }.sortedBy { it.optLong("t") }.forEach { o ->
                row("⏰ ${o.optString("at").drop(5)}", o.optString("text")) { Actions.cancelReminder(this, o.optLong("t")) }
            }
            box.addView(Ui.vbox(this), lp(MATCH, dp(12)))
        }
        // 🔁 루틴: 자주 하는 부탁 버튼
        box.addView(text(getString(R.string.m_routines), 15f, c(R.color.sub), true), lp(MATCH, WRAP).apply { bottomMargin = dp(4) })
        val routines = Routines.all(this)
        if (routines.isEmpty()) box.addView(text(getString(R.string.m_routine_empty), 13f, c(R.color.sub)))
        routines.forEach { o ->
            val rr = Ui.hbox(this).apply { background = round(c(R.color.card), dp(14).toFloat()); setPadding(dp(12), dp(8), dp(6), dp(8)) }
            rr.addView(Ui.vbox(this).apply {
                addView(text("🔁 ${o.optString("name")}", 15f, c(R.color.ink), true))
                addView(text(Routines.label(o), 12f, c(R.color.sub)).apply { maxLines = 2 })
                if (!o.optBoolean("paused")) Routines.nextAt(o.optString("time"), Routines.parseDays(o.optString("days")), System.currentTimeMillis())?.let { next ->
                    val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                    addView(text(getString(R.string.routine_next_run, date.format(java.util.Date(next))), 12f, c(R.color.sub)))
                }
            }, lp(0, WRAP, 1f))
            if (o.optString("time").isNotEmpty()) {
                val paused = o.optBoolean("paused")
                rr.addView(text(if (paused) getString(R.string.routine_resume) else getString(R.string.routine_pause), 13f, c(R.color.ink), true).apply {
                    gravity = Gravity.CENTER
                    setOnClickListener {
                        Routines.setPaused(this@MainActivity, o.getString("id"), !paused)
                        redraw()
                    }
                }, lp(WRAP, dp(44)))
            }
            rr.addView(text("▶", 18f, c(R.color.brand), true).apply { gravity = Gravity.CENTER
                setOnClickListener { sheetDialog?.dismiss(); send(getString(R.string.m_routine_ask, o.optString("name"), o.optString("prompt"))) } }, lp(dp(40), dp(40)))
            rr.addView(text("✕", 16f, c(R.color.sub)).apply { gravity = Gravity.CENTER
                setOnClickListener { Routines.delete(this@MainActivity, o.optString("id")); redraw() } }, lp(dp(40), dp(40)))
            box.addView(rr, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
        }
        box.addView(Ui.vbox(this), lp(MATCH, dp(12)))
        // 🎯 장기 목표
        box.addView(text(getString(R.string.m_goals), 15f, c(R.color.sub), true), lp(MATCH, WRAP).apply { bottomMargin = dp(4) })
        val goals = Goals.all(this)
        if (goals.isEmpty()) box.addView(text(getString(R.string.m_goals_empty), 13f, c(R.color.sub)))
        goals.forEach { g ->
            val card = Ui.vbox(this).apply { background = round(c(R.color.card), dp(14).toFloat()); setPadding(dp(14), dp(10), dp(10), dp(10)) }
            card.addView(text("${if (g.optString("status") == "done") "✅" else "🎯"} ${g.optString("title")}", 15f, c(R.color.ink), true))
            val log = g.optJSONArray("log")
            if (log != null) for (k in maxOf(0, log.length() - 3) until log.length()) {
                val e = log.getJSONObject(k); card.addView(text("· ${e.optString("t")} ${e.optString("note")}", 12f, c(R.color.sub)).apply { maxLines = 2 })
            }
            val r = Ui.hbox(this)
            if (g.optString("status") == "active") r.addView(pill(getString(R.string.m_goal_now), c(R.color.brand), 0xFFFFFFFF.toInt()) {
                Goals.runNow(this, g.optString("id")); android.widget.Toast.makeText(this, getString(R.string.m_goal_now_toast), android.widget.Toast.LENGTH_SHORT).show()
            }.apply { textSize = 13f; minHeight = dp(34) }, lp(WRAP, WRAP))
            r.addView(pill(getString(R.string.m_delete), c(R.color.bg), c(R.color.sub)) { Goals.remove(this, g.optString("id")); redraw() }
                .apply { textSize = 13f; minHeight = dp(34) }, lp(WRAP, WRAP).apply { marginStart = dp(6) })
            card.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(6) })
            box.addView(card, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
        box.addView(text(getString(R.string.m_watches), 15f, c(R.color.sub), true), lp(MATCH, WRAP).apply { topMargin = dp(12); bottomMargin = dp(4) })
        val watches = PriceWatch.all(this)
        if (watches.isEmpty()) box.addView(text(getString(R.string.m_watch_empty), 13f, c(R.color.sub)))
        watches.forEach { w ->
            val rr = Ui.hbox(this).apply { background = round(c(R.color.card), dp(14).toFloat()); setPadding(dp(12), dp(8), dp(6), dp(8)) }
            rr.addView(text(PriceWatch.label(w), 13f), lp(0, WRAP, 1f))
            rr.addView(text("↻", 18f, c(R.color.brand), true).apply { gravity = Gravity.CENTER
                setOnClickListener { PriceWatch.checkNow(this@MainActivity, w.optString("id")); android.widget.Toast.makeText(this@MainActivity, getString(R.string.m_check_now), android.widget.Toast.LENGTH_SHORT).show() } }, lp(dp(40), dp(40)))
            rr.addView(text("✕", 16f, c(R.color.sub)).apply { gravity = Gravity.CENTER
                setOnClickListener { PriceWatch.remove(this@MainActivity, w.optString("id")); redraw() } }, lp(dp(40), dp(40)))
            box.addView(rr, lp(MATCH, WRAP).apply { bottomMargin = dp(6) })
        }
        box.addView(text(getString(R.string.m_sched_title), 15f, c(R.color.sub), true), lp(MATCH, WRAP).apply { topMargin = dp(12); bottomMargin = dp(4) })
        val sch = Schedules.all(this)
        if (sch.isEmpty()) box.addView(text(getString(R.string.m_sched_empty), 14f, c(R.color.sub)))
        sch.forEach { o -> box.addView(row(text(Schedules.label(o), 14f)) { Schedules.cancel(this, o.optString("id")); redraw() }) }

        box.addView(text(getString(R.string.m_new_sched), 15f, c(R.color.sub), true), lp(MATCH, WRAP).apply { topMargin = dp(16) })
        val what = EditText(this).apply { hint = getString(R.string.m_sched_hint); typeface = regular(); textSize = 15f }
        box.addView(what, lp(MATCH, WRAP))
        val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.HOUR_OF_DAY, 1); set(java.util.Calendar.MINUTE, 0) }
        var h = cal.get(java.util.Calendar.HOUR_OF_DAY); var mi = 0
        val timeBtn = pill("🕘 %02d:%02d".format(h, mi), c(R.color.card), c(R.color.ink)) {}
        timeBtn.setOnClickListener {
            android.app.TimePickerDialog(this, { _, hh, mm -> h = hh; mi = mm; timeBtn.text = "🕘 %02d:%02d".format(h, mi) }, h, mi, true).show()
        }
        val reps = listOf("none" to getString(R.string.m_rep_none), "daily" to getString(R.string.m_rep_daily), "weekly" to getString(R.string.m_rep_weekly), "hourly" to getString(R.string.m_rep_hourly))
        val rep = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, reps.map { it.second })
        }
        val r = Ui.hbox(this)
        r.addView(timeBtn, lp(0, WRAP, 1f)); r.addView(rep, lp(0, WRAP, 1f).apply { marginStart = dp(8) })
        box.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        box.addView(pill(getString(R.string.m_sched_btn), c(R.color.brand), 0xFFFFFFFF.toInt()) {
            val p = what.text.toString().trim()
            if (p.isEmpty()) { android.widget.Toast.makeText(this, getString(R.string.m_sched_need), android.widget.Toast.LENGTH_SHORT).show(); return@pill }
            val msg = Schedules.add(this, p, "%02d:%02d".format(h, mi), reps[rep.selectedItemPosition].first)
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show(); redraw()
        }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
    }

    /** 녹화 다시 보기: 김치가 브라우저에서 한 일을 사진으로 한 장씩 */
    private fun showReplay(id: String) {
        val steps = Recorder.load(this, id)
        if (steps.length() == 0) { android.widget.Toast.makeText(this, getString(R.string.m_no_replay), android.widget.Toast.LENGTH_SHORT).show(); return }
        val dlg = BottomSheetDialog(this)
        val box = Ui.vbox(this).apply { setPadding(dp(16), dp(14), dp(16), dp(20)); background = Ui.sheetBg(this@MainActivity) }
        val head = text("", 15f, c(R.color.ink), true); val sub = text("", 12f, c(R.color.sub))
        val iv = android.widget.ImageView(this).apply { adjustViewBounds = true; scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            background = round(0xFF1A1A1A.toInt(), dp(12).toFloat()); clipToOutline = true }
        var i = 0
        fun show() {
            val s = steps.getJSONObject(i)
            head.text = "${i + 1}/${steps.length()} · ${s.optString("label")}"
            sub.text = "${s.optString("t")} · ${s.optString("url").removePrefix("https://").take(60)}"
            iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(Recorder.image(this, s.optString("img")).path))
        }
        box.addView(text(getString(R.string.m_replay_title), 18f, c(R.color.ink), true))
        box.addView(head, lp(MATCH, WRAP).apply { topMargin = dp(8) }); box.addView(sub)
        box.addView(iv, lp(MATCH, dp(420)).apply { topMargin = dp(8) })
        val r = Ui.hbox(this)
        r.addView(pill(getString(R.string.m_prev), c(R.color.card), c(R.color.ink)) { if (i > 0) { i--; show() } }, lp(0, WRAP, 1f))
        r.addView(pill(getString(R.string.m_next_btn), c(R.color.brand), 0xFFFFFFFF.toInt()) { if (i < steps.length() - 1) { i++; show() } }, lp(0, WRAP, 1f).apply { marginStart = dp(8) })
        box.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        show()
        dlg.setContentView(ScrollView(this).apply { addView(box) }); dlg.show()
    }

    /** 문자 대화 전체 보기 + 직접 보내기 / 김치가 답하기 */
    private fun chatThread(number: String, who: String) {
        val ch = SmsChat.find(this, number) ?: return
        val dlg = BottomSheetDialog(this)
        val box = Ui.vbox(this).apply { setPadding(dp(16), dp(16), dp(16), dp(24)); background = Ui.sheetBg(this@MainActivity) }
        box.addView(text("💬 $who", 18f, c(R.color.ink), true))
        val log = ch.optJSONArray("log") ?: JSONArray()
        for (i in 0 until log.length()) {
            val e = log.getJSONObject(i); val mine = e.has("me")
            val row = Ui.vbox(this).apply { gravity = if (mine) Gravity.END else Gravity.START }
            row.addView(text(if (mine) e.optString("me") else e.optString("them"), 14f).apply {
                background = round(c(if (mine) R.color.me else R.color.card), dp(14).toFloat()); setPadding(dp(12), dp(8), dp(12), dp(8))
                maxWidth = (resources.displayMetrics.widthPixels * 0.75).toInt()
            })
            box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        }
        val input = EditText(this).apply { hint = getString(R.string.m_sms_hint); typeface = regular(); textSize = 15f }
        box.addView(input, lp(MATCH, WRAP).apply { topMargin = dp(12) })
        val r = Ui.hbox(this)
        r.addView(pill(getString(R.string.m_send), c(R.color.brand), 0xFFFFFFFF.toInt()) {
            val t = input.text.toString().trim(); if (t.isEmpty()) return@pill
            android.widget.Toast.makeText(this, SmsChat.sendManual(this, number, t), android.widget.Toast.LENGTH_SHORT).show(); dlg.dismiss()
        }, lp(0, WRAP, 1f))
        r.addView(pill(getString(R.string.m_kimchi_reply), c(R.color.ink), c(R.color.bg)) {
            SmsChat.replyNow(this, number); android.widget.Toast.makeText(this, getString(R.string.m_kimchi_reply_toast), android.widget.Toast.LENGTH_SHORT).show(); dlg.dismiss()
        }, lp(0, WRAP, 1f).apply { marginStart = dp(8) })
        box.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(8) })
        dlg.setContentView(ScrollView(this).apply { addView(box) }); dlg.show()
    }

    private fun showInterrupted(runs: List<JSONObject>, redraw: () -> Unit) {
        val ids = runs.map { it.getString("id") }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.interrupted_count, runs.size))
            .setItems(runs.map { it.getString("text") }.toTypedArray()) { _, index ->
                val run = runs[index]
                val request = run.getString("text")
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle(R.string.interrupted_title)
                    .setMessage(getString(R.string.interrupted_detail, request, run.optString("step", getString(R.string.interrupted_start))))
                    .setPositiveButton(R.string.interrupted_reservations) { _, _ -> startActivity(Intent(this, ReservationActivity::class.java)) }
                    .setNeutralButton(R.string.interrupted_edit) { _, _ ->
                        sheetDialog?.dismiss()
                        setInputShown(true)
                        input.setText(request)
                        input.setSelection(input.length())
                        input.requestFocus()
                    }
                    .setNegativeButton(R.string.interrupted_remove) { _, _ -> waiting.dismissInterrupted(listOf(ids[index])); redraw() }
                    .show()
            }
            .setNeutralButton(R.string.interrupted_clear) { _, _ ->
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setMessage(getString(R.string.interrupted_clear_confirm, ids.size))
                    .setPositiveButton(R.string.interrupted_clear) { _, _ -> waiting.dismissInterrupted(ids); redraw() }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showTasks() = sheet(getString(R.string.m_sheet_tasks)) { box, redraw ->
        val answered = msgs.asSequence().filter { it.role == "assistant" && it.requestTime > 0 }.map { it.requestTime }.toSet()
        val interrupted = waiting.interrupted(answered)
        if (interrupted.isNotEmpty()) box.addView(pill(getString(R.string.interrupted_count, interrupted.size), c(R.color.soft), c(R.color.ink)) {
            showInterrupted(interrupted, redraw)
        }, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
        if (recoveryPending) {
            val count = waiting.snapshot().size
            if (count == 0) recoveryPending = false
            else box.addView(pill(getString(R.string.recover_requests, count), c(R.color.soft), c(R.color.ink)) {
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle(R.string.queue_list)
                    .setMessage(R.string.recover_pending_only)
                    .setPositiveButton(R.string.routine_resume) { _, _ ->
                        sheetDialog?.dismiss()
                        recoveryPending = false
                        startNextWaiting()
                    }
                    .setNeutralButton(R.string.queue_edit) { _, _ -> showWaiting(redraw) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
        // 진행 중 문자 대화
        val chats = SmsChat.active(this)
        if (chats.isNotEmpty()) {
            box.addView(text(getString(R.string.m_sms_chats), 15f, c(R.color.sub), true), lp(MATCH, WRAP).apply { bottomMargin = dp(4) })
            chats.forEach { ch ->
                val num = ch.optString("number")
                val who = SmsChat.contactName(this, num).ifEmpty { ch.optString("to").ifEmpty { num } }
                val log = ch.optJSONArray("log")
                val card = Ui.vbox(this).apply {
                    background = round(c(R.color.card), dp(14).toFloat()); setPadding(dp(14), dp(10), dp(10), dp(10))
                }
                card.setOnClickListener { chatThread(num, who) }
                card.addView(text("$who · ${ch.optString("goal")}", 15f, c(R.color.ink), true))
                card.addView(text(getString(R.string.m_sms_stat, log?.length() ?: 0, SmsChat.autoCount(ch), SmsChat.AUTO_LIMIT), 13f, c(R.color.sub)))
                val r = Ui.hbox(this)
                val auto = ch.optBoolean("auto")
                r.addView(pill(if (auto) getString(R.string.m_auto_reply_on) else getString(R.string.m_confirm_each), c(if (auto) R.color.ok else R.color.bg), if (auto) 0xFFFFFFFF.toInt() else c(R.color.ink)) {
                    SmsChat.setAuto(this, num, !auto); redraw()
                }, lp(0, WRAP, 1f))
                r.addView(pill(getString(R.string.m_stop), c(R.color.bg), c(R.color.sub)) { SmsChat.stop(this, num); redraw() }, lp(WRAP, WRAP).apply { marginStart = dp(8) })
                card.addView(r, lp(MATCH, WRAP).apply { topMargin = dp(6) })
                box.addView(card, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
            }
            box.addView(text(getString(R.string.m_tasks), 15f, c(R.color.sub), true), lp(MATCH, WRAP).apply { topMargin = dp(8) })
        }
        val tasks = store.tasks()
        if (tasks.isEmpty()) box.addView(text("0", 16f, c(R.color.sub)))
        tasks.sortedBy { it.done }.forEach { t ->
            val cb = CheckBox(this).apply {
                text = if (t.due.isNotEmpty()) "${t.text}  · ${t.due}" else t.text
                typeface = regular(); textSize = 15f; isChecked = t.done
                setOnCheckedChangeListener { _, on ->
                    store.saveTasks(store.tasks().map { if (it.id == t.id) it.copy(done = on) else it }); redraw()
                }
            }
            box.addView(row(cb) { store.saveTasks(store.tasks().filter { it.id != t.id }); redraw() })
        }
        val add = EditText(this).apply {
            hint = getString(R.string.m_task_hint); typeface = regular(); textSize = 15f
            imeOptions = EditorInfo.IME_ACTION_DONE; inputType = InputType.TYPE_CLASS_TEXT
            setOnEditorActionListener { v, _, _ ->
                if (v.text.isNotBlank()) store.addTask(v.text.toString().trim()); redraw(); true
            }
        }
        box.addView(add, lp(MATCH, WRAP).apply { topMargin = dp(10) })
    }

    /** 스킬 '엑사원 무료 연결': 앱 안 브라우저로 가입·로그인 → 키 발급·저장 자동(ExaoneSetup) */
    private var exaoneConnecting = false
    private val exaoneAccount = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val selected = if (result.resultCode == RESULT_OK) result.data
            ?.takeIf { it.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_TYPE) == "com.google" }
            ?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)
            ?.takeIf { android.util.Patterns.EMAIL_ADDRESS.matcher(it).matches() } else null
        if (selected != null) SecureBox.put(this, "exaone_email", selected)
        openExaoneLogin(selected.orEmpty())
    }

    fun startExaoneSetup() {
        if (exaoneConnecting || ExaoneSetup.running || agentControlsBrowser) return
        exaoneConnecting = true
        val email = SecureBox.get(this, "exaone_email")
        if (email.isNotBlank()) {
            openExaoneLogin(email)
        } else {
            val chooser = android.accounts.AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null)
            runCatching { exaoneAccount.launch(chooser) }.onFailure { openExaoneLogin("") }
        }
    }

    private fun openExaoneLogin(email: String) {
        exaoneConnecting = true
        val say = { t: String -> runOnUiThread { msgs.add(Msg("assistant", t)); store.saveMessages(msgs); render() } }
        // 손님이 가입·로그인을 편하게: 연결하는 동안 브라우저를 크게, 안내는 브라우저 위 줄에
        runOnUiThread { browserAutoShow = true; showBrowser(); if (browserMini) setBrowserMini(false) }   // 고정(pinned)하지 않는다 — 끝나면 닫힌다
        ExaoneSetup.onWait = { t -> runOnUiThread { browserStatus.text = t; browserStatus.visibility = View.VISIBLE } }
        Thread {
            val r = runCatching { ExaoneSetup.run(this, say, email) {
                val l = java.util.concurrent.CountDownLatch(1); var yes = false
                runOnUiThread {
                    android.app.AlertDialog.Builder(this).setMessage(getString(R.string.ex_replace_q))
                        .setPositiveButton(getString(R.string.ex_replace_yes)) { _, _ -> yes = true; l.countDown() }
                        .setNegativeButton(getString(R.string.b_cancel)) { _, _ -> l.countDown() }
                        .setOnCancelListener { l.countDown() }.show()
                }
                l.await(); yes
            } }.getOrElse { getString(R.string.ex_fail, getString(R.string.app_name)) }
            say(r)
            ExaoneSetup.onWait = null
            runOnUiThread {
                exaoneConnecting = false
                if (isFinishing || isDestroyed) return@runOnUiThread

                if (AiProviders.key(this, "exaone").isNotEmpty() && r == getString(R.string.ex_done)) { browserPinned = false; closeBrowser(); maybeStartSetup() }
                else if (r == getString(R.string.ex_skipped)) { browserPinned = false; closeBrowser(); browserStatus.visibility = View.GONE; maybeStartSetup() }
                else android.app.AlertDialog.Builder(this).setTitle(getString(R.string.ex_other_title)).setMessage(r)
                    .setPositiveButton(getString(R.string.ex_retry)) { _, _ -> startExaoneSetup() }
                    .setNeutralButton(getString(R.string.l_ob_key)) { _, _ -> startActivity(Intent(this, AiModelActivity::class.java)) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }.start()
    }

    /** 비밀번호 자동완성이 구글이 아니면 앱을 열 때마다(한 번 켤 때 한 번) 바꾸는 창을 띄운다(사용자 "앱에서 항상 기본으로 해") */
    private var gaAsked = false
    private fun askGoogleAutofill() {
        if (exaoneConnecting || ExaoneSetup.running || gaAsked || "autofill" !in SetupGuide.left(this) || GoogleAutofill.isGoogle(this) || !com.kekestudio.kimchi.Prefs.run { onboarded }) return
        gaAsked = true
        android.app.AlertDialog.Builder(this).setTitle(getString(R.string.ga_title)).setMessage(getString(R.string.ga_sub))
            .setPositiveButton(getString(R.string.ga_btn)) { _, _ -> GoogleAutofill.open(this) }
            .setNegativeButton(getString(R.string.ga_later), null).show()
    }

    /** AI 가 연결돼 있고 처음 설정을 아직 안 했으면 비서가 하나씩 안내를 시작한다(SetupGuide) */
    private var needAiShown = false
    /** AI 연결 안내: 무료 엑사원으로 바로 시작하거나 다른 AI 를 고른다. 여러 번 겹쳐 뜨지 않게 한다 */
    private fun needAi(typed: String) {
        if (input.text.isNullOrBlank()) { input.setText(typed); input.setSelection(input.text.length) }
        if (needAiShown || isFinishing) return
        needAiShown = true
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(getString(R.string.ai_need_title)).setMessage(getString(R.string.ai_need_text))
            .setPositiveButton(getString(R.string.ai_need_free)) { _, _ -> AiProviders.setCurrent(this, "exaone"); startExaoneSetup() }
            .setNeutralButton(getString(R.string.ai_need_pick)) { _, _ -> startActivity(Intent(this, AiModelActivity::class.java)) }
            .setNegativeButton(getString(R.string.m_cancel), null)
            .setOnDismissListener { needAiShown = false }.show()
    }

    private fun maybeStartSetup() {
        val ready = com.kekestudio.kimchi.Prefs.run { onboarded } && !ExaoneSetup.running &&
            (com.kekestudio.kimchi.Prefs.run { oauthLoggedIn || gptKey.isNotEmpty() } || AiProviders.ALL.any { it.id != "openai" && AiProviders.key(this, it.id).isNotEmpty() })
        if (!SetupGuide.shouldStart(this, ready)) { askGoogleAutofill(); return }
        SetupGuide.begin(this)
        scroll.post { if (!busy) send(getString(R.string.setup_ask)) }
    }

    /** 엑사원 키 한 달 만료: 앱을 열 때 뒤에서 새 키로(로그인이 풀렸으면 한 번 묻기) */
    private fun maybeRenewExaone() {
        if (!ExaoneSetup.dueForRenew(this)) return
        Thread {
            val r = ExaoneSetup.renew(this)
            runOnUiThread {
                if (r == ExaoneSetup.NEED_LOGIN) android.app.AlertDialog.Builder(this).setTitle(getString(R.string.ex_renew_title)).setMessage(getString(R.string.ex_renew_login))
                    .setPositiveButton(getString(R.string.ex_renew_now)) { _, _ -> startExaoneSetup() }.setNegativeButton(getString(R.string.sg_later), null).show()
                else { msgs.add(Msg("assistant", r)); store.saveMessages(msgs); render() }
            }
        }.start()
    }
}
