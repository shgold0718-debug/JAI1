package com.kekestudio.kimchi.assist

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.kekestudio.kimchi.ShareActivity

/**
 * 기본 도우미 앱으로 골랐을 때: 홈·전원 버튼을 길게 누르면 **지금 보던 화면의 글과 주소**를 받아 공유 카드로 넘긴다.
 * 캡처도 공유도 없이 "이거" 한 번으로 맡긴다. 화면 내용은 폰 밖으로 나가지 않고, 사용자가 카드에서 누른 일에만 쓰인다.
 */
class AssistService : VoiceInteractionService()

class AssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = AssistSession(this)
}

class AssistSession(ctx: Context) : VoiceInteractionSession(ctx) {
    @Deprecated("Android 10 이상에서도 기본 구현이 이 콜백으로 전달합니다")
    override fun onHandleAssist(data: Bundle?, structure: AssistStructure?, content: AssistContent?) {
        val url = content?.webUri?.toString().orEmpty()
        val text = structure?.let { ScreenText.collect(it) }.orEmpty()
        val pkg = structure?.activityComponent?.packageName.orEmpty()
        val body = ScreenText.compose(url, text)
        runCatching {
            val i = Intent(context, ShareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("share_text", body).putExtra("from_screen", true).putExtra("from_pkg", pkg)
            if (body.isBlank()) i.setClass(context, com.kekestudio.kimchi.MainActivity::class.java).putExtra("open", "talk")
            startAssistantActivity(i)
        }
        hide()
    }
}

object ScreenText {
    /** 화면 구조에서 보이는 글자만 모은다(비밀번호 칸은 뺀다) */
    fun collect(s: AssistStructure): String {
        val out = ArrayList<String>()
        fun walk(n: AssistStructure.ViewNode) {
            if (n.visibility != android.view.View.VISIBLE) return
            val pw = (n.inputType and android.text.InputType.TYPE_MASK_VARIATION).let {
                it == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD || it == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || it == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD }
            if (!pw) n.text?.toString()?.trim()?.takeIf { it.length >= 2 }?.let { out.add(it) }
            for (i in 0 until n.childCount) walk(n.getChildAt(i))
        }
        for (w in 0 until s.windowNodeCount) walk(s.getWindowNodeAt(w).rootViewNode)
        return tidy(out)
    }

    /** 겹치는 줄을 빼고 1,500자까지 */
    fun tidy(lines: List<String>): String {
        val seen = LinkedHashSet<String>(); lines.forEach { l -> l.replace(Regex("\\s+"), " ").trim().takeIf { it.length >= 2 }?.let { seen.add(it) } }
        return seen.joinToString("\n").take(1500)
    }

    /** 공유 카드로 넘길 글: 주소가 있으면 주소를 맨 앞에(그래야 상품·영상·기사로 가려진다) */
    fun compose(url: String, text: String): String = listOf(url, text).filter { it.isNotBlank() }.joinToString("\n")
}

/** 도우미 앱 목록에 뜨려면 음성 인식 서비스가 하나 있어야 한다. JAI는 자체 음성 입력을 쓰므로 여기는 비워 둔다 */
class AssistRecognition : RecognitionService() {
    override fun onStartListening(intent: Intent?, cb: Callback?) { runCatching { cb?.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY) } }
    override fun onCancel(cb: Callback?) {}
    override fun onStopListening(cb: Callback?) {}
}
