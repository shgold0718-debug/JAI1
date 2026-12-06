package com.kekestudio.kimchi

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager

/**
 * 비밀번호 자동완성은 무조건 구글(2026-11-16 사용자 "무조건 구글이야", "삼성패스는 절대 쓰지마", "앱에서 띄우게 해").
 * JAI 안 브라우저의 로그인 칸은 폰 자동완성 서비스가 채우므로, 그 서비스가 구글이 아니면 바꾸는 화면을 띄운다(고르는 건 사용자).
 */
object GoogleAutofill {
    private const val GMS = "com.google.android.gms"

    /** OS에 등록된 공급자 이름만 확인한다. */
    fun isGoogle(ctx: Context): Boolean {
        val manager = ctx.getSystemService(AutofillManager::class.java) ?: return false
        val component = if (Build.VERSION.SDK_INT >= 28) runCatching { manager.autofillServiceComponentName }.getOrNull() else null
        val pkg = component?.packageName ?: runCatching {
            Settings.Secure.getString(ctx.contentResolver, "autofill_service")
        }.getOrNull()?.substringBefore('/')
        return pkg == GMS
    }

    /** 폰의 '기본 서비스(자동완성)' 고르는 화면 */
    fun open(ctx: Context): Boolean {
        val i = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).setData(Uri.parse("package:$GMS"))
        return listOf(i, Intent(Settings.ACTION_SETTINGS)).any { intent ->
            if (ctx !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(intent) }.isSuccess
        }
    }
}
