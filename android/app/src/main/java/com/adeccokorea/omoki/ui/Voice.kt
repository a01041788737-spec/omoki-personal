package com.adeccokorea.omoki.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** 화면 안에서 바로 듣기 (구글 음성 창 없이). 말하는 글자는 heard 에 실시간으로 들어와요. */
class VoiceInput(private val act: ComponentActivity) {
    var listening by mutableStateOf(false); private set
    var level by mutableStateOf(0f); private set
    var heard by mutableStateOf(""); private set
    var msg by mutableStateOf("")
    private var sr: SpeechRecognizer? = null
    private var onDone: ((String) -> Unit)? = null
    private val perm = act.registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) onDone?.let { start(it) } else msg = "마이크 권한이 필요해요 (설정 > 앱 > 오목이 > 권한)" }

    fun toggle(done: (String) -> Unit) { if (listening) stop() else start(done) }

    fun start(done: (String) -> Unit) {
        onDone = done
        if (act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { perm.launch(Manifest.permission.RECORD_AUDIO); return }
        if (!SpeechRecognizer.isRecognitionAvailable(act)) { msg = "이 휴대폰에서는 음성 인식을 쓸 수 없어요"; return }
        stop()
        msg = ""; heard = ""
        val r = SpeechRecognizer.createSpeechRecognizer(act); sr = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { listening = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) { level = ((v + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { level = 0f }
            override fun onError(e: Int) {
                listening = false; level = 0f
                msg = when (e) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "잘 못 들었어요. 눌러서 다시 말해 주세요"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "인터넷 연결을 확인해 주세요"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 필요해요"
                    else -> "음성 인식이 잠깐 안 돼요. 다시 눌러 주세요"
                }
            }
            override fun onPartialResults(b: Bundle?) { b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { heard = it } }
            override fun onResults(b: Bundle?) {
                listening = false; level = 0f
                val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (t.isEmpty()) { msg = "잘 못 들었어요. 다시 말해 주세요"; return }
                heard = ""; onDone?.invoke(t)
            }
            override fun onEvent(t: Int, p: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, act.packageName)
        listening = true
        try { r.startListening(i) } catch (e: Exception) { listening = false; msg = "음성 인식을 시작하지 못했어요" }
    }

    fun stop() { try { sr?.cancel(); sr?.destroy() } catch (_: Exception) { }; sr = null; listening = false; level = 0f }
    fun retry() { onDone?.let { start(it) } }
}

/** 듣는 중 표시 (소리 막대 + 그만) */
@Composable
fun VoiceBar(v: VoiceInput?, modifier: Modifier = Modifier) {
    if (v == null) return
    AnimatedVisibility(v.listening || v.msg.isNotEmpty(), modifier = modifier, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (v.listening) C.AccentSoft else C.Card)
            .press { if (v.listening) v.stop() else v.retry() }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (v.listening) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (k in 0 until 5) {
                        val hgt = (6f + 18f * v.level * (1f - kotlin.math.abs(k - 2) * 0.25f)).coerceAtLeast(4f)
                        Box(Modifier.width(4.dp).height(hgt.dp).clip(RoundedCornerShape(2.dp)).background(C.Accent))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(if (v.heard.isEmpty()) "듣고 있어요… 말씀해 주세요" else "듣고 있어요…", style = T.Small.copy(color = C.Accent), modifier = Modifier.weight(1f))
                Text("그만", style = T.Small.copy(color = C.Sub))
            } else Text("🎤 ${v.msg}", style = T.Small.copy(color = C.Warn))
        }
    }
}
