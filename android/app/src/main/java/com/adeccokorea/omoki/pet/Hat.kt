package com.adeccokorea.omoki.pet

import android.content.Context

/** 오목이 계절 모자: 12월엔 산타 모자 */
object Hat {
    /** 지금 쓸 모자 이름 ("" = 모자 없음) */
    fun current(): String = if (java.time.LocalDate.now().monthValue == 12) "santa" else ""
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
