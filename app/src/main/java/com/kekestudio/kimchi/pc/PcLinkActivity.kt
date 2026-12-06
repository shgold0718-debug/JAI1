package com.kekestudio.kimchi.pc

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.kekestudio.kimchi.R
import com.kekestudio.kimchi.Ui
import com.kekestudio.kimchi.Ui.MATCH
import com.kekestudio.kimchi.Ui.WRAP
import com.kekestudio.kimchi.Ui.c
import com.kekestudio.kimchi.Ui.dp
import com.kekestudio.kimchi.Ui.lp
import com.kekestudio.kimchi.Ui.pill
import com.kekestudio.kimchi.Ui.round
import com.kekestudio.kimchi.Ui.text
import com.kekestudio.kimchi.tr

/**
 * PC에서 쓰기: PC 화면(gimchi.app/pc)의 QR 을 찍어 짝짓고, 짝지은 PC 목록을 보고 끊는다.
 * 폰 기본 카메라로 QR 을 찍어 들어온 링크(kimchidot://pc?c=…&p=…)도 여기서 받는다. 어느 쪽이든 "연결"을 눌러야 짝이 된다.
 */
class PcLinkActivity : AppCompatActivity() {
    private val main = Handler(Looper.getMainLooper())
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var scanning = false
    private var busy = false
    private val scanner by lazy { BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        draw(); fromLink(intent)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); fromLink(intent) }
    override fun onResume() {
        super.onResume(); PcLink.onChange = { main.post { if (!scanning && !isDestroyed) draw() } }
        // QR 링크로 바로 이 화면에 들어오면 대화 화면을 거치지 않아 중계 연결이 없다 → PC 가 "폰을 기다리는 중"에 머문다(2026-11-26 실기)
        if (PcLink.list(this).isNotEmpty()) runCatching { com.kekestudio.kimchi.friends.RtcSignal.keepOpen(applicationContext, true) }
    }
    override fun onPause() { PcLink.onChange = null; if (scanning) stopScan(); super.onPause() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (scanning) stopScan() else super.onBackPressed() }

    private fun fromLink(i: Intent?) {
        val raw = i?.dataString ?: return
        i.data = null
        // 링크(문자·카톡·웹 페이지)로 들어온 것은 짝짓지 않는다: 남이 만든 연결 주소를 눌러 "연결"만 누르면 그 사람 PC 가 내 폰에 붙었다(2026-11-27 보안 점검).
        // 짝짓기는 이 화면의 [QR 찍기]로 내 눈앞의 PC 화면을 찍을 때만 한다
        if (!raw.contains('?')) return   // 값 없이 화면만 연 것(홈페이지의 "JAI에서 열기")
        if (PcLink.parse(raw) == null) Toast.makeText(this, tr(R.string.pc_bad_qr), Toast.LENGTH_LONG).show()
        else AlertDialog.Builder(this).setTitle(tr(R.string.pc_link_block_title)).setMessage(tr(R.string.pc_link_block_msg))
            .setPositiveButton(tr(R.string.pc_scan)) { _, _ -> startScan() }.setNegativeButton(tr(R.string.pc_cancel), null).show()
    }

    // ---------- 목록 ----------
    private fun draw() {
        val box = Ui.vbox(this).apply { setPadding(dp(20), dp(16), dp(20), dp(40)); setBackgroundColor(c(R.color.bg)) }
        fun gap(top: Int = 12) = lp(MATCH, WRAP).apply { topMargin = dp(top) }
        val top = Ui.hbox(this)
        top.addView(Ui.run { iconBtn(R.drawable.ic5_arrow_left, tr(R.string.s_back)) { finish() } }, lp(dp(44), dp(44)).apply { marginEnd = dp(10) })
        top.addView(text(tr(R.string.pc_title), 22f, c(R.color.ink), true), lp(0, WRAP, 1f))
        box.addView(top)
        box.addView(text(tr(R.string.pc_lead), 15f, c(R.color.sub)), gap(16))
        box.addView(pill(tr(R.string.pc_scan), c(R.color.brand), 0xFFFFFFFF.toInt()) { startScan() }.apply { contentDescription = "pc_scan" }, gap(18))

        box.addView(text(tr(R.string.pc_list), 14f, c(R.color.sub), true), gap(28))
        val pcs = PcLink.list(this)
        if (pcs.isEmpty()) box.addView(text(tr(R.string.pc_none), 15f, c(R.color.sub)), gap())
        val fmt = com.kekestudio.kimchi.friends.FriendUi.dateFmt(this, "M월 d일", "MMMd")
        pcs.forEach { pc ->
            val row = Ui.hbox(this).apply { background = round(c(R.color.card), dp(16).toFloat(), c(R.color.line), dp(1)); setPadding(dp(16), dp(14), dp(12), dp(14)) }
            val col = Ui.vbox(this)
            col.addView(text(pc.name, 16f, c(R.color.ink), true))
            col.addView(text(tr(R.string.pc_item_sub, fmt.format(java.util.Date(pc.at)), PcLink.safetyCode(this, pc.id)), 13f, c(R.color.sub)))
            row.addView(col, lp(0, WRAP, 1f))
            row.addView(pill(tr(R.string.pc_unlink), c(R.color.bg), c(R.color.brand)) {
                AlertDialog.Builder(this).setMessage(tr(R.string.pc_unlink_ask, pc.name))
                    .setPositiveButton(tr(R.string.pc_unlink)) { _, _ -> Thread { PcLink.unlink(applicationContext, pc.id) }.start() }
                    .setNegativeButton(tr(R.string.pc_cancel), null).show()
            })
            box.addView(row, gap())
            // 이 PC 에서 전화·문자 다루기(기본 꺼짐). 켜면 그 PC 에서 문자를 읽고 바로 보내고, AI 전화를 걸 수 있다
            val on = PcComms.allowed(this, pc.id)
            val sw = Ui.hbox(this).apply { background = round(c(R.color.card), dp(16).toFloat(), if (on) c(R.color.brand) else c(R.color.line), dp(1)); setPadding(dp(16), dp(12), dp(12), dp(12))
                contentDescription = tr(R.string.pcc_switch) + " " + pc.name }
            sw.addView(text(tr(R.string.pcc_switch), 15f, c(R.color.ink), true), lp(0, WRAP, 1f))
            sw.addView(pill(tr(if (on) R.string.pcc_on else R.string.pcc_off), c(if (on) R.color.brand else R.color.bg), if (on) 0xFFFFFFFF.toInt() else c(R.color.sub)) {
                if (on) { PcComms.setAllowed(this, pc.id, false); draw() }
                else AlertDialog.Builder(this).setTitle(tr(R.string.pcc_switch)).setMessage(tr(R.string.pcc_ask, pc.name))
                    .setPositiveButton(tr(R.string.pcc_allow)) { _, _ -> PcComms.setAllowed(this, pc.id, true); draw()
                        // 내 번호로 바로 걸기·통화 기록(직접 설치판): 아직 안 받은 권한을 같이 묻는다
                        PcComms.missingCallPerms(this).takeIf { it.isNotEmpty() }?.let { requestPermissions(it, 72) } }
                    .setNegativeButton(tr(R.string.pc_cancel), null).show()
            })
            box.addView(sw, gap(6))
        }
        box.addView(text(tr(R.string.pc_note), 13f, c(R.color.sub)), gap(24))
        setContentView(ScrollView(this).apply { setBackgroundColor(c(R.color.bg)); addView(box) })
    }

    // ---------- 짝 맺기 ----------
    private var dialog: AlertDialog? = null
    private fun confirm(code: String, pcId: String) {
        if (busy) return
        dialog?.dismiss()
        dialog = AlertDialog.Builder(this).setTitle(tr(R.string.pc_confirm_title)).setMessage(tr(R.string.pc_confirm_msg))
            .setPositiveButton(tr(R.string.pc_connect)) { _, _ -> link(code, pcId) }
            .setNegativeButton(tr(R.string.pc_cancel), null).show()
    }
    private fun link(code: String, pcId: String) {
        busy = true
        Toast.makeText(this, tr(R.string.pc_linking), Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread {
            val r = runCatching { PcLink.link(app, code, pcId) }
            main.post {
                busy = false
                if (isDestroyed) return@post
                r.onSuccess {
                    Toast.makeText(this, tr(R.string.pc_linked, PcLink.safetyCode(this, it.id)), Toast.LENGTH_LONG).show()
                    // 연결되면 바로 대화 화면으로: PC 에서 보낸 부탁이 그 대화에서 실행되고 진행이 보인다
                    startActivity(com.kekestudio.kimchi.Trusted.main(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)); finish()
                }
                    .onFailure { Toast.makeText(this, tr(R.string.pc_fail, it.message.orEmpty().take(80)), Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    // ---------- QR 찍기(카메라 미리보기를 0.35초마다 읽는다) ----------
    private fun startScan() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.CAMERA), 71); return }
        scanning = true
        val frame = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        val tv = TextureView(this)
        val w = resources.displayMetrics.widthPixels
        frame.addView(tv, FrameLayout.LayoutParams(w, w * 16 / 9, Gravity.CENTER))
        frame.addView(text(tr(R.string.pc_scan_hint), 16f, 0xFFFFFFFF.toInt(), true).apply { gravity = Gravity.CENTER; setShadowLayer(8f, 0f, 0f, 0xFF000000.toInt()) },
            FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP).apply { topMargin = dp(72); marginStart = dp(24); marginEnd = dp(24) })
        frame.addView(pill(tr(R.string.pc_close), 0xCC1B1D22.toInt(), 0xFFFFFFFF.toInt()) { stopScan() },
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(48) })
        setContentView(frame)
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { openCamera(tv) }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { closeCamera(); return true }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
    }
    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        if (code != 71) return
        if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) startScan() else Toast.makeText(this, tr(R.string.pc_need_camera), Toast.LENGTH_LONG).show()
    }
    private fun openCamera(tv: TextureView) {
        runCatching {
            val cm = getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: cm.cameraIdList.first()
            val sizes = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            val size = sizes.filter { it.width * 9 == it.height * 16 && it.width in 960..1920 }.minByOrNull { it.width } ?: sizes.firstOrNull { it.width <= 1920 }
            val st = tv.surfaceTexture ?: return
            if (size != null) st.setDefaultBufferSize(size.width, size.height)
            val surface = Surface(st)
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    camera = cam
                    runCatching {
                        val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(surface); set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) }
                        @Suppress("DEPRECATION")
                        cam.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) { session = s; runCatching { s.setRepeatingRequest(req.build(), null, main) }; main.postDelayed({ read(tv) }, 500) }
                            override fun onConfigureFailed(s: CameraCaptureSession) {}
                        }, main)
                    }
                }
                override fun onDisconnected(cam: CameraDevice) { cam.close(); camera = null }
                override fun onError(cam: CameraDevice, error: Int) { cam.close(); camera = null }
            }, main)
        }.onFailure { stopScan() }
    }
    private fun read(tv: TextureView) {
        if (!scanning || isDestroyed) return
        val bmp = runCatching { tv.getBitmap(720, 1280) }.getOrNull()
        if (bmp == null) { main.postDelayed({ read(tv) }, 350); return }
        scanner.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { codes ->
                val hit = codes.mapNotNull { it.rawValue }.firstNotNullOfOrNull { PcLink.parse(it) }
                if (hit != null && scanning) { stopScan(); confirm(hit.first, hit.second) }
            }
            .addOnCompleteListener { bmp.recycle(); if (scanning) main.postDelayed({ read(tv) }, 350) }
    }
    private fun closeCamera() { runCatching { session?.close() }; runCatching { camera?.close() }; session = null; camera = null }
    private fun stopScan() { scanning = false; closeCamera(); if (!isDestroyed) draw() }
    override fun onDestroy() { scanning = false; closeCamera(); super.onDestroy() }
}
