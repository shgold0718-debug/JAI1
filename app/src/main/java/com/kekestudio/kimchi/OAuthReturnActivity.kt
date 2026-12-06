package com.kekestudio.kimchi

import android.app.Activity
import android.os.Bundle

/**
 * ChatGPT 로그인이 끝난 브라우저에서 JAI로 돌아오는 문(kimchidot://oauth-done).
 * 2026-11-20 사용자 "GPT 로그인하고 다시 원래 화면으로 돌아오지 않아": 브라우저에 '창을 닫고 돌아가세요'만 남던 것을 고침.
 * 아무것도 받지 않는다(주소의 값은 읽지 않음). 앱을 앞으로 올리고 바로 닫혀서 로그인하던 화면이 그대로 보인다.
 */
class OAuthReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 로그인 창(커스텀 탭)이 JAI 위에 떠 있으면, 로그인을 시작한 화면으로 돌아가면서 그 창을 닫는다
        OAuthManager.launcher?.let { back ->
            runCatching { startActivity(android.content.Intent(this, back).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
        }
        finish()
    }
}
