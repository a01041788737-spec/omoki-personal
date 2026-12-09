package com.adeccokorea.omoki.pet

import android.content.Context
import com.adeccokorea.omoki.data.Store

/** 오목이 모자: auto(12월엔 산타) · none · santa · crown · ribbon · beanie · party · flowers · frog */
object Hat {
    val list = listOf("auto" to "자동 (계절)", "none" to "안 쓰기", "santa" to "산타", "crown" to "왕관", "ribbon" to "리본", "beanie" to "털모자", "party" to "파티", "flowers" to "꽃 화관", "frog" to "개구리")
    fun pref(): String = Store.pref("hat", "auto").ifBlank { "auto" }
    /** 지금 쓸 모자 이름 ("" = 모자 없음) */
    fun current(): String = when (val h = pref()) {
        "auto" -> if (java.time.LocalDate.now().monthValue == 12) "santa" else ""
        "none" -> ""
        else -> h
    }
    private val cache = HashMap<String, Int>()
    /** 프레임(blink1·flap3 …) 그림 → 모자 쓴 그림이 있으면 그것, 없으면 기본 */
    fun res(ctx: Context, frame: String, hat: String = current()): Int {
        val key = "$hat|$frame"
        cache[key]?.let { return it }
        val r = ctx.resources
        var id = if (hat.isNotEmpty()) r.getIdentifier("bird_${hat}_$frame", "drawable", ctx.packageName) else 0
        if (id == 0) id = r.getIdentifier("bird_$frame", "drawable", ctx.packageName)
        cache[key] = id
        return id
    }
}
