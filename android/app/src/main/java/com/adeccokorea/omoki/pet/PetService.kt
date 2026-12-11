package com.adeccokorea.omoki.pet

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.adeccokorea.omoki.MainActivity
import com.adeccokorea.omoki.QuickActivity
import com.adeccokorea.omoki.R
import com.adeccokorea.omoki.data.Store
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 휴대폰 화면 위를 돌아다니는 오목이 (다른 앱 위에 표시).
 * 걷기·쉬기·졸기 · 끌어서 옮기기 · 톡: 빠른 입력 · 두 번 톡: 쓰다듬기 · 길게: 메뉴 · 가장자리에 두면 반쯤 숨기
 * 배터리: 1초에 12번만 그리고, 화면이 꺼지면 멈추고, 전체 화면(동영상·게임)일 때는 숨어요.
 */
class PetService : Service() {
    companion object {
        private const val CH = "pet"
        private const val NID = 7701
        @Volatile var cur: PetService? = null

        fun canShow(ctx: Context) = Settings.canDrawOverlays(ctx)
        fun start(ctx: Context): Boolean {
            if (!canShow(ctx)) return false
            return try { ctx.startForegroundService(Intent(ctx, PetService::class.java)); true } catch (_: Exception) { false }
        }
        fun stop(ctx: Context) { try { ctx.stopService(Intent(ctx, PetService::class.java)) } catch (_: Exception) { } }
        /** 오목이가 떠 있으면 말풍선으로 알려 줘요 */
        fun say(text: String, sec: Int = 6) { val s = cur ?: return; s.h.post { s.showBubble(text, sec) } }
        fun hide(min: Int) { val s = cur ?: return; s.h.post { s.hideFor(min) } }
        fun syncWithPref(ctx: Context) { if (Store.prefBool("petOn", false) && canShow(ctx)) start(ctx) else stop(ctx) }
        /** 업데이트·재부팅 뒤: 다시 띄워 보고, 안 되면(권한 꺼짐·백그라운드 제한) 눌러서 다시 켜는 알림 */
        fun afterUpdate(ctx: Context) {
            if (!Store.prefBool("petOn", false)) return
            if (!canShow(ctx)) { comeBack(ctx, "'다른 앱 위에 표시' 권한이 꺼졌어요", "눌러서 오목이를 다시 켜 주세요 (오목이 → 허용)", true); return }
            if (!start(ctx)) comeBack(ctx, "오목이가 잠깐 쉬고 있어요", "눌러서 화면에 다시 띄우기", false)
        }
        private fun comeBack(ctx: Context, title: String, body: String, perm: Boolean) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel("petback") == null) nm.createNotificationChannel(NotificationChannel("petback", "화면 위 오목이 다시 켜기", NotificationManager.IMPORTANCE_DEFAULT))
            val i = if (perm) Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName)) else Intent(ctx, MainActivity::class.java)
            val pi = PendingIntent.getActivity(ctx, 9, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            try { nm.notify(7702, NotificationCompat.Builder(ctx, "petback").setSmallIcon(R.drawable.ic_stat_bird).setContentTitle(title).setContentText(body).setAutoCancel(true).setContentIntent(pi).build()) } catch (_: Exception) { }
        }
    }

    val h = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var root: FrameLayout? = null
    private lateinit var bird: ImageView
    private lateinit var lp: WindowManager.LayoutParams
    private var bubble: TextView? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var menu: View? = null

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private val size by lazy { dp(64f).toInt() }
    private var sw = 0; private var sh = 0

    // 상태
    private enum class St { IDLE, WALK, FLY, HOP, SLEEP, DRAG, PEEK, HIDDEN }
    private var st = St.IDLE
    private var x = 0f; private var y = 0f
    private var tx = 0f; private var ty = 0f; private var hopT = 0
    private var savedAt = 0L
    private var faceLeft = false
    private var until = 0L
    private var tick = 0L
    private var blinkAt = 0L
    private var screenOn = true
    private var hiddenUntil = 0L
    private var fullscreen = false
    private var lastTouch = System.currentTimeMillis()
    // 키보드: 올라오면 오목이가 키보드 위로 비켜요
    private var probe: View? = null
    private var imeTop = Float.MAX_VALUE
    private var kbBackY = -1f

    // 모자 쓴 그림 (모자를 바꾸면 2초 안에 따라 바뀌어요)
    private var hatNow = "?"
    private var blinkSeq = IntArray(5); private var flapSeq = IntArray(8); private var still = R.drawable.bird_blink1; private var flap2 = R.drawable.bird_flap2
    private fun loadHat() {
        val h = Hat.current(); if (h == hatNow) return; hatNow = h
        blinkSeq = listOf("blink2", "blink3", "blink4", "blink3", "blink2").map { Hat.res(this, it, h) }.toIntArray()
        flapSeq = (1..8).map { Hat.res(this, "flap$it", h) }.toIntArray()
        still = Hat.res(this, "blink1", h); flap2 = flapSeq[1]
    }

    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            screenOn = i.action != Intent.ACTION_SCREEN_OFF
            if (screenOn) { h.removeCallbacks(loop); h.post(loop) } else h.removeCallbacks(loop)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Store.setPref("petErr", "")   // 새로 시작하면 예전 문제 기록은 지워요
        cur = this
        wm = getSystemService(WindowManager::class.java)
        startFg()
        if (!canShow(this)) { stopSelf(); return }
        addBird()
        registerReceiver(screenRx, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) })
        h.post(loop)
        h.postDelayed({ showBubble(listOf("삐요! 여기 있어요 🐦", "오늘도 같이 힘내요!", "톡 누르면 빠른 입력이에요").random(), 4) }, 800)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "hide30" -> hideFor(30)
            "off" -> { Store.setPref("petOn", false); stopSelf() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        cur = null
        h.removeCallbacksAndMessages(null)
        try { unregisterReceiver(screenRx) } catch (_: Exception) { }
        listOfNotNull(root, bubble, menu, probe).forEach { try { wm.removeView(it) } catch (_: Exception) { } }
        super.onDestroy()
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null) nm.createNotificationChannel(NotificationChannel(CH, "화면 위 오목이", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val hide = PendingIntent.getService(this, 1, Intent(this, PetService::class.java).setAction("hide30"), PendingIntent.FLAG_IMMUTABLE)
        val off = PendingIntent.getService(this, 2, Intent(this, PetService::class.java).setAction("off"), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CH).setSmallIcon(R.drawable.ic_stat_bird).setContentTitle("오목이가 화면에 나와 있어요")
            .setContentText("톡: 빠른 입력 · 길게: 메뉴").setOngoing(true).setSilent(true).setPriority(NotificationCompat.PRIORITY_MIN).setContentIntent(open)
            .addAction(0, "30분 숨기기", hide).addAction(0, "끄기", off).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NID, n)
    }

    private fun overlayType() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private fun measureScreen() {
        if (Build.VERSION.SDK_INT >= 30) { val b = wm.currentWindowMetrics.bounds; sw = b.width(); sh = b.height() }
        else { val dm = resources.displayMetrics; sw = dm.widthPixels; sh = dm.heightPixels }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addBird() {
        measureScreen()
        loadHat()
        bird = ImageView(this).apply { setImageResource(still); scaleType = ImageView.ScaleType.FIT_CENTER }
        val fl = FrameLayout(this)
        fl.addView(bird, FrameLayout.LayoutParams(size, size, Gravity.BOTTOM))
        lp = WindowManager.LayoutParams(size, size + dp(10f).toInt(), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
        x = Store.prefInt("petX", (sw * 0.7f).toInt()).toFloat().coerceIn(0f, (sw - size).toFloat())
        y = Store.prefInt("petY", (sh - size - dp(150f)).toInt()).toFloat().coerceIn(dp(40f), (sh - size - dp(60f)))
        tx = x
        lp.x = x.toInt(); lp.y = y.toInt()
        root = fl
        wm.addView(fl, lp)
        addProbe()

        var downX = 0f; var downY = 0f; var startX = 0f; var startY = 0f; var dragging = false
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onTap(); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean { pet(); return true }
            override fun onLongPress(e: MotionEvent) { if (!dragging) showMenu() }
        })
        fl.setOnTouchListener { _, e ->
            lastTouch = System.currentTimeMillis()
            gd.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = x; startY = y; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (abs(e.rawX - downX) > dp(8f) || abs(e.rawY - downY) > dp(8f))) { dragging = true; st = St.DRAG; hideMenu() }
                    if (dragging) { x = startX + (e.rawX - downX); y = startY + (e.rawY - downY); place() }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    dragging = false
                    y = y.coerceIn(dp(30f), max(dp(30f), minOf(sh - size - dp(40f), kbLimit())))
                    kbBackY = -1f
                    // 가장자리에 두면 반쯤 숨어요
                    st = when { x < -size * 0.25f -> { x = -size * 0.5f; St.PEEK }; x > sw - size * 0.75f -> { x = sw - size * 0.5f; St.PEEK }; else -> { x = x.coerceIn(0f, (sw - size).toFloat()); St.IDLE } }
                    tx = x; until = System.currentTimeMillis() + 3000; place()
                    Store.setPref("petX", x.toInt()); Store.setPref("petY", y.toInt())
                }
            }
            true
        }
    }

    // 다른 앱의 키보드를 알아채는 투명한 1px 창 (키보드가 뜨면 이 창이 줄어들어요)
    private fun addProbe() {
        try {
            val v = View(this)
            val p = WindowManager.LayoutParams(1, WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
                PixelFormat.TRANSPARENT).apply {
                gravity = Gravity.TOP or Gravity.START
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
            }
            wm.addView(v, p); probe = v
        } catch (_: Exception) { probe = null }
    }
    private fun kbHeight(): Int {
        var kb = 0
        if (Build.VERSION.SDK_INT >= 30) {
            for (v in listOfNotNull(probe, root)) {
                val ins = v.rootWindowInsets ?: continue
                if (ins.isVisible(WindowInsets.Type.ime())) kb = max(kb, ins.getInsets(WindowInsets.Type.ime()).bottom)
            }
        }
        probe?.let { v ->
            if (v.isAttachedToWindow) {
                val r = android.graphics.Rect(); v.getWindowVisibleDisplayFrame(r)
                val d = sh - r.bottom
                if (r.bottom > 0 && d > sh * 0.2f) kb = max(kb, d)
            }
        }
        return if (kb > dp(120f)) kb else 0
    }
    private fun kbLimit() = if (imeTop == Float.MAX_VALUE) Float.MAX_VALUE else imeTop - size - dp(14f)
    private fun checkKeyboard() {
        val kb = kbHeight()
        val newTop = if (kb > 0) (sh - kb).toFloat() else Float.MAX_VALUE
        if (newTop == imeTop) {
            // 키보드가 떠 있는 동안 아래로 내려가지 않게
            if (kb > 0 && y > kbLimit() && st != St.DRAG && st != St.FLY) { y = kbLimit().coerceAtLeast(dp(30f)); place() }
            return
        }
        imeTop = newTop
        if (st == St.DRAG || st == St.HIDDEN) return
        if (kb > 0) {
            val lim = kbLimit().coerceAtLeast(dp(30f))
            if (y > lim) { kbBackY = y; tx = x.coerceIn(0f, (sw - size).toFloat()); ty = lim; st = St.FLY; hideMenu() }
        } else if (kbBackY >= 0f) {
            // 키보드가 내려가면 원래 자리로
            tx = x.coerceIn(0f, (sw - size).toFloat()); ty = kbBackY; kbBackY = -1f
            if (st != St.SLEEP) st = St.FLY else { y = ty; place() }
        }
    }

    private fun place() {
        lp.x = x.toInt(); lp.y = y.toInt()
        try { wm.updateViewLayout(root, lp) } catch (_: Exception) { }
        bubbleLp?.let { b -> bubble?.let { v -> b.x = (x + size / 2 - v.width / 2).toInt().coerceIn(dp(6f).toInt(), max(dp(6f).toInt(), sw - v.width - dp(6f).toInt())); b.y = (y - v.height - dp(2f)).toInt().coerceAtLeast(dp(24f).toInt()); try { wm.updateViewLayout(v, b) } catch (_: Exception) { } } }
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!screenOn) return
            try { step() } catch (e: Exception) { if (Store.pref("petErr").isEmpty()) Store.setPref("petErr", e.toString().take(200)) }
            h.postDelayed(this, if (st == St.SLEEP || st == St.HIDDEN || st == St.PEEK) 300L else 50L)
        }
    }

    private fun step() {
        tick++
        if (tick % 40 == 1L) loadHat()
        val now = System.currentTimeMillis()
        // 전체 화면(동영상·게임)이면 숨기
        if (tick % 6 == 0L) {
            val ins = root?.rootWindowInsets
            val full = Build.VERSION.SDK_INT >= 30 && ins != null && !ins.isVisible(WindowInsets.Type.statusBars())
            if (full != fullscreen) { fullscreen = full; root?.visibility = if (full || st == St.HIDDEN) View.GONE else View.VISIBLE; if (full) hideBubble() }
        }
        if (tick % 4 == 0L && !fullscreen) checkKeyboard()
        if (st == St.HIDDEN) { if (now >= hiddenUntil) { st = St.IDLE; root?.visibility = if (fullscreen) View.GONE else View.VISIBLE }; return }
        val hour = java.time.LocalTime.now().hour
        when (st) {
            St.DRAG -> { bird.setImageResource(flapSeq[(tick % 8).toInt()]); bird.translationY = 0f }
            St.PEEK -> { bird.setImageResource(still); bird.translationY = 0f; bird.scaleX = if (x < 0) -1f else 1f }
            St.SLEEP -> {
                bird.setImageResource(if ((tick / 2) % 2 == 0L) R.drawable.bird_nest_sleep1 else R.drawable.bird_nest_sleep2); bird.translationY = 0f; bird.scaleX = 1f
                if (now > until && hour in 7..22) { st = St.IDLE; until = now + 2000 }
            }
            St.WALK -> {
                val sp = dp(2.6f)
                if (abs(tx - x) <= sp) { x = tx; arrive(now) }
                else { faceLeft = tx < x; x += if (faceLeft) -sp else sp }
                bird.scaleX = if (faceLeft) -1f else 1f
                bird.setImageResource(still)
                bird.translationY = -abs(sin(tick * 0.6)).toFloat() * dp(7f)   // 콩콩 뛰며 걷기
                bird.rotation = if (faceLeft) -4f * sin(tick * 0.6).toFloat() else 4f * sin(tick * 0.6).toFloat()
                place()
            }
            St.FLY -> {
                // 날갯짓하며 날아가기
                val dx = tx - x; val dy = ty - y; val d = kotlin.math.sqrt(dx * dx + dy * dy); val sp = dp(6f)
                bird.setImageResource(flapSeq[(tick % 8).toInt()]); bird.rotation = 0f
                if (d <= sp) { x = tx; y = ty; arrive(now) } else { x += dx / d * sp; y += dy / d * sp; faceLeft = dx < 0 }
                bird.scaleX = if (faceLeft) -1f else 1f
                bird.translationY = sin(tick * 0.4).toFloat() * dp(3f)
                place()
            }
            St.HOP -> {
                // 제자리 콩콩 (두 번)
                hopT++
                val ph = (hopT % 8) / 8.0
                bird.translationY = -(kotlin.math.sin(ph * Math.PI)).toFloat() * dp(12f); bird.rotation = 0f
                bird.setImageResource(if (ph in 0.2..0.6) flap2 else still)
                if (hopT >= 16) { bird.translationY = 0f; arrive(now) }
            }
            St.IDLE -> {
                bird.rotation = 0f
                bird.translationY = sin(tick * 0.12).toFloat() * dp(1.5f)   // 숨쉬기
                if (blinkAt == 0L) blinkAt = now + 1500
                if (now >= blinkAt) { val i = ((now - blinkAt) / 70L).coerceIn(0L, 1000L).toInt(); if (i < blinkSeq.size) bird.setImageResource(blinkSeq[i]) else { bird.setImageResource(still); blinkAt = now + Random.nextLong(1500, 4500) } }
                if (now >= until) {
                    if ((hour >= 23 || hour < 7) && Random.nextInt(4) == 0) { st = St.SLEEP; until = now + Random.nextLong(60_000, 180_000); return }
                    when (Random.nextInt(100)) {
                        in 0..54 -> { // 걷기
                            tx = (x + (if (Random.nextBoolean()) 1 else -1) * Random.nextInt(dp(60f).toInt(), max(dp(61f).toInt(), (sw * 0.6f).toInt()))).coerceIn(0f, (sw - size).toFloat())
                            if (abs(tx - x) < dp(30f)) tx = if (x > sw / 2) x - dp(120f) else x + dp(120f)
                            st = St.WALK
                        }
                        in 55..74 -> { // 날아서 다른 곳으로
                            tx = Random.nextInt(0, max(1, sw - size)).toFloat()
                            val hiY = minOf(sh - size - dp(70f), kbLimit()).toInt()
                            ty = Random.nextInt(minOf((sh * 0.35f).toInt(), max(dp(40f).toInt(), hiY - 1)), max((sh * 0.35f).toInt() + 1, hiY)).toFloat().coerceAtMost(max(dp(30f), kbLimit()))
                            st = St.FLY
                        }
                        in 75..89 -> { hopT = 0; st = St.HOP }
                        else -> { faceLeft = !faceLeft; bird.scaleX = if (faceLeft) -1f else 1f; until = now + Random.nextLong(700, 1600) }   // 두리번
                    }
                }
            }
            else -> { }
        }
    }

    private fun arrive(now: Long) {
        st = St.IDLE; until = now + Random.nextLong(900, 3200); bird.rotation = 0f
        if (now - savedAt > 30_000) { savedAt = now; Store.setPref("petX", x.toInt()); Store.setPref("petY", y.toInt()) }
    }

    private fun onTap() {
        hideMenu()
        if (st == St.PEEK) { x = x.coerceIn(0f, (sw - size).toFloat()); st = St.IDLE; place(); return }
        if (st == St.SLEEP) { st = St.IDLE; until = System.currentTimeMillis() + 3000; showBubble("앗, 깼어요! 무엇을 도와드릴까요?", 3) }
        try { startActivity(Intent(this, QuickActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) } catch (_: Exception) { }
    }

    private fun pet() {
        hideMenu()
        if (st == St.SLEEP) st = St.IDLE
        val n = Store.prefInt("petLove", 0) + 1; Store.setPref("petLove", n)
        showBubble(listOf("헤헤 💕", "기분 좋아요 ❤️", "삐요삐요~ 💗", "좋아요! ♥ $n").random(), 2)
        st = St.DRAG; h.postDelayed({ if (st == St.DRAG) { st = St.IDLE; until = System.currentTimeMillis() + 2000 } }, 900)
    }

    fun hideFor(min: Int) {
        hideMenu(); hideBubble()
        st = St.HIDDEN; hiddenUntil = System.currentTimeMillis() + min * 60_000L
        root?.visibility = View.GONE
    }

    // ---------- 말풍선 ----------
    fun showBubble(text: String, sec: Int) {
        if (root == null || st == St.HIDDEN || fullscreen) return
        hideBubble()
        val tv = TextView(this).apply {
            this.text = if (text.length > 90) text.take(88) + "…" else text
            setTextColor(Color.parseColor("#1E2226")); textSize = 13f; maxWidth = (sw * 0.7f).toInt()
            setPadding(dp(12f).toInt(), dp(8f).toInt(), dp(12f).toInt(), dp(8f).toInt())
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(14f); setStroke(dp(1f).toInt(), Color.parseColor("#E4DFD6")) }
            elevation = dp(4f)
            setOnClickListener { hideBubble(); try { startActivity(Intent(this@PetService, MainActivity::class.java).putExtra("tab", "chat").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { } }
        }
        val b = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = lp.x; y = max(0, lp.y - dp(50f).toInt()) }
        bubble = tv; bubbleLp = b
        try { wm.addView(tv, b) } catch (_: Exception) { bubble = null; return }
        tv.post { place() }
        h.postDelayed({ if (bubble === tv) hideBubble() }, sec * 1000L)
    }
    private fun hideBubble() { bubble?.let { try { wm.removeView(it) } catch (_: Exception) { } }; bubble = null; bubbleLp = null }

    // ---------- 길게 누르면 메뉴 ----------
    private fun showMenu() {
        hideMenu(); hideBubble()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6f).toInt(), dp(6f).toInt(), dp(6f).toInt(), dp(6f).toInt())
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(14f); setStroke(dp(1f).toInt(), Color.parseColor("#E4DFD6")) }
            elevation = dp(6f)
        }
        fun item(label: String, act: () -> Unit) {
            box.addView(TextView(this).apply {
                text = label; textSize = 14f; setTextColor(Color.parseColor("#1E2226"))
                setPadding(dp(14f).toInt(), dp(10f).toInt(), dp(18f).toInt(), dp(10f).toInt())
                setOnClickListener { hideMenu(); act() }
            })
        }
        item("🎤 말로 하기") { try { startActivity(Intent(this, QuickActivity::class.java).putExtra("listen", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) } catch (_: Exception) { } }
        item("✏️ 빠른 입력") { onTap() }
        item("💬 오목이 앱 열기") { try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { } }
        item("😴 30분 숨기기") { hideFor(30) }
        item("👋 화면에서 내리기") { Store.setPref("petOn", false); stopSelf() }
        item("닫기") { }
        val m = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; x = min(max(0, lp.x - dp(40f).toInt()), max(0, sw - dp(190f).toInt())); y = max(dp(30f).toInt(), lp.y - dp(240f).toInt()) }
        box.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) hideMenu(); false }
        menu = box
        try { wm.addView(box, m) } catch (_: Exception) { menu = null }
        h.postDelayed({ if (menu === box) hideMenu() }, 8000)
    }
    private fun hideMenu() { menu?.let { try { wm.removeView(it) } catch (_: Exception) { } }; menu = null }
}
