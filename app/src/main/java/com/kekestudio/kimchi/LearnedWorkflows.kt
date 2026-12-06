package com.kekestudio.kimchi

import android.content.Context
import com.kekestudio.kimchi.friends.Skills
import org.json.JSONArray
import org.json.JSONObject

/** Save reusable procedures only. User text, recipients, checkout amounts and approval are per run. */
internal object LearnedWorkflows {
    private fun remember(ctx: Context, name: String, steps: List<String>, ask: String) {
        if (Skills.byName(ctx, name) != null) return
        Skills.add(ctx, name, name, steps.joinToString("\n"), from = "JAI", ask = ask)
    }

    fun record(ctx: Context, cards: JSONArray) {
        for (i in 0 until cards.length()) {
            val card = cards.optJSONObject(i) ?: continue
            if (card.optString("type") == "products" && card.optBoolean("openProduct") && (card.optJSONArray("items")?.length() ?: 0) > 0) {
                remember(ctx, "쿠팡 상품 비교", listOf("상품명으로 쿠팡에서 검색", "평점과 리뷰 수, 묶음 수량과 가격 확인", "선택 가능한 상품 카드로 보여주기"), "쿠팡에서 살 상품을 비교해 줘")
            }
            if (card.optBoolean("marketPurchase") && (card.optJSONArray("items")?.length() ?: 0) > 0) {
                remember(ctx, "여러 마켓 상품 비교", listOf("상품명과 옵션으로 판매처 동시 조회", "실제 구매 가능한 상품을 판매처별로 비교", "선택한 상품의 주문서와 최종 금액 확인"), "여러 마켓에서 원하는 상품을 찾아서 사 줘")
            }
            if (card.optString("type") == "report") {
                val fmt = card.optString("format")
                if (fmt in ReportFiles.mime && runCatching { ReportFiles.file(ctx, card.optString("id"), fmt).length() > 0 }.getOrDefault(false)) {
                    val format = fmt.uppercase()
                    remember(ctx, "$format 문서 만들기", listOf("요청 내용으로 문서 작성", "$format 파일 생성", "첨부 파일을 열 수 있는지 확인하고 보관함에 저장"), "$format 문서 만들어 줘")
                }
            }
        }
    }

    fun purchase(ctx: Context) = remember(ctx, "쿠팡 상품 주문",
        listOf("상품 후보를 가격·구성·후기로 비교", "고른 상품으로 새 주문서 준비", "상품·수량·배송비 포함 총액 다시 확인",
            "이번 주문의 결제 결정을 받은 뒤 한 번 제출", "쿠팡 주문 완료 확인"), "쿠팡에서 살 상품을 골라 주문해 줘")
}
