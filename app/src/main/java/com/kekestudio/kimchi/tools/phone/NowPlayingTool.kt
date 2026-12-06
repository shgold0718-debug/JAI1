package com.kekestudio.kimchi.tools.phone

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import com.kekestudio.kimchi.MessengerListener
import com.kekestudio.kimchi.Messengers
import com.kekestudio.kimchi.R
import com.kekestudio.kimchi.tools.AgentTool
import com.kekestudio.kimchi.tools.ToolEnv
import com.kekestudio.kimchi.tools.ToolKit.fn
import com.kekestudio.kimchi.tools.ToolKit.s
import com.kekestudio.kimchi.tools.ToolText
import org.json.JSONObject

/** 도구 `now_playing`: 지금 폰에서 나오는 노래·영상(어느 앱이든) 보기와 멈춤·재생·다음·이전. 알림 읽기 허락으로 된다(새 허락 없음) */
class NowPlayingTool : AgentTool {
    override val name = "now_playing"
    override fun schema(): JSONObject = fn(name,
        "지금 폰에서 재생 중인 노래·영상(멜론·유튜브·스포티파이 등 어느 앱이든). action=info(제목·가수·앱) | pause | play | next | prev. '지금 나오는 노래 뭐야', '다음 곡', '멈춰'에 쓴다.",
        JSONObject().put("action", s("info | pause | play | next | prev")), emptyList())
    override fun label(a: JSONObject) = "🎵 ${ToolText.t(R.string.t_lb_playing)}"
    override fun run(env: ToolEnv, a: JSONObject): String {
        if (!Messengers.enabled(env.ctx)) return "알림 읽기 연결이 꺼져 있어 재생 상태를 볼 수 없음. 사용자에게 🔗 연결에서 'JAI' 알림 접근을 켜 달라고 할 것"
        val list = runCatching { env.ctx.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(env.ctx, MessengerListener::class.java)) }.getOrDefault(emptyList())
        val c = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull() ?: return "지금 재생 중인 것이 없음"
        when (a.optString("action", "info")) {
            "pause" -> { c.transportControls.pause(); return "멈췄음" }
            "play" -> { c.transportControls.play(); return "재생했음" }
            "next" -> { c.transportControls.skipToNext(); return "다음으로 넘겼음" }
            "prev" -> { c.transportControls.skipToPrevious(); return "이전으로 갔음" }
        }
        val m = c.metadata
        val app = runCatching { env.ctx.packageManager.getApplicationLabel(env.ctx.packageManager.getApplicationInfo(c.packageName, 0)).toString() }.getOrDefault(c.packageName)
        return line(m?.getString(MediaMetadata.METADATA_KEY_TITLE), m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            m?.getString(MediaMetadata.METADATA_KEY_ALBUM), app, c.playbackState?.state == PlaybackState.STATE_PLAYING)
    }
    companion object {
        fun line(title: String?, artist: String?, album: String?, app: String, playing: Boolean): String =
            listOfNotNull(title?.takeIf { it.isNotBlank() } ?: "(제목 모름)", artist?.takeIf { it.isNotBlank() }, album?.takeIf { it.isNotBlank() }).joinToString(" · ") + " — $app · " + if (playing) "재생 중" else "멈춤"
    }
}
