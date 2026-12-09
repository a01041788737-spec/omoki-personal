package com.adeccokorea.omoki

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adeccokorea.omoki.data.Kt
import com.adeccokorea.omoki.data.Store
import com.adeccokorea.omoki.ui.AppVm
import com.adeccokorea.omoki.ui.Bird
import com.adeccokorea.omoki.ui.C
import com.adeccokorea.omoki.ui.InputBar
import com.adeccokorea.omoki.ui.OmokiTheme
import com.adeccokorea.omoki.ui.T
import com.adeccokorea.omoki.ui.press

/** 위젯의 '빠른 입력' — 앱을 열지 않고 바로 적기·묻기 */
class QuickActivity : ComponentActivity() {
    private val vm: AppVm by viewModels()
    // 빠른 입력칸 안에서 바로 듣기 (구글 창·앱 열기 없이)
    private val voice = com.adeccokorea.omoki.ui.VoiceInput(this)
    private val listening get() = voice.listening
    private var onHeard: ((String) -> Unit)? = null
    private fun listen() { voice.start { t -> onHeard?.invoke(t) } }
    private fun stopListen() = voice.stop()
    override fun onPause() { super.onPause(); if (voice.listening) voice.stop() }
    override fun onDestroy() { voice.stop(); super.onDestroy() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preset = intent.getStringExtra("preset") ?: ""
        val listenNow = intent.getBooleanExtra("listen", false)
        setContent {
            OmokiTheme {
                val st by Store.state.collectAsStateWithLifecycle()
                var input by remember { mutableStateOf(preset) }
                var asked by remember { mutableStateOf(false) }
                // 들은 말 → 입력칸에 채우고 바로 오목이에게
                onHeard = { t -> asked = true; vm.send(t, this@QuickActivity); input = "" }
                androidx.compose.runtime.LaunchedEffect(voice.heard) { if (voice.listening && voice.heard.isNotEmpty()) input = voice.heard }
                androidx.compose.runtime.LaunchedEffect(Unit) { if (listenNow) listen() }
                val last = st.chat.lastOrNull()
                Box(Modifier.fillMaxSize().press { finish() }, contentAlignment = Alignment.BottomCenter) {
                    Column(Modifier.fillMaxWidth().imePadding().clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(C.Paper).press { }.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Bird(40.dp, vm.mood)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("오목이 빠른 입력", style = T.Title)
                                Text("할 일·메모·질문 무엇이든", style = T.Tiny)
                            }
                            Text("앱 열기", style = T.Tiny.copy(color = C.Accent), modifier = Modifier.press {
                                startActivity(android.content.Intent(this@QuickActivity, MainActivity::class.java).putExtra("tab", "chat")); finish()
                            }.padding(8.dp))
                        }
                        AnimatedVisibility(asked && (vm.thinking || (last != null && !last.me)), enter = fadeIn() + expandVertically()) {
                            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.Card).padding(14.dp)) {
                                Column {
                                    Text(if (vm.thinking) "생각하는 중…" else last?.text ?: "", style = T.Body)
                                    // 시간 고르기·버튼 같은 카드도 여기서 바로 (앱을 안 열어도 돼요)
                                    if (!vm.thinking && last != null && last.card != null) { androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 6.dp)); com.adeccokorea.omoki.ui.ChatCard(last.card, last, st, vm, this@QuickActivity) }
                                }
                            }
                        }
                        var slashOff by remember { mutableStateOf<String?>(null) }
                        val slashItems = if (com.adeccokorea.omoki.ui.slashOpen(input) && input != slashOff) com.adeccokorea.omoki.ui.slashFilter(vm.ast.slashList(), input.drop(1)) else emptyList()
                        val pick: (com.adeccokorea.omoki.assistant.Assistant.SlashItem) -> Unit = { it -> if (it.s.endsWith(" ")) input = it.s else { asked = true; vm.send(it.s, this@QuickActivity); input = "" } }
                        AnimatedVisibility(slashItems.isNotEmpty(), enter = fadeIn() + expandVertically()) {
                            com.adeccokorea.omoki.ui.SlashMenu(slashItems, input.drop(1), onClose = { slashOff = input }, onPick = pick)
                        }
                        com.adeccokorea.omoki.ui.VoiceBar(voice)
                        InputBar(input, { input = it; if (it != slashOff) slashOff = null }, onSend = { if (listening) stopListen(); if (slashItems.isNotEmpty() && slashItems.none { x -> x.s.trim() == input.trim() }) pick(slashItems[0]) else if (input.isNotBlank()) { asked = true; vm.send(input, this@QuickActivity); input = "" } }, onMic = {
                            if (listening) stopListen() else listen()
                        }, hint = if (listening) "듣고 있어요…" else "내일 3시 회의 · / 명령 목록")
                        Text(Kt.mdw(System.currentTimeMillis()), style = T.Tiny.copy(color = C.Faint), modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}
