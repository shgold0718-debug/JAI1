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
 * ChatGPT 로그인을 기다리는 동안만 도는 앞 서비스(조용한 알림 하나).
 * 로그인은 브라우저에서 하므로 그동안 JAI는 뒤에 있다. 뒤에 있는 앱은 폰이 인터넷을 막거나 멈춰 두기도 해서
 * 승인을 눌러도 로그인 결과를 못 받거나("연결이 안 돼요") 토큰을 못 바꿨다("Unable to resolve host auth.openai.com", 2026-11-26).
 * 앞 서비스가 돌면 앱이 살아 있고 인터넷도 쓴다. 로그인이 끝나거나 실패하면 바로 끈다.
 */
class OAuthLoginService : Service() {
    companion object {
        private const val CH = "oauth_login"
        private const val ID = 7401
        /** 로그인 단추를 누른 직후(앱이 보일 때) 부른다. 못 켜도 로그인은 그대로 진행한다. */
        fun start(ctx: Context) { if (BuildConfig.STORE && !BuildConfig.SELF_UPDATE) return; runCatching { ctx.startForegroundService(Intent(ctx, OAuthLoginService::class.java)) } }
        fun stop(ctx: Context) { runCatching { ctx.stopService(Intent(ctx, OAuthLoginService::class.java)) } }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, tr(R.string.oauth_wait_ch), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, OAuthReturnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(tr(R.string.oauth_wait_title))
            .setContentText(tr(R.string.oauth_wait_text))
            .setContentIntent(open).setOngoing(true).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ID, n)
        }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    /** 데이터 동기화 앞 서비스의 시간 한도에 닿으면(안드로이드 15+) 스스로 끈다 */
    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }
}
