package com.adeccokorea.omoki.data

import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** PC 오목이와 할 일·메모·메모장 주고받기 + 캘린더·메일 가져오기 */
object Sync {
    private val lock = Mutex()
    var onCalendar: (() -> Unit)? = null
    var onClip: ((String) -> Unit)? = null
    val deviceId: String get() = "android-" + Api.token().take(8)

    suspend fun run(full: Boolean = false, withCal: Boolean = true): String? = lock.withLock {
        val st0 = Store.s
        if (!st0.account.signedIn) return@withLock "로그인이 필요해요."
        Store.edit(persist = false) { it.copy(syncing = true) }
        var err: String? = null
        try {
            // 할 일·메모 맞추기와 캘린더·메일 가져오기를 동시에 (기다리는 시간 절반)
            err = kotlinx.coroutines.coroutineScope {
                val a = async { pushPull(full) }
                val b = if (withCal) async { calendar() } else null
                val e1 = a.await(); val e2 = b?.await()
                e1 ?: e2
            }
        } finally {
            Store.edit { it.copy(syncing = false, syncError = err ?: "", lastSync = if (err == null) System.currentTimeMillis() else it.lastSync) }
        }
        err
    }

    /** Claude 키: PC·휴대폰 중 마지막으로 바꾼 쪽 키를 같이 써요 (서버 응답마다 같이 와요) */
    fun applyAi(ai: JSONObject?) {
        if (ai == null) return
        val at = ai.optLong("at", 0L); val mine = Store.prefLong("aiKeySetAt", 0L); val k = ai.optString("k").trim()
        if (at > mine) {
            if (k != Ai.key()) { Store.setPref("aiKey", k); if (k.isNotEmpty() && !Store.prefBool("aiOff", false)) Store.setPref("aiOn", true) }
            Store.setPref("aiKeySetAt", at)
        } else if (at < mine) shareSoon = true
    }
    @Volatile private var shareSoon = false
    /** 휴대폰에서 키를 바꾸면 바로 서버(내 계정)에 올려요 → PC 가 다음 동기화 때 받아요 */
    suspend fun shareAi(): Api.Res {
        val r = Api.call("aiset", JSONObject().put("body", JSONObject().put("k", Ai.key()).put("at", Store.prefLong("aiKeySetAt", System.currentTimeMillis()))))
        if (r.ok) { shareSoon = false; if (r.data.optBoolean("stale")) applyAi(r.data) }
        return r
    }
    /** 키가 틀렸다고 나오면: 서버의 최신 키를 바로 받아 와요. 바뀌었으면 true */
    suspend fun refreshAi(): Boolean {
        val before = Ai.key()
        val r = Api.call("aiget"); if (!r.ok) return false
        val k = r.data.optString("k").trim()
        if (k.isNotEmpty() && k != before) { Store.setPref("aiKey", k); Store.setPref("aiKeySetAt", maxOf(r.data.optLong("at", 0L), 1L)); return true }
        return false
    }

    private fun itemFor(st: AppState, c: Char, id: String): Pair<Long, JSONObject>? = when (c) {
        't' -> st.todos.firstOrNull { it.id == id }?.let { it.u to it.toServer() }
        'm' -> st.memos.firstOrNull { it.id == id }?.let { it.u to it.toServer() }
        'n' -> st.notes.firstOrNull { it.id == id }?.let { it.u to it.toServer() }
        else -> null
    }

    private suspend fun pushPull(full: Boolean): String? {
        val st = Store.s
        val ch = JSONArray()
        val sent = HashMap<String, Long>()     // dirty 키 → 보낸 시점의 u
        val nowMs = System.currentTimeMillis()
        for (key in st.dirty.take(400)) {
            val del = key.startsWith("-"); val k = key.removePrefix("-")
            if (k.length < 3 || k[1] != ':') continue
            val c = k[0]; val id = k.substring(2)
            if (del) { ch.put(JSONObject().put("c", c.toString()).put("id", id).put("u", nowMs).put("del", 1)); sent[key] = -1 }
            else {
                val (u, v) = itemFor(st, c, id) ?: continue
                ch.put(JSONObject().put("c", c.toString()).put("id", id).put("u", u).put("v", v)); sent[key] = u
            }
        }
        // 못 올린 사진 다시 올리기
        for (pid in Store.imgPending()) { if (Photos.upload(pid)) Store.setImgPending(Store.imgPending() - pid) }
        // PC로 보낼 글
        val clips = Store.clipOut()
        clips.forEach { c -> ch.put(JSONObject().put("c", "c").put("id", c.optString("id")).put("u", c.optLong("at")).put("v", JSONObject().put("text", c.optString("text")).put("from", deviceId).put("at", java.time.Instant.ofEpochMilli(c.optLong("at")).toString()))) }
        // PC와 이어지는 대화
        val chats = Store.chatOut().take(20)
        chats.forEach { c -> ch.put(JSONObject().put("c", "h").put("id", c.optString("id")).put("u", c.optLong("at")).put("v", JSONObject().put("me", c.optBoolean("me")).put("text", c.optString("text")).put("from", deviceId).put("at", java.time.Instant.ofEpochMilli(c.optLong("at")).toString()))) }
        val body = JSONObject().put("since", if (full) 0 else st.rev).put("ch", ch)
        val r = Api.call("data", JSONObject().put("body", body))
        if (!r.ok) return handleErr(r)
        applyAi(r.data.optJSONObject("ai"))
        if (shareSoon) try { shareAi() } catch (_: Exception) { }
        r.data.optString("name").takeIf { it.isNotBlank() && it != Store.s.account.name }?.let { nm -> Store.edit { it.copy(account = it.account.copy(name = nm)) } }
        if (clips.isNotEmpty()) Store.clipSent(clips.map { it.optString("id") }.toSet())
        if (chats.isNotEmpty()) Store.chatSent(chats.map { it.optString("id") }.toSet())
        val items = r.data.optJSONArray("items") ?: JSONArray()
        val inChat = ArrayList<ChatMsg>()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            if (o.optString("c") != "h" || o.optInt("del") == 1) continue
            val v = o.optJSONObject("v") ?: continue
            if (v.optString("from") == deviceId) continue
            inChat.add(ChatMsg(o.optString("id"), v.optBoolean("me"), v.optString("text"), msOf(v.opt("at")) ?: System.currentTimeMillis()))
        }
        if (inChat.isNotEmpty()) Store.addChatRemote(inChat)
        // 다른 기기에서 보낸 글 (1시간 안의 새 것만)
        val seenClips = Store.pref("seenClips").split(",").filter { it.isNotBlank() }.toMutableList()
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            if (o.optString("c") != "c" || o.optInt("del") == 1) continue
            val v = o.optJSONObject("v") ?: continue; val cid = o.optString("id")
            if (cid in seenClips) continue
            seenClips.add(cid)
            if (v.optString("from") == deviceId) continue
            val at = msOf(v.opt("at")) ?: 0L
            if (System.currentTimeMillis() - at < 3600_000L && st.rev > 0) onClip?.invoke(v.optString("text"))
        }
        Store.setPref("seenClips", seenClips.takeLast(100).joinToString(","))
        val isFull = r.data.optBoolean("full") || full
        val rev = r.data.optLong("rev", st.rev)
        Store.edit { cur ->
            // 보낸 뒤로 또 바뀐 항목은 dirty 로 남김
            val stillDirty = cur.dirty.filter { key ->
                val su = sent[key] ?: return@filter true
                if (su < 0) false else {
                    val k = key.removePrefix("-"); val now = itemFor(cur, k[0], k.substring(2))?.first
                    now != null && now != su
                }
            }.toSet()
            val keepLocal = stillDirty.filter { !it.startsWith("-") }.toSet()
            val deletedLocal = stillDirty.filter { it.startsWith("-") }.map { it.substring(1) }.toSet()

            val todos = LinkedHashMap<String, Todo>(); val memos = LinkedHashMap<String, Memo>(); val notes = LinkedHashMap<String, Note>()
            // 내 항목은 모두 그대로 두고, 처음 맞출 때 서버에 아예 없는 것은 다시 올려요 (서버가 새로 생겼거나 비어도 지워지지 않게)
            // 다른 기기에서 지운 것은 서버가 '지움' 표시로 알려 줘요
            cur.todos.forEach { todos[it.id] = it }; cur.memos.forEach { memos[it.id] = it }; cur.notes.forEach { notes[it.id] = it }
            val reUp = HashSet<String>()
            if (isFull) {
                val onServer = HashSet<String>(); for (i in 0 until items.length()) items.optJSONObject(i)?.let { onServer.add(it.optString("c") + ":" + it.optString("id")) }
                cur.todos.forEach { if ("t:${it.id}" !in onServer) reUp.add("t:${it.id}") }
                cur.memos.forEach { if ("m:${it.id}" !in onServer) reUp.add("m:${it.id}") }
                cur.notes.forEach { if ("n:${it.id}" !in onServer) reUp.add("n:${it.id}") }
            }
            val colors = cur.notes.associate { it.id to it.color }
            val notifiedOld = cur.todos.associate { it.id to (it.notified to it.due) }
            for (i in 0 until items.length()) {
                val o = items.optJSONObject(i) ?: continue
                val c = o.optString("c"); val id = o.optString("id"); val u = o.optLong("u"); val key = "$c:$id"
                if (key in keepLocal || key in deletedLocal) continue
                val del = o.optInt("del") == 1; val v = o.optJSONObject("v")
                when (c) {
                    "t" -> if (del || v == null) todos.remove(id) else {
                        val t0 = Todo.from(id, v, u)
                        val old = notifiedOld[id]
                        todos[id] = t0.copy(notified = old != null && old.first && old.second == t0.due)
                    }
                    "m" -> if (del || v == null) memos.remove(id) else {
                        val nm = Memo.from(id, v, u); val old = memos[id]
                        memos[id] = if (old != null && old.img.startsWith("c:") && nm.img == "pc") nm.copy(img = old.img) else nm
                    }
                    "n" -> if (del || v == null) notes.remove(id) else notes[id] = Note.from(id, v, u, colors[id] ?: 0)
                }
            }
            cur.copy(
                todos = todos.values.toList(),
                memos = memos.values.sortedByDescending { it.created },
                notes = notes.values.toList(),
                rev = rev, dirty = stillDirty + reUp,
            )
        }
        return null
    }

    private suspend fun calendar(): String? {
        val r = Api.call("sync")
        if (!r.ok) return handleErr(r)
        val d = r.data
        val evs = d.optJSONArray("events").mapObjects { CalEvent.fromServer(it) }.sortedBy { it.start }
        val mail = d.optJSONObject("mail")
        val mails = mail?.optJSONArray("items").mapObjects { Mail.fromServer(it) }
        d.optJSONArray("brain")?.let { Store.setPref("brain", it.toString()) }
        d.optJSONObject("learn")?.let { Store.setPref("learn", it.toString()) }
        applyAi(d.optJSONObject("ai"))
        Store.edit { st ->
            st.copy(events = evs, mails = mails, unread = mail?.optInt("unread") ?: 0, lastCal = System.currentTimeMillis(),
                account = st.account.copy(name = d.optString("name", st.account.name).ifBlank { st.account.name }, email = d.optString("user", st.account.email).ifBlank { st.account.email }))
        }
        onCalendar?.invoke()
        return null
    }

    /** 일정 추가 (구글 캘린더) */
    suspend fun addEvent(title: String, start: Long, minutes: Int = 60, allDay: Boolean = false): Api.Res {
        val x = JSONObject().put("title", title)
        if (allDay) { x.put("allDay", "1").put("date", Kt.ld(start).toString()) }
        else { x.put("start", java.time.Instant.ofEpochMilli(start).toString()).put("end", java.time.Instant.ofEpochMilli(start + minutes * 60_000L).toString()) }
        val r = Api.call("add", x)
        if (r.ok) run(withCal = true)
        return r
    }

    /** Claude 비서가 시키는 일 (일정 고치기·지우기, 메일 읽기·답장 초안, 기억) */
    suspend fun act(action: String, body: JSONObject): Api.Res {
        val r = Api.call(action, JSONObject().put("body", body))
        if (r.ok && action == "brain") r.data.optJSONArray("brain")?.let { Store.setPref("brain", it.toString()) }
        if (r.ok && action == "learn") r.data.optJSONObject("learn")?.let { Store.setPref("learn", it.toString()) }
        if (r.ok && action == "evedit") run(withCal = true)
        return r
    }

    /** 내 이름 바꾸기 (PC 에도 같이 바뀌어요) */
    suspend fun rename(name: String): Api.Res {
        val r = Api.call("rename", JSONObject().put("body", JSONObject().put("name", name)))
        if (r.ok) Store.edit { it.copy(account = it.account.copy(name = r.data.optString("name", name))) }
        return r
    }

    private fun handleErr(r: Api.Res): String {
        if (r.code == "relogin" || r.code == "stopped") Store.setPref("needLogin", true)
        return r.error.ifBlank { "연결에 실패했어요." }
    }
}
