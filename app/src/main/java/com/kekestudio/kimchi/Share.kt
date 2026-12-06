package com.kekestudio.kimchi

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kekestudio.kimchi.phone.Attachments

/**
 * 공유해서 맡기기: 다른 앱에서 링크·글·캡처를 JAI에 공유하면, 앱 전체를 열지 않고 카드 한 장이 뜬다.
 * 종류는 AI 를 기다리지 않고 폰 안 규칙(주소의 사이트 이름, 그림인지 글인지)으로 먼저 가린다.
 * 기획: docs/US-ASSISTANTS-PLAN-2026-11-14.md 3장. 첫 버전은 상품·영상·기사·예매·배송·캡처(일정·예약)·그 밖.
 */
object Share {
    enum class Kind { SHOP, YOUTUBE, TICKET, PARCEL, PAGE, IMAGE, TEXT }

    /** 버튼 하나: 보이는 글 + 비서에게 맡길 말. now=true 면 카드 안에서 바로 답을 보여 주고(읽기만 하는 일), 아니면 뒤에서 하고 알림 */
    data class Btn(val label: String, val ask: String, val now: Boolean = false)
    /** 첫 카드: 그림 글자, 제목, 추천 버튼, 작은 버튼(최대 2), 누르지 않아도 바로 시작할 일(읽기만 하는 것) */
    data class Card(val kind: Kind, val emoji: String, val title: String, val main: Btn?, val small: List<Btn>, val auto: Btn? = null)

    private val URL = Regex("https?://[^\\s<>\"']+")
    fun url(text: String): String? = URL.find(text)?.value?.trimEnd('.', ',', ')', ']')
    fun host(u: String): String = Regex("^https?://([^/?#:]+)").find(u)?.groupValues?.get(1)?.lowercase()?.removePrefix("www.")?.removePrefix("m.").orEmpty()

    private val SHOPS = listOf("zigzag.kr", "musinsa.com", "coupang.com", "a-bly.com", "29cm.co.kr", "smartstore.naver.com", "brand.naver.com", "shopping.naver.com",
        "11st.co.kr", "gmarket.co.kr", "auction.co.kr", "ssg.com", "kurly.com", "oliveyoung.co.kr", "daisomall.co.kr", "temu.com", "aliexpress.com", "kream.co.kr",
        "wconcept.co.kr", "lotteon.com", "danawa.com", "ohou.se", "todayhouse.com")
    private val TICKETS = listOf("tickets.interpark.com", "ticket.interpark.com", "ticket.melon.com", "ticketlink.co.kr", "ticket.yes24.com", "nol.interpark.com")
    private val PARCELS = listOf("tracker.delivery", "cjlogistics.com", "epost.go.kr", "hanjin.com", "lotteglogis.com", "ilogen.com")
    private fun on(h: String, list: List<String>) = list.any { h == it || h.endsWith(".$it") }

    fun classify(text: String, hasImage: Boolean): Kind {
        if (hasImage) return Kind.IMAGE
        val u = url(text) ?: return if (Regex("(송장|운송장)[^0-9]{0,12}\\d{9,14}").containsMatchIn(text)) Kind.PARCEL else Kind.TEXT
        val h = host(u)
        return when {
            h == "youtu.be" || h.endsWith("youtube.com") -> Kind.YOUTUBE
            on(h, TICKETS) -> Kind.TICKET
            on(h, PARCELS) -> Kind.PARCEL
            on(h, SHOPS) -> Kind.SHOP
            else -> Kind.PAGE
        }
    }

    /** 종류별 첫 카드. 설명 문장 없이 제목 + 버튼만 */
    fun card(text: String, hasImage: Boolean): Card {
        val k = classify(text, hasImage); val u = url(text).orEmpty(); val h = host(u)
        return when (k) {
            Kind.SHOP -> Card(k, "🛍️", h, Btn("값 내리거나 재입고되면 알림", "이 상품 값이 내리거나 품절이 풀리면 알려 줘(price_watch 로 등록). 지금 값과 품절 여부도 한 줄로.\n$u"),
                listOf(Btn("더 싼 곳", "이 상품 더 싼 곳 찾아 줘\n$u"), Btn("비슷한 것", "이 상품이랑 비슷한 것 찾아 줘\n$u")))
            Kind.YOUTUBE -> Card(k, "▶️", "유튜브", Btn("나중에 보기", "이 영상 나중에 볼 것으로 할 일에 넣어 줘\n$u"),
                listOf(Btn("이 채널 새 영상 알림", "이 영상 올린 채널을 내 채널에 넣고 새 영상 올라오면 알려 줘\n$u")),
                auto = Btn("세 줄 요약", "이 영상 내용을 세 줄로 요약해 줘. 카드 없이 글 세 줄만.\n$u", now = true))
            Kind.TICKET -> Card(k, "🎫", h, Btn("열리기 10분 전 알림", "이 예매가 열리는 시각을 찾아서 10분 전에 알려 줘(price_watch 로 등록)\n$u"),
                listOf(Btn("일정에 넣기", "이 공연·예매 날짜를 캘린더에 넣어 줘\n$u")))
            Kind.PARCEL -> Card(k, "📦", "배송", Btn("도착하면 알림", "이 택배 지금 어디 있는지 보고, 도착하면 알려 줘\n$text"), emptyList())
            Kind.PAGE -> Card(k, "📰", h, Btn("이 주제 챙기기", "이 글의 주제를 내 뉴스에 넣고 새 소식을 챙겨 줘\n$u"),
                listOf(Btn("보관함에 저장", "이 글을 보관함에 저장해 줘\n$u")),
                auto = Btn("세 줄 요약", "이 글 내용을 세 줄로 요약해 줘. 카드 없이 글 세 줄만.\n$u", now = true))
            Kind.IMAGE -> Card(k, "🖼️", "캡처", Btn("일정에 넣기", "방금 붙인 캡처에서 날짜·시각·장소를 읽어 캘린더에 넣어 줘(예약 확인이면 출발 알림도). 날짜가 없으면 무엇이 보이는지 한 줄로."),
                listOf(Btn("배송 조회", "방금 붙인 캡처의 송장 번호로 택배가 어디 있는지 봐 줘"), Btn("읽어 줘", "방금 붙인 캡처에 무엇이 있는지 세 줄로 알려 줘", now = true)))
            Kind.TEXT -> Card(k, "✍️", text.trim().take(24), null,
                listOf(Btn("요약", "이 글을 세 줄로 요약해 줘\n$text", now = true), Btn("할 일로", "이 내용을 할 일에 넣어 줘\n$text"), Btn("일정에 넣기", "이 글에서 날짜·시각을 읽어 캘린더에 넣어 줘\n$text")))
        }
    }

    /** 캡처 카드: 폰이 읽은 글자로 무엇의 캡처인지 가려, 맞는 추천 버튼을 낸다(읽은 글자는 비서에게 같이 넘긴다) */
    fun imageCard(text: String, codes: List<String>): Card {
        val seen = (if (text.isBlank()) "" else "\n[폰이 읽은 글자]\n" + text.take(1200)) + (if (codes.isEmpty()) "" else "\n[바코드·QR] " + codes.joinToString(", ").take(200))
        val first = text.lineSequence().map { it.trim() }.firstOrNull { it.length in 2..24 } ?: "캡처"
        val read = Btn("읽어 줘", "방금 붙인 캡처에 무엇이 있는지 세 줄로 알려 줘$seen", now = true)
        return when (com.kekestudio.kimchi.phone.LocalRead.what(text, codes)) {
            com.kekestudio.kimchi.phone.LocalRead.What.PARCEL -> Card(Kind.IMAGE, "📦", first, Btn("도착하면 알림", "이 송장의 택배가 어디 있는지 보고, 도착하면 알려 줘$seen"), listOf(read))
            com.kekestudio.kimchi.phone.LocalRead.What.RECEIPT -> Card(Kind.IMAGE, "🧾", first, Btn("가계부에 넣기", "이 영수증을 가계부에 넣어 줘(가게·날짜·합계)$seen"), listOf(read))
            com.kekestudio.kimchi.phone.LocalRead.What.COUPON -> Card(Kind.IMAGE, "🎁", first, Btn("만료 전 알림", "이 쿠폰을 기프티콘에 넣고 만료 전에 알려 줘$seen"), listOf(read))
            com.kekestudio.kimchi.phone.LocalRead.What.SCHEDULE -> Card(Kind.IMAGE, "📅", first, Btn("일정에 넣기", "이 캡처의 날짜·시각·장소를 캘린더에 넣어 줘(예약 확인이면 출발 알림도)$seen"),
                listOf(Btn("할 일로", "이 캡처 내용을 할 일에 넣어 줘$seen"), read))
            else -> Card(Kind.IMAGE, "🖼️", first, null, listOf(read, Btn("일정에 넣기", "이 캡처의 날짜·시각·장소를 캘린더에 넣어 줘$seen"), Btn("비슷한 것 찾기", "이 캡처의 물건과 비슷한 것을 찾아 줘$seen")))
        }
    }

    /** 공유 목록 맨 윗줄 바로 가기 3개: 누르면 카드에서 그 버튼이 바로 눌린다 */
    val QUICK = linkedMapOf("sh_watch" to "지켜보기", "sh_cal" to "일정에 넣기", "sh_sum" to "요약")
    fun publishShortcuts(ctx: Context) {
        runCatching {
            val icons = mapOf("sh_watch" to R.drawable.ic5_bell, "sh_cal" to R.drawable.ic5_alarm, "sh_sum" to R.drawable.ic5_file_text)
            QUICK.entries.forEachIndexed { i, (id, label) ->
                androidx.core.content.pm.ShortcutManagerCompat.pushDynamicShortcut(ctx, androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, id)
                    .setShortLabel(label).setLongLabel(label).setRank(i).setLongLived(true).setCategories(setOf("com.kekestudio.kimchi.SHARE"))
                    .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(ctx, icons[id]!!))
                    .setIntent(Trusted.main(ctx).setAction(Intent.ACTION_VIEW)).build())
            }
        }
    }

    /** 바로 가기로 들어왔을 때 대신 눌러 줄 버튼(없으면 null → 카드만 보여 준다) */
    fun quickPick(c: Card, id: String?): Btn? {
        val all = listOfNotNull(c.main, c.auto) + c.small
        return when (id) {
            "sh_watch" -> all.firstOrNull { it.label.contains("알림") || it.label.contains("챙기기") }
            "sh_cal" -> all.firstOrNull { it.label.contains("일정") }
            "sh_sum" -> all.firstOrNull { it.label.contains("요약") || it.label.contains("읽어") }
            else -> null
        }
    }

    /** 결과 알림 제목: 무엇이 됐는지 낱말 하나 */
    fun word(label: String, ok: Boolean): String = if (!ok) "못 했어요" else when {
        label.contains("알림") || label.contains("챙기기") -> "지켜보는 중"
        label.contains("일정") -> "넣었어요"
        label.contains("저장") || label.contains("할 일") || label.contains("나중") -> "넣었어요"
        else -> "됐어요"
    }

    /** 뒤에서 하고 알림으로 돌려준다 */
    fun later(ctx: Context, label: String, ask: String) {
        WorkManager.getInstance(ctx).enqueue(OneTimeWorkRequestBuilder<ShareWorker>()
            .setInputData(Data.Builder().putString("label", label).putString("ask", ask).build()).build())
    }

    /** 맡긴 일 한 번 실행: 대화에도 남긴다. 사용자가 카드에서 누른 일정·할 일·알림 맞추기는 그 자리에서 마저 한다(남에게 가는 것은 절대 자동으로 하지 않음) */
    fun runOnce(ctx: Context, ask: String): Reply {
        Schedules.ensureBrowser(ctx)
        val store = Store(ctx); val m = Msg("user", "[📤 공유] $ask")
        val reply = Agent(ctx, store).run(listOf(m)) {}
        for (i in 0 until reply.actions.length()) {
            val ac = reply.actions.getJSONObject(i)
            if (ac.optString("type") in setOf("calendar", "reminder", "task") && !ac.optBoolean("confirm"))
                runCatching { ac.put("status", "done").put("result", Actions.run(ctx, ac, store)) }
        }
        val msgs = store.messages(); msgs.add(m)
        msgs.add(Msg("assistant", reply.say, reply.actions, steps = reply.steps.joinToString("\n").let { if (it.isEmpty()) "" else "$it\n\n" }))
        store.saveMessages(msgs)
        return reply
    }

    fun notify(ctx: Context, title: String, body: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("share", "맡긴 일 결과", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 7, Trusted.main(ctx), PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            nm.notify((System.currentTimeMillis() % 100000).toInt(), NotificationCompat.Builder(ctx, "share").setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle(title).setContentText(body.take(80)).setStyle(NotificationCompat.BigTextStyle().bigText(body.take(300)))
                .setContentIntent(pi).setAutoCancel(true).build())
        }
    }

    /** 공유로 받아도 되는 주소인가: content:// 이고 JAI 자신의 저장소(자기 패키지 이름으로 시작하는 authority)가 아닐 것 */
    internal fun sharable(u: android.net.Uri, pkg: String) = sharable(u.scheme, u.authority, pkg)
    internal fun sharable(scheme: String?, authority: String?, pkg: String): Boolean {
        if (!"content".equals(scheme, ignoreCase = true)) return false
        val a = authority.orEmpty().substringAfter('@').lowercase(); val me = pkg.lowercase()
        // 직접 설치판(.one)과 스토어판은 패키지 이름이 한쪽이 다른 쪽으로 시작한다 → 둘 다 JAI로 본다
        val base = me.removeSuffix(".one")
        return a.isNotEmpty() && a != base && !a.startsWith("$base.")
    }
    /** 공유 그림 한 장은 40MB 까지만 옮긴다(저장 공간 채우기 방지) */
    private fun copyCapped(i: java.io.InputStream, o: java.io.OutputStream, max: Long = 40L * 1024 * 1024) {
        val buf = ByteArray(64 * 1024); var total = 0L
        while (true) { val n = i.read(buf); if (n < 0) break; total += n; if (total > max) error("too big"); o.write(buf, 0, n) }
    }

    /** 공유로 받은 그림을 앱 안으로 옮겨 붙인다(공유한 앱이 준 읽기 허락은 이 화면이 닫히면 사라진다) */
    fun attach(ctx: Context, uris: List<android.net.Uri>): Int {
        val dir = java.io.File(ctx.cacheDir, "share").apply { mkdirs() }
        val out = uris.take(5).mapNotNull { u ->
            runCatching {
                // 다른 앱이 JAI 내부 파일(쿠키·대화 기록) 경로를 "그림"이라며 넘겨 빼 가지 못하게(2026-11-27 보안 점검):
                // 공유로는 content:// 만 받고, JAI 자신의 주소는 받지 않으며, 실제로 그림으로 풀리는 것만 남긴다
                if (!sharable(u, ctx.packageName)) return@runCatching null
                val f = java.io.File(dir, "s${System.currentTimeMillis()}_${u.hashCode()}.jpg")
                ctx.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { o -> copyCapped(i, o) } }
                val b = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeFile(f.path, it) }
                if (b.outWidth <= 0 || b.outHeight <= 0) { f.delete(); return@runCatching null }
                com.kekestudio.kimchi.phone.Att(android.net.Uri.fromFile(f).toString(), ctx.contentResolver.getType(u) ?: "image/jpeg", "공유한 캡처")
            }.getOrNull()
        }
        if (out.isNotEmpty()) Attachments.add(ctx, out, replace = true)
        return out.size
    }
}

class ShareWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val label = inputData.getString("label").orEmpty(); val ask = inputData.getString("ask") ?: return Result.failure()
        val reply = runCatching { Share.runOnce(ctx, ask) }.getOrNull()
        val say = reply?.say.orEmpty()
        val ok = reply != null && say.isNotBlank() && !say.contains("연결이 잠깐 끊겼") && !say.startsWith("그만했어요")
        Share.notify(ctx, "JAI · " + Share.word(label, ok), say.ifBlank { "다시 맡겨 주세요" })
        return Result.success()
    }
}
