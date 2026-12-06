package com.kekestudio.kimchi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 직접 설치판 자동 업데이트(2026-11-26 사용자 "앱 마켓 포기하고", "자동업데이트 기능 넣어"). 홈페이지에서 받은 판(BuildConfig.SELF_UPDATE)만 쓴다.
 * 흐름: gimchi.app/dl/meta.json 의 버전 코드가 지금보다 크면 → APK 를 받아(크기·SHA-256 확인) → 시스템 설치기(PackageInstaller)로 설치.
 * - 처음 한 번은 안드로이드가 "업데이트할까요?"를 묻는다(사용자가 설치를 눌러야 함). 그 뒤로는 JAI가 자기 설치 주체가 되어
 *   안드로이드 12 이상에서는 묻지 않고 조용히 바뀐다(USER_ACTION_NOT_REQUIRED). 서명이 다른 파일은 시스템이 거절한다.
 * - 6시간마다 확인하고, 자동으로 받는 것은 와이파이(무제한 망)일 때만. 데이터 망에서는 사용자가 "지금 업데이트"를 눌렀을 때만 받는다.
 * - 대화·기억·연결 정보는 그대로 남는다(같은 앱 위에 덮어 설치).
 */
object SelfUpdate {
    const val META = "https://gimchi.app/dl/meta.json"
    const val APK = "https://gimchi.app/download/kimchidot.apk"
    private const val ACTION = "com.kekestudio.kimchi.SELF_UPDATE_RESULT"
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private fun sp(ctx: Context) = ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE)
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    data class Info(val code: Int, val version: String, val size: Long, val sha256: String)
    /** 화면이 받는 진행(받는 중 %, 설치 중, 실패 글) */
    @Volatile var onState: ((String) -> Unit)? = null
    /** 설치 확인 창을 띄워야 할 때(앱이 앞에 있으면 화면이 바로 띄운다) */
    @Volatile var pendingConfirm: Intent? = null

    val enabled get() = BuildConfig.SELF_UPDATE
    fun auto(ctx: Context) = sp(ctx).getBoolean("self_update_auto", true)
    fun setAuto(ctx: Context, on: Boolean) { sp(ctx).edit().putBoolean("self_update_auto", on).apply() }

    fun schedule(ctx: Context) {
        if (!enabled) return
        runCatching {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("self_update", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SelfUpdateWorker>(6, TimeUnit.HOURS).setInitialDelay(10, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }

    /** 새 버전이 있으면 그 정보(없으면 null). 네트워크를 쓰므로 뒤 스레드에서 */
    fun latest(): Info? {
        val body = http.newCall(Request.Builder().url(META).header("Cache-Control", "no-cache").build()).execute().use { r -> if (!r.isSuccessful) return null; r.body?.string().orEmpty() }
        val o = JSONObject(body)
        return Info(o.optInt("code"), o.optString("version"), o.optLong("size"), o.optString("sha256")).takeIf { newer(it.code, BuildConfig.VERSION_CODE) && it.size > 0 && it.sha256.length == 64 }
    }
    internal fun newer(remote: Int, mine: Int) = remote > mine

    private fun unmetered(ctx: Context) = runCatching { !ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(false)

    /** 확인 → (와이파이이거나 force 면) 받기 → 설치. 결과 한 줄을 돌려준다. force = 사용자가 직접 누름 */
    fun run(ctx: Context, force: Boolean): String {
        if (!enabled) return ""
        if (!busy.compareAndSet(false, true)) return ctx.tr(R.string.up_busy)
        try {
            val info = runCatching { latest() }.getOrElse { return ctx.tr(R.string.up_check_fail) } ?: return ctx.tr(R.string.up_latest, BuildConfig.VERSION_NAME)
            sp(ctx).edit().putInt("self_update_seen", info.code).putString("self_update_seen_name", info.version).apply()
            if (!force && (!auto(ctx) || !unmetered(ctx))) { notifyAvailable(ctx, info); return ctx.tr(R.string.up_available, info.version) }
            val file = File(ctx.cacheDir, "update-${info.code}.apk")
            ctx.cacheDir.listFiles { f -> f.name.startsWith("update-") && f != file }?.forEach { it.delete() }
            if (!(file.exists() && file.length() == info.size && sha(file) == info.sha256)) {
                onState?.invoke(ctx.tr(R.string.up_downloading, 0))
                http.newCall(Request.Builder().url(APK + "?u=" + BuildConfig.VERSION_CODE).build()).execute().use { r ->   // u= 는 "앱이 스스로 받음" 표시(받기 횟수를 사람 받기와 나눠 센다)
                    if (!r.isSuccessful) return ctx.tr(R.string.up_download_fail)
                    val src = r.body?.byteStream() ?: return ctx.tr(R.string.up_download_fail)
                    file.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16); var done = 0L; var shown = -1
                        while (true) { val n = src.read(buf); if (n < 0) break; out.write(buf, 0, n); done += n
                            val pct = (done * 100 / info.size).toInt().coerceIn(0, 100); if (pct != shown) { shown = pct; onState?.invoke(ctx.tr(R.string.up_downloading, pct)) } }
                    }
                }
                if (file.length() != info.size || sha(file) != info.sha256) { file.delete(); return ctx.tr(R.string.up_download_fail) }
            }
            // "출처를 알 수 없는 앱 설치" 허용이 꺼져 있으면 설치가 바로 거절된다: 허용 화면을 열어 주고, 허용하고 돌아오면 이어서 설치한다(onAppOpen)
            if (!ctx.packageManager.canRequestPackageInstalls()) {
                sp(ctx).edit().putBoolean("self_update_wait_perm", true).apply()
                runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                runCatching { channel(ctx).notify(2401, NotificationCompat.Builder(ctx, "update").setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(ctx.tr(R.string.up_available, info.version)).setContentText(ctx.tr(R.string.up_need_perm)).setContentIntent(openApp(ctx)).setAutoCancel(true).build()) }
                onState?.invoke(ctx.tr(R.string.up_need_perm))
                return ctx.tr(R.string.up_need_perm)
            }
            sp(ctx).edit().remove("self_update_wait_perm").putInt("self_update_installing", info.code).apply()   // 끝나면 SelfUpdatedReceiver 가 완료를 알린다
            onState?.invoke(ctx.tr(R.string.up_installing))
            install(ctx, file)
            return ctx.tr(R.string.up_installing)
        } catch (e: Exception) {
            return ctx.tr(R.string.up_download_fail)
        } finally { busy.set(false) }
    }

    private fun sha(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun install(ctx: Context, file: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName); setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("kimchidot.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) }; s.fsync(out) }
            val back = PendingIntent.getBroadcast(ctx, id, Intent(ACTION).setPackage(ctx.packageName).setClass(ctx, SelfUpdateReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            s.commit(back.intentSender)
        }
    }

    private fun channel(ctx: Context): NotificationManager {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("update", ctx.tr(R.string.up_channel), NotificationManager.IMPORTANCE_DEFAULT))
        return nm
    }
    private fun openApp(ctx: Context) = PendingIntent.getActivity(ctx, 41, Trusted.main(ctx).putExtra("self_update", true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun notifyAvailable(ctx: Context, info: Info) {
        if (sp(ctx).getInt("self_update_notified", 0) == info.code) return
        sp(ctx).edit().putInt("self_update_notified", info.code).apply()
        runCatching { channel(ctx).notify(2401, NotificationCompat.Builder(ctx, "update").setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(ctx.tr(R.string.up_available, info.version)).setContentText(ctx.tr(R.string.up_tap)).setContentIntent(openApp(ctx)).setAutoCancel(true).build()) }
    }

    /** 시스템 설치기가 돌려준 결과 */
    internal fun onResult(ctx: Context, i: Intent) {
        when (val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val confirm = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else i.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                pendingConfirm = confirm
                // 앱이 앞에 있으면 바로 묻고, 아니면 알림으로(뒤에서 화면을 띄우지 못한다)
                val shown = runCatching { ctx.startActivity(confirm); true }.getOrDefault(false)
                if (shown) pendingConfirm = null
                runCatching { channel(ctx).notify(2401, NotificationCompat.Builder(ctx, "update").setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(ctx.tr(R.string.up_ready)).setContentText(ctx.tr(R.string.up_tap)).setContentIntent(openApp(ctx)).setAutoCancel(true).build()) }
                onState?.invoke(ctx.tr(R.string.up_ready))
            }
            PackageInstaller.STATUS_SUCCESS -> { pendingConfirm = null; runCatching { channel(ctx).cancel(2401) } }
            else -> {
                pendingConfirm = null; android.util.Log.i("KB", "self update status $st ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                // 허용 화면에 다녀오는 사이 취소된 것이면 돌아왔을 때 이어서 한다
                if (st == PackageInstaller.STATUS_FAILURE_ABORTED) sp(ctx).edit().putBoolean("self_update_wait_perm", true).apply()
                onState?.invoke(ctx.tr(R.string.up_install_fail))
            }
        }
    }

    /** 앱 화면이 앞에 왔을 때(대화·처음 설정 화면): 6시간 확인을 걸어 두고, 기다리던 설치 확인 창을 띄우고, 12시간에 한 번은 바로 확인한다.
     *  알림을 눌러 들어왔으면(self_update) 데이터 망이어도 바로 받는다 */
    fun onAppOpen(act: android.app.Activity) {
        if (!enabled) return
        schedule(act)
        pendingConfirm?.let { c -> pendingConfirm = null; runCatching { act.startActivity(c) } }
        // 설치 허용을 켜고 돌아왔으면 이어서 설치한다(받아 둔 파일을 그대로 쓴다)
        val resumeInstall = sp(act).getBoolean("self_update_wait_perm", false) && act.packageManager.canRequestPackageInstalls()
        val force = act.intent?.getBooleanExtra("self_update", false) == true || resumeInstall; act.intent?.removeExtra("self_update")
        // 버전이 바뀐 뒤(방금 설치·업데이트) 처음 열 때도 바로 확인한다
        val fresh = sp(act).getInt("self_update_checked_at_code", 0) != BuildConfig.VERSION_CODE
        if (force || fresh || System.currentTimeMillis() - sp(act).getLong("self_update_checked", 0) > 12 * 3_600_000L) {
            sp(act).edit().putLong("self_update_checked", System.currentTimeMillis()).putInt("self_update_checked_at_code", BuildConfig.VERSION_CODE).apply()
            val app = act.applicationContext; Thread { runCatching { android.util.Log.i("KB", "self update: " + run(app, force)) } }.start()
        }
    }
}

class SelfUpdateWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result { runCatching { SelfUpdate.run(applicationContext, force = false) }; return Result.success() }
}

class SelfUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) { runCatching { SelfUpdate.onResult(ctx.applicationContext, intent) } }
}

/** 업데이트가 끝났다(앱이 새 버전으로 바뀜): 뒤에서 화면을 띄울 수는 없으니 알림으로 알리고, 누르면 연다 */
class SelfUpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED || !SelfUpdate.enabled) return
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("update", ctx.tr(R.string.up_channel), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(ctx, 42, Trusted.main(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(2401, NotificationCompat.Builder(ctx, "update").setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(ctx.tr(R.string.up_done, BuildConfig.VERSION_NAME)).setContentText(ctx.tr(R.string.up_done_tap)).setContentIntent(open).setAutoCancel(true).build())
        }
        SelfUpdate.schedule(ctx)
        // 자동 업데이트로 바뀐 것이면 완료 횟수에 더한다(버전 숫자만 보낸다. 손으로 다시 설치한 것은 세지 않는다)
        val sp = ctx.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE)
        if (sp.getInt("self_update_installing", 0) == BuildConfig.VERSION_CODE) {
            sp.edit().remove("self_update_installing").apply()
            val pending = goAsync()
            Thread {
                runCatching { OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build().newCall(Request.Builder().url("https://gimchi.app/dl/done?to=" + BuildConfig.VERSION_NAME)
                    .post(okhttp3.RequestBody.create(null, ByteArray(0))).build()).execute().close() }
                runCatching { pending.finish() }
            }.start()
        }
    }
}
