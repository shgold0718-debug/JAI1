package com.kekestudio.kimchi.phone

import android.content.Context
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import org.json.JSONArray

/** 도구와 📱 폰 시트가 같이 쓰는 일: 고르기·찍기·편집. 백그라운드 스레드에서 부른다 */
object PhoneActions {

    /** 마지막 고르기·찍기가 어떻게 끝났는가: 실패했을 때 "왜"를 알려 주려고(2026-11-30 사용자 의견) */
    enum class Pick { OK, CANCELLED, NO_SCREEN, UNREADABLE }
    @Volatile var lastPick = Pick.OK; private set

    /** 사용자에게 보여 줄 한 줄(성공이면 null) */
    fun pickNote(ctx: Context): String? = when (lastPick) {
        Pick.OK -> null
        Pick.CANCELLED -> ctx.getString(com.kekestudio.kimchi.R.string.p_pick_cancelled)
        Pick.NO_SCREEN -> ctx.getString(com.kekestudio.kimchi.R.string.p_pick_no_screen)
        Pick.UNREADABLE -> ctx.getString(com.kekestudio.kimchi.R.string.p_pick_unreadable)
    }
    /** 도구가 모델에게 돌려줄 이유(한국어 고정) */
    fun pickReason(): String = when (lastPick) {
        Pick.OK -> ""
        Pick.CANCELLED -> "사용자가 선택창에서 아무것도 고르지 않고 닫았음(선택 취소). 권한 문제가 아님"
        Pick.NO_SCREEN -> "JAI 화면이 앞에 없어 선택창을 띄우지 못했음. 앱을 연 채로 다시 부탁해 달라고 알릴 것. 권한 문제가 아님"
        Pick.UNREADABLE -> "고르긴 했지만 파일을 읽지 못했음(첨부 실패). 다른 사진으로 다시 골라 달라고 알릴 것"
    }

    /** 사진·영상 고르기(Photo Picker, 권한 없음) → 첨부. [byUser] 사용자가 화면에서 직접 누른 것 */
    fun pickMedia(ctx: Context, kind: String = "all", max: Int = 5, byUser: Boolean = false): List<Att> {
        if (PhoneHub.activity == null) { lastPick = Pick.NO_SCREEN; return emptyList() }
        val type = when (kind) {
            "images" -> ActivityResultContracts.PickVisualMedia.ImageOnly
            "videos" -> ActivityResultContracts.PickVisualMedia.VideoOnly
            else -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
        }
        val req = PickVisualMediaRequest.Builder().setMediaType(type).build()
        val uris: List<Uri> = if (max <= 1) listOfNotNull(PhoneHub.await(ActivityResultContracts.PickVisualMedia(), req))
        else PhoneHub.await(ActivityResultContracts.PickMultipleVisualMedia(maxOf(2, minOf(max, 10))), req).orEmpty()
        return attach(ctx, uris, byUser)
    }

    /** 아무 파일 고르기(시스템 파일 창: 다운로드·문서·드라이브) → 첨부 */
    fun pickFile(ctx: Context, mime: String = "*/*", byUser: Boolean = false): List<Att> {
        if (PhoneHub.activity == null) { lastPick = Pick.NO_SCREEN; return emptyList() }
        val uris = PhoneHub.await(ActivityResultContracts.OpenMultipleDocuments(), arrayOf(mime.ifBlank { "*/*" })).orEmpty()
        uris.forEach { runCatching { ctx.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        return attach(ctx, uris, byUser)
    }

    /** 시스템 카메라로 사진 찍기 → 갤러리 Pictures/Kimchi 저장 → 첨부 */
    fun takePhoto(ctx: Context, byUser: Boolean = false): Att? {
        if (PhoneHub.activity == null) { lastPick = Pick.NO_SCREEN; return null }
        val f = MediaIo.newCaptureFile(ctx, "jpg")
        val ok = PhoneHub.await(ActivityResultContracts.TakePicture(), MediaIo.fileUri(ctx, f)) ?: false
        if (!ok || f.length() == 0L) { f.delete(); lastPick = Pick.CANCELLED; return null }
        val b = MediaIo.loadBitmap(ctx, Uri.fromFile(f), 4096)
        val saved = b?.let { MediaIo.saveImage(ctx, it, f.name) }
        val uri = saved ?: MediaIo.fileUri(ctx, f)
        if (saved != null) f.delete()
        return attach(ctx, listOf(uri), byUser).firstOrNull()
    }

    /** 시스템 카메라로 영상 찍기 → Movies/Kimchi → 첨부 */
    fun takeVideo(ctx: Context, byUser: Boolean = false): Att? {
        if (PhoneHub.activity == null) { lastPick = Pick.NO_SCREEN; return null }
        val f = MediaIo.newCaptureFile(ctx, "mp4")
        val ok = PhoneHub.await(ActivityResultContracts.CaptureVideo(), MediaIo.fileUri(ctx, f), 1800) ?: false
        if (!ok || f.length() == 0L) { f.delete(); lastPick = Pick.CANCELLED; return null }
        val uri = MediaIo.saveVideo(ctx, f, f.name) ?: run { lastPick = Pick.UNREADABLE; return null }
        return attach(ctx, listOf(uri), byUser).firstOrNull()
    }

    private fun attach(ctx: Context, uris: List<Uri>, byUser: Boolean = false): List<Att> {
        if (uris.isEmpty()) { lastPick = Pick.CANCELLED; return emptyList() }
        // 실제로 열리는 것만 붙인다(고른 뒤 읽기 허락이 사라졌거나 지워진 파일)
        val ok = uris.filter { u -> runCatching { ctx.contentResolver.openInputStream(u)?.use { true } ?: false }.getOrDefault(false) }
        if (ok.isEmpty()) { lastPick = Pick.UNREADABLE; return emptyList() }
        val a = Attachments.fromUris(ctx, ok); Attachments.add(ctx, a, newBatch = byUser); lastPick = Pick.OK; return a
    }

    /**
     * 편집할 원본 고르기: attached(첨부 중 마지막 사진/영상), latest(갤러리 최신), 또는 content:// 주소.
     * 없으면 null
     */
    fun source(ctx: Context, s: String, video: Boolean): Att? {
        val want: (Att) -> Boolean = { if (video) it.isVideo else it.isImage }
        return when {
            s.startsWith("content://") || s.startsWith("file://") -> Attachments.fromUris(ctx, listOf(Uri.parse(s))).first()
            s == "latest" -> {
                // 갤러리 전체를 읽지 않는 판(스토어·홈페이지): 최신 사진을 몰래 읽을 수 없으니 사용자가 하나 고르게 한다
                if (!com.kekestudio.kimchi.Perms.galleryReadable(ctx)) return pickMedia(ctx, if (video) "videos" else "images", 1).firstOrNull()
                if (!PhoneHub.ensure(ctx, PhoneFiles.permsFor(if (video) "videos" else "images"))) return null
                // 맨 위 파일이 깨졌거나 못 읽는 형식이면 다음 것으로(최대 8개)
                PhoneFiles.list(ctx, if (video) "videos" else "images", limit = 8).firstOrNull { f ->
                    if (video) VideoEdit.durationMs(ctx, f.uri) > 0
                    else runCatching { MediaIo.loadBitmap(ctx, f.uri, 64) != null }.getOrDefault(false)
                }?.let { Att(it.uri.toString(), it.mime, it.name) }
            }
            else -> Attachments.list(ctx).lastOrNull(want)
        }
    }

    /** 사진 편집 → 저장 → (원하면) 첨부 교체. 결과 메시지와 새 주소 */
    fun editPhoto(ctx: Context, src: Att, ops: JSONArray, attach: Boolean = true): Pair<String, Uri?> {
        val b = MediaIo.loadBitmap(ctx, Uri.parse(src.uri), 4096) ?: return "사진을 못 읽었음" to null
        val (out, done) = PhotoEdit.apply(b, ops)
        if (done.isEmpty()) return "할 편집이 없었음(ops 확인)" to null
        val uri = MediaIo.saveImage(ctx, out) ?: return "저장 실패" to null
        if (attach) { Attachments.remove(ctx, src.uri); Attachments.add(ctx, Attachments.fromUris(ctx, listOf(uri))) }
        return "사진 편집 완료(${done.joinToString(", ")}, ${out.width}×${out.height}) → 갤러리 Pictures/Kimchi${if (attach) ", 첨부로 바꿈" else ""}" to uri
    }
}
