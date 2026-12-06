package com.kekestudio.kimchi.cards

import org.json.JSONObject

/**
 * 카드의 "열기·자세히·보기" 단추가 브라우저를 여는 대신 대화로 보내는 부탁 문장.
 * JAI가 그 주소를 뒤에서 읽고 답을 카드로 준다(2026-11-20 사용자 "그냥 브라우저를 연결하잖아" → 카드 전체에 적용).
 */
object CardAsk {
    private fun name(p: JSONObject) = listOf("title", "name", "item", "product").map { p.optString(it).trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(60)
    private fun q(p: JSONObject) = name(p).let { if (it.isEmpty()) "이 페이지" else "‘$it’" }
    fun read(p: JSONObject, url: String) = "${q(p)} 내용을 읽고 핵심만 알려줘 ($url)"
    fun more(title: String, url: String) = (if (title.isBlank()) "이 내용" else "‘${title.take(60)}’") + "을(를) 더 자세히 알려줘 ($url)"
    fun product(p: JSONObject, url: String) = "${q(p)} 상품을 자세히 알려줘(옵션·배송비·후기) ($url)"
    fun sellers(p: JSONObject, url: String) = "${q(p)} 판매처별 가격과 배송비를 비교해줘 ($url)"
    fun delivery(p: JSONObject, url: String) = "${q(p)} 배송이 어디까지 왔는지 알려줘 ($url)"
    fun ticket(p: JSONObject, url: String) = "${q(p)} 예매 일정과 방법을 알려줘 ($url)"
    fun isVideo(url: String) = url.contains("youtube.com") || url.contains("youtu.be")
}
