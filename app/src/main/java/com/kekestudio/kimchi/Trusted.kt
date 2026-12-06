package com.kekestudio.kimchi

import android.content.Context
import android.content.Intent

/**
 * JAI 자신이 만든 실행 신호인지 가리는 표시(2026-11-27 보안 점검).
 * 대화 화면(MainActivity)은 홈 화면에서 열려야 해서 다른 앱도 열 수 있다. 예전에는 다른 앱이 부탁 글(do_ask)·루틴·말로 하기·
 * 주소 열기를 실어 보내면 사용자가 시킨 것처럼 그대로 실행됐다. 이제 이런 신호는 이 표시가 있을 때만 실행한다.
 * 표시는 설치마다 한 번 만든 무작위 값이고 앱 안에만 있다(다른 앱은 읽을 수 없다).
 */
object Trusted {
    private const val KEY = "k_from_self"
    private const val PREF = "trusted_launch_token"
    @Volatile private var cached: String? = null

    private fun token(ctx: Context): String {
        cached?.let { return it }
        val sp = ctx.applicationContext.getSharedPreferences("kimchi_prefs", Context.MODE_PRIVATE)
        val t = sp.getString(PREF, null) ?: java.util.UUID.randomUUID().toString().also { sp.edit().putString(PREF, it).apply() }
        cached = t; return t
    }

    /** 대화 화면을 여는 내부용 신호(표시가 붙어 있다) */
    fun main(ctx: Context): Intent = Intent(ctx, MainActivity::class.java).putExtra(KEY, token(ctx))

    /** 이 신호가 JAI 자신이 만든 것인가 */
    fun ok(ctx: Context, i: Intent?): Boolean = same(i?.getStringExtra(KEY), token(ctx))

    internal fun same(got: String?, want: String): Boolean {
        if (got == null || got.length != want.length) return false
        var x = 0; for (k in want.indices) x = x or (got[k].code xor want[k].code); return x == 0
    }
}
