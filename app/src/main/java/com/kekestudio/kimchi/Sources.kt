package com.kekestudio.kimchi

import android.app.Activity
import androidx.appcompat.app.AlertDialog

/**
 * 정부·공공 정보의 원본 출처(메뉴 > 정보 출처). JAI는 정부 기관이 아니고, 아래 기관이 공개한 정보를 조회해 보여 준다.
 * Google Play "혼동을 야기하는 주장" 정책: 정부 정보를 주는 앱은 원본 출처 링크를 앱과 스토어 설명에 둔다(2026-11-25 거부 대응).
 * 스토어 설명문(docs/store/listings.json)의 출처 목록과 같게 유지한다. 기관 이름은 고유명사라 번역하지 않는다.
 */
object Sources {
    val LIST = listOf(
        "정부24 (민원·정부 혜택)" to "https://www.gov.kr",
        "국세청 홈택스 (세금·신고 기한)" to "https://www.hometax.go.kr",
        "공공데이터포털 (공공 정보 전반)" to "https://www.data.go.kr",
        "기상청 날씨누리 (날씨·예보)" to "https://www.weather.go.kr",
        "에어코리아 (미세먼지)" to "https://www.airkorea.or.kr",
        "외교부 해외안전여행 (여행 경보)" to "https://www.0404.go.kr",
        "국토교통부 실거래가 공개시스템 (부동산 실거래)" to "https://rt.molit.go.kr",
        "경찰청 교통민원24 (과태료·범칙금)" to "https://www.efine.go.kr",
        "교육부 나이스 (학교 급식·학사 일정)" to "https://www.neis.go.kr",
        "한국천문연구원 (공휴일)" to "https://www.kasi.re.kr",
        "응급의료포털 E-Gen (약국·응급실)" to "https://www.e-gen.or.kr",
        "식품의약품안전처 의약품안전나라 (의약품 정보)" to "https://nedrug.mfds.go.kr",
        "하이코리아 (외국인 체류·출입국)" to "https://www.hikorea.go.kr",
        "한국관광공사 (관광·축제)" to "https://www.visitkorea.or.kr",
        "한국토지주택공사 LH (주택 공고)" to "https://www.lh.or.kr",
    )

    fun show(a: Activity) {
        // 첫 줄은 안내(눌러도 아무 일 없음), 나머지는 누르면 그 기관 사이트가 열린다
        val names = (listOf("ⓘ " + a.getString(R.string.m_my_sources_note)) + LIST.map { (n, u) -> "$n\n${u.removePrefix("https://")}" }).toTypedArray()
        AlertDialog.Builder(a).setTitle(a.getString(R.string.m_my_sources))
            .setItems(names) { _, i -> if (i > 0) runCatching { Browser.openInternal(a, LIST[i - 1].second) } }
            .setNegativeButton(android.R.string.cancel, null).show()
    }
}
