package com.kekestudio.kimchi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 문자 보내기(사용자가 카드를 눌렀을 때만)·받은 문자 읽기 */
object Sms {
    /** JAI가 이 폰의 기본 디지털 어시스턴트 앱인가 */
    fun isAssistant(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 29 && runCatching {
                ctx.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) == true }.getOrDefault(false)) return true
        return runCatching { android.provider.Settings.Secure.getString(ctx.contentResolver, "assistant").orEmpty().startsWith(ctx.packageName + "/") }.getOrDefault(false)
    }
    /** Google Play 판은 JAI가 기본 어시스턴트 앱일 때만 문자 권한을 쓴다(Play 문자 권한 정책). 직접 설치판·원스토어판은 늘 된다 */
    fun allowed(ctx: Context) = !BuildConfig.SMS_NEEDS_ASSISTANT || isAssistant(ctx)
    fun canSend(ctx: Context) = allowed(ctx) && ctx.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
    fun canRead(ctx: Context) = allowed(ctx) && ctx.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun send(ctx: Context, number: String, body: String): String {
        if (TestFlags.dry) return "시험: 보내지 않음"
        if (!canSend(ctx)) return "문자는 문자 앱에서 보내요(문자 권한 없음)"
        val to = number.filter { it.isDigit() || it == '+' }
        if (to.length < 3) return "번호가 이상해요"
        if (body.isBlank()) return "보낼 글이 없어요"
        val sm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
        val parts = sm.divideMessage(body)
        val sent = android.app.PendingIntent.getBroadcast(ctx, (System.currentTimeMillis() % 100000).toInt(),
            android.content.Intent(ctx, SmsResultReceiver::class.java).putExtra("to", to),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        if (parts.size > 1) sm.sendMultipartTextMessage(to, null, parts, arrayListOf(sent).also { l -> repeat(parts.size - 1) { l.add(sent) } }, null)
        else sm.sendTextMessage(to, null, body, sent, null)
        return "$to 로 보내는 중"
    }

    /** since 뒤에 받은 문자의 글(새것부터). 인증번호 기다리기용 */
    fun inboxSince(ctx: Context, since: Long): List<String> {
        if (!canRead(ctx)) return emptyList()
        val out = ArrayList<String>()
        runCatching {
            ctx.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("body"), "date >= ?", arrayOf(since.toString()), "date DESC")?.use { c ->
                while (c.moveToNext() && out.size < 10) out.add(c.getString(0) ?: "")
            }
        }
        return out
    }

    /** 최근 문자 n개(받은·보낸). query 가 있으면 글자·번호로 거른다 */
    fun recent(ctx: Context, n: Int, query: String): String {
        if (!canRead(ctx)) return "문자 읽기 권한이 없음. 사용자에게 설정 화면에서 허용해 달라고 말할 것"
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.KOREA)
        val out = StringBuilder()
        var count = 0
        ctx.contentResolver.query(Uri.parse("content://sms"), arrayOf("address", "body", "date", "type"),
            null, null, "date DESC")?.use { c ->
            while (c.moveToNext() && count < n) {
                val addr = c.getString(0) ?: ""; val body = c.getString(1) ?: ""
                if (query.isNotBlank() && !body.contains(query) && !addr.contains(query)) continue
                val dir = if (c.getInt(3) == 2) "보냄→" else "받음←"
                out.append("${fmt.format(Date(c.getLong(2)))} $dir $addr: ${body.take(300)}\n")
                count++
            }
        }
        return out.toString().ifEmpty { "(해당 문자 없음)" }
    }
}

/** 문자 실제 발송 결과를 알림으로 알려 준다(통신 안 됨·실패 포함) */
class SmsResultReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: android.content.Intent) {
        val to = intent.getStringExtra("to").orEmpty()
        val msg = when (resultCode) {
            android.app.Activity.RESULT_OK -> ctx.tr(R.string.b_sms_sent, to)
            SmsManager.RESULT_ERROR_NO_SERVICE, SmsManager.RESULT_ERROR_RADIO_OFF -> ctx.tr(R.string.b_sms_no_service)
            else -> ctx.tr(R.string.b_sms_fail_code, resultCode)
        }
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
    }
}
