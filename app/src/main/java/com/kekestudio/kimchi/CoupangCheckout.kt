package com.kekestudio.kimchi

import android.app.AlertDialog
import android.net.Uri
import android.webkit.JsResult
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.resume

internal object CoupangCheckout {
    private data class Approval(val view: WebView, val token: String, val title: String, val amount: String, val url: String)
    private var pending: Approval? = null
    private var acceptedToken: String? = null
    const val HISTORY = "https://mc.coupang.com/ssr/mobile/order/list"
    const val COMPLETE = "쿠팡 주문 완료를 확인했어요."
    const val UNCONFIRMED = "결제를 한 번 요청했어요. 아직 주문 완료를 확인할 수 없어요."
    private val orderHost = "checkout.coupang.com"
    internal fun orderPage(url: String) = Uri.parse(url).let { it.scheme == "https" && it.host == orderHost && Regex("""^/(?:cart|direct)/checkout(?:/.*)?$""").matches(it.path.orEmpty()) }
    private suspend fun eval(view: WebView, code: String): String = suspendCancellableCoroutine { wait ->
        view.evaluateJavascript(code) { raw ->
            if (wait.isActive) wait.resume(runCatching { JSONArray("[$raw]").optString(0) }.getOrDefault(""))
        }
    }

    fun confirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
        if (message?.startsWith("kimchi-order:") != true) return false
        val order = pending
        if (order == null || view !== order.view || url != order.url || view.url != url ||
            message != "kimchi-order:" + order.token + ":" + order.amount) { result?.cancel(); return true }
        val price = "%,d원".format(order.amount.toLong())
        AlertDialog.Builder(view.context).setTitle("JAI 구매 확인")
            .setMessage(order.title + " · 한 묶음\n배송비 포함 최종 금액 " + price)
            .setPositiveButton("$price 구매하기") { _, _ -> if (pending === order && view.url == order.url) { acceptedToken = order.token; pending = null; result?.confirm() } else result?.cancel() }
            .setNegativeButton("취소") { _, _ -> pending = null; result?.cancel() }
            .setOnCancelListener { pending = null; result?.cancel() }.show()
        return true
    }

    suspend fun prepare(view: WebView, offer: JSONObject, open: (String) -> Unit,
                        onAuthentication: (Boolean) -> Unit = {},
                        history: suspend (String) -> Int? = { code -> withContext(Dispatchers.IO) {
                            Browser.side(HISTORY, code, 3600) { it.toIntOrNull() != null }.toIntOrNull()
                        } }): String {
        val url = offer.optString("url")
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || uri.host != "www.coupang.com" || !uri.path.orEmpty().startsWith("/vp/products/")) return "쿠팡 상품 주소를 확인할 수 없어요."
        val item = uri.getQueryParameter("itemId").orEmpty()
        val vendor = uri.getQueryParameter("vendorItemId").orEmpty()
        if (!item.matches(Regex("[0-9]+")) || !vendor.matches(Regex("[0-9]+"))) return "구매할 상품 옵션을 확인할 수 없어요."
        val title = offer.getString("title")
        val token = UUID.randomUUID().toString()
        val args = listOf(item, vendor, title, token).joinToString(",") { JSONObject.quote(it) }
        val script = view.context.assets.open("booking/coupang-order.js").bufferedReader().use { it.readText() }
        suspend fun read(stage: String) = eval(view, "$script($args,${JSONObject.quote(stage)})")
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
        val date = "${today.year}-${today.monthValue}-${today.dayOfMonth}"
        val historyScript = view.context.assets.open("booking/coupang-orders.js").bufferedReader().use { it.readText() }
        suspend fun orderCount() = history("$historyScript(${JSONObject.quote(title)},${JSONObject.quote(date)})")
        open(url)
        var tried = false
        var tapped = false
        var afterClick = 0
        repeat(60) {
            delay(350)
            val current = view.url.orEmpty()
            if (orderPage(current)) {
                val amount = read("quote")
                if (amount == "mismatch") return "주문서의 상품 또는 수량이 선택과 달라 결제를 중단했어요."
                if (amount.matches(Regex("[0-9]{1,9}")) && amount.toLong() > 0) {
                    val previousCount = orderCount()
                    if (view.url != current || read("quote") != amount) return "주문 조건이 바뀌어 결제를 중단했어요."
                    pending = Approval(view, token, title, amount, current)
                    val pressed = try {
                        if (read("approve") != "armed") return "최종 주문 버튼을 확인하지 못했어요."
                        withContext(Dispatchers.IO) {
                            val selector = "button[data-kimchi-payment='$token']"
                            Browser.tapElement("location.href === ${JSONObject.quote(current)} && document.querySelector(${JSONObject.quote(selector)})")
                        }
                    } finally {
                        // The WebView dispatch can return before the native dialog responds.
                        val expires = android.os.SystemClock.elapsedRealtime() + 120_000
                        while (pending?.token == token && android.os.SystemClock.elapsedRealtime() < expires) delay(150)
                        if (pending?.token == token) pending = null
                    }
                    if (!pressed || acceptedToken != token) return "구매 승인이 없어 결제를 진행하지 않았어요."
                    acceptedToken = null
                    var idleChecks = 0
                    while (idleChecks < 40) {
                        delay(500)
                        val inlineAuth = read("auth") == "visible"
                        onAuthentication(inlineAuth)
                        if (inlineAuth || PopupWindow.waitingForPaymentAuthentication(view)) continue
                        if (read("receipt") == "complete") return COMPLETE
                        idleChecks++
                    }
                    val currentCount = orderCount()
                    if (previousCount != null && currentCount != null && currentCount > previousCount) return COMPLETE
                    return UNCONFIRMED
                }
            } else if (!tried && read("ready") == "ready") {
                tried = read("openOrder") == "opening"
            } else if (tried && !tapped && ++afterClick >= 10 && read("ready") == "ready") {
                // A coordinate fallback is limited to the same offer's pre-checkout button.
                tapped = true
                withContext(Dispatchers.IO) { Browser.tapElement("location.hostname === 'www.coupang.com' && location.href === ${JSONObject.quote(current)} && document.querySelector('button.prod-buy-btn[data-kimchi-ready]')") }
            }
        }
        return "쿠팡 주문서를 확인하지 못했어요. 결제 요청은 보내지 않았어요."
    }
}
