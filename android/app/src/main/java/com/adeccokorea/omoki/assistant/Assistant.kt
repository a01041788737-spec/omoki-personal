package com.adeccokorea.omoki.assistant

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.adeccokorea.omoki.data.Kt
import com.adeccokorea.omoki.data.Memo
import com.adeccokorea.omoki.data.Note
import com.adeccokorea.omoki.data.Store
import com.adeccokorea.omoki.data.Todo
import com.adeccokorea.omoki.data.Weather
import com.adeccokorea.omoki.data.newId
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.sqrt
import kotlin.random.Random

/** 화면이 대신 해 줄 일 */
sealed class Effect {
    data class OpenUrl(val url: String) : Effect()
    data class Launch(val pkg: String, val name: String) : Effect()
    data class Settings(val action: String, val name: String) : Effect()
    data class Focus(val min: Int) : Effect()
    data object FocusOff : Effect()
    data class Quiet(val min: Int) : Effect()
    data object QuietOff : Effect()
    data class Flash(val on: Boolean) : Effect()
    data class Alarm(val hour: Int, val min: Int, val label: String, val days: Int) : Effect()
    data class Share(val text: String, val pkg: String?) : Effect()
    data class Copy(val text: String) : Effect()
    data class Tab(val tab: String) : Effect()
    data class OpenNote(val id: String) : Effect()
    data class Volume(val dir: Int) : Effect()
    data object ClipMemo : Effect()
    data class SendDev(val text: String, val fromClip: Boolean) : Effect()
    data class OpenMail(val id: String) : Effect()
}

data class Reply(val text: String, val card: JSONObject? = null, val effect: Effect? = null, val mood: String = "")

/** '말로 시키기' — PC 오목이와 같은 사전(assistant.json)으로 알아듣고, 휴대폰에서 할 수 있는 일로 바꿔요. */
class Assistant(private val ctx: Context) {
    private data class Intent0(val id: String, val rx: Regex?, val op: String, val label: String, val a: Int, val n: Int, val x: Int, val u: Int)
    private class Dict(val apps: JSONArray, val sites: JSONArray, val folders: JSONArray, val settings: JSONArray, val intents: List<Intent0>, val chat: JSONObject, val help: JSONArray,
                       val normRx: List<Pair<Regex, String>> = emptyList(), val fixRx: List<Pair<Regex, String>> = emptyList(), val ctxRx: Regex? = null, val splitRx: Regex? = null,
                       val askRx: Regex? = null, val guess: List<Pair<List<String>, String>> = emptyList(), val slash: List<SlashItem> = emptyList(), val staffUrl: String = "", val aiModel: String = "", val aiSystem: String = "")
    data class SlashItem(val g: String, val t: String, val s: String, val d: String)

    private val dict: Dict by lazy { loadDict() }
    /** 공휴일 (assistant.json 'holidays': 날짜 → 이름) */
    val holidays: Map<String, String> by lazy {
        fun parse(t: String) = try { JSONObject(t).optJSONObject("holidays") } catch (e: Exception) { null }
        val o = (try { java.io.File(ctx.filesDir, "assistant.json").takeIf { it.exists() }?.readText()?.let { parse(it) } } catch (e: Exception) { null })
            ?: try { parse(ctx.assets.open("assistant.json").bufferedReader().readText()) } catch (e: Exception) { null }
        val m = HashMap<String, String>(); o?.keys()?.forEach { k -> m[k] = o.optString(k) }; m
    }
    private var appIndex: List<Pair<String, String>>? = null   // (라벨 정규화, 패키지)

    private fun loadDict(): Dict {
        val txt = try {
            val f = java.io.File(ctx.filesDir, "assistant.json")
            if (f.exists() && f.length() > 1000) f.readText() else ctx.assets.open("assistant.json").bufferedReader().readText()
        } catch (e: Exception) { ctx.assets.open("assistant.json").bufferedReader().readText() }
        val o = JSONObject(txt)
        val its = ArrayList<Intent0>()
        val arr = o.getJSONArray("intents")
        for (i in 0 until arr.length()) {
            val it = arr.getJSONObject(i)
            val rx = try { Regex(it.getString("re"), RegexOption.IGNORE_CASE) } catch (e: Exception) { null }
            its.add(Intent0(it.getString("id"), rx, it.getString("op"), it.optString("label"), it.optInt("a"), it.optInt("n"), it.optInt("x"), it.optInt("u")))
        }
        fun rx(r: String, ci: Boolean = true): Regex? = try { if (ci) Regex(r, RegexOption.IGNORE_CASE) else Regex(r) } catch (e: Exception) { null }
        fun pairs(k: String): List<Pair<Regex, String>> { val arr = o.optJSONArray(k) ?: return emptyList(); return (0 until arr.length()).mapNotNull { i -> val p = arr.optJSONArray(i) ?: return@mapNotNull null; rx(p.optString(0))?.let { it to p.optString(1) } } }
        val ga = o.optJSONArray("guess") ?: JSONArray()
        val guess = (0 until ga.length()).mapNotNull { i -> val g = ga.optJSONArray(i) ?: return@mapNotNull null; strs(g.optJSONArray(0)) to g.optString(1) }
        val sa = o.optJSONArray("slash") ?: JSONArray()
        val slash = (0 until sa.length()).mapNotNull { i -> val x = sa.optJSONObject(i) ?: return@mapNotNull null; if (x.optString("p") == "pc") null else SlashItem(x.optString("g"), x.optString("t"), x.optString("s"), x.optString("d")) }
        return Dict(o.optJSONArray("apps") ?: JSONArray(), o.optJSONArray("sites") ?: JSONArray(), o.optJSONArray("folders") ?: JSONArray(),
            o.optJSONArray("settings") ?: JSONArray(), its, o.optJSONObject("chat") ?: JSONObject(), o.optJSONArray("help") ?: JSONArray(),
            pairs("norm"), pairs("splitfix"), o.optString("ctx").takeIf { it.isNotEmpty() }?.let { rx(it) }, o.optString("split").takeIf { it.isNotEmpty() }?.let { rx(it, false) },
            o.optString("ask").takeIf { it.isNotEmpty() }?.let { rx(it) }, guess, slash, o.optString("staffUrl"), o.optJSONObject("ai")?.optString("model") ?: "", o.optJSONObject("ai")?.optString("system") ?: "")
    }

    fun helpList(): List<Pair<String, String>> = (0 until dict.help.length()).map { val h = dict.help.getJSONArray(it); h.getString(0) to h.getString(1) }

    private fun norm(s: String) = s.lowercase().replace(Regex("\\s"), "")
    private fun clean(t: String) = t.trim().replace(Regex("[?!.~ㅎㅋㅠㅜ]+$"), "").replace(Regex("^(오목아|오목이야|오목이|목아)\\s*[,!]?\\s*"), "").replace(Regex("\\s+"), " ").trim()
    private fun pick(key: String): String { val a = dict.chat.optJSONArray(key) ?: return "삐요!"; return if (a.length() == 0) "삐요!" else a.getString(Random.nextInt(a.length())) }
    private fun strs(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }

    // ---------- 이름 → 열 대상 ----------
    private data class Target(val name: String, val pkg: String? = null, val url: String? = null, val setting: String? = null, val missing: Boolean = false)
    private val SUFFIX = Regex("(앱|어플|어플리케이션|프로그램|사이트|홈페이지|홈피|웹사이트|창|화면|좀|을|를|은|는|이|가|에|로|으로|에서)$")

    private fun installed(pkg: String): Boolean = try { ctx.packageManager.getLaunchIntentForPackage(pkg) != null } catch (e: Exception) { false }
    private fun apps(): List<Pair<String, String>> {
        appIndex?.let { return it }
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = try { pm.queryIntentActivities(i, PackageManager.MATCH_ALL).map { norm(it.loadLabel(pm).toString()) to it.activityInfo.packageName } } catch (e: Exception) { emptyList() }
        appIndex = list; return list
    }
    private fun findAppByLabel(q: String): Pair<String, String>? {
        val nq = norm(q); if (nq.isEmpty()) return null
        var best: Pair<String, String>? = null; var bs = 0
        for (a in apps()) {
            val k = a.first
            val sc = when { k == nq -> 3000; k.startsWith(nq) -> 2000 - k.length; nq.length >= 2 && k.contains(nq) -> 1000 - k.length; else -> 0 }
            if (sc > bs) { bs = sc; best = a }
        }
        return best
    }
    private fun lookup(name: String): Pair<String, JSONObject>? {
        var k = norm(name).replace(Regex("[!?.~,]"), ""); var tries = 0
        while (k.isNotEmpty() && tries < 4) {
            for ((kind, list) in listOf("app" to dict.apps, "site" to dict.sites, "folder" to dict.folders, "setting" to dict.settings)) {
                for (i in 0 until list.length()) {
                    val it = list.getJSONObject(i)
                    if (norm(it.getString("n")) == k || strs(it.optJSONArray("a")).any { norm(it) == k }) return kind to it
                }
            }
            val k2 = k.replace(SUFFIX, ""); if (k2 == k || k2.isEmpty()) break; k = k2; tries++
        }
        return null
    }
    private fun resolve(name0: String): Target? {
        val name = name0.trim(); if (name.isEmpty()) return null
        val hit = lookup(name)
        if (hit != null) {
            val (kind, it) = hit; val n = it.getString("n")
            when (kind) {
                "app" -> {
                    strs(it.optJSONArray("and")).firstOrNull { p -> installed(p) }?.let { return Target(n, pkg = it) }
                    (listOf(n) + strs(it.optJSONArray("a"))).forEach { lab -> findAppByLabel(lab)?.takeIf { a -> a.first == norm(lab) }?.let { a -> return Target(n, pkg = a.second) } }
                    val url = it.optString("url"); if (url.isNotBlank()) return Target(n, url = url)
                    return Target(n, missing = true)
                }
                "site" -> {
                    strs(it.optJSONArray("and")).firstOrNull { p -> installed(p) }?.let { p -> return Target(n, pkg = p, url = it.optString("url")) }
                    return Target(n, url = it.optString("url"))
                }
                "folder" -> return Target(n, missing = true)
                "setting" -> { val a = it.optString("and"); return if (a.isNotBlank()) Target(n, setting = a) else Target(n, missing = true) }
            }
        }
        findAppByLabel(name)?.let { a -> if (norm(name).length >= 2) return Target(name, pkg = a.second) }
        val u = name.replace(Regex("\\s"), "")
        if (Regex("^(https?://)?[\\w-]+(\\.[\\w-]+)+(/\\S*)?$", RegexOption.IGNORE_CASE).matches(u)) return Target(u, url = if (u.startsWith("http")) u else "https://$u")
        return null
    }
    private fun openEffect(t: Target): Effect = when {
        t.pkg != null -> Effect.Launch(t.pkg, t.name)
        t.setting != null -> Effect.Settings(t.setting, t.name)
        else -> Effect.OpenUrl(t.url ?: "")
    }

    // ---------- 알아듣기 ----------
    data class Match(val id: String, val op: String, val a: String, val n: Int, val x: String, val u: String, val label: String, val raw: String,
                     val list: List<Match> = emptyList(), val inner: Match? = null)

    // ---------- 대화를 더 잘 알아듣기: 말투 다듬기 · 앞 대화 이어받기 · 여러 요청 · '혹시 이거요?' ----------
    private var lastTodo = ""; private var lastAt = 0L; private var lastAct: Match? = null
    // 브리핑·조회처럼 아무것도 안 바꿨으면 '되돌리려면' 안내를 붙이지 않아요
    private fun changed(): Boolean { val p = snap ?: return false; return p.events.isNotEmpty() || p.todos !== Store.s.todos || p.memos !== Store.s.memos || p.notes !== Store.s.notes }
    class Snap(val at: Long, val label: String, val todos: List<Todo>, val memos: List<Memo>, val notes: List<Note>, val events: MutableList<String> = mutableListOf())
    private var snap: Snap?
        get() = Shared.snap
        set(v) { Shared.snap = v }
    object Shared { @Volatile var snap: Snap? = null; @Volatile var pending: Any? = null; @Volatile var pendingAt = 0L }
    fun slashList(): List<SlashItem> = dict.slash
    private fun normText(t0: String): String { var t = t0; for ((r, v) in dict.normRx) t = try { r.replace(t, v) } catch (e: Exception) { t }; return t.replace(Regex("\\s+"), " ").trim() }
    private fun ctxText(t: String): String {
        val r = dict.ctxRx ?: return t
        if (lastTodo.isEmpty() || System.currentTimeMillis() - lastAt > 3600_000) return t
        return r.replaceFirst(t, Regex.escapeReplacement(lastTodo))
    }
    private fun guessText(t: String): String? {
        val k = t.lowercase(); val k2 = k.replace(" ", ""); var best: String? = null; var bs = 0
        for ((ws, ex) in dict.guess) { var sc = 0; for (w in ws) if (k.contains(w) || k2.contains(w.replace(" ", ""))) sc += w.length; if (sc > bs) { bs = sc; best = ex } }
        return best
    }
    fun understand(text: String): Match? {
        val t0 = clean(text); if (t0.isEmpty()) return null
        val t = ctxText(normText(t0))
        dict.splitRx?.let { sr ->
            var s = t; for ((r, v) in dict.fixRx) s = try { r.replace(s, v) } catch (e: Exception) { s }
            val parts = s.split(sr).map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size in 2..4) {
                val list = ArrayList<Match>()
                for (p in parts) { val pa = match(p) ?: match(ctxText(normText(p))); if (pa == null || pa.op == "undo" || pa.op == "again") { list.clear(); break }; list.add(pa) }
                if (list.size == parts.size) return Match("multi", "multi", "", 0, "", "", list.joinToString(" + ") { it.label }, t0, list = list)
            }
        }
        match(text)?.let { return it }
        if (t != t0) match(t)?.let { return it }
        return null
    }
    // ---------- 직원 출근부: /출근 /퇴근 /오늘 근무 ----------
    private fun hmMin(n: Int) = "${n / 60}:${"%02d".format(n % 60)}"
    private suspend fun punch(a: Match): Reply {
        return Reply("출퇴근 기록은 PC 오목이에서만 할 수 있어요. PC에서 /출근 · /퇴근 을 써 주세요.")
    }
    @Suppress("unused") private suspend fun punchPc(a: Match): Reply {
        if (!Store.s.account.signedIn) return Reply("로그인하면 직원 출근부에 출퇴근을 기록할 수 있어요. (설정 > 로그인)")
        val su = dict.staffUrl; if (su.isEmpty()) return Reply("직원 출근부 주소가 없어요.")
        val enc = { s: String -> URLEncoder.encode(s, "UTF-8") }
        val q = if (a.id == "shift_today") "omoki=today" else "omoki=punch&state=" + enc(if (a.id == "punch_in") "출근" else "퇴근") + (if (a.id == "punch_force") "&force=1" else "") + "&dev=" + enc("오목이 휴대폰")
        val r = com.adeccokorea.omoki.data.Api.getJson(su + (if (su.contains('?')) "&" else "?") + q)
        if (!r.ok) return Reply("출근부에 연결하지 못했어요.\n${r.error}", mood = "oops")
        val d = r.data
        val sh = d.optString("shift")
        val sn = when { sh.startsWith("조") -> "조출"; sh.startsWith("후") -> "후출"; sh.startsWith("출") -> "일반 근무"; else -> sh }
        val hasT = !d.isNull("start") && d.has("start")
        val shift = if (sh.isNotEmpty()) "오늘 $sn" + (if (hasT) " (${hmMin(d.optInt("start"))}~${hmMin(d.optInt("end"))}" + (if (d.optBoolean("duty")) ", 당직" else "") + ")" else "") else "오늘은 근무표에 근무가 없어요"
        val b = d.optJSONObject("before")
        if (a.id == "shift_today") return Reply(shift + "\n" + (if (b != null) "· ${b.optString("at")} " + (if (b.optString("state") == "on") "출근" else "퇴근") + " 기록돼 있어요" else "· 아직 출근 기록 전이에요"),
            if (b == null) JSONObject().put("type", "choice").put("options", JSONArray().put(JSONObject().put("label", "출근 기록하기").put("cmd", "출근 기록해줘"))) else null)
        val state = d.optString("state")
        if (d.optBoolean("already")) return Reply("이미 ${b?.optString("at") ?: ""}에 ${state} 기록돼 있어요" + if (state == "출근") " 👍" else ".")
        if (d.optInt("early") > 0) {
            val e = d.optInt("early")
            return Reply("퇴근 시각(${hmMin(d.optInt("end"))})까지 " + (if (e >= 60) "${e / 60}시간 " else "") + "${e % 60}분 남았어요. 그래도 기록할까요?",
                JSONObject().put("type", "choice").put("options", JSONArray().put(JSONObject().put("label", "그래도 퇴근 기록").put("cmd", "그래도 퇴근 기록해줘"))))
        }
        if (!d.optBoolean("done")) return Reply("출근부에 적지 못했어요.")
        val at = d.optJSONObject("att")?.optString("at")?.ifEmpty { null } ?: hmMin(d.optInt("now"))
        if (state == "출근") {
            val tail = if (hasT) { val df = d.optInt("start") - d.optInt("now"); if (df >= 0) " · 시작까지 ${df}분 여유 있어요" else " · 시작 시각보다 ${-df}분 늦었어요" } else ""
            return Reply("출근 기록했어요 ✅ $at$tail\n$shift", mood = "done")
        }
        return Reply("퇴근 기록했어요 👋 $at\n오늘도 수고 많았어요!", mood = "happy")
    }
    // ---------- Claude 연결 ----------
    private var evMap = HashMap<String, com.adeccokorea.omoki.data.CalEvent>()
    private var mailMap = HashMap<String, com.adeccokorea.omoki.data.Mail>()
    private class Flags(val brief: Boolean = false, val week: Boolean = false, val done: Boolean = false, val memo: Boolean = false, val clip: Boolean = false, val clipText: String = "")
    private fun clipNow(): String = try {
        ctx.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim() ?: ""
    } catch (e: Exception) { "" }
    // ---------- 배우기: 처음 보는 말을 Claude 가 풀어 준 명령을 기억 (PC·휴대폰 같이) ----------
    private fun lkey(t: String) = t.lowercase().replace(Regex("[\\s?？!.~,ㅎㅋ]|오목아|오목이"), "")
    fun learned(): Map<String, JSONObject> = try { val o = JSONObject(Store.pref("learn", "{}")); o.keys().asSequence().associateWith { o.getJSONObject(it) } } catch (e: Exception) { emptyMap() }
    private fun cmdsOf(o: JSONObject): List<String> { val a = o.optJSONArray("c") ?: return emptyList(); return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }
    private suspend fun learnAdd(t: String, cmds: List<String>) {
        val k = lkey(t); if (k.length < 2) return
        val o = try { JSONObject(Store.pref("learn", "{}")) } catch (e: Exception) { JSONObject() }
        val v = JSONObject().put("c", JSONArray(cmds)).put("t", t).put("at", System.currentTimeMillis()); o.put(k, v); Store.setPref("learn", o.toString())
        if (Store.s.account.signedIn) com.adeccokorea.omoki.data.Sync.act("learn", JSONObject().put("k", k).put("c", JSONArray(cmds)).put("t", t))
    }
    private suspend fun learnDel(k: String) {
        val o = try { JSONObject(Store.pref("learn", "{}")) } catch (e: Exception) { JSONObject() }
        if (k == "*") Store.setPref("learn", "{}") else { o.remove(k); Store.setPref("learn", o.toString()) }
        if (Store.s.account.signedIn) com.adeccokorea.omoki.data.Sync.act("learn", JSONObject().put("del", k))
    }
    // 못 한 일 모아 두기 → '/못한일' 로 보고 기능 추가 요청
    private suspend fun missed(t: String, why: String) {
        if (!Store.s.account.signedIn || t.startsWith("/못")) return
        try { com.adeccokorea.omoki.data.Sync.act("miss", JSONObject().put("text", t).put("why", why.lineSequence().first().take(150)).put("dev", "휴대폰")) } catch (e: Exception) { }
    }
    private val corrRx = Regex("^(아니|아뇨|아니요|그게\\s*아니라|그거\\s*말고|틀렸어|잘못)")
    private val missRx = Regex("PC 오목이에서(만)?|아직 못 하는|못 해요|할 수 없어요|못 했어요|알아듣지 못했어요|모르는 동작|기능이 없|지원하지 않")
    fun brain(): List<String> = try { val a = JSONArray(Store.pref("brain", "[]")); (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } } catch (e: Exception) { emptyList() }
    private fun aiContext(q: String, f: Flags): String {
        val st = Store.s; val now = java.time.LocalDateTime.now()
        val wkn = listOf("월", "화", "수", "목", "금", "토", "일")
        val wk = wkn[now.dayOfWeek.value - 1]
        val sb = StringBuilder("- 기기: 휴대폰(안드로이드) · 지금: ${now.toLocalDate()} ($wk) ${"%02d:%02d".format(now.hour, now.minute)}\n")
        val br = brain(); if (br.isNotEmpty()) { sb.append("- 사용자가 기억해 달라고 한 것:\n"); br.forEach { sb.append("  · $it\n") } }
        val tds = st.todos.filter { !it.done }.take(25)
        if (tds.isEmpty()) sb.append("- 남은 할 일: 없음\n") else {
            sb.append("- 남은 할 일:\n")
            for (t in tds) sb.append("  · ${t.title}" + (t.due?.let { " (마감 " + Kt.formatWhen(it, t.hasTime) + ")" } ?: "") + (if (t.pri) " ★" else "") + "\n")
        }
        evMap = HashMap(); mailMap = HashMap()
        if (st.account.signedIn) {
            val wide = f.week || f.brief || Regex("일정|회의|미팅|약속|캘린더|옮겨|미뤄|당겨|취소|주간|이번\\s*주|다음\\s*주|[월화수목금토일]요일").containsMatchIn(q)
            val nowMs = System.currentTimeMillis(); val lim = nowMs + (if (wide) 8 else 2) * 86400_000L
            val evs = st.events.filter { it.end > nowMs && it.start < lim }.take(30)
            if (evs.isNotEmpty()) {
                sb.append(if (wide) "- 일정 (앞으로 1주):\n" else "- 오늘·내일 일정:\n")
                evs.forEachIndexed { i, e -> evMap["e${i + 1}"] = e; sb.append("  · [e${i + 1}] ${Kt.formatWhen(e.start, !e.allDay)}" + (if (!e.allDay) "~" + Kt.ldt(e.end).let { "%02d:%02d".format(it.hour, it.minute) } else " 종일") + " ${e.title}" + (if (e.location.isNotBlank()) " @${e.location}" else "") + "\n") }
            } else sb.append("- 가까운 일정: 없음\n")
            if (st.unread > 0) sb.append("- 안 읽은 메일 ${st.unread}통\n")
            if (f.brief || Regex("메일|편지|답장|회신").containsMatchIn(q)) st.mails.take(10).forEachIndexed { i, m -> mailMap["m${i + 1}"] = m; sb.append("  · [m${i + 1}] ${m.subject} — ${m.sender} : ${m.snippet}\n") }
        } else sb.append("- 캘린더·메일: 연결 안 됨\n")
        if (f.done || f.week || Regex("오늘\\s*한\\s*일|일지|회고|끝낸|뭐\\s*했").containsMatchIn(q)) {
            val since = Kt.ms(Kt.today().minusDays(if (f.week) 7 else 0))
            val dn = st.todos.filter { it.done && (it.doneAt ?: 0) >= since }.sortedBy { it.doneAt }
            sb.append(if (f.week) "- 지난 7일 끝낸 일:\n" else "- 오늘 끝낸 일:\n")
            if (dn.isEmpty()) sb.append("  · (없음)\n") else dn.take(60).forEach { sb.append("  · ${Kt.formatWhen(it.doneAt ?: 0, true)} ${it.title}\n") }
        }
        if (f.memo || q.contains("메모")) Store.s.memos.take(12).forEach { if (it.text.isNotBlank()) sb.append("  · 메모: " + it.text.replace(Regex("\\s+"), " ").take(160) + "\n") }
        if (f.clip || Regex("복사|클립보드").containsMatchIn(q)) {
            val c = f.clipText.ifEmpty { clipNow() }
            sb.append(if (c.isNotEmpty()) "- 복사한 글 (클립보드):\n<<<\n${c.take(3000)}\n>>>\n" else "- 복사한 글: (클립보드가 비어 있음)\n")
        }
        return sb.toString()
    }
    private class Plan(val text: String, val cmds: List<String>, val acts: List<JSONObject>, val reply: String, val ev: Map<String, com.adeccokorea.omoki.data.CalEvent>, val mail: Map<String, com.adeccokorea.omoki.data.Mail>)
    private var pending: Plan?
        get() = Shared.pending as? Plan
        set(v) { Shared.pending = v }
    private var pendingAt: Long
        get() = Shared.pendingAt
        set(v) { Shared.pendingAt = v }
    private fun yesNo(t0: String): Int {
        val t = t0.trim().replace(Regex("[.!~ㅎㅋ]+$"), "").trim()
        if (Regex("^(응|어|네|넵|예|ㅇㅇ|ㅇㅋ|오케이|ok|좋아|좋아요|그래|그래요|해|해줘|해 줘|해주세요|실행|진행|진행해|고고|ㄱㄱ|콜|맞아|부탁해)$", RegexOption.IGNORE_CASE).matches(t)) return 1
        if (Regex("^(아니|아니요|아뇨|ㄴㄴ|노|싫어|취소|취소해|하지마|하지 마|됐어|그만|안 해|안해)$").matches(t)) return -1
        return 0
    }
    /** Claude 에게 맡기는 / 명령 */
    private suspend fun preset(t: String): Reply? {
        val m = Regex("^/\\s*(맞춤법|브리핑|배운\\s*것\\s*지우기|배운\\s*것|못\\s*한\\s*일\\s*비우기|못\\s*한\\s*일|일지\\s*정리|주간\\s*회고|정리\\s*되돌리기|정리|할\\s*일\\s*뽑기|다듬기|존댓말|영어로|요약|기억\\s*목록|기억|잊어|다운로드\\s*정리)\\s*(.*)$", RegexOption.DOT_MATCHES_ALL).find(t.trim()) ?: return null
        val k = m.groupValues[1].replace(Regex("\\s+"), ""); val arg = m.groupValues[2].trim()
        when (k) {
            "기억목록" -> { val b = brain(); return Reply(if (b.isEmpty()) "아직 기억해 둔 게 없어요.\n'/기억 내용' 으로 알려 주세요." else "기억해 둔 것 🧠\n" + b.takeLast(15).joinToString("\n") { "· $it" }) }
            "기억" -> { if (arg.isEmpty()) return Reply("예) /기억 주간보고는 금요일 5시까지"); return Reply(remember(arg, true), mood = "happy") }
            "잊어" -> { if (arg.isEmpty()) return Reply("예) /잊어 주간보고"); return Reply(remember(arg, false)) }
            "정리되돌리기", "다운로드정리" -> return Reply("다운로드 폴더 정리는 PC 오목이에서만 할 수 있어요.")
            "배운것" -> { val l = learned().entries.sortedByDescending { it.value.optLong("at") }.take(20)
                return Reply(if (l.isEmpty()) "아직 배운 말이 없어요. Claude 가 처음 보는 말을 풀어 주면 하나씩 배워요 📚" else "배운 말 📚 (이 말 → 이렇게 해요)\n" + l.mapIndexed { i, e -> "${i + 1}. ${e.value.optString("t")} → ${cmdsOf(e.value).joinToString(" / ")}" }.joinToString("\n") + "\n\n지우려면 '/배운것지우기 번호' 또는 '/배운것지우기 전부'") }
            "배운것지우기" -> { val l = learned().entries.sortedByDescending { it.value.optLong("at") }.take(20)
                val k = if (arg == "전부" || arg == "모두") "*" else arg.toIntOrNull()?.let { l.getOrNull(it - 1)?.key } ?: l.firstOrNull { it.value.optString("t").contains(arg) && arg.isNotEmpty() }?.key
                    ?: return Reply("지울 걸 못 찾았어요. '/배운것' 에서 번호를 보고 '/배운것지우기 3' 처럼 써 주세요.")
                learnDel(k); return Reply(if (k == "*") "배운 말을 모두 지웠어요." else "그 말은 잊었어요. 다음엔 다시 Claude 에게 물어볼게요.") }
            "못한일" -> { val r = com.adeccokorea.omoki.data.Sync.act("miss", JSONObject())
                if (!r.ok) return Reply("목록을 못 가져왔어요. ${r.error}", mood = "oops")
                val a = r.data.optJSONArray("miss") ?: JSONArray()
                if (a.length() == 0) return Reply("아직 못 한 일이 없어요 👍")
                val txt = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.joinToString("\n") { "· [${it.optString("dev")}] ${it.optString("text")} → ${it.optString("why")}" }
                return Reply("오목이가 못 한 일 ${a.length()}개 (복사해 뒀어요. 기능 추가 요청할 때 붙여 주세요)\n$txt", effect = Effect.Copy("오목이가 못 한 일\n$txt")) }
            "못한일비우기" -> { com.adeccokorea.omoki.data.Sync.act("miss", JSONObject().put("clear", 1)); return Reply("못 한 일 목록을 비웠어요.") }
        }
        if (!com.adeccokorea.omoki.data.Ai.on() || dict.aiModel.isEmpty()) return Reply("Claude 연결이 필요해요. (설정 > Claude 연결)")
        val clipT = if (arg.isNotEmpty()) arg else ""
        val (pr, f) = when (k) {
            "브리핑" -> "오늘 브리핑해 줘. 오늘 남은 일정, 답이 필요해 보이는 메일, 할 일 우선순위(무엇부터 할지), 날씨·준비물을 짧게 묶어서. 명령은 실행하지 마." to Flags(brief = true)
            "일지정리" -> "오늘 기록과 남은 할 일로 업무일지 초안을 써 줘. 형식: [오늘 한 일] / [진행 중] / [내일 할 일], 각 줄은 · 로 짧게. 완성된 일지는 acts 의 clip 으로 클립보드에 넣고, reply 에도 일지를 보여 줘." to Flags(done = true, memo = true)
            "주간회고" -> "지난 7일 기록으로 주간 회고를 써 줘. [잘한 것] / [밀린 것] / [다음 주에 할 것] 으로 짧게. 완성본은 acts 의 clip 으로 클립보드에 넣고, reply 에도 보여 줘." to Flags(week = true)
            "정리", "할일뽑기" -> "'복사한 글'에서 해야 할 일과 일정(날짜·시간이 있는 약속)을 뽑아 오목이 명령(commands)으로 등록해 줘. 날짜가 없으면 할 일, 시간이 있으면 일정으로. reply 에는 무엇을 넣었는지 목록으로." to Flags(clip = true, clipText = clipT)
            "맞춤법" -> "'복사한 글'의 맞춤법·띄어쓰기·오타만 고쳐 줘. 말투·단어 선택·문장 순서·줄바꿈·이모지는 그대로 둬. 고친 전체 글을 acts 의 clip 으로 넣고, reply 에는 고친 글을 먼저 보여 준 뒤 고친 곳을 '· 틀린 말 → 고친 말' 줄로 (최대 10줄). 고칠 게 없으면 acts 는 비우고 reply 는 '맞춤법 문제없어요 👍' 만." to Flags(clip = true, clipText = clipT)
            "다듬기" -> "'복사한 글'을 뜻은 그대로 두고 자연스럽고 깔끔한 업무용 문장으로 다듬어 줘. 결과는 acts 의 clip 으로 클립보드에 넣고, reply 에 다듬은 글을 보여 줘." to Flags(clip = true, clipText = clipT)
            "존댓말" -> "'복사한 글'을 정중한 존댓말(업무 메일·메신저 말투)로 바꿔 줘. 결과는 acts 의 clip 으로 클립보드에 넣고, reply 에 바꾼 글을 보여 줘." to Flags(clip = true, clipText = clipT)
            "영어로" -> "'복사한 글'을 자연스러운 업무용 영어로 번역해 줘. 결과는 acts 의 clip 으로 클립보드에 넣고, reply 에는 번역문을 그대로 보여 줘." to Flags(clip = true, clipText = clipT)
            else -> "'복사한 글'을 핵심만 3~5줄로 요약해 줘 (· 로 시작). 요약은 acts 의 clip 으로도 넣어 줘." to Flags(clip = true, clipText = clipT)
        }
        return askClaude(t, pr, f, big = true)
    }
    private suspend fun remember(x: String, add: Boolean): String {
        val l = brain().toMutableList()
        if (add) { l.remove(x); l.add(x); while (l.size > 60) l.removeAt(0) } else { val k = x.replace(Regex("\\s+"), ""); l.removeAll { it.replace(Regex("\\s+"), "").contains(k) } }
        Store.setPref("brain", JSONArray(l).toString())
        if (Store.s.account.signedIn) com.adeccokorea.omoki.data.Sync.act("brain", JSONObject().put(if (add) "add" else "del", x))
        return if (add) "기억할게요 🧠 · $x" else "잊었어요 · $x"
    }
    private suspend fun askClaude(t: String, prompt: String = t, f: Flags = Flags(), big: Boolean = false, follow: Triple<String, String, String>? = null): Reply {
        val now = System.currentTimeMillis()
        val msgs = JSONArray()
        // 앞 대화: PC·휴대폰에서 한 대화 (1시간 안, 최근 16개). 답 못 받은 마지막 말은 빼요
        val hist = ArrayList<Pair<String, String>>()
        Store.s.chat.filter { now - it.at < 3600_000L && it.card?.optString("type") != "todo" }.takeLast(17).forEach { m ->
            val role = if (m.me) "user" else "assistant"
            if (hist.isEmpty() && role == "assistant") return@forEach
            if (hist.isNotEmpty() && hist.last().first == role) hist[hist.size - 1] = role to (hist.last().second + "\n" + m.text) else hist.add(role to m.text)
        }
        if (hist.isNotEmpty() && hist.last().first == "user") hist.removeAt(hist.size - 1)
        for ((role, c) in hist) msgs.put(JSONObject().put("role", role).put("content", c))
        val ctxS: String
        if (follow != null) {
            msgs.put(JSONObject().put("role", "user").put("content", follow.first)).put(JSONObject().put("role", "assistant").put("content", follow.second)).put(JSONObject().put("role", "user").put("content", prompt))
            ctxS = follow.third
        } else { msgs.put(JSONObject().put("role", "user").put("content", prompt)); ctxS = aiContext(t, f) }
        var r = com.adeccokorea.omoki.data.Ai.ask(dict.aiModel, dict.aiSystem + "\n\n지금 상황:\n" + ctxS, msgs, if (big || follow != null) 1500 else 900)
        // 키가 틀렸다고 나오면 PC 에서 바꾼 새 키가 있는지 바로 받아 와서 한 번 더
        if (!r.ok && r.code == 401 && Store.s.account.signedIn && com.adeccokorea.omoki.data.Sync.refreshAi())
            r = com.adeccokorea.omoki.data.Ai.ask(dict.aiModel, dict.aiSystem + "\n\n지금 상황:\n" + ctxS, msgs, if (big || follow != null) 1500 else 900)
        if (!r.ok) return Reply("✨ ${r.error}", mood = "oops")
        // 메일 본문이 필요하면 가져와서 한 번 더
        if (follow == null && r.need.startsWith("mail:")) {
            val m = mailMap[r.need.removePrefix("mail:")]
            if (m != null) {
                val g = com.adeccokorea.omoki.data.Sync.act("mailget", JSONObject().put("id", m.id))
                if (!g.ok) return Reply("✨ 메일을 읽지 못했어요. ${g.error}", mood = "oops")
                val sb = StringBuilder("[메일 원문] 제목: ${g.data.optString("subject")}\n")
                val ms = g.data.optJSONArray("msgs") ?: JSONArray()
                for (i in 0 until ms.length()) { val x = ms.optJSONObject(i) ?: continue; sb.append("--- 보낸 사람: ${x.optString("from")}\n${x.optString("body")}\n") }
                sb.append("위 메일 내용을 바탕으로 처음 요청에 답해 줘. need 는 다시 쓰지 마.")
                return askClaude(t, sb.toString(), f, true, Triple(prompt, r.raw.trim(), ctxS))
            }
        }
        val plan = Plan(t, r.commands, r.acts, r.reply.trim(), HashMap(evMap), HashMap(mailMap))
        if (plan.cmds.isEmpty() && plan.acts.isEmpty()) return Reply("✨ " + plan.reply.ifEmpty { "음… 잘 모르겠어요." })
        val risky = plan.acts.filter { it.optString("t") in listOf("event_edit", "event_del") }
        if (risky.isNotEmpty()) {
            pending = plan; pendingAt = System.currentTimeMillis()
            val sum = risky.joinToString("\n") { a -> val e = plan.ev[a.optString("e")]; val en = e?.let { Kt.formatWhen(it.start, !it.allDay) + " " + it.title } ?: "일정"
                if (a.optString("t") == "event_del") "· 일정 지우기: $en" else "· 일정 바꾸기: $en" + (a.optString("start").takeIf { it.isNotBlank() }?.let { " → $it" } ?: "") + (a.optString("title").takeIf { it.isNotBlank() }?.let { " (제목: $it)" } ?: "") }
            return Reply("✨ ${plan.reply}\n$sum\n이대로 할까요?", JSONObject().put("type", "choice").put("options", JSONArray().put(JSONObject().put("label", "네, 해 주세요").put("cmd", "응")).put(JSONObject().put("label", "취소").put("cmd", "아니"))), mood = "")
        }
        return runPlan(plan)
    }
    private suspend fun runPlan(plan: Plan): Reply {
        var eff: Effect? = null; var fail = 0; val notes = ArrayList<String>(); var card: JSONObject? = null
        // 바로잡기('아니 그거 말고 …'): 앞에서 잘못 한 걸 먼저 되돌려요
        var cmds = plan.cmds
        if (cmds.isNotEmpty() && understand(cmds[0])?.op == "undo") { val u = undo(); notes.add("· ${u.text.lineSequence().first()}"); cmds = cmds.drop(1) }
        if (cmds.isNotEmpty()) {
            snap = Snap(System.currentTimeMillis(), "Claude: ${plan.text}", Store.s.todos, Store.s.memos, Store.s.notes)
            for (c in cmds) {
                val m = understand(c)
                if (m == null) { fail++; notes.add("· 이 명령은 알아듣지 못했어요: $c"); continue }
                val parts = if (m.op == "multi") m.list else listOf(m)
                for (x in parts) {
                    try {
                        // Claude 가 시킨 일정은 확인 카드 없이 바로 캘린더에 넣어요 (시간이 있을 때)
                        if (x.op == "event") {
                            val p = Kt.parseWhen(x.a)
                            if (p.hasTime && p.due != null && Store.s.account.signedIn) {
                                val r = com.adeccokorea.omoki.data.Sync.addEvent(p.title, p.due, 60)
                                if (r.ok) r.data.optString("id").takeIf { it.isNotEmpty() }?.let { snap?.events?.add(it) }
                                if (r.ok) notes.add("· 📅 캘린더에 넣었어요: ${Kt.formatWhen(p.due, true)} ${p.title}") else { fail++; notes.add("· 캘린더에 못 넣었어요: ${r.error}") }
                                continue
                            }
                        }
                        val rr = run(x, true); if (rr.effect != null) eff = rr.effect; if (rr.card != null) card = rr.card
                        // 대답만 하고 실제로는 못 한 경우를 숨기지 않아요
                        if (rr.mood == "oops" || Regex("못 찾|못 넣|못 했|못 열|할 수 없|없어요\\.|PC 오목이에서").containsMatchIn(rr.text)) { fail++; notes.add("· " + rr.text.lineSequence().first()) }
                    } catch (e: Exception) { fail++ }
                }
            }
        }
        for (a in plan.acts) {
            try {
                when (a.optString("t")) {
                    "event_edit", "event_del" -> {
                        val e = plan.ev[a.optString("e")]; if (e == null) { fail++; notes.add("· 고칠 일정을 찾지 못했어요"); continue }
                        val b = JSONObject().put("id", e.id)
                        if (a.optString("t") == "event_del") b.put("del", 1) else {
                            a.optString("title").takeIf { it.isNotBlank() }?.let { b.put("title", it) }
                            val st = a.optString("start"); val en = a.optString("end")
                            if (st.isNotBlank()) { val iso = isoOf(st); if (iso == null) { fail++; notes.add("· 시간을 알아듣지 못했어요"); continue }; b.put("start", iso) }
                            if (en.isNotBlank()) isoOf(en)?.let { b.put("end", it) }
                            a.optString("location").takeIf { it.isNotBlank() }?.let { b.put("location", it) }
                        }
                        val r = com.adeccokorea.omoki.data.Sync.act("evedit", b)
                        if (r.ok) notes.add(if (r.data.optBoolean("del")) "· 캘린더에서 지웠어요: ${e.title}" else "· 캘린더를 바꿨어요: ${r.data.optString("title")}") else { fail++; notes.add("· ${r.error}") }
                    }
                    "mail_draft" -> {
                        val b = JSONObject().put("body", a.optString("body"))
                        val mk = a.optString("m")
                        if (mk.isNotBlank()) { val m = plan.mail[mk]; if (m == null) { fail++; continue }; b.put("id", m.id) } else b.put("to", a.optString("to")).put("subject", a.optString("subject"))
                        val r = com.adeccokorea.omoki.data.Sync.act("draft", b)
                        if (r.ok) { notes.add("· 지메일 임시보관함에 답장 초안을 넣었어요. 확인하고 직접 보내 주세요."); if (eff == null) eff = Effect.OpenUrl("https://mail.google.com/mail/mu/mp/#tl/Drafts") } else { fail++; notes.add("· ${r.error}") }
                    }
                    "remember", "forget" -> { val x = a.optString("text").trim(); if (x.isNotEmpty()) remember(x, a.optString("t") == "remember") }
                    "clip" -> { val x = a.optString("text"); if (x.isNotBlank()) { eff = Effect.Copy(x); notes.add("· 결과를 복사해 뒀어요") } }
                    "to_pc" -> { val x = (a.optString("text") + "\n" + a.optString("url")).trim(); if (x.isNotEmpty()) { Store.queueClip(x); com.adeccokorea.omoki.work.Reminders.syncSoon(ctx); notes.add("· PC로 보냈어요 💻 (PC 오목이가 받으면 복사돼요)") } }
                    "open_file", "find_files", "tidy_downloads", "to_phone" -> notes.add("· 그건 PC 오목이에서만 할 수 있어요")
                    else -> { fail++; notes.add("· 모르는 동작이라 건너뛰었어요: ${a.optString("t")}") }
                }
            } catch (e: Exception) { fail++; notes.add("· 오류: ${e.message ?: e.javaClass.simpleName}") }
        }
        // 잘 된 건 배워 둬요 (다음엔 같은 말이면 Claude 없이 바로). 바로잡은 거면 앞의 말에 고친 걸 배워요
        if (fail == 0 && plan.acts.isEmpty() && cmds.isNotEmpty() && plan.reply != "배운 대로 할게요 📚" && cmds.none { understand(it)?.op in listOf("undo", "again") }) {
            var key = plan.text
            if (corrRx.containsMatchIn(key.trim())) {
                val now = System.currentTimeMillis()
                key = Store.s.chat.filter { it.me && now - it.at < 600_000L && it.text.trim() != plan.text.trim() && !corrRx.containsMatchIn(it.text.trim()) }.lastOrNull()?.text ?: ""
            }
            val abs = Regex("\\d+\\s*월\\s*\\d+\\s*일")
            if (key.isNotBlank() && key.length <= 80 && cmds.none { c -> abs.findAll(c).any { !key.replace(" ", "").contains(it.value.replace(" ", "")) } }) learnAdd(key, cmds)
        }
        val tail = (if (notes.isNotEmpty()) "\n" + notes.joinToString("\n") else "") + (if (fail > 0) "\n(일부는 하지 못했어요)" else "") + (if (changed()) "\n되돌리려면 '방금 거 취소해줘'" else "")
        return Reply(("✨ " + plan.reply + tail).trim(), card = card, effect = eff, mood = if (fail > 0) "oops" else "happy")
    }
    private fun isoOf(s: String): String? = try {
        val t = s.trim().replace('T', ' ')
        val ldt = if (t.length <= 10) java.time.LocalDate.parse(t).atStartOfDay() else java.time.LocalDateTime.parse(t.take(16), java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        ldt.atZone(java.time.ZoneId.systemDefault()).toInstant().toString()
    } catch (e: Exception) { null }
    private suspend fun undo(): Reply {
        val u = snap
        if (u == null || System.currentTimeMillis() - u.at > 1800_000) return Reply("되돌릴 게 없어요. (말로 한 일만, 30분 안에 되돌릴 수 있어요)")
        snap = null
        Store.restore(u.todos, u.memos, u.notes)
        // 그때 캘린더에 넣은 일정도 지워요
        var gone = 0
        for (id in u.events) { val r = com.adeccokorea.omoki.data.Sync.act("evedit", JSONObject().put("id", id).put("del", 1)); if (r.ok) gone++ }
        return Reply("되돌렸어요 ↩ · ${u.label}" + (if (gone > 0) "\n📅 캘린더에 넣은 일정 ${gone}개도 지웠어요" else ""), mood = "happy")
    }

    private fun partial(t: String, at: Int, len: Int): Boolean {
        val rest = (t.substring(0, at) + " " + t.substring(at + len)).replace(Regex("[\\s?？!.~,ㅎㅋ]|좀|줘|해줘|알려줘|오목아|오목이"), "")
        return rest.length > 6 && rest.length > len / 2
    }
    fun match(text: String): Match? {
        val t = clean(text); if (t.isEmpty()) return null
        for (it in dict.intents) {
            val m = it.rx?.find(t) ?: continue
            // 긴 문장의 앞부분만 걸린 거면 (예: '다음 회의때 … 메모해놔' 가 '다음 회의' 로) 이 규칙은 건너뛰어요
            if (partial(t, m.range.first, m.value.length)) continue
            fun g(i: Int) = if (i > 0 && i < m.groupValues.size) m.groupValues[i].trim() else ""
            val a = g(it.a); var n = g(it.n).toIntOrNull() ?: 0; var x = g(it.x); val u = g(it.u)
            when (it.op) {
                "open" -> if (resolve(a) == null) continue
                "close" -> if (lookup(a)?.first != "app") continue
                "memo", "todo", "event", "search", "map", "translate", "noteadd", "copy", "share", "chars", "sendto" -> if (a.isEmpty()) continue
                "tododone", "tododel", "todosnooze", "todopri" -> if (findTodo(a) == null) continue
                "calc" -> if (koCalc(a) == null) continue
            }
            if (it.op == "focus" && n == 0) n = Store.s.focusMin.takeIf { v -> v > 0 } ?: 25
            if (it.op == "timer") { if (u == "초") n = maxOf(1, (n + 59) / 60); if (n == 0) n = 5 }
            if (it.op == "dnd") { if (n == 0) n = 60; if (u == "시간") n *= 60 }
            if (it.id == "schedule" || it.id == "schedule2") x = x.ifEmpty { "오늘" }
            val label = it.label.replace("{a}", if (a.length > 24) a.take(23) + "…" else a).replace("{n}", n.toString()).replace("{x}", x)
            return Match(it.id, it.op, a, n, x, u, label, t)
        }
        return null
    }

    // ---------- 할 일 찾기 ----------
    private fun strip(s: String) = norm(s).replace(Regex("(을|를|은|는|이|가|도|좀|그|그거|거|것|일|할일|하기|했어|다)$"), "")
    fun findTodo(q: String): Todo? {
        val nq = strip(q); if (nq.length < 1) return null
        val list = Store.s.todos
        var best: Todo? = null; var bs = 0
        for (t in list) {
            val k = norm(t.title)
            var sc = when { k == nq -> 5000; k.startsWith(nq) -> 3000 - k.length; k.contains(nq) -> 2000 - k.length; nq.contains(k) && k.length >= 2 -> 1500 - (nq.length - k.length); else -> 0 }
            if (sc > 0 && !t.done) sc += 500
            if (sc > bs) { bs = sc; best = t }
        }
        return best
    }

    // ---------- 말로 계산 ----------
    private fun koNumbers(s0: String): String {
        val rx = Regex("((\\d[\\d,]*(\\.\\d+)?)?\\s*(억|만|천|백)|(\\d[\\d,]*(\\.\\d+)?))(\\s*((\\d[\\d,]*(\\.\\d+)?)?\\s*(억|만|천|백)|(\\d[\\d,]*(\\.\\d+)?)))*")
        return rx.replace(s0) { mr ->
            val seg = mr.value
            if (!Regex("[억만천백]").containsMatchIn(seg)) return@replace seg
            var total = 0.0; var small = 0.0
            Regex("(\\d[\\d,]*(?:\\.\\d+)?)?\\s*(억|만|천|백)|(\\d[\\d,]*(?:\\.\\d+)?)").findAll(seg).forEach { t ->
                val num = (t.groupValues[1].ifEmpty { t.groupValues[3] }).replace(",", "").toDoubleOrNull()
                when (t.groupValues[2]) {
                    "억" -> { total += (small + (num ?: if (small == 0.0) 1.0 else 0.0)) * 1e8; small = 0.0 }
                    "만" -> { total += (small + (num ?: if (small == 0.0) 1.0 else 0.0)) * 1e4; small = 0.0 }
                    "천" -> small += (num ?: 1.0) * 1000
                    "백" -> small += (num ?: 1.0) * 100
                    else -> small += num ?: 0.0
                }
            }
            val v = total + small
            if (v == Math.floor(v)) v.toLong().toString() else v.toString()
        }
    }
    /** "48000원 3명이서 나누면" → (식 결과 글, 값) */
    fun koCalc(text: String): Pair<String, String>? {
        var s = " " + koNumbers(text) + " "
        var perPerson = false; var unit = if (text.contains("원")) "원" else ""
        s = s.replace(Regex("(\\d+(?:\\.\\d+)?)\\s*(명이서|명이|명으로|명|사람)\\s*(이\\s*)?(나누면|나눠|나누기|엔빵|n빵|빵|씩)?")) { m -> perPerson = true; " / " + m.groupValues[1] + " " }
        s = s.replace(Regex("(엔빵|n빵|1\\s*/\\s*n)"), " ")
        s = s.replace(Regex("(\\d+(?:\\.\\d+)?)\\s*(%|퍼센트|프로)\\s*(할인|빼면|깎으면|싸게)"), " *(1-$1/100) ")
        s = s.replace(Regex("(\\d+(?:\\.\\d+)?)\\s*(%|퍼센트|프로)\\s*(인상|올리면|더하면|오르면|추가)"), " *(1+$1/100) ")
        s = s.replace(Regex("의\\s*(\\d+(?:\\.\\d+)?)\\s*(%|퍼센트|프로)"), " *$1/100 ")
        s = s.replace(Regex("부가세\\s*(포함|붙이면|더하면|별도|까지)"), " *1.1 ")
        s = s.replace(Regex("부가세\\s*(는|가|만)?\\s*(얼마|몇)"), " *0.1 ")
        s = s.replace(Regex("(\\d+(?:\\.\\d+)?)\\s*제곱"), " ($1*$1) ")
        s = s.replace(Regex("루트\\s*(\\d+(?:\\.\\d+)?)")) { m -> " " + sqrt(m.groupValues[1].toDouble()).toString() + " " }
        s = s.replace(Regex("(더하기|플러스|더해서|더하면)"), " + ").replace(Regex("(빼기|마이너스|빼면|에서\\s*빼)"), " - ")
            .replace(Regex("(곱하기|곱해서|곱하면|x|×)"), " * ").replace(Regex("(나누기|나누면|나눠|나눈|÷)"), " / ")
            .replace(Regex("(\\d+(?:\\.\\d+)?)\\s*(으로|로)\\s*/"), "/ $1")
        s = s.replace(Regex("[^\\d.+\\-*/()%]"), "")
        s = s.replace(Regex("^[+*/]+|[+\\-*/]+$"), "")
        if (s.isEmpty() || !Regex("[+\\-*/%]").containsMatchIn(s)) return null
        val v = Kt.tryCalc("=$s") ?: return null
        val label = if (perPerson) "1인당 $v$unit" else "$v$unit"
        return "= $label" to v.replace(",", "")
    }

    // ---------- 답하기 ----------
    suspend fun answer(input: String): Reply {
        val r = answer0(input)
        val t = input.trim()
        if (t.isNotEmpty() && !t.startsWith("/") && (r.mood == "oops" || missRx.containsMatchIn(r.text))) missed(t, r.text.removePrefix("✨ "))
        return r
    }
    private suspend fun answer0(input: String): Reply {
        val t = input.trim()
        if (t.isEmpty()) return Reply("말씀해 주세요! 삐요")
        pending?.let { p ->
            val yn = yesNo(t)
            if (yn != 0 && System.currentTimeMillis() - pendingAt < 600_000) { pending = null; return if (yn > 0) runPlan(p) else Reply("알겠어요, 하지 않을게요.") }
        }
        if (t.startsWith("/")) preset(t)?.let { return it }
        Kt.tryCalc(t)?.let { return Reply("= $it", effect = null, mood = "happy") }
        Kt.tryDateCalc(t)?.let { return Reply(it) }
        if (Regex("\\d").containsMatchIn(t)) {
            var rates = Store.rates
            if (Regex("(달러|달라|불|usd|\\$|엔|jpy|유로|eur|€|위안|cny|파운드화|gbp|원화)", RegexOption.IGNORE_CASE).containsMatchIn(t) && (rates == null || System.currentTimeMillis() - Store.ratesAt > 12 * 3600_000)) {
                com.adeccokorea.omoki.data.Api.fetchRates()?.let { Store.saveRates(it); rates = it }
            }
            Kt.tryConvert(t, rates)?.let { return Reply(it.first) }
        }
        val m = understand(t)
        if (m != null) return run(m)
        // 전에 배운 말이면 Claude 없이 바로 (빠르고 사용량도 안 들어요)
        learned()[lkey(t)]?.let { o -> val c = cmdsOf(o); if (c.isNotEmpty()) return runPlan(Plan(t, c, emptyList(), "배운 대로 할게요 📚", HashMap(), HashMap())) }
        if (com.adeccokorea.omoki.data.Ai.on() && dict.aiModel.isNotEmpty() && !t.startsWith("/")) return askClaude(t)
        if (dict.askRx?.containsMatchIn(t) == true) {
            val g = guessText(clean(t))
            if (g != null && match(g) != null) {
                val card = JSONObject().put("type", "choice").put("options", JSONArray()
                    .put(JSONObject().put("label", g).put("cmd", g))
                    .put(JSONObject().put("label", "할 일로 추가").put("cmd", "@todo $t"))
                    .put(JSONObject().put("label", "메모로 저장").put("cmd", "@memo $t")))
                return Reply("혹시 '$g' 물어보신 거예요?", card)
            }
        }
        // 모르는 말 → 할 일/메모/일정으로 넣을지 물어봄
        val kind = Kt.guessKind(t)
        val card = JSONObject().put("type", "choice").put("options", JSONArray()
            .put(JSONObject().put("label", "할 일로 추가").put("cmd", "@todo $t"))
            .put(JSONObject().put("label", "메모로 저장").put("cmd", "@memo $t"))
            .put(JSONObject().put("label", "메모장에 적기").put("cmd", "@note $t")))
        val p = Kt.parseWhen(t)
        if (kind == "event" || p.hasTime) card.getJSONArray("options").put(0, JSONObject().put("label", "일정으로 넣기").put("cmd", "@event $t"))
        return Reply(listOf("음… 이건 어떻게 할까요?", "제가 아직 모르는 말이에요. 이렇게 해 드릴까요?", "어떻게 도와 드릴까요? 골라 주세요!").random(), card)
    }

    /** 버튼 명령: @todo / @memo / @note / @event */
    suspend fun command(cmd: String): Reply? {
        val i = cmd.indexOf(' '); if (!cmd.startsWith("@") || i < 0) return null
        val body = cmd.substring(i + 1)
        return when (cmd.substring(0, i)) {
            "@todo" -> addTodo(body)
            "@memo" -> addMemo(body)
            "@note" -> noteAdd(body)
            "@event" -> eventCard(body)
            "@pc" -> { Store.queueClip(body); Reply("PC로 보냈어요! PC 오목이가 받으면 바로 복사돼요 (Ctrl+V).", mood = "done") }
            else -> null
        }
    }

    private fun addTodo(text: String): Reply {
        val p = Kt.parseTodo(text)
        val t = Todo(title = p.title, due = p.due, hasTime = p.hasTime, pri = p.pri, rep = p.rep, remind = p.remind)
        Store.addTodo(t)
        val w = Kt.formatWhen(p.due, p.hasTime)
        val msg = if (t.remind) "${w}에 알려 드릴게요 · ${p.title}" else {
            val ex = listOfNotNull(w.ifEmpty { null }, Kt.formatRep(p.rep).ifEmpty { null }, if (p.pri) "중요" else null)
            "할 일에 적었어요 · ${p.title}" + if (ex.isNotEmpty()) " (${ex.joinToString(" · ")})" else ""
        }
        return Reply(msg, JSONObject().put("type", "todos").put("ids", JSONArray().put(t.id)), mood = "done")
    }
    private fun addMemo(text: String): Reply {
        val tx = text.replace(Regex("^\\s*(메모|memo)\\s*[:：]?\\s*"), "").trim()
        Store.addMemo(Memo(text = tx))
        return Reply("메모에 적었어요 · " + (if (tx.length > 30) tx.take(29) + "…" else tx), mood = "done")
    }
    private fun noteAdd(text: String): Reply {
        val st = Store.s
        val target = st.notes.firstOrNull { it.id == Note.PAD_ID } ?: st.notes.maxByOrNull { it.updated }
        val id = target?.id ?: Note.PAD_ID
        val old = target?.text ?: ""
        val line = if (Regex("^[-·•]").containsMatchIn(text.trim())) text.trim() else "- " + text.trim()
        Store.upsertNote(id, if (old.isBlank()) line else old.trimEnd() + "\n" + line)
        val title = Store.s.notes.firstOrNull { it.id == id }?.title ?: "메모장"
        return Reply("'$title'에 적었어요. PC 바탕화면 메모에도 바로 보여요.", JSONObject().put("type", "note").put("id", id), mood = "done")
    }
    private suspend fun eventCard(text: String): Reply {
        val p = Kt.parseWhen(text)
        if (!Store.s.account.signedIn) return Reply("로그인하면 구글 캘린더에 넣어 드릴게요. (설정 > 로그인)")
        val start = if (p.hasTime && p.due != null) p.due else null
        // 시간까지 말했으면 묻지 않고 바로 넣어요 (PC 와 같게). 시간이 없을 때만 고르기 카드
        if (start != null) {
            val r = com.adeccokorea.omoki.data.Sync.addEvent(p.title, start, 60)
            if (!r.ok) return Reply("캘린더에 못 넣었어요 · ${r.error}", mood = "oops")
            r.data.optString("id").takeIf { it.isNotEmpty() }?.let { snap?.events?.add(it) }
            val done = JSONObject().put("type", "event").put("title", p.title).put("start", start).put("hasTime", true).put("minutes", 60).put("done", true)
            return Reply("📅 캘린더에 넣었어요! ${Kt.formatWhen(start, true)} ${p.title}\n되돌리려면 '방금 거 취소해줘'", done, mood = "done")
        }
        val card = JSONObject().put("type", "event").put("title", p.title).put("start", start ?: (p.due ?: Kt.ms(Kt.today().plusDays(1).atTime(10, 0))))
            .put("hasTime", start != null).put("minutes", 60)
        return Reply(if (start != null) "캘린더에 넣을게요. 이대로 맞나요?" else "몇 시로 넣을까요? 시간을 골라 주세요.", card)
    }

    // ---------- 동작 ----------
    private suspend fun run(a: Match, inner: Boolean = false): Reply {
        val now = System.currentTimeMillis()
        if (!inner && a.op in listOf("event", "todo", "memo", "remind", "tododone", "tododel", "todopri", "todosnooze", "todoclean", "memodel", "noteadd", "clipmemo", "multi"))
            snap = Snap(now, a.label, Store.s.todos, Store.s.memos, Store.s.notes)
        if (a.op in listOf("chat", "lotto", "rand", "genpw", "info") && a.id != "pick") lastAct = a
        if (a.op in listOf("tododone", "tododel", "todopri", "todosnooze")) findTodo(a.a)?.let { lastTodo = it.title; lastAt = now }
        if (a.op == "todo" || a.op == "remind") { lastTodo = Kt.parseTodo(a.a).title; lastAt = now }
        when (a.op) {
            "undo" -> return undo()
            "again" -> return lastAct?.let { run0(it) } ?: Reply("무엇을 한 번 더 할까요? 예) 아재개그 해줘")
            "suggest" -> return a.inner?.let { run(it) } ?: Reply("삐요?")
            "remind" -> return addTodo(a.a + " 알려줘")
            "multi" -> {
                val outs = ArrayList<String>(); var eff: Effect? = null; var mood = "done"
                for (x in a.list) { val r = run(x, true); outs.add("· " + r.text); if (r.effect != null) eff = r.effect; if (r.mood.isNotEmpty()) mood = r.mood }
                return Reply("${a.list.size}가지 처리했어요!\n" + outs.joinToString("\n"), effect = eff, mood = mood)
            }
        }
        return run0(a)
    }
    private suspend fun run0(a: Match): Reply {
        val st = Store.s; val enc = { s: String -> URLEncoder.encode(s, "UTF-8") }
        when (a.op) {
            "chat" -> {
                val text = when (a.id) {
                    "hello" -> if (Regex("아침|굿모닝").containsMatchIn(a.raw)) pick("morning") else pick("hello")
                    "lunch" -> "오늘은 ${pick("lunch")} 어때요? 삐요!"
                    "drink" -> "${pick("drink")} 어때요? ☕"
                    "snack" -> "${pick("snack")} 하나 어때요? 🍪"
                    "coin" -> if (Random.nextBoolean()) "앞면이에요! 🪙" else "뒷면이에요! 🪙"
                    "dice" -> "데구르르… ${Random.nextInt(1, 7)}! 🎲"
                    "rps" -> { val h = listOf("가위 ✌️", "바위 ✊", "보 🖐️").random(); "저는 $h 냈어요! 이겼어요?" }
                    "pick" -> {
                        val opts = a.a.split(Regex("\\s*(?:,|，|/|이랑|랑|하고|아니면|또는|or|vs)\\s*")).filter { it.isNotBlank() }
                        if (opts.size > 1) "음… \"${opts.random()}\"(으)로 해요!" else "골라 줄 것들을 쉼표로 적어 주세요. 예) 짜장, 짬뽕 중에 골라줘"
                    }
                    else -> pick(a.id)
                }
                return Reply(text, mood = if (a.id in listOf("love", "praise")) "love" else "happy")
            }
            "help" -> return Reply("이렇게 말해 보세요!", JSONObject().put("type", "help"))
            "punch" -> return punch(a)
            "info" -> return info(a)
            "brief" -> return brief(a.id != "brief")
            "wrapup" -> return wrapup()
            "focus" -> return Reply("${a.n}분 집중 시작! 끝나면 알려 드릴게요. 화이팅!", effect = Effect.Focus(a.n), mood = "focus")
            "focusoff" -> return Reply("집중 타이머를 껐어요.", effect = Effect.FocusOff)
            "timer" -> {
                val t = Todo(title = "${a.n}분 타이머 끝", due = System.currentTimeMillis() + a.n * 60_000L, hasTime = true, remind = true)
                Store.addTodo(t)
                return Reply("${a.n}분 뒤에 알려 드릴게요! ⏱", mood = "done")
            }
            "dnd" -> return Reply(if (a.n >= 60 && a.n % 60 == 0) "${a.n / 60}시간 동안 조용히 있을게요. 쉿!" else "${a.n}분 동안 조용히 있을게요. 쉿!", effect = Effect.Quiet(a.n))
            "dndoff" -> return Reply("다시 알려 드릴게요!", effect = Effect.QuietOff)
            "capture" -> return Reply("화면 캡처는 PC 오목이에서 돼요. 휴대폰은 전원+볼륨 아래 키로 찍어 주세요!")
            "lock" -> return Reply("화면 잠그기는 PC 오목이에서 돼요.")
            "vol" -> return Reply(when (a.id) { "volup" -> "소리를 키웠어요 🔊"; "voldown" -> "소리를 줄였어요 🔉"; else -> "음소거했어요 🔇" },
                effect = Effect.Volume(when (a.id) { "volup" -> 1; "voldown" -> -1; else -> 0 }))
            "home" -> { if (com.adeccokorea.omoki.pet.PetService.cur != null) { com.adeccokorea.omoki.pet.PetService.hide(30); return Reply("30분 동안 둥지에서 쉬고 올게요. 길게 누른 메뉴나 알림에서 다시 부를 수 있어요!") }; return Reply(listOf("저는 둥지에서 쉬고 있을게요. 부르면 바로 나와요!", "잘 자요~ 아니 잘 쉬어요! 삐요").random()) }
            "wake" -> return Reply("부르셨어요? 삐요!", mood = "happy")
            "widget" -> return Reply("휴대폰에서는 홈 화면을 길게 눌러 '위젯'에서 오목이를 골라 주세요! 할 일·일정·메모장 위젯이 있어요.")
            "tab" -> return Reply("열어 드릴게요!", effect = Effect.Tab(when (a.id) { "tab_todo" -> "tasks"; "tab_memo" -> "memos"; "tab_set" -> "settings"; "tab_event", "tab_log" -> "cal"; else -> "today" }))
            "clipmemo" -> return Reply("복사한 글을 메모에 적을게요.", effect = Effect.ClipMemo)
            "memo" -> return addMemo(a.a)
            "todo" -> return addTodo(a.a)
            "event" -> return eventCard(a.a)
            "compose" -> return Reply("새 메일을 열어요.", effect = Effect.OpenUrl("mailto:"))
            "translate" -> {
                val tk = mapOf("영어" to "en", "일본어" to "ja", "일어" to "ja", "중국어" to "zh-CN", "중국말" to "zh-CN", "한국어" to "ko", "한글" to "ko")[a.x]
                    ?: if (Regex("[가-힣]").containsMatchIn(a.a)) "en" else "ko"
                return Reply("파파고에서 번역해요.", effect = Effect.OpenUrl("https://papago.naver.com/?sk=auto&tk=$tk&st=" + enc(a.a)))
            }
            "map" -> return Reply("지도에서 찾아요 🗺️", effect = Effect.OpenUrl("https://map.naver.com/p/search/" + enc(a.a)))
            "search" -> {
                val r0 = if (a.id == "search") resolve(a.a) else null
                if (r0 != null && !r0.missing) return Reply("${r0.name} 열게요!", effect = openEffect(r0))
                val url = when {
                    a.id == "dict" -> "https://search.naver.com/search.naver?query=" + enc(a.a + " 뜻")
                    Regex("유튜브|유튭|유투브").containsMatchIn(a.x) -> "https://www.youtube.com/results?search_query=" + enc(a.a)
                    a.x == "구글" -> "https://www.google.com/search?q=" + enc(a.a)
                    a.x == "다음" -> "https://search.daum.net/search?q=" + enc(a.a)
                    else -> "https://search.naver.com/search.naver?query=" + enc(a.a)
                }
                return Reply("찾아볼게요! 🔍", effect = Effect.OpenUrl(url))
            }
            "close" -> return Reply("휴대폰에서는 최근 앱 화면에서 밀어서 꺼 주세요.")
            "open" -> {
                val r = resolve(a.a) ?: return Reply("'${a.a}'을(를) 못 찾았어요.")
                if (r.missing) return Reply("${r.name}이(가) 이 휴대폰에 없어요. 설치돼 있는지 확인해 주세요.")
                return Reply("${r.name} 열게요!", effect = openEffect(r))
            }
            "lotto" -> {
                val nums = (1..45).shuffled().take(6).sorted()
                return Reply("이번 주 오목이 추천 번호! 🍀\n" + nums.joinToString("  ") + "\n(재미로만 봐 주세요 삐요)")
            }
            "rand" -> {
                val lo = minOf(a.n, a.x.toIntOrNull() ?: a.n); val hi = maxOf(a.n, a.x.toIntOrNull() ?: a.n)
                return Reply("$lo~$hi 중에… ${if (hi > lo) Random.nextInt(lo, hi + 1) else lo}! 🎲")
            }
            "genpw" -> {
                val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*"
                val r = SecureRandom(); val pw = (1..16).map { chars[r.nextInt(chars.length)] }.joinToString("")
                return Reply("이 비밀번호 어때요? (어디에도 저장하지 않아요)", JSONObject().put("type", "copy").put("value", pw))
            }
            "flash" -> return Reply(if (a.id == "flash_off") "손전등을 껐어요." else "손전등을 켰어요! 🔦", effect = Effect.Flash(a.id != "flash_off"))
            "alarm" -> {
                val src = if (Regex("(오전|오후|아침|저녁|밤|낮|새벽)").containsMatchIn(a.a)) a.a
                    else Regex("(\\d{1,2})\\s*시").replace(a.a) { m -> val h = m.groupValues[1].toInt(); (if (h in 4..9) "오전 " else "") + m.value }
                val p = Kt.parseWhen(src)
                if (!p.hasTime || p.due == null) return Reply("몇 시에 맞출까요? 예) 내일 7시 알람")
                val tm = Kt.ldt(p.due)
                val days = Kt.dayDiff(p.due, System.currentTimeMillis()).toInt()
                val label = p.title.replace(Regex("(알람|모닝콜|맞춰|설정|줘|좀)"), "").trim()
                return Reply("${Kt.formatWhen(p.due, true)} 알람을 맞출게요 ⏰", effect = Effect.Alarm(tm.hour, tm.minute, label.ifEmpty { "오목이 알람" }, days))
            }
            "memodel" -> {
                val m = st.memos.firstOrNull() ?: return Reply("지울 메모가 없어요.")
                Store.deleteMemo(m.id)
                return Reply("마지막 메모를 지웠어요 · " + m.text.take(20))
            }
            "noteadd" -> return noteAdd(a.a)
            "notenew" -> {
                val id = newId().take(12)
                Store.upsertNote(id, a.a.trim())
                return Reply("새 메모장을 만들었어요!", JSONObject().put("type", "note").put("id", id), effect = Effect.OpenNote(id))
            }
            "noteshow" -> return Reply(if (st.notes.isEmpty()) "아직 메모장이 없어요. '새 메모장 만들어줘' 라고 해 보세요!" else "메모장 ${st.notes.size}개예요.", JSONObject().put("type", "notes"))
            "todoclean" -> {
                val done = st.todos.filter { it.done }
                done.forEach { Store.deleteTodo(it.id) }
                return Reply(if (done.isEmpty()) "정리할 완료 항목이 없어요." else "완료한 할 일 ${done.size}개를 정리했어요 ✨")
            }
            "tododone" -> {
                val t = findTodo(a.a) ?: return Reply("'${a.a}' 할 일을 못 찾았어요.")
                if (t.done) return Reply("'${t.title}'은(는) 이미 끝낸 일이에요!")
                Store.toggleTodo(t.id)
                val left = Store.s.todos.count { !it.done && it.due != null && !Kt.ld(it.due).isAfter(Kt.today()) }
                return Reply("'${t.title}' 완료! 👏" + if (left == 0) " 오늘 할 일 다 끝냈어요!" else " 오늘 ${left}개 남았어요.", mood = "love")
            }
            "tododel" -> {
                val t = findTodo(a.a) ?: return Reply("'${a.a}' 할 일을 못 찾았어요.")
                Store.deleteTodo(t.id)
                return Reply("'${t.title}'을(를) 지웠어요.")
            }
            "todopri" -> {
                val t = findTodo(a.a) ?: return Reply("'${a.a}' 할 일을 못 찾았어요.")
                Store.updateTodo(t.id) { it.copy(pri = true) }
                return Reply("'${t.title}'에 중요 표시했어요 ⭐")
            }
            "todosnooze" -> {
                val t = findTodo(a.a) ?: return Reply("'${a.a}' 할 일을 못 찾았어요.")
                val nd = snoozeTo(t, a.x)
                Store.updateTodo(t.id) { it.copy(due = nd, notified = false) }
                return Reply("'${t.title}' → ${Kt.formatWhen(nd, t.hasTime)}(으)로 미뤘어요.")
            }
            "calc" -> { val c = koCalc(a.a) ?: return Reply("계산을 못 했어요. 예) 48000원 3명이서 나누면"); return Reply(c.first, JSONObject().put("type", "copy").put("value", c.second)) }
            "share" -> {
                val pkg = when { a.x.contains("카") -> "com.kakao.talk"; a.x == "슬랙" -> "com.Slack"; else -> null }
                return Reply("보낼 곳을 골라 주세요!", effect = Effect.Share(a.a, pkg?.takeIf { installed(it) }))
            }
            "copy" -> return Reply("복사했어요 📋", effect = Effect.Copy(a.a))
            "sendto" -> {
                val clip = Regex("^(방금|지금|아까)?\\s*(복사한|복사해\\s*둔)\\s*(거|것|글|내용|주소|링크)?$").matches(a.a.trim())
                return Reply(if (clip) "방금 복사한 글을 PC로 보낼게요." else "PC로 보냈어요! PC 오목이가 받으면 바로 복사돼요 (Ctrl+V).", effect = Effect.SendDev(a.a, clip), mood = "done")
            }
            "chars" -> { val s = a.a.trim(); return Reply("${s.length}자예요 (공백 빼면 ${s.replace(Regex("\\s"), "").length}자).") }
        }
        return Reply("휴대폰에서는 아직 못 하는 일이에요. PC 오목이에게 부탁해 주세요!")
    }

    private fun snoozeTo(t: Todo, to: String): Long {
        val today = Kt.today()
        val keep = { d: LocalDate -> if (t.hasTime && t.due != null) { val tm = Kt.ldt(t.due); Kt.ms(d.atTime(tm.hour, tm.minute)) } else Kt.ms(d) }
        val wd = mapOf("월" to DayOfWeek.MONDAY, "화" to DayOfWeek.TUESDAY, "수" to DayOfWeek.WEDNESDAY, "목" to DayOfWeek.THURSDAY, "금" to DayOfWeek.FRIDAY, "토" to DayOfWeek.SATURDAY, "일" to DayOfWeek.SUNDAY)
        return when {
            to.startsWith("내일") -> keep(today.plusDays(1))
            to.startsWith("모레") -> keep(today.plusDays(2))
            to.contains("다음") || to.contains("담주") -> keep(today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)))
            to.startsWith("주말") -> keep(today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)))
            to.startsWith("이따") -> System.currentTimeMillis() + 2 * 3600_000L
            to.startsWith("저녁") -> Kt.ms(today.atTime(18, 0))
            to.startsWith("오후") -> Kt.ms(today.atTime(14, 0))
            wd.containsKey(to.take(1)) -> keep(today.with(TemporalAdjusters.next(wd[to.take(1)]!!)))
            else -> keep(today.plusDays(1))
        }
    }

    // ---------- 알려 주기 ----------
    private fun evsOn(d: LocalDate) = Store.s.events.filter { e -> e.start < Kt.ms(d.plusDays(1)) && e.end > Kt.ms(d) }
    private fun todayTodos() = Store.s.todos.filter { !it.done && (Kt.group(it) == "오늘" || Kt.group(it) == "밀린 일") }

    private suspend fun info(a: Match): Reply {
        val st = Store.s; val nowMs = System.currentTimeMillis(); val today = Kt.today()
        fun needLogin() = !st.account.signedIn
        when (a.id) {
            "time" -> { val t = Kt.ldt(nowMs); return Reply("${if (t.hour < 12) "오전" else "오후"} ${if (t.hour % 12 == 0) 12 else t.hour % 12}시 ${t.minute}분이에요.") }
            "date" -> return Reply("${Kt.mdw(nowMs)}이에요.")
            "weekno" -> return Reply("오늘은 올해 ${Kt.weekOfYear(today)}주차예요.")
            "until_weekend" -> {
                if (Kt.isWeekend(today)) return Reply("지금 주말이에요! 푹 쉬어요 🌿")
                val sat = today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY)); val d = ChronoUnit.DAYS.between(today, sat)
                return Reply(if (d == 1L) "내일이 토요일이에요! 오늘 하루만 힘내요 🎉" else "주말까지 ${d}일 남았어요. 금요일까지 ${d - 1}일!")
            }
            "until_off", "until_lunch" -> {
                val key = if (a.id == "until_off") "wrapTime" else "lunchTime"
                val def = if (a.id == "until_off") "18:00" else "12:00"
                val hm = Store.pref(key, def).split(":"); val h = hm.getOrNull(0)?.toIntOrNull() ?: 18; val mi = hm.getOrNull(1)?.toIntOrNull() ?: 0
                val target = Kt.ms(today.atTime(h, mi)); val left = (target - nowMs) / 60000
                val what = if (a.id == "until_off") "퇴근" else "점심"
                return Reply(if (left <= 0) "벌써 ${what} 시간이 지났어요! 삐요~" else if (left < 60) "$what ${left}분 남았어요! 조금만 힘내요" else "$what ${left / 60}시간 ${left % 60}분 남았어요 (${"%02d:%02d".format(h, mi)})")
            }
            "until_holiday" -> {
                val y = today.year
                val lunar = mapOf("설" to mapOf(2026 to "2026-02-17", 2027 to "2027-02-07", 2028 to "2028-01-27", 2029 to "2029-02-13"),
                    "추석" to mapOf(2026 to "2026-09-25", 2027 to "2027-09-15", 2028 to "2028-10-03", 2029 to "2029-09-22"))
                var name = a.x; var d: LocalDate? = when {
                    a.x.startsWith("크리스마스") || a.x.startsWith("성탄") -> LocalDate.of(y, 12, 25).let { if (it.isBefore(today)) it.plusYears(1) else it }
                    a.x == "새해" || a.x == "신정" -> LocalDate.of(y + 1, 1, 1)
                    a.x == "연말" || a.x == "올해" -> { name = "올해 마지막 날"; LocalDate.of(y, 12, 31) }
                    a.x.startsWith("설") -> (lunar["설"]!![y]?.let { LocalDate.parse(it) }?.takeIf { !it.isBefore(today) } ?: lunar["설"]!![y + 1]?.let { LocalDate.parse(it) }).also { name = "설날" }
                    a.x == "추석" -> lunar["추석"]!![y]?.let { LocalDate.parse(it) }?.takeIf { !it.isBefore(today) } ?: lunar["추석"]!![y + 1]?.let { LocalDate.parse(it) }
                    else -> null
                }
                if (d == null) return Reply("그 날짜는 아직 몰라요. 예) 12월 25일까지 며칠")
                val n = ChronoUnit.DAYS.between(today, d)
                return Reply(if (n == 0L) "오늘이 바로 ${name}이에요! 🎉" else "${name}까지 ${n}일 남았어요 (${Kt.dateKo(d)})")
            }
            "schedule", "schedule2" -> {
                if (needLogin()) return Reply("로그인하면 구글 캘린더 일정을 알려 드릴게요. (설정 > 로그인)")
                val day = if (a.x == "내일") today.plusDays(1) else today
                val evs = evsOn(day).filter { a.x == "내일" || it.allDay || it.end > nowMs }
                if (evs.isEmpty()) return Reply(if (a.x == "내일") "내일은 일정이 없어요." else "오늘은 남은 일정이 없어요.")
                return Reply("${a.x} 일정 ${evs.size}개예요.", JSONObject().put("type", "events").put("ids", JSONArray(evs.map { it.id })))
            }
            "next_event" -> {
                if (needLogin()) return Reply("로그인하면 다음 일정을 알려 드릴게요.")
                val e = st.events.filter { !it.allDay && it.start > nowMs }.minByOrNull { it.start } ?: return Reply("앞으로 7일 동안 잡힌 일정이 없어요.")
                val mins = (e.start - nowMs) / 60000
                val when0 = if (mins < 60) "${mins}분 뒤" else if (Kt.dayDiff(e.start, nowMs) == 0L) "오늘 ${Kt.hmKo(e.start)}" else "${Kt.formatWhen(e.start, true)}"
                return Reply("다음 일정은 $when0 '${e.title}'이에요." + (if (e.location.isNotBlank()) " (📍${e.location})" else ""), JSONObject().put("type", "events").put("ids", JSONArray().put(e.id)))
            }
            "week_sched" -> {
                if (needLogin()) return Reply("로그인하면 일정을 알려 드릴게요.")
                val mon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { if (a.x.contains("다음") || a.x.contains("담주")) it.plusWeeks(1) else it }
                val end = mon.plusDays(7)
                val evs = st.events.filter { it.start >= Kt.ms(maxOf(mon, today)) && it.start < Kt.ms(end) }
                if (evs.isEmpty()) return Reply("${a.x}엔 잡힌 일정이 없어요." + if (a.x.contains("다음")) " (7일 뒤까지만 알 수 있어요)" else "")
                return Reply("${a.x} 일정 ${evs.size}개예요.", JSONObject().put("type", "events").put("ids", JSONArray(evs.map { it.id })))
            }
            "free" -> {
                if (needLogin()) return Reply("로그인하면 빈 시간을 찾아 드릴게요.")
                val day = if (a.x == "내일") today.plusDays(1) else today
                var cur = maxOf(Kt.ms(day.atTime(9, 0)), if (day == today) ((nowMs / 1800_000L) + 1) * 1800_000L else 0L)
                val endDay = Kt.ms(day.atTime(18, 0))
                val busy = evsOn(day).filter { !it.allDay }.sortedBy { it.start }
                val gaps = ArrayList<String>()
                for (e in busy) { if (e.start - cur >= 30 * 60_000) gaps.add("${Kt.hm(cur)}~${Kt.hm(e.start)}"); cur = maxOf(cur, e.end) }
                if (endDay - cur >= 30 * 60_000) gaps.add("${Kt.hm(cur)}~${Kt.hm(endDay)}")
                return Reply(if (gaps.isEmpty()) "${a.x.ifEmpty { "오늘" }}은 9~18시 사이에 빈 시간이 없어요 😵" else "${a.x.ifEmpty { "오늘" }} 빈 시간이에요 (30분 이상)\n" + gaps.joinToString("\n") { "· $it" })
            }
            "todos" -> {
                val open = todayTodos(); val all = st.todos.count { !it.done }
                if (open.isEmpty()) return Reply(if (all > 0) "오늘 할 일은 다 했어요! (나중 할 일 ${all}개)" else "남은 할 일이 없어요. 최고예요!", mood = "love")
                return Reply("오늘 할 일 ${open.size}개예요.", JSONObject().put("type", "todos").put("ids", JSONArray(open.map { it.id })))
            }
            "todos_tom" -> {
                val l = st.todos.filter { !it.done && it.due != null && Kt.ld(it.due) == today.plusDays(1) }
                return if (l.isEmpty()) Reply("내일 할 일은 아직 없어요.") else Reply("내일 할 일 ${l.size}개예요.", JSONObject().put("type", "todos").put("ids", JSONArray(l.map { it.id })))
            }
            "todos_week" -> {
                val mon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { if (a.x.contains("다음") || a.x.contains("담주")) it.plusWeeks(1) else it }
                val l = st.todos.filter { !it.done && it.due != null && !Kt.ld(it.due).isBefore(mon) && Kt.ld(it.due).isBefore(mon.plusDays(7)) }
                return if (l.isEmpty()) Reply("${a.x} 할 일은 없어요.") else Reply("${a.x} 할 일 ${l.size}개예요.", JSONObject().put("type", "todos").put("ids", JSONArray(l.map { it.id })))
            }
            "todos_late" -> {
                val l = st.todos.filter { !it.done && Kt.group(it) == "밀린 일" }
                return if (l.isEmpty()) Reply("밀린 일이 없어요! 완벽해요 👍", mood = "love") else Reply("밀린 일 ${l.size}개예요. 하나씩 해치워요!", JSONObject().put("type", "todos").put("ids", JSONArray(l.map { it.id })))
            }
            "todos_pri" -> {
                val l = st.todos.filter { !it.done && it.pri }
                return if (l.isEmpty()) Reply("중요 표시한 할 일이 없어요.") else Reply("중요한 일 ${l.size}개예요 ⭐", JSONObject().put("type", "todos").put("ids", JSONArray(l.map { it.id })))
            }
            "done_today" -> {
                val l = st.todos.filter { it.done && it.doneAt != null && Kt.ld(it.doneAt) == today }
                return if (l.isEmpty()) Reply("오늘 끝낸 일은 아직 없어요. 하나 끝내 볼까요?") else Reply("오늘 ${l.size}개 끝냈어요! 👏\n" + l.take(8).joinToString("\n") { "· ${it.title}" }, mood = "love")
            }
            "stats" -> {
                val from = when { a.x.contains("주") -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); a.x.contains("달") -> today.withDayOfMonth(1); else -> today }
                val n = st.todos.count { it.done && it.doneAt != null && !Kt.ld(it.doneAt).isBefore(from) }
                return Reply("${a.x} 끝낸 할 일은 ${n}개예요." + if (n >= 5) " 대단해요! 🏆" else "")
            }
            "mail" -> {
                if (needLogin()) return Reply("로그인하면 새 메일을 알려 드릴게요.")
                if (st.unread == 0) return Reply("안 읽은 메일이 없어요. 📭")
                return Reply("안 읽은 메일 ${st.unread}통이에요.\n" + st.mails.take(3).joinToString("\n") { "· ${it.subject} (${it.sender})" }, JSONObject().put("type", "link").put("label", "지메일 열기").put("url", "https://mail.google.com/"))
            }
            "memo_recent" -> {
                val l = st.memos.take(5)
                return if (l.isEmpty()) Reply("메모가 없어요.") else Reply("최근 메모예요.\n" + l.joinToString("\n") { "· " + (if (it.img.isNotEmpty() && it.text.isBlank()) "📷 사진" else it.text.lines().first().take(40)) })
            }
            "memo_find" -> {
                val q = norm(a.a)
                val l = st.memos.filter { norm(it.text).contains(q) } + st.notes.filter { norm(it.text).contains(q) }.map { Memo(id = it.id, text = "[메모장] " + it.title) }
                return if (l.isEmpty()) Reply("'${a.a}' 들어간 메모가 없어요.") else Reply("'${a.a}' 메모 ${l.size}개를 찾았어요.\n" + l.take(6).joinToString("\n") { "· " + it.text.lines().first().take(40) })
            }
            "weather", "rain", "outfit" -> {
                val w = Weather.refresh() ?: return Reply("날씨를 아직 못 받아왔어요. 잠시 뒤에 물어봐 주세요.")
                val tom = Regex("^내일").containsMatchIn(a.raw)
                if (a.id == "outfit") {
                    val t = if (tom) (w.tMin + w.tMax) / 2 else w.temp
                    val tip = when { t <= -5 -> "롱패딩에 목도리·장갑까지! 정말 추워요 🧣"; t <= 4 -> "패딩이나 두꺼운 코트가 좋아요 🧥"; t <= 9 -> "코트나 가죽 재킷에 니트 어때요?"; t <= 16 -> "가벼운 재킷이나 가디건이면 딱이에요."
                        t <= 22 -> "긴팔 셔츠나 얇은 니트 정도면 좋아요."; t <= 27 -> "반팔에 얇은 겉옷 하나 챙겨요."; else -> "반팔·반바지! 더위 조심하세요 ☀️" }
                    val rain = if (tom) w.tRain else w.rain
                    return Reply("${if (tom) "내일" else "지금"} ${t}°예요. $tip" + if (rain >= 50) "\n비 올 확률 ${rain}% · 우산 챙기세요! ☂️" else "")
                }
                if (tom) return Reply("내일 ${w.city} ${Weather.describe(w.tCode)} ${Weather.icon(w.tCode)} 최저 ${w.tMin}° / 최고 ${w.tMax}°\n비 올 확률 ${w.tRain}%" + if (w.tRain >= 50) " · 우산 챙기세요!" else "")
                return Reply("${w.city} ${w.text} ${w.emoji} ${w.temp}° (최저 ${w.min}° / 최고 ${w.max}°)\n비 올 확률 ${w.rain}%" + if (w.rain >= 50) " · 우산 챙기세요! ☂️" else "")
            }
            "battery" -> {
                val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
                val p = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
                return Reply("배터리 ${p}% 남았어요" + if (bm.isCharging) " (충전 중) ⚡" else "." )
            }
        }
        return Reply(a.label)
    }

    private suspend fun brief(greet: Boolean): Reply {
        val st = Store.s; val nowMs = System.currentTimeMillis(); val today = Kt.today()
        val w = Weather.refresh()
        val sb = StringBuilder()
        if (greet) sb.append(pick("arrive")).append("\n\n")
        sb.append("📅 ${Kt.mdw(nowMs)}")
        if (w != null) sb.append("\n${w.emoji} ${w.city} ${w.text} ${w.temp}° (${w.min}°/${w.max}°)" + if (w.rain >= 50) " · 우산 ☂️" else "")
        if (st.account.signedIn) {
            val evs = evsOn(today).filter { it.allDay || it.end > nowMs }
            val next = evs.filter { !it.allDay && it.start > nowMs }.minByOrNull { it.start }
            sb.append("\n🗓 남은 일정 ${evs.size}개" + (next?.let { " · 다음 ${Kt.hm(it.start)} ${it.title}" } ?: ""))
            if (st.unread > 0) sb.append("\n✉️ 안 읽은 메일 ${st.unread}통")
        }
        val td = todayTodos(); val late = st.todos.count { !it.done && Kt.group(it) == "밀린 일" }
        sb.append("\n✅ 오늘 할 일 ${td.size}개" + if (late > 0) " (밀린 일 ${late}개)" else "")
        td.firstOrNull { it.pri }?.let { sb.append("\n⭐ 먼저: ${it.title}") }
        return Reply(sb.toString(), if (td.isNotEmpty()) JSONObject().put("type", "todos").put("ids", JSONArray(td.take(5).map { it.id })) else null, mood = "happy")
    }

    private fun wrapup(): Reply {
        val st = Store.s; val today = Kt.today()
        val done = st.todos.count { it.done && it.doneAt != null && Kt.ld(it.doneAt) == today }
        val left = todayTodos()
        val tom = st.events.filter { !it.allDay && Kt.ld(it.start) == today.plusDays(1) }.minByOrNull { it.start }
        val sb = StringBuilder(pick("bye"))
        sb.append("\n\n오늘 끝낸 일 ${done}개" + if (done > 0) " 👏" else "")
        if (left.isNotEmpty()) sb.append("\n남은 할 일 ${left.size}개는 내일 다시 알려 드릴게요.")
        tom?.let { sb.append("\n내일 첫 일정: ${Kt.hm(it.start)} ${it.title}") }
        return Reply(sb.toString(), mood = "love")
    }
}
