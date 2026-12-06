package com.kekestudio.kimchi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat

/** "장씨야"·"김치야" 알아듣기(순수 로직) */
object WakeWord {
    private val CALL = Regex("(?:^|\\s)(?:장\\s?씨|김\\s?치|킴\\s?치|김\\s?취)\\s?(?:야|아|여|요|양)(?=$|[\\s,.!?~])")

    /** 호출어가 있으면 그 뒤 말(없으면 "")을, 없으면 null */
    /** 다른 언어 호출어: "Hey Kimchi"·"Kimchi,"·"キムチ"·"泡菜"(앱 언어가 영어·일어·중국어일 때 인식기가 내는 말, 말 맨 앞일 때만: "I like kimchi" 는 아님) */
    private val CALL_INTL = Regex("(?i)^(?:hey\\s+|ok\\s+)?(?:kimchi|kim\\s?chi|キムチ|きむち|泡菜|辛奇)(?:ちゃん|さん|呀|啊)?(?=$|[\\s,.!?~、。，！？])")

    fun match(said: String): String? {
        val t = said.trim()
        val m = CALL.find(t) ?: CALL_INTL.find(t) ?: return null
        return t.substring(m.range.last + 1).trim().trimStart(',', '.', '!', '?', '~', ' ').trim()
    }

    /** 배터리 아끼기: 화면이 켜져 있고(또는 충전 중), 배터리가 15% 넘을 때만 듣는다 */
    fun shouldListen(screenOn: Boolean, charging: Boolean, battery: Int): Boolean =
        (screenOn || charging) && (charging || battery > 15)

    /** 아무 말이 없을수록 다시 듣기 전 쉬는 시간을 늘린다(최대 3초) */
    fun backoff(silentRounds: Int): Long = when {
        silentRounds < 5 -> 150L
        silentRounds < 20 -> 800L
        else -> 3000L
    }
}

/**
 * 앱이 앞에 없어도 "김치야" 를 듣는 서비스(설정에서 켤 때만, 알림이 늘 떠 있음).
 * 폰 내장 음성 인식(가능하면 기기 안 인식)만 쓰고, 화면이 꺼지면 쉰다.
 * 부르면: 같은 말에 부탁이 있으면 바로, 없으면 "네" 하고 한 번 더 들은 뒤 김치가 처리하고 소리·알림으로 답한다.
 */
class WakeWordService : Service() {
    companion object {
        const val PREF = "wake_on"
        @Volatile var running = false
        @Volatile var paused = false

        fun on(ctx: Context) = !BuildConfig.STORE && ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE).getBoolean(PREF, false)
        fun set(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE).edit().putBoolean(PREF, on).apply()
            if (on) start(ctx) else ctx.stopService(Intent(ctx, WakeWordService::class.java))
        }
        /** 앱이 앞에 있을 때만 부른다(마이크 서비스는 앱이 보일 때만 시작할 수 있다) */
        fun start(ctx: Context) {
            if (BuildConfig.STORE || !on(ctx)) return  // 스토어판은 마이크 앞 서비스 없음
            if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
            runCatching { ctx.startForegroundService(Intent(ctx, WakeWordService::class.java)) }
        }
        /** 앱 화면의 음성 입력과 마이크가 겹치지 않게 잠깐 쉰다 */
        fun pause(ctx: Context, p: Boolean) {
            if (!running) return
            runCatching { ctx.startService(Intent(ctx, WakeWordService::class.java).putExtra("pause", p)) }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var state = "wait"        // wait: 호출어 기다림 · cmd: 부탁 듣기 · busy: 처리·말하는 중 · rest: 쉼
    private var silent = 0
    private var screenOn = true
    private var charging = false
    private var battery = 100
    private var heardSpeech = false

    private val sys = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> screenOn = false
                Intent.ACTION_SCREEN_ON -> screenOn = true
                Intent.ACTION_BATTERY_CHANGED -> {
                    val lv = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (lv >= 0) battery = lv * 100 / sc.coerceAtLeast(1)
                    val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                }
            }
            reconsider()
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        registerReceiver(sys, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_BATTERY_CHANGED) })
        tts = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) VoiceStyle.apply(this, tts) }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { main.post { if (id == "yes") listenCmd() else if (state == "busy") { state = "wait"; reconsider() } } }
            @Deprecated("old") override fun onError(id: String?) { main.post { if (id == "yes") listenCmd() else { state = "wait"; reconsider() } } }
        })
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(31, note(tr(R.string.b_wake_listening)), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(31, note(tr(R.string.b_wake_listening)))
        } catch (e: Exception) { stopSelf(); return START_NOT_STICKY } // 뒤에서는 마이크 서비스를 못 켠다
        if (i?.getBooleanExtra("off", false) == true) { set(this, false); stopSelf(); return START_NOT_STICKY }
        running = true
        if (i?.hasExtra("pause") == true) paused = i.getBooleanExtra("pause", false)
        // 시험 통로(개발용 빌드·test_hook): 들은 말 대신 글을 넣는다
        i?.getStringExtra("test_said")?.let { t ->
            if (BuildConfig.DEBUG && getSharedPreferences("kimchi_prefs", MODE_PRIVATE).getBoolean("test_hook", false)) {
                state = "wait"; handle(t, true); return START_STICKY
            }
        }
        reconsider()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false; main.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(sys) }
        state = "busy"; muteBeep(false)
        rec?.destroy(); rec = null; tts?.shutdown(); tts = null
        super.onDestroy()
    }

    private fun note(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("wake", tr(R.string.b_ch_wake), NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 31, Trusted.main(this), PendingIntent.FLAG_IMMUTABLE)
        val off = PendingIntent.getService(this, 32, Intent(this, WakeWordService::class.java).putExtra("off", true), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "wake").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(text).setOngoing(true).setContentIntent(open).setSilent(true)
            .addAction(0, tr(R.string.b_off), off).build()
    }

    private fun show(text: String) = runCatching { getSystemService(NotificationManager::class.java).notify(31, note(text)) }

    /** 지금 들어야 하는지 다시 보고 듣기를 켜거나 끈다 */
    private fun reconsider() {
        if (!running) return
        val ok = !paused && WakeWord.shouldListen(screenOn, charging, battery)
        if (state == "busy" || state == "cmd") return
        if (!ok) { if (state != "rest") { state = "rest"; rec?.cancel(); show(tr(R.string.b_wake_rest)) } ; return }
        if (state == "rest") { state = "wait"; show(tr(R.string.b_wake_listening)) }
        listen()
    }

    private fun recognizerIntent(cmd: Boolean) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Lang.speechTag(this))
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, !cmd)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !cmd) // 호출어 기다릴 땐 기기 안 인식(망·배터리 절약)
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)

    private fun listen() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { show(tr(R.string.b_wake_no_speech)); return }
        if (rec == null) rec = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(listener) }
        heardSpeech = false
        muteBeep(true)
        rec?.cancel(); rec?.startListening(recognizerIntent(state == "cmd"))
    }

    private fun listenCmd() { state = "cmd"; show(tr(R.string.b_wake_hearing)); listen() }

    /** 다시 듣기 때마다 나는 '띵' 소리 끄기(호출어 기다릴 때만) */
    private fun muteBeep(on: Boolean) = runCatching {
        val am = getSystemService(AudioManager::class.java)
        val dir = if (on && state == "wait") AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, dir, 0)
    }

    private fun handle(said: String, final: Boolean) {
        if (state == "wait") {
            val rest = WakeWord.match(said) ?: return
            if (!final && rest.isEmpty()) { // "김치야" 만: 바로 대답하고 부탁 듣기
                rec?.cancel(); state = "busy"; muteBeep(false)
                android.util.Log.i("KB", "wake heard")
                tts?.speak(tr(R.string.b_wake_yes), TextToSpeech.QUEUE_FLUSH, null, "yes")
                return
            }
            if (!final) return
            android.util.Log.i("KB", "wake heard+ask")
            if (rest.length < 2) { state = "busy"; muteBeep(false); tts?.speak(tr(R.string.b_wake_yes), TextToSpeech.QUEUE_FLUSH, null, "yes") } else ask(rest)
        } else if (state == "cmd" && final) {
            if (said.isBlank()) { state = "wait"; reconsider() } else ask(said)
        }
    }

    private fun ask(text: String) {
        state = "busy"; muteBeep(false); rec?.cancel()
        android.util.Log.i("KB", "wake ask $text")
        show("🥬 $text")
        Thread {
            val r = Routines.runPrompt(this, tr(R.string.b_wake_tag), text, 33)
            main.post {
                show(tr(R.string.b_wake_listening))
                val clean = r.say.replace(Regex("[\\p{So}\\p{Cn}✔✕➤]"), " ").replace(Regex("\\s+"), " ").trim().take(300)
                if (clean.isEmpty()) { state = "wait"; reconsider() }
                else { VoiceStyle.apply(this, tts); tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "say") }
            }
        }.start()
    }

    private val listener = object : RecognitionListener {
        override fun onResults(b: Bundle?) {
            val said = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (said.isNotBlank()) silent = 0
            val before = state
            handle(said, true)
            if (state == before && state == "wait") main.postDelayed({ reconsider() }, WakeWord.backoff(silent))
            if (state == "cmd" && before == "cmd") { state = "wait"; reconsider() }
        }
        override fun onPartialResults(b: Bundle?) {
            b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { handle(it, false) }
        }
        override fun onError(error: Int) {
            if (state == "busy" || state == "rest") return
            if (!heardSpeech) silent++
            if (state == "cmd") { state = "wait"; show(tr(R.string.b_wake_listening)) }
            val wait = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) 1000L
                else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { stopSelf(); return }
                else WakeWord.backoff(silent)
            main.postDelayed({ reconsider() }, wait)
        }
        override fun onReadyForSpeech(p: Bundle?) { main.postDelayed({ muteBeep(false) }, 400) }
        override fun onBeginningOfSpeech() { heardSpeech = true; silent = 0 }
        override fun onRmsChanged(v: Float) {}
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(t: Int, p: Bundle?) {}
    }
}
