package com.adeccokorea.omoki.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Claude 연결: 규칙으로 못 알아들은 말을 오목이 명령 문장으로 바꾸거나 직접 답해요. 키는 이 휴대폰 앱 안에만 저장해요 */
object Ai {
    class Res(val ok: Boolean, val commands: List<String> = emptyList(), val reply: String = "", val error: String = "", val raw: String = "", val acts: List<JSONObject> = emptyList(), val need: String = "", val code: Int = 0)

    private val http by lazy { OkHttpClient.Builder().callTimeout(50, TimeUnit.SECONDS).build() }

    fun key(): String = Store.pref("aiKey")
    fun on(): Boolean = Store.prefBool("aiOn", true) && key().isNotBlank()
    fun limit(): Int = Store.prefInt("aiLimit", 300)
    fun usedToday(): Int = if (Store.pref("aiDay") == Kt.todayKey()) Store.prefInt("aiCount", 0) else 0

    suspend fun ask(model: String, system: String, messages: JSONArray, maxTokens: Int = 900): Res = withContext(Dispatchers.IO) {
        val day = Kt.todayKey()
        if (Store.pref("aiDay") != day) { Store.setPref("aiDay", day); Store.setPref("aiCount", 0) }
        if (Store.prefInt("aiCount", 0) >= limit()) return@withContext Res(false, error = "오늘 Claude 사용 한도(${limit()}번)를 다 썼어요. 설정에서 늘릴 수 있어요.")
        val body = JSONObject().put("model", model).put("max_tokens", maxTokens).put("system", system)
            .put("messages", messages)
        val req = Request.Builder().url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", key()).header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        Store.setPref("aiCount", Store.prefInt("aiCount", 0) + 1)
        try {
            http.newCall(req).execute().use { r ->
                val raw = r.body?.string() ?: ""
                if (r.code != 200) {
                    val msg = when (r.code) {
                        401 -> "Claude API 키가 맞지 않아요. 설정에서 다시 넣어 주세요."
                        429 -> "Claude 사용량이 많아 잠시 쉬어야 해요."
                        529 -> "Claude 가 지금 바빠요. 잠시 뒤 다시 해 주세요."
                        400 -> if (raw.contains("credit")) "Claude API 크레딧이 부족해요. 콘솔에서 충전해 주세요." else "Claude 요청 오류 (400)"
                        else -> "Claude 연결 오류 (${r.code})"
                    }
                    return@withContext Res(false, error = msg, code = r.code)
                }
                val arr = JSONObject(raw).optJSONArray("content") ?: JSONArray()
                val txt = buildString { for (i in 0 until arr.length()) { val c = arr.optJSONObject(i) ?: continue; if (c.optString("type") == "text") append(c.optString("text")) } }
                val i1 = txt.indexOf('{'); val i2 = txt.lastIndexOf('}')
                if (i1 < 0 || i2 <= i1) return@withContext Res(true, reply = txt.trim().ifEmpty { "음… 잘 모르겠어요." }, raw = txt)
                val j = try { JSONObject(txt.substring(i1, i2 + 1)) } catch (e: Exception) { return@withContext Res(true, reply = txt.trim(), raw = txt) }
                val ca = j.optJSONArray("commands") ?: JSONArray()
                val cmds = (0 until ca.length()).map { ca.optString(it) }.filter { it.isNotBlank() }.take(6)
                val aa = j.optJSONArray("acts") ?: JSONArray()
                val acts = (0 until aa.length()).mapNotNull { aa.optJSONObject(it) }.take(8)
                Res(true, cmds, j.optString("reply"), raw = txt, acts = acts, need = j.optString("need"))
            }
        } catch (e: Exception) { Res(false, error = "인터넷 연결을 확인해 주세요.") }
    }
}
