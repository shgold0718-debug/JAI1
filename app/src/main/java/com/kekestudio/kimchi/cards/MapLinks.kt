package com.kekestudio.kimchi.cards

import android.content.Intent
import android.net.Uri
import com.kekestudio.kimchi.R
import com.kekestudio.kimchi.tr
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 장소 카드가 쓰는 지도 주소·길안내.
 * - 지도 보기: 앱 안 브라우저로 네이버 지도(모바일 웹)
 * - 길안내: 네이버지도(nmap://)·카카오맵(kakaomap://)·T맵(tmap://) 앱. 앱이 없으면 웹 길찾기로
 * 장소 JSON: name, address, lat, lng (lat/lng 가 없으면 이름+주소 검색으로)
 */
object MapLinks {
    private const val APP = "com.jai.app"
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun name(p: JSONObject) = p.optString("name").ifBlank { p.optString("title") }
    private fun hasLL(p: JSONObject) = p.optDouble("lat", 0.0) != 0.0 && p.optDouble("lng", 0.0) != 0.0

    /** 검색어: 이름 + 주소 앞부분(같은 이름 가게가 많아서) */
    fun query(p: JSONObject): String {
        val addr = p.optString("address").split(" ").take(4).joinToString(" ")
        return listOf(name(p), addr).filter { it.isNotBlank() }.joinToString(" ").trim()
    }

    /** 네이버 지도 모바일 웹(앱 안 브라우저에서 연다) */
    fun naverMapWeb(p: JSONObject): String = "https://m.map.naver.com/search2/search.naver?query=" + enc(query(p))
    fun naverMapWeb(query: String): String = "https://m.map.naver.com/search2/search.naver?query=" + enc(query)

    /** 앱 길안내 주소(이름·앱 이름·주소) */
    fun routes(ctx: android.content.Context, p: JSONObject): List<Triple<String, String, String>> {
        val n = name(p); val q = query(p)
        val lat = p.optDouble("lat", 0.0); val lng = p.optDouble("lng", 0.0)
        return if (hasLL(p)) listOf(
            Triple(ctx.tr(R.string.c_ml_naver_transit), "nmap://route/public?dlat=$lat&dlng=$lng&dname=${enc(n)}&appname=$APP",
                "https://m.map.naver.com/route.nhn?menu=route&ename=${enc(n)}&ex=$lng&ey=$lat&pathType=1"),
            Triple(ctx.tr(R.string.c_ml_naver_car), "nmap://route/car?dlat=$lat&dlng=$lng&dname=${enc(n)}&appname=$APP",
                "https://m.map.naver.com/route.nhn?menu=route&ename=${enc(n)}&ex=$lng&ey=$lat&pathType=0"),
            Triple(ctx.tr(R.string.c_ml_kakao), "kakaomap://route?ep=$lat,$lng&by=PUBLICTRANSIT",
                "https://map.kakao.com/link/to/${enc(n)},$lat,$lng"),
            Triple(ctx.tr(R.string.c_ml_tmap_car), "tmap://route?goalname=${enc(n)}&goalx=$lng&goaly=$lat",
                "https://map.kakao.com/link/to/${enc(n)},$lat,$lng"),
        ) else listOf(
            Triple(ctx.tr(R.string.c_ml_naver), "nmap://search?query=${enc(q)}&appname=$APP", naverMapWeb(q)),
            Triple(ctx.tr(R.string.c_ml_kakao), "kakaomap://search?q=${enc(q)}", "https://m.map.kakao.com/actions/searchView?q=${enc(q)}"),
            Triple(ctx.tr(R.string.c_ml_tmap), "tmap://search?name=${enc(q)}", naverMapWeb(q)),
        )
    }

    /** 대화에 보낼 부탁: 길찾기(route_find)가 경로 카드를 대화에 그린다 */
    fun routeAsk(p: JSONObject): String { val addr = p.optString("address").trim(); return "‘${name(p)}’까지 가는 길 알려줘" + if (addr.isNotEmpty()) " · 주소 $addr" else "" }
    fun moreAsk(p: JSONObject, url: String): String = "‘${name(p)}’ 메뉴·가격·후기를 자세히 알려줘 ($url)"
    fun mapAsk(p: JSONObject): String { val addr = p.optString("address").trim(); return "‘${name(p)}’${if (addr.isNotEmpty()) "($addr)" else ""} 위치를 지도로 보여줘" }

    /**
     * 길안내: 브라우저로 넘기지 않고 대화에서 바로 길을 보여 준다(2026-11-20 사용자 "맛집 찾고 길 안내하면 그냥 브라우저를 연결하잖아").
     * 운전용 길안내 앱(네이버지도·카카오맵·T맵)이 깔려 있으면 그것도 고를 수 있게 하되, 앱이 없다고 웹을 열지는 않는다.
     */
    fun directions(h: CardHost, p: JSONObject) {
        val apps = routes(h.act, p).filter { (_, app, _) ->
            runCatching { h.act.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse(app)), 0) != null }.getOrDefault(false) }
        if (apps.isEmpty()) { h.send(routeAsk(p)); return }
        val names = listOf(h.act.tr(R.string.c_ml_here)) + apps.map { it.first }
        androidx.appcompat.app.AlertDialog.Builder(h.act).setTitle(h.act.tr(R.string.c_ml_title, name(p).take(24)))
            .setItems(names.toTypedArray()) { _, i ->
                if (i == 0) h.send(routeAsk(p))
                else if (runCatching { h.act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apps[i - 1].second))) }.isFailure) h.send(routeAsk(p))
            }.setNegativeButton(h.act.tr(R.string.c_close), null).show()
    }
}
