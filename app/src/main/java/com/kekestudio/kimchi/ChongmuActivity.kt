package com.kekestudio.kimchi

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.icon
import com.kekestudio.kimchi.Ui.iconBtn
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text

/**
 * 김치총무: 모든 기능을 한눈에 보고 관리하는 화면. 디자인이 핵심(2026-11-30 사용자 "여러 3D적으로 보여 주는 거지").
 * 위에 3D 사무실 지도(방 6개: 지휘실·일정실·연결실·라운지·자료실·점검실, 방마다 숫자 배지), 방을 누르면 아래에 그 방의 관리 칸이 나온다.
 * 글 대신 이름+그림+숫자만 둔다.
 */
class ChongmuActivity : AppCompatActivity() {
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 옆방이 화면 끝까지 걸쳐 보이게 안쪽 여백에서 자르지 않는다
        box = Ui.vbox(this).apply { setPadding(dp(18), dp(14), dp(18), dp(30)); clipChildren = false; clipToPadding = false }
        setContentView(Tabs.page(this, ScrollView(this).apply { addView(box); clipChildren = false }, Tabs.MENU))
    }
    override fun onResume() {
        super.onResume(); draw()
        baseX = Float.NaN
        sensors?.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)?.let { sensors?.registerListener(tiltListener, it, android.hardware.SensorManager.SENSOR_DELAY_GAME) }
    }

    private fun section(t: Int) = box.addView(text(getString(t), 13f, c(R.color.sub), true), lp(MATCH, WRAP).apply { topMargin = dp(22); bottomMargin = dp(8) })
    private fun card(): LinearLayout = Ui.vbox(this).apply { background = round(c(R.color.card), dp(20).toFloat()); setPadding(dp(14), dp(6), dp(12), dp(6)) }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun field(hint: Int) = EditText(this).apply {
        this.hint = getString(hint); typeface = Ui.run { regular() }; textSize = 16f; setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEND
        setTextColor(c(R.color.ink)); setHintTextColor(c(R.color.sub)); background = null; setPadding(dp(4), dp(10), dp(4), dp(10))
    }
    /** 대화 화면으로 부탁 보내기 */
    private fun ask(t: String) { startActivity(Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(DoListActivity.EXTRA_ASK, t)); finish() }
    /** 대화 화면의 관리 시트 열기(할 일·예약·연결·기억·첨부) */
    private fun sheet(which: String) { startActivity(Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_SHEET, which)); finish() }
    private fun open(cls: Class<*>) { startActivity(Intent(this, cls)); overridePendingTransition(0, 0) }

    private class Tile(val icon: Int, val name: String, val value: String, val on: Boolean, val go: () -> Unit)

    private fun tiles(list: List<Tile>) = list.chunked(3).forEach { rowTiles ->
        val row = Ui.hbox(this)
        rowTiles.forEachIndexed { i, t ->
            val v = Ui.vbox(this).apply {
                background = round(c(R.color.card), dp(18).toFloat()); setPadding(dp(12), dp(12), dp(10), dp(12))
                contentDescription = "${t.name} ${t.value}"; setOnClickListener { t.go() }
            }
            val top = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(icon(t.icon, c(if (t.on) R.color.brand else R.color.sub)), lp(dp(22), dp(22)))
            top.addView(text(t.value, 20f, c(if (t.on) R.color.ink else R.color.sub), true).apply { gravity = Gravity.END }, lp(0, WRAP, 1f))
            v.addView(top, lp(MATCH, WRAP))
            v.addView(text(t.name, 13f, c(R.color.ink), true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
            row.addView(v, lp(0, WRAP, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        repeat(3 - rowTiles.size) { row.addView(android.view.View(this), lp(0, 1, 1f).apply { marginStart = dp(8) }) }
        box.addView(row, lp(MATCH, WRAP).apply { bottomMargin = dp(8) })
    }

    /** 점검 한 줄: 아이콘 · 이름 · 켜짐/꺼짐(꺼짐은 빨강) · › */
    private fun check(card: LinearLayout, icon: Int, name: String, ok: Boolean, value: String = getString(if (ok) R.string.cm_on else R.string.cm_off), go: () -> Unit) {
        val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, dp(10)); contentDescription = "$name $value"; setOnClickListener { go() } }
        r.addView(icon(icon, c(R.color.iconInk)).apply { background = round(c(R.color.soft), dp(11).toFloat()); setPadding(dp(8), dp(8), dp(8), dp(8)) }, lp(dp(36), dp(36)).apply { marginEnd = dp(12) })
        r.addView(text(name, 16f, c(R.color.ink), true), lp(0, WRAP, 1f))
        r.addView(text(value, 14f, c(if (ok) R.color.sub else R.color.brand), !ok).apply { maxLines = 1 }, lp(WRAP, WRAP).apply { marginEnd = dp(4) })
        r.addView(icon(R.drawable.ic5_caret_right, c(R.color.sub)), lp(dp(18), dp(18)))
        card.addView(r, lp(MATCH, WRAP))
    }

    // ---------- 3D 사무실 지도 ----------
    /** [chips] 방 위에 떠 있는 숫자(아이콘·값) 최대 3개 */
    private class Room(val key: String, val img: Int, val name: Int, val badge: String, val hot: Boolean, val chips: List<Pair<Int, String>> = emptyList())
    private var selected = "command"
    /** 한눈에 보기(방 여섯 개를 벌집처럼 한 화면에) / 방 넘겨 보기 */
    private var overview = false
    // 폰을 기울이면 방이 따라 기울어 보이게(시차): 가운데 방 그림·그림자·떠 있는 숫자가 서로 다른 깊이로 움직인다
    private var tiltX = 0f; private var tiltY = 0f; private var baseX = Float.NaN; private var baseY = Float.NaN
    private var onTilt: (() -> Unit)? = null
    private var touching = false
    private val sensors by lazy { getSystemService(android.hardware.SensorManager::class.java) }
    private val tiltListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            val x = (e.values[0] / 9.8f).coerceIn(-1f, 1f); val y = (e.values[1] / 9.8f).coerceIn(-1f, 1f)
            if (baseX.isNaN()) { baseX = x; baseY = y }
            // 처음 든 자세를 기준으로, 천천히 따라가게
            tiltX += ((x - baseX).coerceIn(-.45f, .45f) / .45f - tiltX) * 0.12f
            tiltY += ((y - baseY).coerceIn(-.45f, .45f) / .45f - tiltY) * 0.12f
            onTilt?.invoke()
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }
    private val floats = mutableListOf<android.animation.Animator>()

    override fun onPause() { super.onPause(); sensors?.unregisterListener(tiltListener); onTilt = null; floats.forEach { it.cancel() }; floats.clear() }

    private var cells = listOf<android.view.View>()
    private var strip: android.widget.HorizontalScrollView? = null
    private var chipBox: LinearLayout? = null
    private var panel: LinearLayout? = null
    private var rooms = listOf<Room>()
    private var fillPanel: (() -> Unit)? = null

    /**
     * 3D 사무실: 큰 방 그림(외부 생성 모델, 원본 docs/art/chongmu)을 옆으로 넘겨 본다. 가운데 방은 크게 정면으로, 양옆 방은 작게 돌아선 모습(원근)으로 보인다.
     * 방은 천천히 떠 있고 아래에 그림자가 깔리며, 누르는 동안 손가락 쪽으로 기울어진다. 일하는 중이면 JAI 얼굴이 지휘실에서 뛴다.
     */
    private fun map(list: List<Room>, working: Boolean) {
        floats.forEach { it.cancel() }; floats.clear(); rooms = list; onTilt = null
        if (overview) { honeycomb(list, working); return }
        val screen = resources.displayMetrics.widthPixels
        val cellW = (screen * 0.62f).toInt(); val side = (screen - cellW) / 2
        val row = Ui.hbox(this).apply { setPadding(side, 0, side, 0); clipChildren = false; clipToPadding = false }
        val sc = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = android.view.View.OVER_SCROLL_NEVER; clipChildren = false; clipToPadding = false; addView(row) }
        strip = sc
        cells = list.mapIndexed { i, room ->
            val cell = android.widget.FrameLayout(this).apply {
                clipChildren = false; clipToPadding = false
                contentDescription = getString(R.string.cm_map_cd, getString(room.name), room.badge)
                cameraDistance = resources.displayMetrics.density * 12000
                setOnClickListener { select(room.key, true) }
            }
            // 바닥 그림자
            cell.addView(android.view.View(this).apply { background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
                gradientRadius = cellW * 0.38f; colors = intArrayOf(0x99000000.toInt(), 0x00000000) } },
                android.widget.FrameLayout.LayoutParams((cellW * 0.8f).toInt(), dp(34), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(2) })
            // 일하는 중: 지휘실 뒤에서 빨간 빛이 숨 쉬듯 커졌다 작아진다
            if (room.key == "command" && working) {
                val glow = android.view.View(this).apply { background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL; gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
                    gradientRadius = cellW * 0.5f; colors = intArrayOf(0x66F2452E, 0x00F2452E) } }
                cell.addView(glow, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
                floats += android.animation.ObjectAnimator.ofPropertyValuesHolder(glow,
                    android.animation.PropertyValuesHolder.ofFloat("scaleX", .8f, 1.15f), android.animation.PropertyValuesHolder.ofFloat("scaleY", .8f, 1.15f),
                    android.animation.PropertyValuesHolder.ofFloat("alpha", .5f, 1f)).apply {
                    duration = 1100; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE; start() }
            }
            val img = android.widget.ImageView(this).apply { setImageResource(room.img); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                // 누르는 동안 손가락 쪽으로 기울어 입체로 보이게
                cameraDistance = resources.displayMetrics.density * 9000 }
            cell.addView(img, android.widget.FrameLayout.LayoutParams(MATCH, MATCH).apply { bottomMargin = dp(14) })
            cell.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_MOVE -> { touching = true
                        img.animate().rotationY(((e.x / v.width) - .5f) * 22f).rotationX((.5f - (e.y / v.height)) * 22f).setDuration(70).start() }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { touching = false; img.animate().rotationX(0f).rotationY(0f).setDuration(220).start() }
                }
                false
            }
            // 방 위에 떠 있는 숫자: 방보다 앞쪽 깊이에서 따로 흔들린다
            val spots = listOf(Gravity.TOP or Gravity.START, Gravity.TOP or Gravity.END, Gravity.BOTTOM or Gravity.END)
            room.chips.take(3).forEachIndexed { k, (ic, value) ->
                val chip = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(9), dp(5), dp(11), dp(5)); tag = "float"
                    background = round(0xE61B1D22.toInt(), dp(16).toFloat(), c(R.color.line), dp(1)); elevation = dp(6).toFloat() }
                chip.addView(icon(ic, c(R.color.brand)), lp(dp(16), dp(16)).apply { marginEnd = dp(5) })
                chip.addView(text(value, 14f, c(R.color.ink), true))
                cell.addView(chip, android.widget.FrameLayout.LayoutParams(WRAP, WRAP, spots[k]).apply {
                    topMargin = dp(if (k == 0) 26 else 6); bottomMargin = dp(46); marginStart = dp(2); marginEnd = dp(2) })
                floats += android.animation.ObjectAnimator.ofFloat(chip, "translationY", 0f, -dp(6).toFloat()).apply {
                    duration = 1500L + k * 260L; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE
                    interpolator = android.view.animation.AccelerateDecelerateInterpolator(); startDelay = k * 200L; start() }
            }
            floats += android.animation.ObjectAnimator.ofFloat(img, "translationY", 0f, -dp(8).toFloat()).apply {
                duration = 2100L + i * 190L; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE
                interpolator = android.view.animation.AccelerateDecelerateInterpolator(); startDelay = i * 140L; start() }
            if (room.key == "command" && working) {
                val face = DotFace(this)
                cell.addView(face, android.widget.FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
                floats += android.animation.ObjectAnimator.ofFloat(face, "translationY", 0f, -dp(9).toFloat()).apply {
                    duration = 420; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE; start() }
            }
            row.addView(cell, lp(cellW, (cellW * 0.98f).toInt()))
            cell
        }
        // 넘기는 동안: 가운데에서 멀수록 작게·돌아서게·흐리게(원근)
        val shape = {
            val mid = sc.scrollX + sc.width / 2f
            cells.forEach { c ->
                val d = ((c.left + c.width / 2f) - mid) / cellW.toFloat()   // 가운데 0, 옆방 ±1
                val k = kotlin.math.min(1f, kotlin.math.abs(d))
                c.rotationY = -d.coerceIn(-1.4f, 1.4f) * 42f
                c.scaleX = 1f - k * 0.34f; c.scaleY = 1f - k * 0.34f; c.alpha = 1f - k * 0.5f
                c.translationX = -d.coerceIn(-1.4f, 1.4f) * cellW * 0.30f   // 옆방을 안쪽으로 당겨 걸쳐 보이게
                c.translationZ = -k * 10f
            }
        }
        sc.setOnScrollChangeListener { _, _, _, _, _ -> shape() }
        // 손을 떼면 가장 가까운 방에 맞춘다
        sc.setOnTouchListener { _, e ->
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP || e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) sc.postDelayed({
                val mid = sc.scrollX + sc.width / 2f
                val i = cells.indices.minByOrNull { kotlin.math.abs(cells[it].left + cells[it].width / 2f - mid) } ?: 0
                select(rooms[i].key, true)
            }, 120)
            false
        }
        box.addView(sc, lp(MATCH, (cellW * 0.98f).toInt() + dp(8)).apply { topMargin = dp(8); marginStart = -dp(18); marginEnd = -dp(18) })
        // 방 이름 줄: 이름 + 숫자 배지(누르면 그 방으로)
        val chips = Ui.hbox(this); chipBox = chips
        box.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        sc.post { center(selected, false); shape() }
        // 폰 기울기: 가운데 방은 기울고, 그림자는 반대로, 떠 있는 숫자는 더 크게 움직인다(깊이 차)
        onTilt = {
            val i = rooms.indexOfFirst { it.key == selected }
            (cells.getOrNull(i) as? android.view.ViewGroup)?.let { cell ->
                for (k in 0 until cell.childCount) { val v = cell.getChildAt(k)
                    when {
                        v is android.widget.ImageView && v !is DotFace -> if (!touching) { v.rotationY = tiltX * 12f; v.rotationX = tiltY * 9f }
                        v.tag == "float" -> v.translationX = -tiltX * dp(12)
                        k == 0 -> v.translationX = tiltX * dp(10)
                    }
                }
            }
        }
    }

    /**
     * 한눈에 보기: 방 여섯 개를 벌집처럼(위 3개, 아래 3개를 반 칸 어긋나게) 한 화면에 놓는다. 방마다 이름과 숫자, 누르면 그 방으로 들어간다.
     */
    private fun honeycomb(list: List<Room>, working: Boolean) {
        val screen = resources.displayMetrics.widthPixels
        val perRow = (list.size + 1) / 2
        val w = ((screen - dp(36)) / (perRow + .5f)).toInt()
        val wrap = android.widget.FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        cells = list.mapIndexed { i, room ->
            val r = i / perRow; val col = i % perRow
            val cell = android.widget.FrameLayout(this).apply {
                clipChildren = false
                contentDescription = getString(R.string.cm_map_cd, getString(room.name), room.badge)
                cameraDistance = resources.displayMetrics.density * 9000
                setOnClickListener { overview = false; selected = room.key; draw() }
                alpha = 0f; scaleX = .7f; scaleY = .7f
                animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(i * 60L).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
            }
            cell.addView(android.view.View(this).apply { background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
                gradientRadius = w * 0.36f; colors = intArrayOf(0x99000000.toInt(), 0x00000000) } },
                android.widget.FrameLayout.LayoutParams((w * 0.8f).toInt(), dp(22), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(20) })
            val img = android.widget.ImageView(this).apply { setImageResource(room.img); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }
            cell.addView(img, android.widget.FrameLayout.LayoutParams(MATCH, w))
            floats += android.animation.ObjectAnimator.ofFloat(img, "translationY", 0f, -dp(5).toFloat()).apply {
                duration = 1900L + i * 170L; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE
                interpolator = android.view.animation.AccelerateDecelerateInterpolator(); startDelay = i * 120L; start() }
            if (room.key == "command" && working) {
                val face = DotFace(this); cell.addView(face, android.widget.FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.START))
                floats += android.animation.ObjectAnimator.ofFloat(face, "translationY", 0f, -dp(7).toFloat()).apply {
                    duration = 420; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE; start() }
            }
            if (room.badge.isNotEmpty()) cell.addView(text(room.badge, 13f, if (room.hot) 0xFFFFFFFF.toInt() else c(R.color.ink), true).apply {
                background = round(c(if (room.hot) R.color.brand else R.color.soft), dp(14).toFloat()); setPadding(dp(9), dp(3), dp(9), dp(3)); gravity = Gravity.CENTER; minWidth = dp(28); elevation = dp(4).toFloat()
            }, android.widget.FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END))
            cell.addView(text(getString(room.name), 13f, c(if (room.key == selected) R.color.ink else R.color.sub), room.key == selected).apply { gravity = Gravity.CENTER; maxLines = 1 },
                android.widget.FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
            wrap.addView(cell, android.widget.FrameLayout.LayoutParams(w, w + dp(22)).apply {
                leftMargin = (col * (w + dp(6)) + (if (r == 1) w / 2 + dp(3) else 0)); topMargin = r * (w + dp(34)) })
            cell
        }
        box.addView(wrap, lp(MATCH, 2 * (w + dp(22)) + dp(24)).apply { topMargin = dp(16) })
        strip = null
        chipBox = Ui.hbox(this).also { box.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(it) }, lp(MATCH, WRAP).apply { topMargin = dp(6) }) }
        onTilt = { cells.forEach { c -> ((c as android.view.ViewGroup).getChildAt(1)).apply { rotationY = tiltX * 14f; rotationX = tiltY * 10f } } }
    }

    private fun center(key: String, smooth: Boolean) {
        val sc = strip ?: return; val c = cells.getOrNull(rooms.indexOfFirst { it.key == key }) ?: return
        val x = (c.left + c.width / 2 - sc.width / 2).coerceAtLeast(0)
        if (smooth) sc.smoothScrollTo(x, 0) else sc.scrollTo(x, 0)
    }

    /** 방 고르기: 지도는 그 방으로 넘기고, 이름 줄과 아래 관리 칸만 다시 그린다 */
    private fun select(key: String, smooth: Boolean) {
        val changed = selected != key; selected = key
        center(key, smooth); paintChips()
        if (changed) fillPanel?.invoke()
    }

    private fun paintChips() {
        val chips = chipBox ?: return; chips.removeAllViews()
        rooms.forEach { room ->
            val on = room.key == selected
            val chip = Ui.hbox(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(13), dp(8), dp(9), dp(8))
                background = round(c(if (on) R.color.brand else R.color.card), dp(20).toFloat())
                contentDescription = getString(R.string.cm_map_cd, getString(room.name), room.badge)
                setOnClickListener { select(room.key, true) }
            }
            chip.addView(text(getString(room.name), 14f, if (on) 0xFFFFFFFF.toInt() else c(R.color.ink), on))
            if (room.badge.isNotEmpty()) chip.addView(text(room.badge, 12f, if (on) c(R.color.brand) else if (room.hot) 0xFFFFFFFF.toInt() else c(R.color.sub), true).apply {
                background = round(if (on) 0xFFFFFFFF.toInt() else c(if (room.hot) R.color.brand else R.color.soft), dp(11).toFloat())
                setPadding(dp(7), dp(1), dp(7), dp(1)); gravity = Gravity.CENTER; minWidth = dp(22) }, lp(WRAP, WRAP).apply { marginStart = dp(7) })
            chips.addView(chip, lp(WRAP, WRAP).apply { marginEnd = dp(8) })
        }
    }

    private fun draw() {
        box.removeAllViews()
        val b = Chongmu.board(this)
        val working = WorkNotice.step.isNotBlank()
        // 점검 값(지도 배지와 점검실이 같이 쓴다)
        val ck = Chongmu.checks(this)
        val aiOk = ck.aiOk; val notifOk = ck.notif; val showOnTime = ck.onTime != null; val onTime = ck.onTime ?: true
        val smsOk = ck.sms; val listenOk = ck.listen; val off = ck.off

        // 머리: 얼굴 + 이름 + 일하는 중/쉬는 중
        val head = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(DotFace(this), lp(dp(44), dp(44)).apply { marginEnd = dp(12) })
        head.addView(text(getString(R.string.cm_title), 26f, c(R.color.ink), true), lp(0, WRAP, 1f))
        head.addView(text(getString(if (working) R.string.cm_working else R.string.cm_idle), 13f, if (working) 0xFFFFFFFF.toInt() else c(R.color.sub), true).apply {
            background = round(c(if (working) R.color.brand else R.color.card), dp(20).toFloat()); setPadding(dp(12), dp(6), dp(12), dp(6)) })
        // 한눈에 보기 ↔ 방 넘겨 보기
        head.addView(iconBtn(if (overview) R.drawable.ic5_arrows_out_simple else R.drawable.ic5_squares_four, getString(if (overview) R.string.cm_view_room else R.string.cm_view_all),
            c(if (overview) R.color.brand else R.color.card), if (overview) 0xFFFFFFFF.toInt() else c(R.color.ink)) { overview = !overview; draw() }, lp(dp(40), dp(40)).apply { marginStart = dp(8) })
        box.addView(head)

        fun n(v: Int) = v.toString()
        val planN = b.tasks + b.schedules + b.routines + b.goals
        val archN = b.memories + b.meetings + b.attachments
        map(listOf(
            Room("command", R.drawable.cm_room_command, R.string.cm_room_command, if (working) "●" else "", working),
            Room("plan", R.drawable.cm_room_plan, R.string.cm_room_plan, n(planN), b.tasks > 0,
                listOf(R.drawable.ic5_list_checks to n(b.tasks), R.drawable.ic5_alarm to n(b.schedules + b.routines), R.drawable.ic5_flag to n(b.goals))),
            Room("shop", R.drawable.cm_room_shop, R.string.cm_room_shop, n(b.watches + b.receipts), false,
                listOf(R.drawable.ic5_bell to n(b.watches), R.drawable.ic5_file_text to n(b.receipts))),
            Room("link", R.drawable.cm_room_link, R.string.cm_room_link, n(b.connected), !aiOk,
                listOf(R.drawable.ic5_link to n(b.connected), R.drawable.ic5_robot to (if (aiOk) "✓" else "!"), R.drawable.ic5_globe to n(b.pcs))),
            Room("lounge", R.drawable.cm_room_lounge, R.string.cm_room_lounge, if (b.unread > 0) n(b.unread) else n(b.friends), b.unread > 0,
                listOf(R.drawable.ic5_users to n(b.friends), R.drawable.ic5_chat_text to n(Chongmu.memos(this).size))),
            Room("archive", R.drawable.cm_room_archive, R.string.cm_room_archive, n(archN), false,
                listOf(R.drawable.ic5_brain to n(b.memories), R.drawable.ic5_microphone to n(b.meetings), R.drawable.ic5_plus_bold to n(b.attachments))),
            Room("check", R.drawable.cm_room_check, R.string.cm_room_check, if (off > 0) n(off) else "✓", off > 0,
                listOf(R.drawable.ic5_shield_check to (if (off > 0) "$off" else "✓"))),
        ), working)

        paintChips()
        // 아래 칸: 고른 방의 관리 칸(방을 바꾸면 이 칸만 다시 그린다)
        val host = box; val p = Ui.vbox(this); panel = p; host.addView(p, lp(MATCH, WRAP))
        fillPanel = { p.removeAllViews(); box = p; try { roomPanel(b, working, aiOk, notifOk, showOnTime, onTime, smsOk, listenOk) } finally { box = host }
            p.alpha = 0f; p.translationY = dp(14).toFloat(); p.animate().alpha(1f).translationY(0f).setDuration(200).start() }
        fillPanel?.invoke()
    }

    private fun roomPanel(b: Chongmu.Board, working: Boolean, aiOk: Boolean, notifOk: Boolean, showOnTime: Boolean, onTime: Boolean, smsOk: Boolean, listenOk: Boolean) {
        fun n(v: Int) = v.toString()
        when (selected) {
            "plan" -> { section(R.string.cm_room_plan); tiles(listOf(
                Tile(R.drawable.ic5_list_checks, getString(R.string.cm_t_tasks), n(b.tasks), b.tasks > 0) { sheet("tasks") },
                Tile(R.drawable.ic5_alarm, getString(R.string.cm_t_schedules), n(b.schedules + b.routines), b.schedules + b.routines > 0) { sheet("schedules") },
                Tile(R.drawable.ic5_flag, getString(R.string.cm_t_goals), n(b.goals), b.goals > 0) { ask(getString(R.string.cm_ask_goals)) },
                Tile(R.drawable.ic5_calendar_check, getString(R.string.m_tab_booking), getString(if (b.bookingOn) R.string.cm_on else R.string.cm_off), b.bookingOn) { open(ShopActivity::class.java) },
            )) }
            "shop" -> {
                section(R.string.cm_room_shop)
                // 바로 찾기: 물건 이름을 적으면 여러 쇼핑몰 최저가를 찾는다
                val find = card(); val input = field(R.string.cm_shop_hint)
                val line = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
                line.addView(input, lp(0, WRAP, 1f))
                val go = { input.text.toString().trim().takeIf { it.isNotEmpty() }?.let { ask(getString(R.string.cm_ask_lowest, it)) }; Unit }
                input.setOnEditorActionListener { _, _, _ -> go(); true }
                line.addView(iconBtn(R.drawable.ic5_arrow_up_bold, getString(R.string.cm_t_lowest), c(R.color.brand), 0xFFFFFFFF.toInt()) { go() }, lp(dp(44), dp(44)))
                find.addView(line, lp(MATCH, WRAP)); box.addView(find, lp(MATCH, WRAP).apply { bottomMargin = dp(10) })
                tiles(listOf(
                    Tile(R.drawable.ic5_bell, getString(R.string.cm_t_price), n(b.watches), b.watches > 0) { ask(getString(R.string.cm_ask_price)) },
                    Tile(R.drawable.ic5_tray, getString(R.string.cm_t_orders), "›", false) { ask(getString(R.string.cm_ask_orders)) },
                    Tile(R.drawable.ic5_arrow_clockwise, getString(R.string.cm_t_reorder), "›", false) { ask(getString(R.string.cm_ask_reorder)) },
                    Tile(R.drawable.ic5_file_text, getString(R.string.cm_t_receipts), n(b.receipts), b.receipts > 0) { ask(getString(R.string.cm_ask_receipts)) },
                    Tile(R.drawable.ic5_info, getString(R.string.cm_t_spent), if (b.spentMonth > 0) java.text.NumberFormat.getIntegerInstance().format(b.spentMonth) else "0", b.spentMonth > 0) { ask(getString(R.string.cm_ask_spent)) },
                    Tile(R.drawable.ic5_link, getString(R.string.cm_t_malls), n(b.connected), b.connected > 0) { sheet("connections") },
                )) }
            "link" -> { section(R.string.cm_room_link); tiles(listOf(
                Tile(R.drawable.ic5_link, getString(R.string.cm_t_connected), n(b.connected), b.connected > 0) { sheet("connections") },
                Tile(R.drawable.ic5_robot, getString(R.string.cm_c_ai), if (aiOk) "✓" else "!", aiOk) { open(AiModelActivity::class.java) },
                Tile(R.drawable.ic5_globe, getString(R.string.pc_title), n(b.pcs), b.pcs > 0) { open(com.kekestudio.kimchi.pc.PcLinkActivity::class.java) },
                Tile(R.drawable.ic5_phone, getString(R.string.l_my_tel), if (AiTel.configured(this)) "✓" else "›", AiTel.configured(this)) { open(AiTelActivity::class.java) },
            )) }
            "lounge" -> { section(R.string.cm_room_lounge); tiles(listOf(
                Tile(R.drawable.ic5_users, getString(R.string.cm_t_friends), if (b.unread > 0) "${b.friends}·${b.unread}" else n(b.friends), b.unread > 0) { com.kekestudio.kimchi.friends.FriendsActivity.open(this) },
                Tile(R.drawable.ic5_heart, getString(R.string.m_menu_taste).removePrefix("💛").trim(), "›", false) { open(TasteActivity::class.java) },
                Tile(R.drawable.ic5_flag, getString(R.string.m_menu_foreign), "›", false) { open(ForeignActivity::class.java) },
            )); memoBoard() }
            "archive" -> { section(R.string.cm_room_archive); tiles(listOf(
                Tile(R.drawable.ic5_brain, getString(R.string.cm_t_memory), n(b.memories), b.memories > 0) { sheet("memory") },
                Tile(R.drawable.ic5_microphone, getString(R.string.cm_t_meetings), n(b.meetings), b.meetings > 0) { open(com.kekestudio.kimchi.meeting.MeetingActivity::class.java) },
                Tile(R.drawable.ic5_plus_bold, getString(R.string.cm_t_attach), n(b.attachments), b.attachments > 0) { sheet("phone") },
                Tile(R.drawable.ic5_tray, getString(R.string.m_tab_archive), "›", false) { open(ArchiveActivity::class.java) },
                Tile(R.drawable.ic5_compass, getString(R.string.m_tab_dolist), "›", false) { open(DoListActivity::class.java) },
            )) }
            "check" -> {
                section(R.string.cm_room_check)
                val chk = card()
                check(chk, R.drawable.ic5_robot, getString(R.string.cm_c_ai), aiOk, if (aiOk) AiProviders.label(this) else getString(R.string.cm_need)) { open(AiModelActivity::class.java) }
                check(chk, R.drawable.ic5_bell, getString(R.string.cm_c_notif), notifOk) {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)) } }
                if (showOnTime) check(chk, R.drawable.ic5_alarm, getString(R.string.cm_c_ontime), onTime) {
                    if (!Reliable.batteryOk(this)) runCatching { startActivity(Reliable.batteryIntent(this)) }
                    else if (!Reliable.exactOk(this)) Reliable.exactIntent(this)?.let { runCatching { startActivity(it) } }
                    else toast(getString(R.string.cm_on)) }
                check(chk, R.drawable.ic5_chat_text, getString(R.string.cm_c_sms), smsOk) {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))) } }
                check(chk, R.drawable.ic5_eye, getString(R.string.cm_c_listen), listenOk) {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } }
                val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrDefault("").orEmpty()
                check(chk, R.drawable.ic5_info, getString(R.string.cm_c_version), true, ver) { open(MyActivity::class.java) }
                box.addView(chk, lp(MATCH, WRAP))
            }
            else -> commandRoom(working)
        }
    }

    /** 지휘실: 바로 맡기기 · 지금 하는 일 · 내 상태 한 줄 */
    private fun commandRoom(working: Boolean) {
        section(R.string.cm_room_command)
        val cmd = card()
        val input = field(R.string.cm_ask_hint)
        val line = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(input, lp(0, WRAP, 1f))
        val send = { input.text.toString().trim().takeIf { it.isNotEmpty() }?.let { ask(it) }; Unit }
        input.setOnEditorActionListener { _, _, _ -> send(); true }
        line.addView(iconBtn(R.drawable.ic5_arrow_up_bold, getString(R.string.cm_send), c(R.color.brand), 0xFFFFFFFF.toInt()) { send() }, lp(dp(44), dp(44)))
        cmd.addView(line, lp(MATCH, WRAP))
        if (working) {
            val now = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(8)) }
            now.addView(icon(R.drawable.ic5_rocket_launch, c(R.color.brand)), lp(dp(20), dp(20)).apply { marginEnd = dp(8) })
            now.addView(text(WorkNotice.step, 14f, c(R.color.ink)).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, WRAP, 1f))
            now.addView(pill(getString(R.string.cm_stop), c(R.color.soft), c(R.color.ink)) { Agent.stopRunning(); WorkNotice.done(this); toast(getString(R.string.cm_stopped)); draw() })
            cmd.addView(now, lp(MATCH, WRAP))
        }
        box.addView(cmd, lp(MATCH, WRAP))
        val presets = listOf(R.string.cm_st_focus, R.string.cm_st_meeting, R.string.cm_st_moving, R.string.cm_st_rest).map { getString(it) }
        val st = Chongmu.status(this)
        val chips = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = Ui.hbox(this)
        (presets + listOfNotNull(st.takeIf { it.isNotEmpty() && it !in presets })).forEach { s ->
            val on = s == st
            chipRow.addView(text(s, 14f, if (on) 0xFFFFFFFF.toInt() else c(R.color.ink), on).apply {
                background = round(c(if (on) R.color.brand else R.color.card), dp(20).toFloat()); setPadding(dp(14), dp(8), dp(14), dp(8))
                contentDescription = getString(R.string.cm_status_cd, s)
                setOnClickListener { Chongmu.setStatus(this@ChongmuActivity, if (on) "" else s); draw() }
            }, lp(WRAP, WRAP).apply { marginEnd = dp(8) })
        }
        chipRow.addView(iconBtn(R.drawable.ic5_plus_bold, getString(R.string.cm_status_write)) { writeStatus() }, lp(dp(40), dp(40)))
        chips.addView(chipRow)
        box.addView(chips, lp(MATCH, WRAP).apply { topMargin = dp(10) })
    }

    /** 메모판: 붙이기 · 맡기기 · 할 일로 · 지우기 */
    private fun memoBoard() {
        section(R.string.cm_sec_memo)
        val memo = card()
        val mIn = field(R.string.cm_memo_hint)
        val mLine = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL }
        mLine.addView(mIn, lp(0, WRAP, 1f))
        val put = { val t = mIn.text.toString(); if (t.isNotBlank()) { if (!Chongmu.addMemo(this, t)) toast(getString(R.string.cm_memo_dup)); draw() }; Unit }
        mIn.imeOptions = EditorInfo.IME_ACTION_DONE; mIn.setOnEditorActionListener { _, _, _ -> put(); true }
        mLine.addView(iconBtn(R.drawable.ic5_plus_bold, getString(R.string.cm_memo_add), c(R.color.soft)) { put() }, lp(dp(44), dp(44)))
        memo.addView(mLine, lp(MATCH, WRAP))
        Chongmu.memos(this).forEach { m ->
            val r = Ui.hbox(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
            r.addView(text(m.text, 15f, c(R.color.ink)), lp(0, WRAP, 1f).apply { marginEnd = dp(6) })
            r.addView(iconBtn(R.drawable.ic5_arrow_up_bold, getString(R.string.cm_memo_ask, m.text), c(R.color.soft), pad = 9) { ask(m.text) }, lp(dp(38), dp(38)).apply { marginEnd = dp(6) })
            r.addView(iconBtn(R.drawable.ic5_list_checks, getString(R.string.cm_memo_task, m.text), c(R.color.soft), pad = 9) {
                Store(this).addTask(m.text); Chongmu.removeMemo(this, m.id); toast(getString(R.string.cm_memo_tasked)); draw() }, lp(dp(38), dp(38)).apply { marginEnd = dp(6) })
            r.addView(iconBtn(R.drawable.ic5_x, getString(R.string.cm_memo_del, m.text), c(R.color.soft), pad = 9) { Chongmu.removeMemo(this, m.id); draw() }, lp(dp(38), dp(38)))
            memo.addView(r, lp(MATCH, WRAP))
        }
        box.addView(memo, lp(MATCH, WRAP))
    }

    private fun writeStatus() {
        val e = EditText(this).apply { setText(Chongmu.status(this@ChongmuActivity)); hint = getString(R.string.cm_status_hint); setSingleLine(); filters = arrayOf(android.text.InputFilter.LengthFilter(60)) }
        val wrap = android.widget.FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle(getString(R.string.cm_status_write)).setView(wrap)
            .setPositiveButton(getString(R.string.m_ok)) { _, _ -> Chongmu.setStatus(this, e.text.toString()); draw() }
            .setNeutralButton(getString(R.string.cm_status_clear)) { _, _ -> Chongmu.setStatus(this, ""); draw() }
            .setNegativeButton(getString(R.string.m_cancel), null).show()
    }

    companion object {
        /** 대화 화면에 넘기는 값: tasks | schedules | connections | memory | phone */
        const val EXTRA_SHEET = "chongmu_sheet"
    }
}
