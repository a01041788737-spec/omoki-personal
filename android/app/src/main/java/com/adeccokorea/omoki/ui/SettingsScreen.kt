package com.adeccokorea.omoki.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.res.imageResource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.adeccokorea.omoki.BuildConfig
import com.adeccokorea.omoki.Updater
import com.adeccokorea.omoki.data.Account
import com.adeccokorea.omoki.data.Api
import com.adeccokorea.omoki.data.AppState
import com.adeccokorea.omoki.data.Kt
import com.adeccokorea.omoki.data.Store
import com.adeccokorea.omoki.data.Weather
import com.adeccokorea.omoki.work.Reminders
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(st: AppState, vm: AppVm) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ver by remember { mutableIntStateOf(0) }   // 설정 바뀌면 다시 그리기
    fun set(k: String, v: Any) { Store.setPref(k, v); ver++ }
    var checking by remember { mutableStateOf("") }
    ver.let { }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("설정", style = T.H1, modifier = Modifier.statusBarsPadding().padding(top = 18.dp, bottom = 4.dp)) }
        item { AccountCard(st, vm) }
        if (st.account.signedIn) item {
            CardBox {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHead("PC와 동기화", if (st.lastSync > 0) "마지막 ${Kt.formatWhen(st.lastSync, true)}" else "")
                    Text("할 일·메모·메모장이 PC 오목이와 같이 바뀌어요. 15분마다, 그리고 고칠 때마다 맞춰요.", style = T.Small)
                    if (st.syncError.isNotBlank()) Text("⚠️ ${st.syncError}", style = T.Small.copy(color = C.Warn))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn(if (st.syncing) "맞추는 중…" else "지금 맞추기", primary = true, modifier = Modifier.weight(1f)) { vm.refresh() }
                        Btn("전부 다시 받기", modifier = Modifier.weight(1f)) { vm.refresh(full = true) }
                    }
                }
            }
        }
        item { HatCard() }
        item { PetCard() }
        item { AiCard(st) }
        item {
            CardBox {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHead("알림")
                    if (!Reminders.canNotify(ctx)) Btn("알림 허용하기", primary = true, modifier = Modifier.fillMaxWidth()) {
                        if (Build.VERSION.SDK_INT >= 33) (ctx as? Activity)?.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
                    }
                    if (Build.VERSION.SDK_INT >= 31 && !(ctx.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() ?: true)) {
                        Btn("정확한 시간에 알리기 허용", modifier = Modifier.fillMaxWidth()) {
                            try { ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName))) } catch (_: Exception) { }
                        }
                    }
                    ToggleRow("일정 알림", "구글 캘린더 일정 시작 전에 알려요", Store.prefBool("eventAlert", true)) { set("eventAlert", it); Reminders.schedule(ctx) }
                    ChoiceRow("몇 분 전에", listOf(5, 10, 15, 30).map { "${it}분" to it }, Store.prefInt("leadMin", 10)) { set("leadMin", it); Reminders.schedule(ctx) }
                    ToggleRow("새 메일 알림", "안 읽은 새 메일이 오면 알려요", Store.prefBool("mailAlert", true)) { set("mailAlert", it) }
                    ToggleRow("회의 중 조용히", "회의가 시작되면 소리 → 진동, 진동 → 무음으로. 끝나면 원래대로", Store.prefBool("meetingVibrate", true)) { set("meetingVibrate", it); Reminders.schedule(ctx) }
                    if (Store.prefBool("meetingVibrate", true) && !(ctx.getSystemService(android.app.NotificationManager::class.java)?.isNotificationPolicyAccessGranted ?: true)) {
                        Btn("진동 → 무음도 바꾸려면 권한 허용", modifier = Modifier.fillMaxWidth()) {
                            try { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) } catch (_: Exception) { }
                        }
                    }
                }
            }
        }
        item {
            CardBox {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHead("하루")
                    ChoiceRow("점심", listOf("11:30", "11:50", "12:00", "12:30", "13:00").map { it to it }, Store.pref("lunchTime", "12:00")) { set("lunchTime", it) }
                    ChoiceRow("퇴근", listOf("17:00", "17:30", "18:00", "18:30", "19:00").map { it to it }, Store.pref("wrapTime", "18:00")) { set("wrapTime", it) }
                    ChoiceRow("집중 시간", listOf(15, 25, 45, 50).map { "${it}분" to it }, st.focusMin) { m -> Store.edit { it.copy(focusMin = m) }; ver++ }
                    ChoiceRow("날씨 지역", Weather.Cities.keys.map { it to it }, Store.pref("city", "서울")) { set("city", it); scope.launch { vm.weather = Weather.refresh(true) } }
                }
            }
        }
        item {
            CardBox {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHead("홈 화면 위젯")
                    Text("홈 화면 빈 곳을 길게 누르고 → 위젯 → '오목이'에서 골라 주세요. (12가지)\n· 오늘 한눈에 · 할 일 · 일주일 할 일 · 빠른 입력\n· 다음 일정 · 남은 할 일 · 오목이 · 한 줄 (날짜·날씨·일정)\n· 안 읽은 메일 · 메모장 · 메모장 목록 · 집중 타이머", style = T.Small)
                }
            }
        }
        item {
            CardBox {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHead("앱 정보", "버전 ${BuildConfig.VERSION_NAME}")
                    if (checking.isNotEmpty()) Text(checking, style = T.Small.copy(color = C.Accent))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("업데이트 확인", modifier = Modifier.weight(1f)) { scope.launch { checking = "확인하는 중…"; checking = Updater.check(ctx, manual = true) } }
                        Btn("말 사전 새로 받기", modifier = Modifier.weight(1f)) { scope.launch { checking = "받는 중…"; checking = Updater.refreshDict(ctx) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountCard(st: AppState, vm: AppVm) {
    var id by remember { mutableStateOf(Store.pref("lastId")) }
    var login by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf("") }
    var rename by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    rename?.let { cur ->
        androidx.compose.material3.AlertDialog(onDismissRequest = { rename = null },
            title = { Text("오목이가 부를 내 이름", style = T.Title) },
            text = { androidx.compose.material3.OutlinedTextField(cur, { rename = it.take(30) }, singleLine = true, placeholder = { Text("예) 서준") }) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = {
                val nm = cur.trim(); rename = null
                if (nm.isNotEmpty()) scope.launch { val r = com.adeccokorea.omoki.data.Sync.rename(nm); vm.toast = if (r.ok) "이름을 '$nm'(으)로 바꿨어요 (PC에도 같이 바뀌어요)" else "이름을 바꾸지 못했어요. ${r.error}" }
            }) { Text("저장") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { rename = null }) { Text("취소") } })
    }
    CardBox {
        if (st.account.signedIn) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(C.AccentSoft), contentAlignment = Alignment.Center) { Bird(40.dp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(st.account.name.ifBlank { st.account.id } + "님", style = T.Title)
                Text(st.account.email.ifBlank { st.account.id }, style = T.Small)
            }
            Btn("이름 바꾸기") { rename = st.account.name }
            Spacer(Modifier.width(6.dp))
            Btn("로그아웃") { Store.signOut(); Store.setPref("token", ""); CookieManager.getInstance().removeAllCookies(null) }
        } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Bird(44.dp); Spacer(Modifier.width(10.dp))
                Column { Text("로그인", style = T.Title); Text("오목이 서버를 만든 내 구글 계정으로 로그인해요", style = T.Small) }
            }
            if (msg.isNotEmpty()) Text(msg, style = T.Small.copy(color = C.Warn))
            Btn("내 구글 계정으로 로그인", primary = true, modifier = Modifier.fillMaxWidth()) {
                msg = ""; id = "me"
                // 로그인 창의 구글 계정을 모두 로그아웃한 뒤 로그인 → 주인 계정으로 열리게
                val enc = { x: String -> java.net.URLEncoder.encode(x, "UTF-8") }
                login = "https://accounts.google.com/Logout?continue=" + enc("https://accounts.google.com/ServiceLogin?continue=" + enc(Api.loginUrl("me", Api.newToken())))
            }
        }
    }
    login?.let { url ->
        LoginWeb(url, onDone = { email, name ->
            login = null
            Store.edit { it.copy(account = Account(id, name, email), rev = 0, syncError = "") }
            Store.setPref("needLogin", false)
            Reminders.startPeriodic(vm.getApplication<android.app.Application>())
            vm.refresh(full = true)
            vm.toast = "로그인했어요! ${name.ifBlank { id }}님 반가워요 🐦"
        }, onError = { e -> login = null; msg = e }, onCancel = { login = null })
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginWeb(url: String, onDone: (String, String) -> Unit, onError: (String) -> Unit, onCancel: () -> Unit) {
    var loading by remember { mutableStateOf(true) }
    BackHandler { onCancel() }
    androidx.compose.ui.window.Dialog(onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(C.Paper).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).press(onClick = onCancel), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Close, "닫기", tint = C.Ink) }
                Column(Modifier.weight(1f)) { Text("회사 구글 계정으로 로그인", style = T.Title); Text("비밀번호는 오목이가 보거나 저장하지 않아요", style = T.Tiny) }
                if (loading) CircularProgressIndicator(Modifier.size(22.dp).padding(end = 4.dp), strokeWidth = 2.dp, color = C.Accent)
                Spacer(Modifier.width(10.dp))
            }
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                WebView(c).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    settings.userAgentString = Api.UA
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, u: String?) { loading = false; CookieManager.getInstance().flush() }
                        override fun onPageStarted(view: WebView?, u: String?, favicon: android.graphics.Bitmap?) { loading = true }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            val t = title ?: return
                            if (t.startsWith("OMOKI_OK|")) { val p = t.split("|"); CookieManager.getInstance().flush(); onDone(p.getOrElse(1) { "" }, p.getOrElse(2) { "" }) }
                            else if (t.startsWith("OMOKI_ERR|")) onError(t.removePrefix("OMOKI_ERR|"))
                        }
                    }
                    loadUrl(url)
                }
            })
        }
    }
}

@Composable
fun Btn(label: String, primary: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 46.dp).clip(RoundedCornerShape(13.dp)).background(if (primary) C.Accent else C.Card).border(1.dp, if (primary) C.Accent else C.Line, RoundedCornerShape(13.dp))
        .press(onClick = onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(label, style = T.BodyM.copy(color = if (primary) Color.White else C.Ink))
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    var v by remember(on) { mutableStateOf(on) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = T.BodyM); Text(sub, style = T.Tiny) }
        Switch(v, { v = it; onChange(it) }, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent, uncheckedTrackColor = C.PaperDeep, uncheckedBorderColor = C.Line))
    }
}

@Composable
private fun <V> ChoiceRow(title: String, opts: List<Pair<String, V>>, cur: V, onPick: (V) -> Unit) {
    var sel by remember(cur) { mutableStateOf(cur) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(title, style = T.BodyM)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            opts.forEach { (lab, v) ->
                val on = v == sel
                Pill(lab, color = if (on) C.Accent else C.Card, textColor = if (on) Color.White else C.Ink, border = if (on) C.Accent else C.Line) { sel = v; onPick(v) }
            }
        }
    }
}

/** 오목이 모자 고르기 (앱 안·화면 위 오목이 모두) */
@Composable
private fun HatCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var cur by remember { mutableStateOf(com.adeccokorea.omoki.pet.Hat.pref()) }
    CardBox {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHead("오목이 모자", "")
            com.adeccokorea.omoki.pet.Hat.list.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (k, label) ->
                        val on = k == cur
                        val img = when (k) { "auto" -> if (java.time.LocalDate.now().monthValue == 12) "santa" else ""; "none" -> ""; else -> k }
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) C.AccentSoft else C.Paper)
                            .border(1.dp, if (on) C.Accent else C.Line, RoundedCornerShape(12.dp)).press {
                                cur = k; Store.setPref("hat", k); HatState.hat = com.adeccokorea.omoki.pet.Hat.current()
                                com.adeccokorea.omoki.pet.PetService.say(if (k == "none") "모자 벗었어요! 시원해요~" else "어때요? 잘 어울려요? 🐦", 3)
                            }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (k == "none") Text("🚫", style = T.Title, modifier = Modifier.height(44.dp).padding(top = 8.dp))
                            else androidx.compose.foundation.Image(androidx.compose.ui.graphics.ImageBitmap.imageResource(com.adeccokorea.omoki.pet.Hat.res(ctx, "blink1", img)), contentDescription = label,
                                filterQuality = androidx.compose.ui.graphics.FilterQuality.None, modifier = Modifier.size(48.dp, 44.dp))
                            Text(label, style = T.Tiny.copy(color = if (on) C.Accent else C.Sub))
                        }
                    }
                }
            }
        }
    }
}

/** 화면 위를 돌아다니는 오목이 */
@Composable
private fun PetCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var ver by remember { mutableIntStateOf(0) }
    val on = ver.let { Store.prefBool("petOn", false) }
    val can = ver.let { com.adeccokorea.omoki.pet.PetService.canShow(ctx) }
    // 권한 화면에서 돌아오면 다시 확인
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val ob = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) ver++ }
        owner.lifecycle.addObserver(ob); onDispose { owner.lifecycle.removeObserver(ob) }
    }
    CardBox {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionHead("화면 위 오목이", if (on && can) "나와 있어요" else "")
            Text("오목이가 다른 앱 위에서 돌아다녀요. 톡: 빠른 입력 · 두 번 톡: 쓰다듬기 · 길게: 메뉴 · 끌어서 옮기기 · 가장자리에 두면 반쯤 숨어요. 화면이 꺼지거나 동영상·게임처럼 전체 화면일 땐 쉬어요.", style = T.Small)
            if (on && !can) Text("⚠️ '다른 앱 위에 표시' 권한이 꺼져 있어요. 아래 버튼으로 허용해 주세요.", style = T.Small.copy(color = C.Warn))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(if (on) "화면에서 내리기" else "화면에 띄우기", primary = !on, modifier = Modifier.weight(1f)) {
                    if (on) { Store.setPref("petOn", false); com.adeccokorea.omoki.pet.PetService.stop(ctx) }
                    else {
                        Store.setPref("petOn", true)
                        if (com.adeccokorea.omoki.pet.PetService.canShow(ctx)) com.adeccokorea.omoki.pet.PetService.start(ctx)
                        else try { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
                    }
                    ver++
                }
                if (on) Btn("배터리 예외", modifier = Modifier.weight(1f)) {
                    try { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
                }
            }
            Store.pref("petErr").takeIf { it.isNotEmpty() }?.let { Text("문제 기록: $it", style = T.Tiny.copy(color = C.Warn)) }
            if (on) Text("삼성폰은 '배터리 예외'에서 오목이를 '제한 없음'으로 두면 중간에 사라지지 않아요.", style = T.Tiny.copy(color = C.Faint))
        }
    }
}

@Composable
private fun AiCard(st: AppState) {
    val has = Store.pref("aiKey").isNotBlank()
    CardBox {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionHead("Claude 연결", if (has) "오늘 ${com.adeccokorea.omoki.data.Ai.usedToday()}번 사용" else "")
            Text(if (has) "✅ 연결됨" else "⚪ 연결 안 됨", style = T.Title.copy(color = if (has) C.Accent else C.Faint))
            Text(if (has) "PC 오목이에 넣은 키로 자동 연결돼요. 키를 바꾸면 휴대폰도 바로 따라 바뀌어요."
                 else if (st.account.signedIn) "PC 오목이 설정 > Claude 연결에서 API 키를 넣으면 여기도 자동으로 연결돼요."
                 else "로그인하면 PC 오목이에 넣은 Claude 키로 자동 연결돼요.", style = T.Small)
        }
    }
}
