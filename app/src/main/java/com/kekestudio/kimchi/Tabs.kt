package com.kekestudio.kimchi

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.icon
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.round

/** 아래 떠 있는 주 메뉴: 대화 · 해줘 · 브라우저 · 예약 모드 · 메뉴. 어느 화면에서든 같은 모양.
 *  회의록·한국 생활(외국인)·보관함·나의 JAI처럼 나머지는 메뉴 화면(MenuActivity)에 묶는다(2026-11-20 사용자 "메뉴가 많으니깐 잘 정리해줘").
 *  브라우저는 화면이 아니라 대화 화면의 브라우저 칸을 여닫는 버튼이다(2026-11-14 사용자 지시: 브라우저 버튼을 맨 밑 주 메뉴로) */
object Tabs {
    /** 예약 모드 화면일 때 sel 로 넘기는 값(예약 모드 단추는 브라우저처럼 따로 끼워 넣는 단추라 번호가 없다) */
    const val BOOKING = 9
    /** 메뉴 화면과 그 안의 화면(보관함·나의 JAI·한국 생활)이 sel 로 넘기는 값 */
    const val MENU = 2
    private val ITEMS = listOf(
        Triple(R.drawable.ic5_chat_circle to R.drawable.ic5_chat_circle_fill, R.string.m_tab_chat, MainActivity::class.java),
        Triple(R.drawable.ic5_compass to R.drawable.ic5_compass_fill, R.string.m_tab_dolist, DoListActivity::class.java),
        Triple(R.drawable.ic5_squares_four to R.drawable.ic5_squares_four, R.string.m_tab_menu, MenuActivity::class.java),
    )

    /** 아이콘만 있는 떠 있는 알약 막대. 지금 화면은 밝은 칸 + 채운 아이콘 */
    fun bar(a: Activity, sel: Int, browserOn: Boolean = false, onBrowser: (() -> Boolean)? = null): View = with(a) {
        val wrap = LinearLayout(this).apply { setPadding(dp(20), dp(2), dp(20), dp(10)) }
        val bar = Ui.hbox(this).apply { background = round(c(R.color.card), dp(32).toFloat()); setPadding(dp(6), dp(6), dp(6), dp(6)) }
        ITEMS.forEachIndexed { i, (icons, label, cls) ->
            val on = i == sel
            val t = android.widget.FrameLayout(this).apply {
                if (on) background = round(c(R.color.soft), dp(26).toFloat())
                contentDescription = getString(label)
                setOnClickListener {
                    // 메뉴 안의 화면(보관함 등)에서는 메뉴 단추가 켜져 있어도 눌러서 메뉴로 돌아간다
                    if (this@with::class.java == cls) return@setOnClickListener
                    startActivity(Intent(this@with, cls).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    overridePendingTransition(0, 0)
                    if (this@with !is MainActivity) finish()
                }
            }
            t.addView(icon(if (on) icons.second else icons.first, if (on) c(R.color.ink) else c(R.color.sub)),
                android.widget.FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            bar.addView(t, lp(0, dp(48), 1f))
            if (i == 1) {   // 해줘 다음: 브라우저 여닫기
                val ic = icon(R.drawable.ic5_globe, c(R.color.sub))
                val b = android.widget.FrameLayout(this)
                // 열려 있으면 빨간 아이콘 + 밝은 칸
                val paint = { on: Boolean -> ic.imageTintList = android.content.res.ColorStateList.valueOf(c(if (on) R.color.brand else R.color.sub)); b.background = if (on) round(c(R.color.soft), dp(26).toFloat()) else null }
                paint(browserOn); (this@with as? MainActivity)?.setBrowserTabPaint(paint)
                b.apply {
                    contentDescription = getString(R.string.m_tab_browser)
                    setOnClickListener {
                        if (onBrowser != null) paint(onBrowser()) else {
                            startActivity(Trusted.main(this@with).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("open_browser", true))
                            overridePendingTransition(0, 0); finish()
                        }
                    }
                }
                b.addView(ic, android.widget.FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                bar.addView(b, lp(0, dp(48), 1f))
                // 예약 모드: 손님 전화·문자 예약을 받는 주 기능(2026-11-20 사용자 "별도의 메뉴로 빼서 주 기능 중 하나로")
                run {
                    val here = sel == BOOKING
                    val k = android.widget.FrameLayout(this).apply {
                        if (here) background = round(c(R.color.soft), dp(26).toFloat())
                        contentDescription = getString(R.string.m_tab_booking)
                        setOnClickListener {
                            if (here) return@setOnClickListener
                            startActivity(Intent(this@with, ShopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                            overridePendingTransition(0, 0)
                            if (this@with !is MainActivity) finish()
                        }
                    }
                    // 예약 모드가 켜져 있으면 빨간 아이콘으로 알린다
                    k.addView(icon(if (here) R.drawable.ic5_calendar_fill else R.drawable.ic5_calendar_check, c(if (here) R.color.ink else if (Shop.on(this)) R.color.brand else R.color.sub)),
                        android.widget.FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
                    bar.addView(k, lp(0, dp(48), 1f))
                }
            }
        }
        wrap.addView(bar, lp(MATCH, WRAP)); wrap
    }

    /** 탭 화면 공통: 위 내용(스크롤) + 아래 탭 */
    fun page(a: Activity, content: View, sel: Int): View = with(a) {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        val v = Ui.vbox(this); v.setBackgroundColor(c(R.color.bg))
        val tb = bar(this, sel)
        v.addView(content, lp(MATCH, 0, 1f)); v.addView(tb, lp(MATCH, WRAP))
        // 아래 여백은 실제로 키보드·아래 막대에 가려진 만큼만(MainActivity.build 와 같은 까닭: 기기에 따라 키보드 높이가 두 번 들어가거나 안 들어온다)
        var barsBottom = 0
        val fitBottom = {
            val r = android.graphics.Rect(); v.getWindowVisibleDisplayFrame(r)
            val loc = IntArray(2); v.getLocationOnScreen(loc)
            if (v.height > 0 && r.bottom > 0) {
                val overlap = (loc[1] + v.height - r.bottom).coerceAtLeast(0)
                val screen = resources.displayMetrics.heightPixels.coerceAtLeast(v.rootView.height)
                val kbUp = screen - r.bottom > screen * 0.15f
                val want = if (overlap > v.height * 0.7f) barsBottom else overlap
                if (v.paddingBottom != want) v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, want)
                val tw = if (kbUp) View.GONE else View.VISIBLE
                if (tb.visibility != tw) tb.visibility = tw
            }
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(v) { view, ins ->
            val bars = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            barsBottom = bars.bottom
            view.setPadding(bars.left, bars.top, bars.right, if (view.paddingBottom == 0) bars.bottom else view.paddingBottom)
            view.post(fitBottom)
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        v.viewTreeObserver.addOnGlobalLayoutListener { fitBottom() }
        v
    }
}
