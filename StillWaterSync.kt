package gr.still.water

import android.animation.ValueAnimator
import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import java.net.*
import java.time.LocalDate
import kotlinx.coroutines.*

fun Context.code(): String {
    val p = getSharedPreferences("s", 0)
    return p.getString("code", null) ?: (100000 + java.security.SecureRandom().nextInt(900000)).toString()
        .also { p.edit().putString("code", it).apply() }
}

suspend fun water(c: Context): Int {
    val start = LocalDate.now().atStartOfDay()
    val request = DataType.WaterIntakeType.TOTAL.requestBuilder
        .setLocalTimeFilter(LocalTimeFilter.of(start, start.plusDays(1))).build()
    val data = HealthDataService.getStore(c.applicationContext).aggregateData(request)
    return data.dataList.firstOrNull()?.value?.toInt() ?: 0
}

/** Answers the wallpaper. Health is read only when asked; the CPU is held awake only while requests keep coming. */
class Sync : Service() {
    private var server: ServerSocket? = null
    private lateinit var lock: PowerManager.WakeLock
    private var bad = 0
    private var badSince = 0L

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("sync", "Water Sync", NotificationManager.IMPORTANCE_MIN))
        startForeground(1, Notification.Builder(this, "sync").setSmallIcon(R.drawable.drop)
            .setContentTitle("Water sync is on").build())
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "still:sync")
        lock.setReferenceCounted(false)
        Thread { serve() }.start()
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int) = START_STICKY

    private fun serve() {
        val s = try { ServerSocket(8787) } catch (e: Exception) { stopSelf(); return }
        server = s
        while (!s.isClosed) try { s.accept().use { answer(it) } } catch (e: Exception) { }
    }

    private fun answer(socket: Socket) {
        socket.soTimeout = 2000
        val line = socket.getInputStream().bufferedReader().readLine() ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - badSince > 60000) { bad = 0; badSince = now }
        val token = Regex("[?&]token=(\\d+)").find(line)?.groupValues?.get(1)
        val body = if (bad >= 10 || token != code()) {
            bad++
            "{\"ok\":false,\"note\":\"wrong code\"}"
        } else {
            lock.acquire(5000)
            Thread { try { Workshop.check(this, false) } catch (e: Exception) { } }.start()
            try { "{\"ok\":true,\"ml\":${runBlocking { withTimeout(2000) { water(this@Sync) } }}}" }
            catch (e: Exception) { "{\"ok\":false,\"note\":\"cannot read Samsung Health\"}" }
        }
        val bytes = body.toByteArray()
        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
            "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Private-Network: true\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray() + bytes)
    }

    override fun onDestroy() {
        server?.close()
        if (lock.isHeld) lock.release()
        super.onDestroy()
    }
}

class Boot : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        c.startForegroundService(Intent(c, Sync::class.java))
    }
}

/** Watches the wallpaper's Steam Workshop page for a newer release. */
object Workshop {
    const val ID = "3829782620"
    fun pending(c: Context): Boolean {
        val p = c.getSharedPreferences("s", 0)
        return p.getLong("latest", 0) > p.getLong("mine", 0)
    }
    fun done(c: Context) {
        val p = c.getSharedPreferences("s", 0)
        p.edit().putLong("mine", p.getLong("latest", 0)).apply()
    }
    @Synchronized fun check(c: Context, force: Boolean) {
        val p = c.getSharedPreferences("s", 0)
        val now = System.currentTimeMillis()
        if (!force && (now - p.getLong("checked", 0) < 6 * 3600_000L || now - p.getLong("tried", 0) < 3600_000L)) return
        p.edit().putLong("tried", now).apply()
        val h = URL("https://api.steampowered.com/ISteamRemoteStorage/GetPublishedFileDetails/v1/").openConnection() as HttpURLConnection
        h.connectTimeout = 8000; h.readTimeout = 8000; h.doOutput = true
        h.outputStream.use { it.write("itemcount=1&publishedfileids%5B0%5D=$ID".toByteArray()) }
        val t = org.json.JSONObject(h.inputStream.bufferedReader().readText()).getJSONObject("response")
            .getJSONArray("publishedfiledetails").getJSONObject(0).optLong("time_updated")
        if (t <= 0) return
        val e = p.edit().putLong("checked", System.currentTimeMillis()).putLong("latest", t)
        if (!p.contains("mine")) e.putLong("mine", t)
        else if (t > p.getLong("mine", 0) && t != p.getLong("told", 0) && p.getBoolean("updates", true)) {
            val n = c.getSystemService(NotificationManager::class.java)
            n.createNotificationChannel(NotificationChannel("update", "Wallpaper Updates", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(c, 0, Intent(c, Main::class.java), PendingIntent.FLAG_IMMUTABLE)
            n.notify(2, Notification.Builder(c, "update").setSmallIcon(R.drawable.drop).setContentTitle("Wallpaper updated on Steam")
                .setContentText("Re-apply your pills.js edit.").setContentIntent(open).setAutoCancel(true).build())
            e.putLong("told", t)
        }
        e.apply()
    }
}

/** Deep blue backdrop with soft colored light, so the translucent cards read as glass. */
class Aurora(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(g: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        g.drawColor(Color.rgb(10, 14, 34))
        fun blob(x: Float, y: Float, r: Float, color: Int) {
            p.shader = RadialGradient(x, y, r, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            g.drawCircle(x, y, r, p)
        }
        blob(w * .1f, h * .12f, w * .9f, 0xCC2E8BFF.toInt())
        blob(w, h * .45f, w * .8f, 0x997B4DFF.toInt())
        blob(w * .15f, h * .92f, w * .9f, 0x9922D3C5.toInt())
    }
}

class Main : Activity() {
    private val scope = CoroutineScope(java.util.concurrent.Executor { runOnUiThread(it) }.asCoroutineDispatcher())
    private lateinit var inter: Typeface
    private lateinit var total: TextView
    private lateinit var ip: TextView
    private lateinit var pin: TextView
    private lateinit var allow: View
    private lateinit var update: View
    private lateinit var syncStatus: Switch
    private lateinit var credit: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, weight: Int = 400, alpha: Int = 255) = TextView(this).apply {
        text = s; textSize = size
        typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(inter, weight, false) else inter
        fontVariationSettings = "'wght' $weight"
        setTextColor(Color.argb(alpha, 255, 255, 255))
    }

    private fun glass(radius: Int, fill: Int = 0x24FFFFFF) = RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x33FFFFFF),
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(fill + 0x14000000, fill, fill)).apply {
            cornerRadius = dp(radius).toFloat(); setStroke(dp(1), 0x55FFFFFF)
        }, null)

    private fun card(parent: LinearLayout, vararg kids: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(28)
        setPadding(dp(22), dp(20), dp(22), dp(20))
        kids.forEach { addView(it) }
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    }

    private fun button(label: String, action: () -> Unit) = text(label, 16f, 600).apply {
        gravity = Gravity.CENTER
        background = glass(24, 0x40FFFFFF)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    }

    private fun copy(value: String, what: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(what, value))
        Toast.makeText(this, "Copied.", Toast.LENGTH_SHORT).show()
    }

    /** Frosts a view: 1 is fully hidden, 0 is clear. */
    private fun frost(v: TextView, amount: Float) {
        val r = v.textSize * .5f * amount
        v.alpha = 1f - .5f * amount
        if (Build.VERSION.SDK_INT >= 31) {
            v.setRenderEffect(if (r > .5f) RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL) else null)
        } else {
            v.paint.maskFilter = if (r > .5f) BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL) else null
            v.invalidate()
        }
    }

    /** The reveal animation is kept in the tag; no tag means hidden. */
    private fun conceal(v: TextView) {
        (v.tag as? ValueAnimator)?.cancel()
        v.tag = null
        frost(v, 1f)
    }

    private fun secret(v: TextView, onTapWhenVisible: () -> Unit) {
        // extra room so the soft edge of the blur is not cut off
        v.setPadding(dp(20), dp(14), dp(20), dp(14))
        v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply { setMargins(-dp(20), -dp(14), -dp(20), -dp(14)) }
        (v.parent as ViewGroup).clipToPadding = false
        if (Build.VERSION.SDK_INT < 31) v.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        conceal(v)
        v.setOnClickListener {
            if (v.tag != null) onTapWhenVisible()
            else v.tag = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 450
                addUpdateListener { frost(v, it.animatedValue as Float) }
                start()
            }
        }
    }

    private fun addresses() = NetworkInterface.getNetworkInterfaces().toList().filter { it.name.startsWith("wlan") }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        inter = Typeface.createFromAsset(assets, "inter.ttf")
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(28), dp(20), dp(10)) }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@Main).apply { setImageResource(R.drawable.drop) }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(8) })
            addView(text("StillWaterSync", 30f, 700))
        })

        total = text("—", 56f, 700)
        val source = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val logo = try { packageManager.getApplicationIcon("com.sec.android.app.shealth") } catch (e: Exception) { null }
            addView(text("from ", 13f, 400, 170))
            if (logo != null) addView(ImageView(this@Main).apply { setImageDrawable(logo) }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(5) })
            addView(text("Samsung Health", 13f, 700, 170))
        }
        card(col, text("Today", 15f, 600, 170), total, source)

        update = card(col, text("Wallpaper update", 18f, 700),
            text("A new version is on Steam. Update it, then re-apply your pills.js edit.", 14f, 400, 200),
            button("Open Workshop page") {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://steamcommunity.com/sharedfiles/filedetails/?id=${Workshop.ID}")))
            },
            button("I’ve updated it") { Workshop.done(this); update.visibility = View.GONE })
        update.visibility = View.GONE

        ip = text("", 24f, 600)
        pin = text(code(), 40f, 700).apply { letterSpacing = .12f }
        card(col, text("Code", 13f, 600, 160), pin,
            text("Phone Address", 13f, 600, 160).apply { setPadding(0, dp(14), 0, 0) }, ip,
            button("Copy both lines") {
                val a = addresses()
                if (a == null) Toast.makeText(this, "Connect to Wi-Fi first", Toast.LENGTH_SHORT).show()
                else copy("const PHONE = '$a';\nconst CODE = '${code()}';", "pills.js lines")
            })

        secret(ip) { addresses()?.let { copy(it, "Phone address") } }
        secret(pin) { copy(code(), "Code") }

        allow = button("Allow reading water") {
            scope.launch {
                try {
                    HealthDataService.getStore(applicationContext).requestPermissions(
                        setOf(Permission.of(DataTypes.WATER_INTAKE, AccessType.READ)), this@Main)
                    show()
                } catch (e: Exception) { Toast.makeText(this@Main, e.message, Toast.LENGTH_LONG).show() }
            }
        }
        col.addView(allow)

        val prefs = getSharedPreferences("s", 0)
        fun toggle(label: String) = Switch(this).apply {
            text = label; textSize = 16f; setTextColor(Color.WHITE); typeface = inter
            setPadding(0, dp(16), 0, 0)
        }
        fun saved(label: String, key: String) = toggle(label).apply {
            isChecked = prefs.getBoolean(key, true)
            setOnClickListener {
                prefs.edit().putBoolean(key, isChecked).apply()
                if (isChecked && !notificationsAllowed()) openSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            }
        }
        // Android only lets the user change the sync notification, so this switch opens that setting.
        syncStatus = toggle("Sync Status").apply {
            setOnClickListener {
                showSyncStatus()
                openSettings(if (notificationsAllowed()) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                    else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            }
        }
        card(col, text("Notifications", 15f, 600, 170), syncStatus,
            saved("Wallpaper Updates", "updates"))

        credit = text("", 13f, 400, 160).apply {
            text = android.text.SpannableString("Created by Giwpan").apply {
                setSpan(android.text.style.URLSpan("https://github.com/giwpan1"), 11, length, 0)
            }
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            setLinkTextColor(Color.rgb(111, 227, 255))
            gravity = Gravity.CENTER
        }

        setContentView(FrameLayout(this).apply {
            addView(Aurora(this@Main))
            addView(ScrollView(this@Main).apply {
                isFillViewport = true
                addView(col)
                setOnApplyWindowInsetsListener { v, i ->
                    v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight,
                        i.systemWindowInsetBottom + credit.lineHeight + dp(16))
                    credit.layoutParams = (credit.layoutParams as FrameLayout.LayoutParams)
                        .apply { bottomMargin = i.systemWindowInsetBottom + dp(16) }
                    i
                }
            })
            addView(credit, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        })
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("update", "Wallpaper Updates", NotificationManager.IMPORTANCE_DEFAULT))
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        startForegroundService(Intent(this, Sync::class.java))
    }

    override fun onResume() {
        super.onResume(); show()
        showSyncStatus()
        Thread {
            try { Workshop.check(this, true) } catch (e: Exception) { }
            runOnUiThread { update.visibility = if (Workshop.pending(this)) View.VISIBLE else View.GONE }
        }.start()
    }

    private fun notificationsAllowed() =
        getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    private fun showSyncStatus() {
        val channel = getSystemService(NotificationManager::class.java).getNotificationChannel("sync")
        syncStatus.isChecked = notificationsAllowed() &&
            channel?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun openSettings(action: String) = startActivity(Intent(action)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, "sync"))

    override fun onStop() {
        conceal(pin); conceal(ip)
        super.onStop()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun show() {
        ip.text = addresses() ?: "Not on Wi-Fi"
        scope.launch {
            try { total.text = "${water(this@Main)} ml"; allow.visibility = View.GONE }
            catch (e: Exception) { total.text = "—"; allow.visibility = View.VISIBLE }
        }
    }
}
