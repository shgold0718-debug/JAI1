package com.kekestudio.kimchi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.kekestudio.kimchi.Prefs.userName
import org.json.JSONArray
import org.json.JSONObject

/**
 * 문자 대화: 김치가 첫 문자를 보내고, 상대가 답하면 AI 가 다음 문자를 쓴다.
 * auto=true 면 바로 보내고, false 면 사용자가 확인 카드를 눌러야 보낸다.
 */
object SmsChat {
    private const val KEY = "sms_chats"
    private fun sp(ctx: Context) = ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE)
    fun all(ctx: Context) = JSONArray(sp(ctx).getString(KEY, "[]"))
    private fun save(ctx: Context, a: JSONArray) = sp(ctx).edit().putString(KEY, a.toString()).apply()
    private fun numberKey(number: String): String {
        val compact = number.filter { it.isDigit() || it == '+' }
        return when {
            compact.startsWith("+82") -> "0" + compact.drop(3)
            compact.startsWith("0082") -> "0" + compact.drop(4)
            else -> compact
        }
    }

    fun find(ctx: Context, number: String): JSONObject? {
        val a = all(ctx)
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            if (c.optBoolean("active") && numberKey(c.optString("number")) == numberKey(number)) return c
        }
        return null
    }

    private fun update(ctx: Context, c: JSONObject) {
        val a = all(ctx); val out = JSONArray()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (numberKey(o.optString("number")) != numberKey(c.optString("number"))) out.put(o)
        }
        out.put(c); save(ctx, out)
    }

    /** 카드에서 시작: 첫 문자 발송 + 대화 등록 */
    fun start(ctx: Context, a: JSONObject, auto: Boolean): String {
        val first = a.optString("body")
        val r = Sms.send(ctx, a.optString("number"), first)
        val c = JSONObject().put("number", a.optString("number")).put("to", a.optString("to"))
            .put("goal", a.optString("goal").ifEmpty { a.optString("script") })
            .put("asAssistant", a.optBoolean("asAssistant")).put("startedAt", System.currentTimeMillis()).put("auto", auto).put("active", true).put("campaign", a.optString("campaign"))
            .put("log", JSONArray().put(JSONObject().put("me", first)))
        update(ctx, c)
        return "$r · 답장이 오면 ${if (auto) "김치가 바로 답해요" else "답장 초안을 보여 드려요"}"
    }

    /** 사용자가 대화 화면에서 직접 보낸 문자도 기록 */
    fun sendManual(ctx: Context, number: String, body: String): String {
        val c = find(ctx, number) ?: return "진행 중인 대화가 아니에요"
        val r = Sms.send(ctx, number, body)
        c.getJSONArray("log").put(JSONObject().put("me", body)); update(ctx, c)
        return r
    }

    /** 김치에게 지금 다음 답을 맡기기 */
    fun replyNow(ctx: Context, number: String) {
        WorkManager.getInstance(ctx).enqueue(OneTimeWorkRequestBuilder<SmsChatWorker>()
            .setInputData(workDataOf("number" to number, "force" to true)).build())
    }

    fun stop(ctx: Context, number: String) { find(ctx, number)?.let { it.put("active", false); update(ctx, it) } }

    fun setAuto(ctx: Context, number: String, auto: Boolean) { find(ctx, number)?.let { it.put("auto", auto); update(ctx, it) } }

    /** 진행 중 대화 목록 */
    fun active(ctx: Context): List<JSONObject> {
        val a = all(ctx); return (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optBoolean("active") }
    }

    /** 자동 답장 안전장치: 한 대화에서 자동으로 보낸 답장 수 */
    const val AUTO_LIMIT = 100   // 목표를 이루거나 상대가 끝낼 때까지. 서로 자동응답일 때 끝없이 도는 것만 막음
    fun autoCount(c: JSONObject) = c.optInt("autoSent", 0)

    fun onIncoming(ctx: Context, from: String, body: String, notificationTime: Long = 0, reservationChecked: Boolean = false) {
        find(ctx, from)?.let { adoptChat -> ReserveCampaign.adopt(ctx, adoptChat) }
        if (!reservationChecked && ReserveCampaign.incoming(ctx, from, body, notificationTime.takeIf { it > 0 } ?: System.currentTimeMillis())) return
        val c = find(ctx, from) ?: return
        if (notificationTime > 0) {
            if (notificationTime <= c.optLong("lastNotificationTime")) return
            c.put("lastNotificationTime", notificationTime)
        }
        if (c.optBoolean("asAssistant") && body.trim().trimEnd('.', '!') in setOf("그만", "중지", "대화 종료", "수신거부")) {
            stop(ctx, from)
            return
        }
        // 같은 답장이 문자(SMS)와 알림(RCS)으로 두 번 오면 한 번만
        val lg = c.getJSONArray("log")
        if (lg.length() > 0 && lg.getJSONObject(lg.length() - 1).optString("them") == body) return
        lg.put(JSONObject().put("them", body)); update(ctx, c)
        val number = c.optString("number")
        WorkManager.getInstance(ctx).enqueueUniqueWork("sms-chat-" + numberKey(number),
            androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<SmsChatWorker>().setInputData(workDataOf("number" to number)).build())
    }

    fun prompt(ctx: Context, c: JSONObject): String {
        if (c.optBoolean("asAssistant")) return """
            너는 사용자가 이 문자 대화를 맡긴 AI 비서 JAI다. 상대에게 받은 문자와 지금까지 이 대화의 내용으로만 답한다.
            사용자 개인 정보나 일정을 추측하거나 사용자의 이름으로 약속하지 않는다. 상대의 말이나 질문에 자연스러운 짧은 한국어 문자로 직접 답한다.
            상대가 대화를 계속하는 동안 문맥을 이어간다. 상대가 종료를 원하면 [끝]과 한 줄 요약을 출력한다.
            사용자가 맡긴 목적: ${c.optString("goal").ifBlank { "상대와 문자로 대화하고 질문에 답하기" }}
        """.trimIndent()
        val me = ctx.userName.ifEmpty { "사용자" }
        val myName = if (ctx.userName.isEmpty()) "(모름 — 상대가 이름을 물으면 지어내지 말고 [끝] 으로 ${me}에게 묻는다)" else "${ctx.userName}(상대가 물으면 답해도 된다)"
        val number = c.optString("number")
        val saved = runCatching { contactName(ctx, number) }.getOrDefault("")
        // 예전 문자가 없으면(처음 연락) 사용자가 평소 보낸 문자의 습관을 따른다
        val past = SmsTone.basis(ctx, number).ifEmpty { "(예전 문자 없음. 존댓말로)" }
        // 시간을 정하는 대화면 내 일정을 보고 답하게 한다(2026-11-14 시험: 일정을 안 보고 "수요일 3시 괜찮습니다"라고 수락했다)
        val cal = runCatching { Device.events(ctx, 14) }.getOrDefault("").take(1500)
        val today = java.text.SimpleDateFormat("yyyy-MM-dd(E) HH:mm", java.util.Locale.KOREA).format(java.util.Date())
        return """
            너는 ${me} 본인처럼 문자를 대신 쓰는 비서다. 상대: ${saved.ifEmpty { c.optString("to").ifEmpty { number } }}
            목표: ${c.optString("goal")}
            [말투 근거]
            ${past.replace("\n", "\n            ")}
            지금: $today
            [내 일정 — 앞으로 14일]
            ${cal.ifBlank { "(일정을 읽지 못함)" }.replace("\n", "\n            ")}
            날짜·시간을 정할 때: 상대가 낸 시간이 위 일정과 겹치면 받아들이지 말고 비는 시간을 다시 제안한다. 일정을 읽지 못했으면 시간을 확정하지 말고 맨 앞에 [끝] 을 쓰고 ${me}에게 "○○가 △△를 제안했어요. 일정 확인이 필요해요"라고만 쓴다.
            내 이름: $myName
            지어내지 않기: 목표에 없는 구체적인 것(출구 번호·가게 이름·내가 도착할 시각·인원·주소·호수)을 만들어 쓰지 않는다. 상대가 정해도 되는 것은 상대에게 편한 쪽을 묻고, 내 답이 꼭 필요한데 목표에 없으면 "확인하고 다시 연락드릴게요"가 아니라 맨 앞에 [끝] 을 쓰고 ${me}에게 무엇이 필요한지 한 줄로 묻는다.
            규칙: 위 말투 근거대로 ${me}이 직접 쓰는 것처럼 1인칭, 짧고 자연스러운 문자체. 목표에 없는 약속·부탁·제안을 덧붙이지 않는다.
            서명("- 이름")은 붙이지 않는다. AI·비서·앱 이야기 금지.
            ${if (c.optString("campaign").isNotEmpty()) """
            [여러 곳 동시 예약 문의] ${ReserveCampaign.status(ctx, c.optString("campaign"))}
            - 예약자 이름은 ${me}. 이 가게가 목표에 맞는 날짜·시간을 주면, 확정이 아직이면 맨 앞에 [예약확정] 을 쓰고 한 줄로 "날짜 시간 · 내용"을,
              다음 줄부터 가게에 보낼 확정 문자(예: "네 그 시간으로 예약할게요. 이름은 ${me}입니다")를 쓴다.
            - 이미 다른 곳으로 확정됐으면 정중히 사양하는 문자를 쓰고 맨 앞에 [끝] 을 붙인다(그 뒤 한 줄 요약).
            - 시간이 안 맞으면 가능한 다른 시간을 묻는다.""" else """
            상대가 목표와 다른 날짜·시간·금액·조건을 내놓거나, 목표에 정해지지 않은 장소·인원·추가 서비스를 정하자고 하면 ${me} 대신 받아들이지 않는다: 맨 앞에 [끝] 을 쓰고 "상대가 ○○를 제안했어요. 어떻게 할까요?"처럼 ${me}에게 줄 한 줄만 쓴다. 목표에 적힌 범위 안이면 받아들여도 된다."""}
            모르는 정보(계좌, 비밀번호, 주민번호, 약속 안 한 금액)는 쓰지 말고 "확인하고 다시 연락드릴게요"라고 한다.
            목표가 이루어졌거나 상대가 거절·대화 끝이면 맨 앞에 [끝] 을 쓰고 그 뒤에 ${me}에게 줄 한 줄 요약만 쓴다(문자는 보내지 않음).
            아니면 보낼 문자 내용만 출력한다.
        """.trimIndent()
    }

    fun history(c: JSONObject): JSONArray {
        val a = JSONArray(); val log = c.getJSONArray("log")
        for (i in 0 until log.length()) {
            val o = log.getJSONObject(i)
            val (role, t) = if (o.has("me")) "assistant" to o.getString("me") else "user" to "상대: " + o.optString("them")
            a.put(JSONObject().put("role", role).put("content",
                JSONArray().put(JSONObject().put("type", if (role == "user") "input_text" else "output_text").put("text", t))))
        }
        return a
    }

    /** 연락처에 저장된 이름(대화명) */
    /** RCS(채팅+)처럼 알림으로만 오는 답장: 알림 제목(번호 또는 연락처 이름)으로 진행 중인 대화를 찾는다 */
    fun findByTitle(ctx: Context, title: String): JSONObject? {
        val visibleTitle = title.filter { Character.getType(it) != Character.FORMAT.toInt() }.trim()
        if (visibleTitle.isEmpty()) return null
        if (visibleTitle.all { it.isDigit() || it in "+()- " }) find(ctx, visibleTitle)?.let { return it }
        val a = all(ctx)
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i); if (!c.optBoolean("active")) continue
            if (c.optBoolean("asAssistant")) continue
            val name = c.optString("to").ifEmpty { contactName(ctx, c.optString("number")) }
            if (name.isNotBlank() && (title == name || title.contains(name) || name.contains(title))) return c
        }
        return null
    }

    fun contactName(ctx: Context, number: String): String {
        if (ctx.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return ""
        val uri = android.net.Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number))
        ctx.contentResolver.query(uri, arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) return it.getString(0) ?: ""
        }
        return ""
    }

    fun notify(ctx: Context, title: String, text: String, reservation: Boolean = false) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("smschat", ctx.tr(R.string.b_ch_smschat), NotificationManager.IMPORTANCE_HIGH))
        val target = if (reservation) ReservationActivity::class.java else MainActivity::class.java
        val pi = PendingIntent.getActivity(ctx, if (reservation) 5 else 4, Intent(ctx, target), PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            nm.notify((System.currentTimeMillis() % 100000).toInt(), NotificationCompat.Builder(ctx, "smschat")
                .setSmallIcon(android.R.drawable.sym_action_chat).setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(pi).setAutoCancel(true).build())
        }
    }
}

/** 문자 수신 → 진행 중인 문자 대화 상대면 처리 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION || !Sms.allowed(ctx)) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val from = parts.firstOrNull()?.originatingAddress ?: return
        val body = parts.joinToString("") { it.messageBody ?: "" }
        SmsChat.find(ctx, from)?.let { ReserveCampaign.adopt(ctx, it) }
        if (ReserveCampaign.incoming(ctx, from, body, parts.last().timestampMillis)) return
        // 가게 모드: 손님의 예약 문자면 예약 비서가 받는다(내가 건 문자 대화가 진행 중인 번호는 건드리지 않는다)
        if (SmsChat.find(ctx, from) == null && Shop.smsOn(ctx) && Shop.wants(body, from, Shop.talking(ctx, from))) { Shop.onIncoming(ctx, from, body); return }
        // 진행 중인 문자 대화면 김치가 이어서, 아니면 작은 창(답장 제안)
        if (SmsChat.find(ctx, from) != null) SmsChat.onIncoming(ctx, from, body, parts.last().timestampMillis, reservationChecked = true)
        else if (QuickReply.worth(ctx, from, body)) QuickReply.onIncoming(ctx, from, body)
        // 모르는 번호면 공개 신고 내역 확인(결제 승인 문자는 건너뜀)
        if (SmsChat.find(ctx, from) == null && com.kekestudio.kimchi.tools.ledger.PayParser.parse(body) == null)
            runCatching { com.kekestudio.kimchi.tools.spam.NumberCheckTool.onIncoming(ctx, from) }
    }
}

class SmsChatWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val number = inputData.getString("number") ?: return Result.failure()
        val c = SmsChat.find(ctx, number) ?: return Result.success()
        val store = Store(ctx)
        val who = c.optString("to").ifEmpty { number }
        val lastThem = c.getJSONArray("log").let { l -> l.getJSONObject(l.length() - 1).optString("them") }
        if (lastThem.isBlank() && !inputData.getBoolean("force", false)) return Result.success()
        val initialLog = c.getJSONArray("log").toString()
        val out = runCatching { Agent(ctx, store).text(SmsChat.prompt(ctx, c), SmsChat.history(c)) }.getOrElse { return Result.retry() }
        if (out.isBlank()) return Result.retry()
        val current = SmsChat.find(ctx, number) ?: return Result.success()
        if (current.getJSONArray("log").toString() != initialLog) return Result.success()
        val campaign = ReserveCampaign.adopt(ctx, c)
        if (campaign.isNotEmpty() && !ReserveCampaign.allowsAuto(ctx, campaign, number)) return Result.success()
        c.put("auto", current.optBoolean("auto"))
        val msgs = store.messages()
        if (out.startsWith("[예약확정]") && campaign.isNotEmpty()) {
            val lines = out.removePrefix("[예약확정]").trim().lines()
            val detail = lines.firstOrNull().orEmpty().trim()
            ReserveCampaign.requestMatchingSlot(ctx, campaign, number, lastThem, detail, current.optBoolean("auto"))
            return Result.success()
        }
        if (out.startsWith("[끝]")) {
            SmsChat.stop(ctx, number)
            val sum = out.removePrefix("[끝]").trim()
            msgs.add(Msg("assistant", ctx.tr(R.string.b_sc_chat_end, who, sum), steps = ctx.tr(R.string.b_sc_got, lastThem) + "\n\n"))
            SmsChat.notify(ctx, ctx.tr(R.string.b_sc_done, who), sum)
        } else if (c.optBoolean("auto") && SmsChat.autoCount(c) < SmsChat.AUTO_LIMIT) {
            c.put("autoSent", SmsChat.autoCount(c) + 1)
            if (campaign.isNotEmpty()) {
                if (!ReserveCampaign.sendReply(ctx, campaign, number, out, lastThem)) return Result.success()
            } else Sms.send(ctx, number, out)
            c.getJSONArray("log").put(JSONObject().put("me", out))
            saveLog(ctx, c)
            msgs.add(Msg("assistant", ctx.tr(R.string.b_sc_chat_auto, who, lastThem, out)))
            SmsChat.notify(ctx, ctx.tr(R.string.b_sc_replied, who), ctx.tr(R.string.b_sc_got_sent, lastThem, out))
        } else {
            val card = JSONObject().put("type", "sms").put("number", number).put("to", who).put("body", out).put("chat", true)
            msgs.add(Msg("assistant", ctx.tr(R.string.b_sc_chat_draft, who, lastThem), JSONArray().put(card)))
            SmsChat.notify(ctx, ctx.tr(R.string.b_sc_reply_in, who), ctx.tr(R.string.b_sc_draft, lastThem, out))
        }
        store.saveMessages(msgs)
        return Result.success()
    }

    private fun saveLog(ctx: Context, c: JSONObject) {
        val m = SmsChat.all(ctx); val o = JSONArray()
        for (i in 0 until m.length()) { val x = m.getJSONObject(i); if (x.optString("number") != c.optString("number")) o.put(x) }
        o.put(c); ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE).edit().putString("sms_chats", o.toString()).apply()
    }
}
