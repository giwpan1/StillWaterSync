package gr.still.water

import android.content.res.Configuration
import android.animation.ValueAnimator
import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.*
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.LocalDateFilter
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import com.samsung.android.sdk.health.data.request.Ordering
import java.net.*
import java.time.LocalDate
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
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

suspend fun lastDrink(c: Context): Long {
    val start = LocalDate.now().atStartOfDay()
    val request = DataTypes.WATER_INTAKE.readDataRequestBuilder
        .setLocalTimeFilter(LocalTimeFilter.of(start, start.plusDays(1)))
        .setOrdering(Ordering.DESC).setLimit(1).build()
    return HealthDataService.getStore(c.applicationContext).readData(request).dataList.firstOrNull()?.startTime?.toEpochMilli() ?: 0L
}

/** Samsung Health's water goal in ml, or 0 when it can't be read. */
suspend fun goal(c: Context): Int = try {
    val request = DataType.WaterIntakeGoalType.LAST.requestBuilder
        .setLocalDateFilter(LocalDateFilter.of(LocalDate.now(), LocalDate.now().plusDays(1))).build()
    HealthDataService.getStore(c.applicationContext).aggregateData(request).dataList.lastOrNull()?.value?.toInt() ?: 0
} catch (e: Exception) { 0 }

val PERMISSIONS = setOf(Permission.of(DataTypes.WATER_INTAKE, AccessType.READ),
    Permission.of(DataTypes.WATER_INTAKE_GOAL, AccessType.READ))

fun clock(t: Long): String = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t))

/** Answers the wallpaper. Health is read only when asked; the phone is held awake only while requests keep coming. */
class Sync : Service() {
    private var server: ServerSocket? = null
    private lateinit var lock: PowerManager.WakeLock
    private lateinit var wifi: WifiManager.WifiLock
    // Four workers and a short queue: extra connections are dropped instead of piling up.
    private val pool = ThreadPoolExecutor(4, 4, 30L, TimeUnit.SECONDS, ArrayBlockingQueue<Runnable>(8))
    private val wrong = HashMap<String, Pair<Int, Long>>()
    private val handler = Handler(Looper.getMainLooper())
    private val releaseWifi = Runnable { if (wifi.isHeld) wifi.release() }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("sync", "Water Sync", NotificationManager.IMPORTANCE_MIN))
        startForeground(1, Notification.Builder(this, "sync").setSmallIcon(R.drawable.drop)
            .setContentTitle("Water sync is on.").build())
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "still:sync")
        lock.setReferenceCounted(false)
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "still:sync")
        wifi.setReferenceCounted(false)
        Thread { serve() }.start()
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        lock.acquire(10000)
        try { pool.execute { Reminders.check(this) } } catch (e: RejectedExecutionException) { }
        return START_STICKY
    }

    private fun serve() {
        val s = try { ServerSocket(8787) } catch (e: Exception) { stopSelf(); return }
        server = s
        while (!s.isClosed) try {
            val socket = s.accept()
            try { pool.execute { try { socket.use { answer(it) } } catch (e: Exception) { } } }
            catch (e: RejectedExecutionException) { socket.close() }
        } catch (e: Exception) { }
    }

    /** The request line, reading at most 2 KB and for at most 2 seconds. */
    private fun requestLine(socket: Socket): String? {
        val buf = ByteArray(2048)
        var n = 0
        val end = SystemClock.elapsedRealtime() + 2000
        val input = socket.getInputStream()
        while (n < buf.size && SystemClock.elapsedRealtime() < end) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
            val nl = buf.indexOf('\n'.code.toByte())
            if (nl in 0 until n) return String(buf, 0, nl)
        }
        return null
    }

    /** Ten wrong codes a minute locks out that address only. */
    private fun allowed(ip: String, ok: Boolean): String? = synchronized(wrong) {
        val now = SystemClock.elapsedRealtime()
        wrong.entries.removeAll { now - it.value.second > 60000 }
        val e = wrong[ip]
        if (e != null && e.first >= 10) return "too many wrong codes"
        if (ok) return null
        if (e != null || wrong.size < 256) wrong[ip] = Pair((e?.first ?: 0) + 1, e?.second ?: now)
        "wrong code"
    }

    private fun answer(socket: Socket) {
        socket.soTimeout = 2000
        val line = requestLine(socket) ?: return
        val query = Regex("[?&]([a-z]+)=(\\d+)").findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
        val refused = allowed(socket.inetAddress.hostAddress ?: "", query["token"] == code())
        val prefs = getSharedPreferences("s", 0)
        val body = if (refused != null) {
            prefs.edit().putString("error", refused).putLong("errorAt", System.currentTimeMillis()).apply()
            "{\"ok\":false,\"note\":\"$refused\"}"
        } else {
            // Covers the gap to the wallpaper's next request, then lets the phone sleep again.
            lock.acquire(35000)
            if (!wifi.isHeld) wifi.acquire()
            handler.removeCallbacks(releaseWifi)
            handler.postDelayed(releaseWifi, 35000)
            Reminders.fromWallpaper(this, query)
            Thread { try { Workshop.check(this, false) } catch (e: Exception) { } }.start()
            try {
                runBlocking { withTimeout(4000) {
                    val ml = water(this@Sync)
                    val last = try { lastDrink(this@Sync) } catch (e: Exception) { -1L }
                    val g = goal(this@Sync)
                    prefs.edit().putLong("connected", System.currentTimeMillis()).remove("error").apply()
                    "{\"ok\":true,\"ml\":$ml,\"last\":$last,\"goal\":$g," +
                        "\"mode\":\"${Reminders.mode(this@Sync)}\",\"snooze\":${prefs.getLong("snooze", 0)}}"
                } }
            } catch (e: Exception) {
                prefs.edit().putString("error", "cannot read Samsung Health").putLong("errorAt", System.currentTimeMillis()).apply()
                "{\"ok\":false,\"note\":\"cannot read Samsung Health\"}"
            }
        }
        val bytes = body.toByteArray()
        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
            "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Private-Network: true\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray() + bytes)
    }

    override fun onDestroy() {
        server?.close()
        pool.shutdownNow()
        if (lock.isHeld) lock.release()
        releaseWifi.run()
        super.onDestroy()
    }
}

/** Phone reminders, using the settings the wallpaper last sent. */
object Reminders {
    val MODES = listOf("both" to "On both devices", "away" to "On, phone only when the PC is inactive", "off" to "Off on both")
    private const val AWAY = 5 * 60_000L

    fun mode(c: Context) = c.getSharedPreferences("s", 0).getString("mode", "away")!!

    fun fromWallpaper(c: Context, q: Map<String, String>) {
        val p = c.getSharedPreferences("s", 0)
        val first = !p.contains("every")
        val e = p.edit().putLong("seen", System.currentTimeMillis())
        var changed = false
        fun int(key: String, name: String, range: IntRange) {
            val v = q[key]?.toIntOrNull()?.takeIf { it in range } ?: return
            if (p.getInt(name, -1) != v) { e.putInt(name, v); changed = true }
        }
        int("i", "every", 1..1440); int("a", "from", 0..23); int("b", "to", 0..24); int("g", "wgoal", 1..20000)
        val snooze = q["s"]?.toLongOrNull() ?: 0L
        if (snooze > p.getLong("snooze", 0) && snooze < System.currentTimeMillis() + 86_400_000L) {
            e.putLong("snooze", snooze); changed = true
        }
        e.apply()
        if (changed || first) {
            c.getSystemService(NotificationManager::class.java).cancel(3)
            Thread { check(c) }.start()
        }
    }

    private fun alarm(c: Context) = PendingIntent.getForegroundService(c, 1, Intent(c, Sync::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun at(c: Context, time: Long) {
        val a = c.getSystemService(AlarmManager::class.java)
        try { a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm(c)) }
        catch (e: SecurityException) { a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, alarm(c)) }
    }

    fun post(c: Context, id: Int, ml: Int, target: Int, channel: String = "remind") {
        val n = c.getSystemService(NotificationManager::class.java)
        n.createNotificationChannel(NotificationChannel("remind", "Water Reminders", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0, Intent(c, Main::class.java), PendingIntent.FLAG_IMMUTABLE)
        val later = PendingIntent.getBroadcast(c, 2, Intent(c, Snooze::class.java), PendingIntent.FLAG_IMMUTABLE)
        n.notify(id, Notification.Builder(c, channel).setSmallIcon(R.drawable.drop)
            .setContentTitle("Time for a glass of water.").setContentText("$ml of $target ml today.")
            .setContentIntent(open).setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Snooze 15 min", later).build()).build())
    }

    /** Notifies if a reminder is due, and sets the alarm for the next look. */
    @Synchronized fun check(c: Context) {
        val p = c.getSharedPreferences("s", 0)
        val n = c.getSystemService(NotificationManager::class.java)
        if (mode(c) == "off" || !p.contains("every")) {
            c.getSystemService(AlarmManager::class.java).cancel(alarm(c)); n.cancel(3); return
        }
        val now = System.currentTimeMillis()
        val every = p.getInt("every", 60) * 60_000L
        val from = p.getInt("from", 9); val to = p.getInt("to", 22)
        val start = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, from); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val tomorrow = start + 86_400_000L
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (!(if (from < to) hour >= from && hour < to else hour >= from || hour < to)) {
            n.cancel(3); at(c, if (now < start) start else tomorrow); return
        }
        val state = try {
            runBlocking { withTimeout(4000) { Triple(water(c), lastDrink(c), goal(c)) } }
        } catch (e: Exception) { at(c, now + 15 * 60_000L); return }
        val (ml, last, healthGoal) = state
        val target = if (healthGoal > 0) healthGoal else p.getInt("wgoal", 2000)
        if (ml >= target) { n.cancel(3); at(c, tomorrow); return }
        val due = maxOf(maxOf(last, start) + every, p.getLong("snooze", 0))
        if (now < due) { n.cancel(3); at(c, due); return }
        val quietUntil = p.getLong("seen", 0) + AWAY
        if (mode(c) == "away" && now < quietUntil) { n.cancel(3); at(c, quietUntil); return }
        if (p.getLong("alertFor", 0) != due) {
            post(c, 3, ml, target)
            p.edit().putLong("alertFor", due).apply()
        }
        // Looks again so the notification clears after a drink.
        at(c, now + 5 * 60_000L)
    }
}

class Snooze : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        c.getSharedPreferences("s", 0).edit().putLong("snooze", System.currentTimeMillis() + 15 * 60_000L).apply()
        c.getSystemService(NotificationManager::class.java).run { cancel(3); cancel(5) }
        c.startForegroundService(Intent(c, Sync::class.java))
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
    fun post(c: Context, id: Int = 2, channel: String = "update", title: String = "Wallpaper updated on Steam.") {
        val n = c.getSystemService(NotificationManager::class.java)
        n.createNotificationChannel(NotificationChannel("update", "Wallpaper Updates", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, 0, Intent(c, Main::class.java), PendingIntent.FLAG_IMMUTABLE)
        n.notify(id, Notification.Builder(c, channel).setSmallIcon(R.drawable.drop).setContentTitle(title)
            .setContentText("Re-apply your pills.js edit.").setContentIntent(open).setAutoCancel(true).build())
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
            post(c)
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
    private lateinit var updateTitle: TextView
    private lateinit var updateDone: TextView
    private var testUpdate = false
    private lateinit var syncStatus: Switch
    private lateinit var credit: TextView
    private lateinit var battery: View
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() { show(); handler.postDelayed(this, 15000) }
    }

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
        v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply { width = -2; setMargins(-dp(20), -dp(14), -dp(20), -dp(14)) }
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

    override fun attachBaseContext(base: Context) {
        val config = Configuration(base.resources.configuration)
        config.densityDpi = (config.densityDpi * .97f).toInt()
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        inter = Typeface.createFromAsset(assets, "inter.ttf")
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(10)) }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@Main).apply {
                setImageResource(R.drawable.drop)
                var taps = 0
                var lastTap = 0L
                setOnClickListener {
                    val now = SystemClock.elapsedRealtime()
                    taps = if (now - lastTap < 1000) taps + 1 else 1
                    lastTap = now
                    if (taps == 5) { taps = 0; debugInfo() }
                }
            }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(8) })
            addView(text("StillWaterSync", 30f, 700))
        })


        updateTitle = text("Wallpaper update", 18f, 700)
        updateDone = button("I’ve updated it") { finishUpdate() }
        update = card(col, updateTitle,
            text("A new version is on Steam. Update it, then re-apply your pills.js edit.", 14f, 400, 200),
            button("Open Workshop page") {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://steamcommunity.com/sharedfiles/filedetails/?id=${Workshop.ID}")))
            },
            updateDone)
        update.visibility = View.GONE

        total = text("—", 42f, 700)
        val source = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val logo = try { packageManager.getApplicationIcon("com.sec.android.app.shealth") } catch (e: Exception) { null }
            addView(text("from ", 13f, 400, 170))
            if (logo != null) addView(ImageView(this@Main).apply { setImageDrawable(logo) }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(5) })
            addView(text("Samsung Health", 13f, 700, 170))
        }
        card(col, text("Today", 15f, 600, 170), total, source)

        ip = text("", 24f, 600)
        pin = text(code(), 24f, 600)
        // iOS style confirm: the round button stretches into a red "Regenerate" capsule; tap again to confirm.
        val icon = ImageView(this).apply { setImageResource(R.drawable.refresh) }
        val label = text("Regenerate", 13f, 600).apply { gravity = Gravity.CENTER; maxLines = 1; alpha = 0f }
        val fill = GradientDrawable().apply { cornerRadius = dp(15).toFloat(); setColor(0x26FFFFFF) }
        val capsule = FrameLayout(this).apply {
            background = fill
            contentDescription = "Regenerate code"
            addView(icon, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            addView(label, FrameLayout.LayoutParams(-1, -1))
        }
        var open = false
        var morph: ValueAnimator? = null
        fun expand(to: Boolean) {
            open = to
            val from = capsule.layoutParams.width
            // Never narrower than the word, even with large system text.
            val wide = maxOf(dp(104), label.paint.measureText("Regenerate").toInt() + dp(28))
            val end = if (to) wide else dp(30)
            morph?.cancel()
            morph = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 380
                interpolator = android.view.animation.PathInterpolator(.32f, .72f, 0f, 1f)
                addUpdateListener {
                    val t = it.animatedValue as Float
                    capsule.layoutParams = capsule.layoutParams.apply { width = (from + (end - from) * t).toInt() }
                    val shown = if (to) t else 1f - t
                    label.alpha = shown; icon.alpha = 1f - shown
                    fill.setColor(android.animation.ArgbEvaluator().evaluate(shown, 0x26FFFFFF, 0xFFFF453A.toInt()) as Int)
                }
                start()
            }
        }
        val collapse = Runnable { expand(false) }
        capsule.setOnClickListener {
            handler.removeCallbacks(collapse)
            if (!open) {
                expand(true)
                handler.postDelayed(collapse, 4000)
            } else {
                expand(false)
                getSharedPreferences("s", 0).edit().remove("code").apply()
                pin.animate().alpha(0f).setDuration(140).withEndAction {
                    pin.text = code(); conceal(pin)
                    val visible = pin.alpha
                    pin.alpha = 0f
                    pin.animate().alpha(visible).setDuration(220).start()
                }.start()
            }
        }
        val codeHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text("Code", 13f, 600, 160), LinearLayout.LayoutParams(0, -2, 1f))
            addView(capsule, LinearLayout.LayoutParams(dp(30), dp(30)))
        }
        val codeCard = card(col, codeHeader, pin,
            text("Phone Address", 13f, 600, 160).apply { setPadding(0, dp(14), 0, 0) }, ip,
            button("Copy both lines") {
                val a = addresses()
                if (a == null) Toast.makeText(this, "Connect to Wi-Fi first", Toast.LENGTH_SHORT).show()
                else copy("const PHONE = '$a';\nconst CODE = '${code()}';", "pills.js lines")
            })

        codeCard.addOnLayoutChangeListener { card, _, _, _, _, _, _, _, _ ->
            val area = android.graphics.Rect()
            capsule.getDrawingRect(area)
            (card as ViewGroup).offsetDescendantRectToMyCoords(capsule, area)
            area.inset(-dp(14), -dp(14))
            card.touchDelegate = android.view.TouchDelegate(area, capsule)
        }

        battery = button("Allow unrestricted battery use") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        col.addView(battery)

        secret(ip) { addresses()?.let { copy(it, "Phone address") } }
        secret(pin) { copy(code(), "Code") }

        allow = button("Allow reading water") {
            scope.launch {
                try {
                    HealthDataService.getStore(applicationContext).requestPermissions(
                        PERMISSIONS, this@Main)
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
        val modes = RadioGroup(this).apply {
            Reminders.MODES.forEachIndexed { i, (key, label) ->
                addView(RadioButton(this@Main).apply {
                    id = i + 1; text = label; textSize = 15f; setTextColor(Color.WHITE); typeface = inter
                    setPadding(dp(6), dp(10), 0, dp(10))
                    isChecked = Reminders.mode(this@Main) == key
                })
            }
            setOnCheckedChangeListener { _, id ->
                prefs.edit().putString("mode", Reminders.MODES[id - 1].first).apply()
                if (id != 3 && !notificationsAllowed()) openSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                startForegroundService(Intent(this@Main, Sync::class.java))
            }
        }
        card(col, text("Reminders", 15f, 600, 170), modes)

        // Android only lets the user change the sync notification, so this switch opens that setting.
        syncStatus = toggle("Sync Status").apply {
            setOnClickListener {
                showSyncStatus()
                openSettings(if (notificationsAllowed()) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                    else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            }
        }
        card(col, text("Phone Notifications", 15f, 600, 170), syncStatus,
            saved("Wallpaper Updates", "updates"))

        credit = text("", 13f, 400, 160).apply {
            text = android.text.SpannableString("Created by Giwpan").apply {
                setSpan(android.text.style.URLSpan("https://github.com/giwpan1"), 11, length, 0)
            }
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            setLinkTextColor(Color.rgb(111, 227, 255))
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(10))
        }
        col.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(credit)

        setContentView(FrameLayout(this).apply {
            addView(Aurora(this@Main))
            addView(ScrollView(this@Main).apply {
                isFillViewport = true
                addView(col)
                setOnApplyWindowInsetsListener { v, i ->
                    v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight,
                        i.systemWindowInsetBottom)
                    i
                }
            })
        })
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("update", "Wallpaper Updates", NotificationManager.IMPORTANCE_DEFAULT))
        // Test notifications have their own category, so they arrive even when the others are off.
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("util", "Utilities", NotificationManager.IMPORTANCE_HIGH))
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        startForegroundService(Intent(this, Sync::class.java))
    }

    override fun onResume() {
        super.onResume(); handler.post(refresh)
        showSyncStatus()
        Thread {
            try { Workshop.check(this, true) } catch (e: Exception) { }
            runOnUiThread { showUpdate() }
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

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    override fun onStop() {
        conceal(pin); conceal(ip)
        super.onStop()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun showUpdate() {
        update.visibility = if (testUpdate || Workshop.pending(this)) View.VISIBLE else View.GONE
    }

    /** "✓ Updated", then the card fades and shrinks while everything below slides up. */
    private fun finishUpdate() {
        if (!updateDone.isEnabled) return
        updateDone.isEnabled = false
        updateDone.text = "✓  Updated"
        updateDone.animate().scaleX(1.04f).scaleY(1.04f).setDuration(140).withEndAction {
            updateDone.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
        }.start()
        val ease = android.view.animation.PathInterpolator(.32f, .72f, 0f, 1f)
        update.animate().alpha(0f).scaleX(.9f).scaleY(.9f).setStartDelay(550).setDuration(260).setInterpolator(ease).start()
        val params = update.layoutParams as LinearLayout.LayoutParams
        val height = update.height
        val margin = params.topMargin
        ValueAnimator.ofFloat(1f, 0f).apply {
            startDelay = 700
            duration = 420
            interpolator = ease
            addUpdateListener {
                val t = it.animatedValue as Float
                params.height = (height * t).toInt()
                params.topMargin = (margin * t).toInt()
                update.layoutParams = params
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    // A test run leaves the real update state alone.
                    if (testUpdate) testUpdate = false else Workshop.done(this@Main)
                    update.visibility = View.GONE
                    params.height = -2
                    params.topMargin = margin
                    update.layoutParams = params
                    update.alpha = 1f; update.scaleX = 1f; update.scaleY = 1f
                    updateTitle.text = "Wallpaper update"
                    updateDone.text = "I’ve updated it"
                    updateDone.isEnabled = true
                    showUpdate()
                }
            })
            start()
        }
    }

    private fun debugInfo() {
        val p = getSharedPreferences("s", 0)
        fun time(key: String) = p.getLong(key, 0).let {
            if (it == 0L) "Never" else android.text.format.DateUtils.getRelativeTimeSpanString(it).toString() + " · " +
                android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(it))
        }
        val dialog = Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(18))
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat(); setColor(0xF21A2142.toInt()); setStroke(dp(1), 0x40FFFFFF)
            }
        }
        box.addView(text("Debug Information", 19f, 700).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(10)) })
        fun row(label: String, value: String) {
            box.addView(View(this).apply { setBackgroundColor(0x1FFFFFFF) }, LinearLayout.LayoutParams(-1, 1))
            box.addView(LinearLayout(this).apply {
                setPadding(0, dp(11), 0, dp(11))
                addView(text(label, 14f, 400, 160), LinearLayout.LayoutParams(0, -2, 1f))
                addView(text(value, 14f, 600).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, -2, 1.4f))
            })
        }
        val error = p.getString("error", null)
        row("Last connected", time("connected"))
        row("Last request", time("seen"))
        row("Last failure", if (error == null) "None" else "$error\n${time("errorAt")}")
        row("Wi-Fi", if (addresses() == null) "Not connected" else "Connected")
        row("Battery", if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) "Unrestricted" else "Restricted")
        row("Version", packageManager.getPackageInfo(packageName, 0).versionName ?: "?")
        fun test(label: String, send: () -> Unit) = button(label) {
            if (notificationsAllowed()) send()
            else Toast.makeText(this, "Notifications are turned off.", Toast.LENGTH_SHORT).show()
        }.apply { textSize = 14f; setPadding(dp(4), dp(10), dp(4), dp(10)) }
        box.addView(View(this).apply { setBackgroundColor(0x1FFFFFFF) }, LinearLayout.LayoutParams(-1, 1))
        box.addView(text("Utilities", 19f, 700).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0) })
        box.addView(text("Send a test notification", 13f, 400, 160).apply { gravity = Gravity.CENTER })
        box.addView(LinearLayout(this).apply {
            val tests = listOf(
                test("Sync") {
                    getSystemService(NotificationManager::class.java).notify(4, Notification.Builder(this@Main, "util")
                        .setSmallIcon(R.drawable.drop).setContentTitle("Water sync is on.").setTimeoutAfter(15000).build())
                },
                test("Wallpaper\nUpdate") { Workshop.post(this@Main, 6, "util") },
                test("Reminder") {
                    scope.launch {
                        val ml = try { water(this@Main) } catch (e: Exception) { 0 }
                        val health = goal(this@Main)
                        Reminders.post(this@Main, 5, ml, if (health > 0) health else p.getInt("wgoal", 2000), "util")
                    }
                })
            // Test Alert brings up the whole update alert, card and notification, marked as a test.
            val alert = button("Test Alert") {
                dialog.dismiss()
                testUpdate = true
                updateTitle.text = "Wallpaper update (test)"
                showUpdate()
                (update.parent.parent as ScrollView).smoothScrollTo(0, 0)
                if (notificationsAllowed()) Workshop.post(this@Main, 6, "util", "Wallpaper updated on Steam (test).")
            }.apply { textSize = 14f; setPadding(dp(4), dp(10), dp(4), dp(10)) }
            // Wallpaper Update and Test Alert stack in the middle; the side buttons stretch to match.
            val (sync, wallpaper, reminder) = tests
            val middle = LinearLayout(this@Main).apply {
                orientation = LinearLayout.VERTICAL
                addView(wallpaper, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(alert, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
            // The weight needs a natural height to start from.
            (wallpaper.layoutParams as LinearLayout.LayoutParams).apply { height = -2; weight = 0f }
            listOf(sync, middle, reminder).forEachIndexed { i, v ->
                addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(8); topMargin = dp(8) })
            }
        })
        box.addView(button("Done") { dialog.dismiss() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(24)
        })
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(ScrollView(this).apply { addView(box) })
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.6f)
        }
        dialog.show()
        dialog.window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(380)), -2)
    }

    private fun show() {
        ip.text = addresses() ?: "Not on Wi-Fi"
        val p = getSharedPreferences("s", 0)
        battery.visibility = if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) View.GONE else View.VISIBLE
        scope.launch {
            try {
                val ml = water(this@Main)
                val healthGoal = goal(this@Main)
                val target = if (healthGoal > 0) healthGoal else p.getInt("wgoal", 0)
                total.text = android.text.SpannableString(if (target > 0) "$ml ml / $target ml" else "$ml ml").apply {
                    if (target > 0) setSpan(android.text.style.RelativeSizeSpan(.57f), "$ml ml".length, length, 0)
                }
                val granted = HealthDataService.getStore(applicationContext).getGrantedPermissions(PERMISSIONS)
                allow.visibility = if (granted.containsAll(PERMISSIONS)) View.GONE else View.VISIBLE
            }
            catch (e: Exception) { total.text = "—"; allow.visibility = View.VISIBLE }
        }
    }
}
