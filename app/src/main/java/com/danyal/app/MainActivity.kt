package com.danyal.app

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {

    companion object {
        private const val REQ_VPN = 1
        private const val REQ_NOTIF = 2
        private const val PROBE_TIMEOUT_MS = 4000
        private val YOUTUBE_SITES = listOf("www.youtube.com", "youtube.com")
        private val WHATSAPP_SITES = listOf("web.whatsapp.com", "www.whatsapp.com")
        private val RU_COLOS = setOf("DME", "LED", "SVO", "KZN", "AER")
    }

    private data class Candidate(
        val endpoint: String,
        val port: Int,
        val junk: Warp.Junk,
        val colo: String?,
        val yt: Int,
        val wa: Int,
        val ms: Long
    ) {
        val works: Boolean get() = yt > 0 && wa > 0
        val foreign: Boolean get() = colo != null && colo !in RU_COLOS
        val label: String get() = if (colo != null) "$endpoint:$port ($colo)" else "$endpoint:$port"
        val cache: String
            get() = "$endpoint|$port|${junk.jc}|${junk.min}|${junk.max}|${if (junk.i1 != null) 1 else 0}|${colo ?: "-"}"
    }

    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var orbLabel: TextView
    private lateinit var orb: OrbView
    private lateinit var prefs: SharedPreferences

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var busy = false
    private var connectJob: Job? = null
    private var healthJob: Job? = null
    private var pendingAction = 0

    private val client by lazy {
        OkHttpClient.Builder()
            .dns(Doh)
            .connectTimeout(PROBE_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(PROBE_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .build()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("danyal", MODE_PRIVATE)
        Warp.loadPrefs(this)
        status = findViewById(R.id.tvStatus)
        log = findViewById(R.id.tvLog)
        orbLabel = findViewById(R.id.orbLabel)
        orb = findViewById(R.id.orb)
        fitLayout()

        findViewById<View>(R.id.orbWrap).setOnClickListener { ensure(1) }
        findViewById<View>(R.id.orbWrap).setOnLongClickListener {
            ensure(2)
            true
        }
        findViewById<TextView>(R.id.btnRescan).setOnClickListener { repair() }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener {
            startActivity(android.content.Intent(this, SettingsActivity::class.java))
        }

        animateIn()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), REQ_NOTIF)
        }
    }

    /** Подгоняет орб и второстепенные подписи под высоту/ширину экрана. */
    private fun fitLayout() {
        val dm = resources.displayMetrics
        val wDp = dm.widthPixels / dm.density
        val hDp = dm.heightPixels / dm.density
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val side = if (landscape) {
            minOf(hDp - 120f, wDp * 0.45f, 300f).coerceAtLeast(120f)
        } else {
            minOf(wDp - 56f, hDp - 330f, 300f).coerceAtLeast(150f)
        }
        val px = (side * dm.density).toInt()
        val wrap = findViewById<android.view.View>(R.id.orbWrap)
        val lp = wrap.layoutParams
        if (lp.width != px || lp.height != px) {
            lp.width = px
            lp.height = px
            wrap.layoutParams = lp
        }
        findViewById<android.view.View>(R.id.tvHint).visibility =
            if (!landscape && hDp < 620f) android.view.View.GONE else android.view.View.VISIBLE
        status.minHeight = if (landscape || hDp < 620f) 0 else (58 * dm.density).toInt()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        fitLayout()
    }

    private fun animateIn() {
        val content = findViewById<View>(R.id.mainContent)
        val splash = findViewById<View>(R.id.splashOverlay)
        val mark = findViewById<SplashMarkView>(R.id.splashMark)

        content.alpha = 0f
        content.translationY = 12f * resources.displayMetrics.density

        // страховка: если анимация прервалась, оверлей не должен съедать тапы
        content.postDelayed({
            splash.visibility = View.GONE
            splash.isClickable = false
        }, 3400)

        mark.onDone = {
            splash.animate().alpha(0f).setDuration(320).withEndAction {
                splash.visibility = View.GONE
            }.start()
        }
        mark.play()

        content.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(980)
            .setDuration(620)
            .start()

        orb.alpha = 0f
        orb.scaleX = 0.96f
        orb.scaleY = 0.96f
        orb.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(1040).setDuration(620).start()
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private fun ensure(action: Int) {
        val running = connectJob?.isActive == true
        if (running || Warp.isUp() || busy) {
            connectJob?.cancel()
            connectJob = null
            healthJob?.cancel()
            healthJob = null
            Warp.disconnect()
            busy = false
            ui(OrbView.State.IDLE, "CONNECT")
            setStatus("Выключено")
            return
        }
        val intent = VpnService.prepare(this)
        if (intent != null) {
            pendingAction = action
            startActivityForResult(intent, REQ_VPN)
        } else {
            start(action)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN) {
            if (VpnService.prepare(this) == null) start(pendingAction) else setStatus("Без разрешения на VPN не включить")
            pendingAction = 0
        }
    }

    private fun repair() {
        connectJob?.cancel()
        connectJob = null
        healthJob?.cancel()
        healthJob = null
        Warp.disconnect()
        busy = false
        prefs.edit().remove("warp_best_wifi").remove("warp_best_cell").remove("warp_best_any").apply()
        ui(OrbView.State.BUSY, "ПОЧИНКА")
        start(2)
    }

    private fun scheduleHealthCheck() {
        healthJob?.cancel()
        healthJob = scope.launch {
            delay(60_000)
            if (!Warp.isUp() || busy) return@launch
            var alive = probeUrl("https://www.youtube.com")
            if (!alive) {
                delay(2_500)
                alive = probeUrl("https://www.youtube.com")
            }
            android.util.Log.d("Health", "one-shot check alive=" + alive)
            if (alive) return@launch
            appendLog("сервер не отвечает через минуту, переподбираю")
            ui(OrbView.State.BUSY, "ПОЧИНКА")
            setStatus("Сервер не отвечает, ищу новый…")
            repair()
        }
    }

    private fun start(action: Int) {
        if (busy) return
        Warp.loadPrefs(this)
        busy = true
        ui(OrbView.State.BUSY, if (action == 1) "ПОДКЛЮЧАЮ" else "СКАНИРУЮ")
        connectJob = scope.launch {
            try {
                if (action == 2) {
                    prefs.edit().remove("warp_best_wifi").remove("warp_best_cell").remove("warp_best_any").apply()
                    appendLog("— полный пересканинг —")
                }
                if (prefs.getString("warp_account", null).isNullOrBlank()) {
                    setStatus("Готовлю профиль…")
                    val fresh = registerViaService()
                    if (fresh != null) {
                        prefs.edit().putString("warp_account", fresh).apply()
                        Warp.loadPrefs(this@MainActivity)
                        appendLog("профиль WARP получен у Cloudflare")
                    } else {
                        appendLog("регистрация не удалась, запасной профиль")
                    }
                }
                Warp.excluded = excludedApps()
                appendLog("напрямую пойдут ${Warp.excluded.size} прил.")
                setStatus(if (action == 1) "Проверяю сохранённый сервер…" else "Сканирую адреса…")
                if (action == 1) {
                    val fixed = if (Warp.fixedEndpoint.isNotBlank())
                        Candidate(Warp.fixedEndpoint, if (Warp.fixedPort > 0) Warp.fixedPort else 2408,
                            Warp.junkProfiles().first(), null, 1, 1, 0)
                    else null
                    val cached = fixed ?: cached()
                    if (cached != null && Warp.connect(application, cached.endpoint, cached.port, cached.junk)) {
                        scheduleHealthCheck()
                        ui(OrbView.State.SUCCESS, "ВКЛЮЧЕНО")
                        setStatus("Подключено: ${cached.label}")
                        appendLog("мгновенно из кэша: ${cached.label}")
                        if (quickCheck()) {
                            setStatus("Готово. WARP через ${cached.label}.\nYouTube и WhatsApp открываются.")
                            return@launch
                        }
                        appendLog("кэш не отвечает, пересканирую")
                        Warp.disconnect()
                    }
                }
                val result = warpScan(full = true)
                if (result != null) {
                    scheduleHealthCheck()
                    ui(OrbView.State.SUCCESS, "ВКЛЮЧЕНО")
                    setStatus("Готово. WARP через $result.\nYouTube и WhatsApp открываются.")
                } else {
                    ui(OrbView.State.ERROR, "ПОДКЛЮЧИТЬСЯ")
                    showWhitelist()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                android.util.Log.d("Danyal", "connect cancelled")
            } catch (e: Exception) {
                ui(OrbView.State.ERROR, "ПОДКЛЮЧИТЬСЯ")
                setStatus("Ошибка: ${e.message}")
            } finally {
                busy = false
                connectJob = null
            }
        }
    }

    private suspend fun quickCheck(): Boolean {
        val yt = probe(YOUTUBE_SITES.map { "https://$it" }).count { it }
        val wa = probe(WHATSAPP_SITES.map { "https://$it" }).count { it }
        return yt > 0 && wa > 0
    }

    private fun netKey(): String = try {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) "wifi" else "cell"
    } catch (e: Exception) {
        "any"
    }

    private fun cached(): Candidate? {
        val raw = listOf("warp_best_${netKey()}", "warp_best_wifi", "warp_best_cell", "warp_best_any")
            .firstNotNullOfOrNull { prefs.getString(it, null) } ?: return null
        val parts = raw.split("|")
        if (parts.size < 6) return null
        val junk = Warp.Junk(
            parts[2].toIntOrNull() ?: 6,
            parts[3].toIntOrNull() ?: 10,
            parts[4].toIntOrNull() ?: 50,
            if (parts[5] == "1") Warp.junkProfiles().first().i1 else null
        )
        val colo = parts.getOrNull(6)?.takeIf { it != "-" && it.isNotEmpty() }
        return Candidate(parts[0], parts[1].toIntOrNull() ?: 2408, junk, colo, 1, 1, 0)
    }

    private suspend fun warpScan(full: Boolean): String? = withContext(Dispatchers.IO) {
        if (!full) {
            val cached = cached()
            if (cached != null) {
                setStatus("Сохранённый сервер: ${cached.label}")
                if (Warp.connect(application, cached.endpoint, cached.port, cached.junk)) {
                    val yt = probe(YOUTUBE_SITES.map { "https://$it" }).count { it }
                    val wa = probe(WHATSAPP_SITES.map { "https://$it" }).count { it }
                    if (yt > 0 && wa > 0) {
                        appendLog("из кэша ${cached.label}: yt=$yt wa=$wa")
                        return@withContext cached.label
                    }
                    Warp.disconnect()
                }
                appendLog("кэш не сработал, полный подбор")
            }
        }

        var chosen: Candidate? = null
        var scanJunk = Warp.junkProfiles().first()

        setStatus("Поиск серверов (warpscout)…")
        if (Warp.isUp()) {
            Warp.disconnect()
            delay(900)
        }
        var ws: List<Warpscout.Ep> = emptyList()
        val profiles = Warp.junkProfiles().take(3)
        for ((idx, junk) in profiles.withIndex()) {
            if (idx > 0) setStatus("Подбор мусора ${idx + 1}/${profiles.size}…")
            ws = scanViaService(junk)
            if (ws.isNotEmpty()) {
                scanJunk = junk
                if (idx > 0) appendLog("мусор Jc=${junk.jc} ${junk.min}-${junk.max} подошёл")
                break
            }
            appendLog("Jc=${junk.jc}: 0 адресов")
        }
        if (ws.isEmpty()) {
            appendLog("warpscout пусто, повтор")
            delay(1200)
            ws = scanViaService(scanJunk)
        }
        appendLog("warpscout: найдено ${ws.size}" + (Warpscout.lastError?.let { " ($it)" } ?: ""))

        for (ep in ws.take(6)) {
            val c = Candidate(ep.host, ep.port, scanJunk, ep.region ?: ep.node, 1, 1, ep.tunnelPingMs.toLong())
            appendLog("ws ${ep.host}:${ep.port} ${ep.tunnelPingMs.toInt()}мс ${ep.nodeLocation ?: ep.node ?: "?"}")
            if (verify(c)) {
                chosen = c
                break
            }
        }

        if (chosen == null && ws.isEmpty()) {
            // warpscout не дал адресов (сеть/учётка) — старый перебор как страховка
            appendLog("warpscout пусто, перебор туннелем")
            var tunnelUp = false
            for (junk in Warp.junkProfiles()) {
                for (endpoint in Warp.ENDPOINTS.take(4)) {
                    for (port in Warp.PORTS.take(2)) {
                        val ok = if (!tunnelUp) {
                            Warp.connect(application, endpoint, port, junk).also { if (it) tunnelUp = true }
                        } else {
                            Warp.switchEndpoint(application, endpoint, port, junk).also { if (!it) tunnelUp = false }
                        }
                        if (!ok) continue
                        delay(150)
                        val c = Candidate(endpoint, port, junk, null, 1, 1, 0)
                        if (verify(c)) {
                            chosen = c
                            break
                        }
                    }
                    if (chosen != null) break
                }
                if (chosen != null) break
            }
        }

        val result = chosen ?: run {
            Warp.disconnect()
            return@withContext null
        }
        if (connectedCache != result.cache) {
            val ok = if (Warp.isUp()) {
                Warp.switchEndpoint(application, result.endpoint, result.port, result.junk)
            } else {
                Warp.connect(application, result.endpoint, result.port, result.junk)
            }
            if (!ok) return@withContext null
            delay(250)
        }
        prefs.edit().putString("warp_best_${netKey()}", result.cache).putString("warp_best_any", result.cache).apply()
        appendLog("включён ${result.label} Jc=${result.junk.jc}")
        result.label
    }

    private var connectedCache: String? = null

    private fun phaseText(phase: String): String = when (phase) {
        "awg-i1" -> "Проверяю обфускацию"
        "junk" -> "Подбираю мусор"
        "sni" -> "Подбираю SNI"
        "registration" -> "Регистрация"
        else -> if (phase.startsWith("Phase 1")) "Сканирую порты" else "Проверяю серверы"
    }

    /** Одноразовая регистрация WARP-аккаунта через warpscout register. */
    private suspend fun registerViaService(): String? = withContext(Dispatchers.IO) {
        val out = java.io.File(cacheDir, "ws_account.json")
        if (out.exists()) out.delete()
        startService(
            Intent(this@MainActivity, WarpscoutService::class.java)
                .putExtra("op", "register")
                .putExtra("out", out.absolutePath)
        )
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            if (out.exists() && out.length() > 2) break
            delay(250)
        }
        val raw = if (out.exists()) out.readText().trim() else ""
        android.util.Log.d("Warpscout", "account bytes=" + raw.length)
        if (raw.isBlank()) null else raw
    }

    private suspend fun scanViaService(junk: Warp.Junk): List<Warpscout.Ep> = withContext(Dispatchers.IO) {
        val out = java.io.File(cacheDir, "ws_scan.json")
        if (out.exists()) out.delete()
        val intent = Intent(this@MainActivity, WarpscoutService::class.java)
            .putExtra("jc", junk.jc)
            .putExtra("jmin", junk.min)
            .putExtra("jmax", junk.max)
            .putExtra("i1", junk.i1 ?: "")
            .putExtra("account", Warp.accountJson)
            .putExtra("op", "scan")
            .putExtra("out", out.absolutePath)
        startService(intent)
        val prog = java.io.File(cacheDir, "ws_progress.txt")
        if (prog.exists()) prog.delete()

        val deadline = System.currentTimeMillis() + 45_000
        while (System.currentTimeMillis() < deadline) {
            if (out.exists() && out.length() > 0) break
            if (prog.exists()) {
                val parts = runCatching { prog.readText().split("|") }.getOrNull()
                if (parts != null && parts.size == 3) {
                    val done = parts[1].toIntOrNull() ?: 0
                    val total = parts[2].toIntOrNull() ?: 0
                    if (total > 0) {
                        val label = phaseText(parts[0])
                        withContext(Dispatchers.Main) {
                            ui(OrbView.State.BUSY, "ПОДКЛЮЧАЮ", done.toFloat() / total)
                            setStatus("$label · $done/$total")
                        }
                    } else if (done > 0) {
                        withContext(Dispatchers.Main) {
                            ui(OrbView.State.BUSY, "ПОДКЛЮЧАЮ")
                            setStatus("Проверяю серверы · $done")
                        }
                    }
                }
            }
            delay(220)
        }
        val raw = if (out.exists()) out.readText() else ""
        android.util.Log.d("Warpscout", "service result bytes=" + raw.length)
        if (raw.isBlank()) return@withContext emptyList()
        val arr = org.json.JSONArray(raw)
        val list = mutableListOf<Warpscout.Ep>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(
                Warpscout.Ep(
                    o.getString("host"),
                    o.getInt("port"),
                    o.optDouble("ping", 0.0),
                    o.optDouble("tunnelPing", 0.0),
                    o.optString("node").takeIf { it.isNotBlank() },
                    o.optString("nodeLocation").takeIf { it.isNotBlank() },
                    o.optString("region").takeIf { it.isNotBlank() }
                )
            )
        }
        list
    }

    private suspend fun verify(c: Candidate): Boolean {
        val ok = if (!Warp.isUp()) {
            Warp.connect(application, c.endpoint, c.port, c.junk)
        } else {
            Warp.switchEndpoint(application, c.endpoint, c.port, c.junk)
        }
        if (!ok) return false
        delay(250)
        val yt = probe(YOUTUBE_SITES.map { "https://$it" }).count { it }
        val wa = probe(WHATSAPP_SITES.map { "https://$it" }).count { it }
        appendLog("проверка ${c.label}: yt=$yt wa=$wa")
        return if (yt > 0 && wa > 0) {
            connectedCache = c.cache
            true
        } else {
            Warp.disconnect()
            false
        }
    }

    private fun fetchColo(): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL("https://www.cloudflare.com/cdn-cgi/trace").openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.setRequestProperty("Connection", "close")
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            text.lineSequence().firstOrNull { it.startsWith("colo=") }?.removePrefix("colo=")?.trim()
        } catch (e: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun probe(sites: List<String>): List<Boolean> = withContext(Dispatchers.IO) {
        coroutineScope { sites.map { async { probeUrl(it) } }.awaitAll() }
    }

    private fun probeUrl(site: String): Boolean {
        val url = if (site.startsWith("http://") || site.startsWith("https://")) site else "https://$site"
        return try {
            val request = Request.Builder().url(url).header("Connection", "close").build()
            client.newCall(request).execute().use { response -> response.code in 200..399 }
        } catch (e: Exception) {
            false
        }
    }

    private var excludedCache: List<String>? = null

    private fun excludedApps(): List<String> {
        excludedCache?.let { return it }
        val manual = prefs.getStringSet("excluded_apps", null)
        val result = if (!manual.isNullOrEmpty()) manual.toList() else autoRuApps()
        excludedCache = result
        return result
    }

    private fun autoRuApps(): List<String> {
        val knownRu = setOf(
            "com.vkontakte.android", "com.wildberries.ru", "com.avito.android",
            "com.idamob.tinkoff.android", "ru.sberbankmobile", "ru.ozon.app.android",
            "ru.rostel", "ru.oneme.app", "ru.rutube.app", "ru.ok.android",
            "ru.mail.mailapp", "ru.yandex.zen", "com.alfabank.mobile.android",
            "ru.vtb24.mobilebanking.android", "ru.gazprombank.android.mobilebank.app",
            "com.sovcombank.mobile", "ru.raiffeisen.news", "ru.otpbank.mobile",
            "ru.yandex.searchplugin", "ru.yandex.music",
            "com.yandex.androidkeyboard", "ru.yandex.taxi", "ru.yandex.yandexmaps",
            "ru.dublgis.dgismobile", "ru.beru.android", "com.deliveryclub",
            "ru.samokat.app", "com.kupersamokat", "ru.lenta.app", "ru.lamoda",
            "ru.yula.app", "ru.mos.app"
        )
        return try {
            packageManager.getInstalledApplications(0)
                .map { it.packageName }
                .filter { it != packageName && (it.startsWith("ru.") || it in knownRu) }
                .distinct()
                .sorted()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun showWhitelist() {
        ui(OrbView.State.ERROR, "ПОДКЛЮЧИТЬСЯ")
        setStatus("Абиша, обход будет работать только дома на вайфай. (белые списки включены)")
        appendLog("WARP не дал доступа ни на одном адресе")
    }

    private fun ui(state: OrbView.State, label: String, progress: Float = 0f) {
        runOnUiThread {
            orb.setState(state, progress)
            orbLabel.text = label
        }
    }

    private fun setProgress(value: Float) {
        runOnUiThread { orb.setProgress(value) }
    }

    private fun setStatus(text: String) {
        runOnUiThread { status.text = text }
    }

    private fun appendLog(text: String) {
        runOnUiThread { log.append("$text\n") }
    }
}