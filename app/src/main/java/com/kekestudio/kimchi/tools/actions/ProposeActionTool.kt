package com.kekestudio.kimchi.tools.actions

import com.kekestudio.kimchi.R
import com.kekestudio.kimchi.tools.ToolText

import com.kekestudio.kimchi.*
import com.kekestudio.kimchi.tools.AgentTool
import com.kekestudio.kimchi.tools.ToolEnv
import com.kekestudio.kimchi.tools.ToolKit.fn
import com.kekestudio.kimchi.tools.ToolKit.s
import org.json.JSONArray
import org.json.JSONObject

/** 도구 `propose_action` 하나만 한다 */
class ProposeActionTool : AgentTool {
    override val name = "propose_action"
    override fun schema(): JSONObject = fn("propose_action",
                "사용자 승인 카드 만들기. type: sms(number,to,body) | messenger_reply(app,to,body: 슬랙·디스코드·왓츠앱·카톡 대화에 답장, to=messenger_read 의 대화 이름 그대로) | sms_later(number,to,body,at: 정한 시각에 보내는 예약 문자, 사용자가 '예약하기'를 누르면 걸림) | " +
                "calendar(title,start,end,place) | reminder(text,at) | map(query) | web(query) | ktx | email(to,subject,body: '메일 써 줘·메일 초안'은 글로 길게 쓰지 말고 이 카드로. 받는 주소를 모르면 to 는 비워 둠) | link(url,title: 쿠팡·배민 앱이나 폰 브라우저로 열기) | route(from,to: 길찾기) | sms_chat(number,to,goal,body: 첫 문자를 보내고 답장이 오면 계속 문자로 대화해 목표를 이룸) | ai_call(number,to,goal,body: 한국AI통신 AI 가 사용자 070 번호로 대신 전화, 설정에 연결돼 있을 때만). " +
                "시간은 'yyyy-MM-dd HH:mm'.",
                JSONObject()
                    .put("type", JSONObject().put("type", "string")
                        .put("enum", JSONArray(listOf("sms", "sms_later", "messenger_reply", "calendar", "reminder", "map", "web", "ktx", "email", "link", "route", "sms_chat", "ai_call"))))
                    .put("asAssistant", JSONObject().put("type","boolean").put("description","JAI AI가 자기 이름으로 상대와 문자 대화를 맡으면 true. 첫 문자는 JAI로 소개한다."))
                    .put("goal", s("sms_chat·ai_call 목표(예: 토요일 2시 커트 예약 잡기)"))
                    .put("from", s("출발지")).put("to", s("받는 사람·도착지·메신저 대화 이름")).put("app", s("메신저 앱 이름(슬랙|디스코드|왓츠앱|카톡)"))
                    .put("url", s("link 주소"))
                    .put("number", s("전화번호"))
                    .put("body", s("문자·메일 본문")).put("subject", s("메일 제목"))
                    .put("title", s("일정 제목")).put("start", s("시작")).put("end", s("끝")).put("place", s("장소"))
                    .put("text", s("알림 내용")).put("at", s("알림·예약 문자 시각 yyyy-MM-dd HH:mm")).put("query", s("검색어")),
                listOf("type"))
    override fun label(a: JSONObject): String = "${Actions.icon(a)} ${ToolText.t(R.string.t_lb_097)} · ${Actions.title(a)}"
    override fun run(env: ToolEnv, a: JSONObject): String = run {
        val num = a.optString("number")
        // 문자 카드: 말투 근거를 아직 못 봤으면 카드를 만들기 전에 코드가 붙여 주고 다시 쓰게 한다(SmsTone)
        val tone = if (a.optString("type") in setOf("sms", "sms_later", "sms_chat") && !a.optBoolean("asAssistant") && num.isNotBlank() && !SmsTone.fresh(num))
            runCatching { SmsTone.note(env.ctx, num) }.getOrNull().also { SmsTone.markSeen(num) } else null
        if (tone != null) "아직 카드를 만들지 않았음. 먼저 말투를 맞출 것.\n$tone\n이 말투로 body 를 고쳐 propose_action 을 다시 부를 것(이미 맞으면 그대로 다시 부른다). 내용·사실은 바꾸지 말 것."
        else if (env.cards.length() >= 3) "카드는 3개까지만" else {
        val card = JSONObject(a.toString())
        if (card.optString("type") == "sms_chat" && com.kekestudio.kimchi.ReserveCampaign.isBookingChat(card))
            card.put("reservationId", java.util.UUID.randomUUID().toString())
        env.cards.put(card); "카드를 만들었음(사용자가 누르면 실행)"
        }
    }
}
