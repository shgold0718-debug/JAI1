package com.kekestudio.kimchi.tools.browser

import com.kekestudio.kimchi.R
import com.kekestudio.kimchi.tools.ToolText

import com.kekestudio.kimchi.*
import com.kekestudio.kimchi.tools.AgentTool
import com.kekestudio.kimchi.tools.ToolEnv
import com.kekestudio.kimchi.tools.ToolKit.fn
import com.kekestudio.kimchi.tools.ToolKit.s
import org.json.JSONArray
import org.json.JSONObject

/** 도구 `browser_click` 하나만 한다 */
class BrowserClickTool : AgentTool {
    override val name = "browser_click"
    override fun schema(): JSONObject = fn("browser_click", "요소 목록의 [번호] 누르기. 구매·주문취소 확정은 판매처 주문 상세와 금액을 JAI에서 승인받아 한 번 실행",
                JSONObject().put("id", JSONObject().put("type", "integer")), listOf("id"))
    override fun label(a: JSONObject): String = "👆 ${ToolText.t(R.string.t_lb_087)} [${a.optInt("id")}]"
    override fun run(env: ToolEnv, a: JSONObject): String =
        Browser.click(a.optInt("id"), env.shopping)
}
