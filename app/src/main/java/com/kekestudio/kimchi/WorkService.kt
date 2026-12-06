package com.kekestudio.kimchi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * 부탁을 처리하는 동안만 도는 앞 서비스(조용한 알림 하나, [그만] 단추).
 * 2026-11-27 테스터(태블릿) "딴 거 하고 오면 세션 유지가 안 되는 것 같아요, 계속 JAI만 켜 놓을 수 없어서":
 * 다른 앱으로 가면 폰이 뒤에 있는 JAI를 멈추거나 꺼서 하던 일이 끊긴다 → 일하는 동안은 앞 서비스로 살려 둔다.
 * 직접 설치판·전체판에만 있다(스토어판은 앞 서비스 권한이 없어 시작하지 않는다).
 */
class WorkService : Service() {
    companion object {
        private const val CH = "work_keep"
        private const val ID = 7402
        @Volatile private var on = false
        /** 부탁을 시작할 때(앱이 보일 때) 부른다. 뒤에 있을 때는 시스템이 막으므로 조용히 넘어간다 */
        fun start(ctx: Context) {
            if (on || (BuildConfig.STORE && !BuildConfig.SELF_UPDATE)) return
            runCatching { ctx.startForegroundService(Intent(ctx, WorkService::class.java)); on = true }
        }
        /** 돌고 있는 부탁이 하나도 없을 때 부른다 */
        fun stop(ctx: Context) { if (!on) return; on = false; runCatching { ctx.stopService(Intent(ctx, WorkService::class.java)) } }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, tr(R.string.work_keep_ch), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 23, Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getBroadcast(this, 22, Intent(this, WorkStopReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(tr(R.string.work_keep_title)).setContentText(tr(R.string.work_keep_text))
            .setOngoing(true).setOnlyAlertOnce(true).setProgress(0, 0, true)
            .setContentIntent(open).addAction(0, getString(R.string.m_stop), stop).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ID, n)
        }.onFailure { on = false; stopSelf() }
        return START_NOT_STICKY
    }

    override fun onDestroy() { on = false; super.onDestroy() }
    /** 데이터 동기화 앞 서비스의 시간 한도에 닿으면(안드로이드 15+) 스스로 끈다 */
    override fun onTimeout(startId: Int, fgsType: Int) { on = false; stopSelf() }
}
