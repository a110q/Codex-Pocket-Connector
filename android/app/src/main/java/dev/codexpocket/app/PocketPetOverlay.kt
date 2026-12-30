package dev.codexpocket.app

import android.app.KeyguardManager
import android.content.*
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.*
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.hypot
import kotlin.math.roundToInt

internal object PetOptions {
    const val IN_APP = "inApp"
    const val DESKTOP = "desktop"
    const val MOTION = "motion"
    fun prefs(c: Context) = c.getSharedPreferences("pocket-pet",Context.MODE_PRIVATE)
    fun active(c: Context) = prefs(c).getBoolean(DESKTOP,false) && Settings.canDrawOverlays(c)
    // OS permission may change without our settings screen receiving an activity result.
    // A new OS grant by itself must not opt the user back in.
    fun clearIfRevoked(c: Context): Boolean {
        val options = prefs(c)
        if (!options.getBoolean(DESKTOP,false) || Settings.canDrawOverlays(c)) return false
        options.edit().putBoolean(DESKTOP,false).apply()
        return true
    }
    fun desktop(c: Context, enabled: Boolean): Boolean {
        val on = enabled && Settings.canDrawOverlays(c)
        prefs(c).edit().putBoolean(DESKTOP,on).apply()
        return try {
            TaskMonitorService.petChanged(c)
            on
        } catch (_: Exception) {
            prefs(c).edit().putBoolean(DESKTOP,false).apply()
            false
        }
    }
}

/** Only attached while Pocket is in the background and the screen is unlocked. */
internal class PocketPetOverlay(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val prefs = PetOptions.prefs(context)
    private fun dp(value: Int) = (context.resources.displayMetrics.density * value).roundToInt()
    private val pet = PocketPetView(context)
    private val count = TextView(context).apply {
        setTextColor(android.graphics.Color.WHITE)
        textSize = 11f
        gravity = Gravity.CENTER
        setPadding(dp(4),0,dp(4),0)
        minWidth = dp(20)
        setTypeface(typeface,android.graphics.Typeface.BOLD)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(0xff195bc6.toInt())
            setStroke(dp(1),android.graphics.Color.WHITE)
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val size = dp(86)
    private val window = FrameLayout(context).apply {
        addView(pet,FrameLayout.LayoutParams(dp(82),dp(78),Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        addView(count,FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,dp(21),Gravity.TOP or Gravity.END))
        setOnClickListener {
            runCatching { context.startActivity(Intent(context,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
        }
        setOnLongClickListener { PetOptions.desktop(context,false);true }
    }
    private val params = WindowManager.LayoutParams(size,size,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.LEFT; title = "口袋猫" }
    private val screen = object: BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) detach() else render()
        }
    }
    private var listening = false
    private var attached = false
    private var report = PetReport(uncertain = true)
    private val expire = Runnable { if (attached) render() }

    init {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0f; var startY = 0f
        var originX = 0; var originY = 0
        var dragging = false
        window.setOnTouchListener { view, e ->
            when(e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.rawX; startY = e.rawY
                    originX = params.x; originY = params.y; dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx=e.rawX-startX; val dy=e.rawY-startY
                    if (!dragging && hypot(dx,dy)>slop) {
                        dragging=true
                        view.cancelLongPress()
                        view.isPressed=false
                    }
                    if (dragging && attached) {
                        move(originX+dx.roundToInt(),originY+dy.roundToInt())
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_UP -> if (dragging) {
                    val room=room()
                    prefs.edit().putFloat("x",params.x.toFloat()/room.x).putFloat("y",params.y.toFloat()/room.y).apply()
                    dragging=false
                    return@setOnTouchListener true
                }
            }
            false
        }
    }
    @Suppress("DEPRECATION")
    private fun room(): Point {
        val available = if (Build.VERSION.SDK_INT >= 30) {
            val m = wm.currentWindowMetrics
            val bars = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            Point(m.bounds.width()-bars.left-bars.right, m.bounds.height()-bars.top-bars.bottom)
        } else Point().also { wm.defaultDisplay.getSize(it) }
        return Point((available.x-size).coerceAtLeast(1),(available.y-size).coerceAtLeast(1))
    }
    private fun move(x: Int, y: Int) {
        val room=room()
        params.x=x.coerceIn(0,room.x);params.y=y.coerceIn(0,room.y)
        if (attached) runCatching { wm.updateViewLayout(window,params) }.onFailure { detach() }
    }
    fun reposition() {
        val r=room()
        move((prefs.getFloat("x",.96f)*r.x).roundToInt(), (prefs.getFloat("y",.58f)*r.y).roundToInt())
    }
    fun show(value: PetReport) {
        report=value
        if (!listening) {
            ContextCompat.registerReceiver(context,screen,IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_USER_PRESENT)
            },ContextCompat.RECEIVER_NOT_EXPORTED)
            listening=true
        }
        render()
    }
    private fun render() {
        if (!listening || !PetOptions.active(context) ||
            !context.getSystemService(PowerManager::class.java).isInteractive ||
            context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            detach();return
        }
        val now=System.currentTimeMillis()
        val mood=report.mood(now)
        pet.moving=prefs.getBoolean(PetOptions.MOTION,true)
        pet.mood=mood
        val number=when(mood) { PetMood.BUSY -> report.running; PetMood.WAIT -> report.waiting; else -> 0 }
        count.visibility=if (number>1) View.VISIBLE else View.GONE
        count.text=if (number>99) "99+" else number.toString()
        window.contentDescription="口袋猫，${report.label(mood)}。轻点返回应用，长按关闭悬浮"
        if (!attached) {
            reposition()
            try { wm.addView(window,params);attached=true }
            catch (_: WindowManager.BadTokenException) { return }
            catch (_: SecurityException) { return }
        }
        window.removeCallbacks(expire)
        if (mood==PetMood.DONE) window.postDelayed(expire,report.lastDone+PET_CELEBRATION_MS-now+1)
    }
    private fun detach() {
        window.removeCallbacks(expire)
        if (attached) { attached=false;runCatching { wm.removeViewImmediate(window) } }
    }
    fun close() {
        detach()
        if (listening) { listening=false;context.unregisterReceiver(screen) }
    }
}
