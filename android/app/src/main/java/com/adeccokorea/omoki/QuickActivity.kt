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
    // ---------- 빠른 입력칸 안에서 바로 듣기 (구글 창·앱 열기 없이) ----------
    private var sr: android.speech.SpeechRecognizer? = null
    private var listening by mutableStateOf(false)
    private var level by mutableStateOf(0f)
    private var heard by mutableStateOf("")
    private var voiceMsg by mutableStateOf("")
    private var onHeard: ((String) -> Unit)? = null
    private val micPerm = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok -> if (ok) listen() else voiceMsg = "마이크 권한이 필요해요 (설정 > 앱 > 오목이 > 권한)" }

    private fun listen() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) { micPerm.launch(android.Manifest.permission.RECORD_AUDIO); return }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) { voiceMsg = "이 휴대폰에서는 음성 인식을 쓸 수 없어요"; return }
        stopListen()
        voiceMsg = ""; heard = ""
        val r = android.speech.SpeechRecognizer.createSpeechRecognizer(this); sr = r
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { listening = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) { level = ((v + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { level = 0f }
            override fun onError(e: Int) {
                listening = false; level = 0f
                voiceMsg = when (e) { android.speech.SpeechRecognizer.ERROR_NO_MATCH, android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "잘 못 들었어요. 마이크를 눌러 다시 말해 주세요"
                    android.speech.SpeechRecognizer.ERROR_NETWORK, android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "인터넷 연결을 확인해 주세요"
                    android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요해요"
                    else -> "음성 인식이 잠깐 안 돼요. 다시 눌러 주세요" }
            }
            override fun onPartialResults(b: Bundle?) { b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { heard = it } }
            override fun onResults(b: Bundle?) {
                listening = false; level = 0f
                val t = b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (t.isEmpty()) { voiceMsg = "잘 못 들었어요. 다시 말해 주세요"; return }
                heard = t; onHeard?.invoke(t)
            }
            override fun onEvent(t: Int, p: Bundle?) {}
        })
        val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        listening = true
        try { r.startListening(i) } catch (e: Exception) { listening = false; voiceMsg = "음성 인식을 시작하지 못했어요" }
    }
    private fun stopListen() { try { sr?.cancel(); sr?.destroy() } catch (_: Exception) { }; sr = null; listening = false; level = 0f }
    override fun onDestroy() { stopListen(); super.onDestroy() }
    override fun onPause() { super.onPause(); if (listening) stopListen() }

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
                onHeard = { t -> asked = true; vm.send(t, this@QuickActivity); input = ""; heard = "" }
                androidx.compose.runtime.LaunchedEffect(heard, listening) { if (listening && heard.isNotEmpty()) input = heard }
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
                                Text(if (vm.thinking) "생각하는 중…" else last?.text ?: "", style = T.Body)
                            }
                        }
                        val slashItems = if (com.adeccokorea.omoki.ui.slashOpen(input)) com.adeccokorea.omoki.ui.slashFilter(vm.ast.slashList(), input.drop(1)) else emptyList()
                        val pick: (com.adeccokorea.omoki.assistant.Assistant.SlashItem) -> Unit = { it -> if (it.s.endsWith(" ")) input = it.s else { asked = true; vm.send(it.s, this@QuickActivity); input = "" } }
                        AnimatedVisibility(slashItems.isNotEmpty(), enter = fadeIn() + expandVertically()) {
                            com.adeccokorea.omoki.ui.SlashMenu(slashItems, input.drop(1), onPick = pick)
                        }
                        // 듣는 중 표시
                        AnimatedVisibility(listening || voiceMsg.isNotEmpty(), enter = fadeIn() + expandVertically()) {
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (listening) C.AccentSoft else C.Card).press { if (listening) stopListen() else listen() }.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (listening) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                                        for (k in 0 until 5) {
                                            val hgt = (6f + 18f * level * (1f - kotlin.math.abs(k - 2) * 0.25f)).coerceAtLeast(4f)
                                            Box(Modifier.width(4.dp).height(hgt.dp).clip(RoundedCornerShape(2.dp)).background(C.Accent))
                                        }
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Text(if (heard.isEmpty()) "듣고 있어요… 말씀해 주세요" else "듣고 있어요…", style = T.Small.copy(color = C.Accent), modifier = Modifier.weight(1f))
                                    Text("그만", style = T.Small.copy(color = C.Sub))
                                } else Text("🎤 $voiceMsg", style = T.Small.copy(color = C.Warn))
                            }
                        }
                        InputBar(input, { input = it }, onSend = { if (listening) stopListen(); if (slashItems.isNotEmpty()) pick(slashItems[0]) else if (input.isNotBlank()) { asked = true; vm.send(input, this@QuickActivity); input = "" } }, onMic = {
                            if (listening) stopListen() else listen()
                        }, hint = if (listening) "듣고 있어요…" else "내일 3시 회의 · / 명령 목록")
                        Text(Kt.mdw(System.currentTimeMillis()), style = T.Tiny.copy(color = C.Faint), modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}
