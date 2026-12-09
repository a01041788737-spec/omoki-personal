package com.adeccokorea.omoki.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adeccokorea.omoki.data.Api
import com.adeccokorea.omoki.data.AppState
import com.adeccokorea.omoki.data.CalEvent
import com.adeccokorea.omoki.data.Kt
import com.adeccokorea.omoki.data.mapObjects
import org.json.JSONObject
import kotlinx.coroutines.launch
import androidx.compose.foundation.horizontalScroll
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/** 달력 (월간·주간): 구글 캘린더 일정 + 마감 할 일. 다른 달은 넘길 때 서버에서 받아요 (5분 기억) */
private object CalCache {
    val map = HashMap<String, Pair<Long, List<CalEvent>>>()
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(st: AppState, vm: AppVm) {
    val act = LocalContext.current as? Activity
    val today = Kt.today()
    var week by remember { mutableStateOf(false) }
    var cur by remember { mutableStateOf(today) }
    var sel by remember { mutableStateOf(today) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    val got = remember { mutableStateMapOf<String, List<CalEvent>>() }
    var ver by remember { mutableStateOf(0) }
    var dayOpen by remember { mutableStateOf<LocalDate?>(null) }
    var evOpen by remember { mutableStateOf<CalEvent?>(null) }
    val hols = vm.ast.holidays
    val reload = { CalCache.map.clear(); ver++ }

    val start: LocalDate = if (week) cur.minusDays((cur.dayOfWeek.value % 7).toLong()) else YearMonth.from(cur).atDay(1).let { it.minusDays((it.dayOfWeek.value % 7).toLong()) }
    val days = if (week) 7 else 42
    val end = start.plusDays(days.toLong())
    val key = "$start|$end"

    LaunchedEffect(key, st.account.signedIn, ver) {
        err = ""
        if (!st.account.signedIn) return@LaunchedEffect
        CalCache.map[key]?.let { (at, evs) -> got[key] = evs; if (System.currentTimeMillis() - at < 5 * 60_000) return@LaunchedEffect }
        loading = true
        val body = JSONObject().put("from", java.time.Instant.ofEpochMilli(Kt.ms(start)).toString()).put("to", java.time.Instant.ofEpochMilli(Kt.ms(end)).toString())
        val r = Api.call("cal", JSONObject().put("body", body))
        loading = false
        if (r.ok) {
            val evs = r.data.optJSONArray("events").mapObjects { CalEvent.fromServer(it) }.sortedBy { it.start }
            CalCache.map[key] = System.currentTimeMillis() to evs; got[key] = evs
        } else err = r.error
    }
    val evs: List<CalEvent> = got[key] ?: st.events
    fun dayEvents(d: LocalDate): List<CalEvent> {
        val a = Kt.ms(d); val b = Kt.ms(d.plusDays(1))
        return evs.filter { it.start < b && (if (it.allDay) it.end > a else it.end > a || it.start >= a) }.sortedWith(compareBy({ !it.allDay }, { it.start }))
    }
    fun dayTodos(d: LocalDate) = st.todos.filter { it.due != null && Kt.ld(it.due) == d }
    // 이날 끝낸 일 (마감일과 상관없이 끝낸 날 기준)
    fun dayDone(d: LocalDate) = st.todos.filter { it.done && it.doneAt != null && Kt.ld(it.doneAt) == d && !(it.due != null && Kt.ld(it.due) == d) }.sortedBy { it.doneAt }

    dayOpen?.let { d ->
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { dayOpen = null }, containerColor = C.Paper) {
            DaySheet(d, dayEvents(d), dayTodos(d), dayDone(d), hols[d.toString()], onEvent = { evOpen = it }, onAdded = { msg -> dayOpen = null; vm.toast = msg; reload() })
        }
    }
    evOpen?.let { e ->
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { evOpen = null }, containerColor = C.Paper) {
            EventSheet(e, onDone = { msg -> evOpen = null; dayOpen = null; vm.toast = msg; reload() }, onOpenWeb = { vm.runEffect(com.adeccokorea.omoki.assistant.Effect.OpenUrl("https://calendar.google.com/"), act) })
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (week) "${start.monthValue}월 ${start.dayOfMonth}일 주" else "${cur.year}년 ${cur.monthValue}월", style = T.Title)
                Text(if (loading) "불러오는 중…" else if (err.isNotEmpty()) "⚠️ $err" else if (!st.account.signedIn) "로그인하면 구글 캘린더가 보여요" else "구글 캘린더", style = T.Tiny.copy(color = if (err.isNotEmpty()) C.Warn else C.Faint))
            }
            Seg(listOf("월" to false, "주" to true), week) { week = it }
            Spacer(Modifier.width(6.dp))
            Pill("‹") { cur = if (week) cur.minusWeeks(1) else cur.minusMonths(1).withDayOfMonth(1) }
            Pill("오늘") { cur = today; sel = today }
            Pill("›") { cur = if (week) cur.plusWeeks(1) else cur.plusMonths(1).withDayOfMonth(1) }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp)) {
            if (!week) {
                item {
                    Column(Modifier.clip(RoundedCornerShape(14.dp)).background(C.Card).border(1.dp, C.Line, RoundedCornerShape(14.dp)).padding(4.dp)) {
                        Row { listOf("일", "월", "화", "수", "목", "금", "토").forEachIndexed { i, w -> Text(w, Modifier.weight(1f).padding(vertical = 4.dp), textAlign = TextAlign.Center, style = T.Tiny.copy(color = if (i == 0) C.Warn else C.Faint)) } }
                        for (r in 0 until 6) Row {
                            for (c in 0 until 7) {
                                val d = start.plusDays((r * 7 + c).toLong())
                                val de = dayEvents(d); val dt = dayTodos(d)
                                val inMonth = d.monthValue == cur.monthValue
                                val hol = hols[d.toString()]
                                Column(Modifier.weight(1f).heightIn(min = 58.dp).clip(RoundedCornerShape(8.dp))
                                    .background(if (d == sel) C.AccentSoft else Color.Transparent).press { sel = d; dayOpen = d }.padding(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.size(22.dp).clip(CircleShape).background(if (d == today) C.Accent else Color.Transparent), contentAlignment = Alignment.Center) {
                                        Text("${d.dayOfMonth}", style = T.Tiny.copy(fontWeight = FontWeight.SemiBold, color = when { d == today -> Color.White; !inMonth -> C.Line; d.dayOfWeek == DayOfWeek.SUNDAY || hol != null -> C.Warn; else -> C.Ink }))
                                    }
                                    if (hol != null) Text(hol, maxLines = 1, overflow = TextOverflow.Clip, style = T.Tiny.copy(fontSize = 8.sp, color = C.Warn))
                                    de.take(2).forEach { e -> Text(e.title, maxLines = 1, overflow = TextOverflow.Clip, style = T.Tiny.copy(fontSize = 9.sp, color = C.Accent),
                                        modifier = Modifier.fillMaxWidth().padding(top = 1.dp).clip(RoundedCornerShape(3.dp)).background(C.AccentSoft).padding(horizontal = 2.dp)) }
                                    val more = de.size - minOf(2, de.size) + dt.size
                                    if (more > 0) Text(if (de.size < 2 && dt.isNotEmpty()) "○ ${dt.size}" else "+$more", style = T.Tiny.copy(fontSize = 9.sp, color = C.Faint))
                                }
                            }
                        }
                    }
                }
                item {
                    Spacer(Modifier.height(14.dp))
                    DayList(sel, dayEvents(sel), dayTodos(sel), dayDone(sel), sel == today, hols[sel.toString()], { dayOpen = sel }, { evOpen = it })
                }
            } else {
                for (i in 0 until 7) item {
                    val d = start.plusDays(i.toLong())
                    Spacer(Modifier.height(8.dp))
                    DayList(d, dayEvents(d), dayTodos(d), dayDone(d), d == today, hols[d.toString()], { dayOpen = d }, { evOpen = it })
                }
            }
        }
    }
}

@Composable
private fun DayList(d: LocalDate, evs: List<CalEvent>, tds: List<com.adeccokorea.omoki.data.Todo>, done: List<com.adeccokorea.omoki.data.Todo>, isToday: Boolean, hol: String?, onAdd: () -> Unit, onEvent: (CalEvent) -> Unit) {
    val wk = listOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
        Text("${d.monthValue}월 ${d.dayOfMonth}일 ($wk)" + (if (isToday) " · 오늘" else "") + (hol?.let { " · $it" } ?: ""), style = T.Body.copy(fontWeight = FontWeight.SemiBold, color = if (isToday) C.Accent else C.Ink), modifier = Modifier.weight(1f))
        Text("＋ 일정 넣기", style = T.Small.copy(color = C.Accent), modifier = Modifier.clip(RoundedCornerShape(8.dp)).press(onClick = onAdd).padding(6.dp))
    }
    CardBox(Modifier.fillMaxWidth(), pad = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (evs.isEmpty() && tds.isEmpty() && done.isEmpty()) Text("일정이 없어요", style = T.Small.copy(color = C.Faint), modifier = Modifier.padding(vertical = 6.dp))
            evs.forEach { e ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).press { onEvent(e) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (e.allDay) "종일" else Kt.ldt(e.start).let { "%02d:%02d".format(it.hour, it.minute) }, style = T.Small.copy(color = C.Sub), modifier = Modifier.width(48.dp))
                    Box(Modifier.width(3.dp).height(30.dp).clip(RoundedCornerShape(2.dp)).background(C.Accent))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = T.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val sub = listOfNotNull(if (e.allDay) null else Kt.ldt(e.start).let { a -> Kt.ldt(e.end).let { b -> "%02d:%02d ~ %02d:%02d".format(a.hour, a.minute, b.hour, b.minute) } }, e.location.ifBlank { null }).joinToString(" · ")
                        if (sub.isNotEmpty()) Text(sub, style = T.Tiny.copy(color = C.Faint))
                    }
                }
            }
            tds.forEach { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (t.hasTime && t.due != null) Kt.ldt(t.due).let { "%02d:%02d".format(it.hour, it.minute) } else "할 일", style = T.Small.copy(color = C.Sub), modifier = Modifier.width(48.dp))
                    Text((if (t.done) "✓ " else "○ ") + t.title, style = T.Body.copy(color = if (t.done) C.Faint else C.Ink), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (done.isNotEmpty()) {
                Text("이날 한 일", style = T.Tiny.copy(fontWeight = FontWeight.SemiBold, color = C.Sub), modifier = Modifier.padding(top = 6.dp))
                done.forEach { t ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(Kt.ldt(t.doneAt ?: 0).let { "%02d:%02d".format(it.hour, it.minute) }, style = T.Small.copy(color = C.Sub), modifier = Modifier.width(48.dp))
                        Text("✓ " + t.title, style = T.Body.copy(color = C.Sub), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun Seg(opts: List<Pair<String, Boolean>>, cur: Boolean, onPick: (Boolean) -> Unit) {
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(C.Line.copy(alpha = 0.6f)).padding(2.dp)) {
        opts.forEach { (l, v) ->
            Text(l, style = T.Small.copy(fontWeight = if (v == cur) FontWeight.SemiBold else FontWeight.Normal, color = if (v == cur) C.Ink else C.Sub),
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (v == cur) C.Card else Color.Transparent).press { onPick(v) }.padding(horizontal = 10.dp, vertical = 4.dp))
        }
    }
}

@Composable
private fun Pill(label: String, onClick: () -> Unit) {
    Text(label, style = T.Body.copy(color = C.Accent), modifier = Modifier.clip(RoundedCornerShape(10.dp)).press(onClick = onClick).padding(horizontal = 9.dp, vertical = 6.dp))
}

private val LENS = listOf(30 to "30분", 60 to "1시간", 90 to "1시간 30분", 120 to "2시간", 180 to "3시간", 0 to "종일")

@Composable
private fun LenRow(cur: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LENS.forEach { (v, l) ->
            Text(l, style = T.Small.copy(color = if (v == cur) Color.White else C.Ink), modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (v == cur) C.Accent else C.Card)
                .border(1.dp, if (v == cur) C.Accent else C.Line, RoundedCornerShape(10.dp)).press { onPick(v) }.padding(horizontal = 10.dp, vertical = 6.dp))
        }
    }
}

@Composable
private fun Field(label: String, v: String, onV: (String) -> Unit, ph: String = "", single: Boolean = true) {
    androidx.compose.material3.OutlinedTextField(v, onV, label = { Text(label) }, placeholder = { if (ph.isNotEmpty()) Text(ph) }, singleLine = single, modifier = Modifier.fillMaxWidth())
}

private fun hmOk(t: String) = Regex("^([01]?\\d|2[0-3]):[0-5]\\d$").matches(t.trim())
private fun at(d: LocalDate, hm: String): Long { val p = hm.trim().split(":"); return Kt.ms(d.atTime(p[0].toInt(), p[1].toInt())) }

/** 날짜 팝업: 그날 일정·할 일·한 일 + 일정 넣기 */
@Composable
private fun DaySheet(d: LocalDate, evs: List<CalEvent>, tds: List<com.adeccokorea.omoki.data.Todo>, done: List<com.adeccokorea.omoki.data.Todo>, hol: String?, onEvent: (CalEvent) -> Unit, onAdded: (String) -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val wk = listOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]
    var title by remember { mutableStateOf("") }
    var time by remember { mutableStateOf(java.time.LocalTime.now().plusHours(1).let { "%02d:00".format(it.hour) }) }
    var len by remember { mutableStateOf(60) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${d.monthValue}월 ${d.dayOfMonth}일 ${wk}요일", style = T.Title)
        if (hol != null) Text("🎌 $hol", style = T.Small.copy(color = C.Warn, fontWeight = FontWeight.SemiBold))
        DayList(d, evs, tds, done, false, null, {}, onEvent)
        Spacer(Modifier.height(4.dp))
        Text("＋ 이날 일정 넣기", style = T.Body.copy(fontWeight = FontWeight.SemiBold))
        Field("제목", title, { title = it }, "예) 팀 회의")
        if (len != 0) Field("시작 시각 (예: 14:30)", time, { time = it })
        LenRow(len) { len = it }
        if (msg.isNotEmpty()) Text(msg, style = T.Small.copy(color = C.Warn))
        Btn(if (busy) "넣는 중…" else "캘린더에 넣기", primary = true, modifier = Modifier.fillMaxWidth()) {
            if (busy) return@Btn
            if (title.isBlank()) { msg = "제목을 적어 주세요"; return@Btn }
            if (len != 0 && !hmOk(time)) { msg = "시각은 14:30 처럼 적어 주세요"; return@Btn }
            busy = true; msg = ""
            scope.launch {
                val r = com.adeccokorea.omoki.data.Sync.addEvent(title.trim(), if (len == 0) Kt.ms(d) else at(d, time), if (len == 0) 60 else len, len == 0)
                busy = false
                if (r.ok) onAdded("캘린더에 넣었어요 📅 ${title.trim()}") else msg = r.error
            }
        }
    }
}

/** 일정 팝업: 내용 보기 · 고치기 · 지우기 */
@Composable
private fun EventSheet(e: CalEvent, onDone: (String) -> Unit, onOpenWeb: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val s0 = Kt.ldt(e.start); val e0 = Kt.ldt(e.end)
    var editing by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var title by remember { mutableStateOf(e.title) }
    var date by remember { mutableStateOf(s0.toLocalDate().toString()) }
    var time by remember { mutableStateOf("%02d:%02d".format(s0.hour, s0.minute)) }
    val mins0 = ((e.end - e.start) / 60_000L).toInt()
    var len by remember { mutableStateOf(if (e.allDay) 0 else if (mins0 in listOf(30, 60, 90, 120, 180)) mins0 else 60) }
    var loc by remember { mutableStateOf(e.location) }
    var desc by remember { mutableStateOf(e.desc) }
    val wk = listOf("월", "화", "수", "목", "금", "토", "일")
    if (ask) androidx.compose.material3.AlertDialog(onDismissRequest = { ask = false }, title = { Text("'${e.title}' 일정을 지울까요?") }, text = { Text("구글 캘린더에서도 지워지고 되돌릴 수 없어요.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = {
            ask = false; busy = true
            scope.launch { val r = com.adeccokorea.omoki.data.Sync.act("evedit", JSONObject().put("id", e.id).put("del", 1)); busy = false; if (r.ok) onDone("지웠어요 🗑 ${e.title}") else msg = r.error }
        }) { Text("지우기", color = C.Warn) } }, dismissButton = { androidx.compose.material3.TextButton(onClick = { ask = false }) { Text("취소") } })
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(e.title, style = T.Title)
        if (!editing) {
            val whenTxt = if (e.allDay) "${s0.monthValue}월 ${s0.dayOfMonth}일 (${wk[s0.dayOfWeek.value - 1]}) 종일"
                else "${s0.monthValue}월 ${s0.dayOfMonth}일 (${wk[s0.dayOfWeek.value - 1]}) %02d:%02d ~ %02d:%02d".format(s0.hour, s0.minute, e0.hour, e0.minute)
            Text("🕒 $whenTxt", style = T.Body)
            if (e.location.isNotBlank()) Text("📍 ${e.location}", style = T.Body)
            if (e.desc.isNotBlank()) Text(e.desc, style = T.Small.copy(color = C.Sub))
        } else {
            Field("제목", title, { title = it })
            Field("날짜 (예: 2026-12-24)", date, { date = it })
            if (len != 0) Field("시작 시각 (예: 14:30)", time, { time = it })
            LenRow(len) { len = it }
            Field("장소", loc, { loc = it })
            Field("메모", desc, { desc = it }, single = false)
        }
        if (msg.isNotEmpty()) Text(msg, style = T.Small.copy(color = C.Warn))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("지우기", modifier = Modifier.weight(1f)) { if (!busy) ask = true }
            Btn(if (editing) (if (busy) "저장 중…" else "저장") else "고치기", primary = editing, modifier = Modifier.weight(1f)) {
                if (busy) return@Btn
                if (!editing) { editing = true; return@Btn }
                val d = try { LocalDate.parse(date.trim()) } catch (x: Exception) { null }
                if (title.isBlank()) { msg = "제목을 적어 주세요"; return@Btn }
                if (d == null) { msg = "날짜는 2026-12-24 처럼 적어 주세요"; return@Btn }
                if (len != 0 && !hmOk(time)) { msg = "시각은 14:30 처럼 적어 주세요"; return@Btn }
                val b = JSONObject().put("id", e.id).put("title", title.trim()).put("location", loc.trim()).put("desc", desc)
                if (len == 0) b.put("allDay", 1).put("date", d.toString())
                else { val st = at(d, time); b.put("start", java.time.Instant.ofEpochMilli(st).toString()).put("end", java.time.Instant.ofEpochMilli(st + len * 60_000L).toString()) }
                busy = true; msg = ""
                scope.launch { val r = com.adeccokorea.omoki.data.Sync.act("evedit", b); busy = false; if (r.ok) onDone("일정을 고쳤어요 ✏️ ${title.trim()}") else msg = r.error }
            }
        }
        Text("구글 캘린더에서 열기", style = T.Small.copy(color = C.Accent), modifier = Modifier.clip(RoundedCornerShape(8.dp)).press(onClick = onOpenWeb).padding(6.dp))
    }
}
