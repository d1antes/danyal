package com.danyal.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Обёртка warpscout живёт в отдельном процессе (:ws), чтобы Go-рантайм
 * (libgojni) не делил адресное пространство с Go-рантаймом amneziawg (libam-go)
 * и не ронял приложение по SIGSEGV.
 *
 * Сервис foreground + WakeLock: скан идёт до трёх минут, и без этого Android
 * убивает процесс при сворачивании.
 */
class WarpscoutService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun goForeground() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel("scan", "Поиск сервера", NotificationManager.IMPORTANCE_LOW)
                ch.setShowBadge(false)
                nm?.createNotificationChannel(ch)
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, "scan")
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val n = builder
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("DANYAL")
                .setContentText("Ищу сервер…")
                .setOngoing(true)
                .build()
            startForeground(101, n)
        }
    }

    private fun lockCpu() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "danyal:scan")?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 1000L)
            }
        }
    }

    /**
     * Число параллельных воркеров скана. 96 рукопожатий разом кладут 4-ядерный
     * TV-стик (Cortex-A35) в полку по CPU и памяти, поэтому на слабых боксах
     * режем до 32 — на результат скана не влияет, только на пиковую нагрузку.
     */
    private fun scanJobs(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return if (cores <= 4) 32 else 96
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        lockCpu()

        val op = intent?.getStringExtra("op") ?: "scan"
        val out = intent?.getStringExtra("out")
        val progressFile = out?.let { File(File(it).parentFile, "ws_progress.txt") }
        progressFile?.let { if (it.exists()) it.delete() }

        Thread {
            try {
                var lastWrite = 0L
                if (op == "register") {
                    val account = Warpscout.register()
                    if (out != null) File(out).writeText(account ?: "")
                    android.util.Log.d("Warpscout", "register result bytes=" + (account?.length ?: 0))
                    return@Thread
                }

                val cfg = Warpscout.Cfg(
                    port = intent?.getIntExtra("port", 0) ?: 0,
                    jc = intent?.getIntExtra("jc", 6) ?: 6,
                    jmin = intent?.getIntExtra("jmin", 10) ?: 10,
                    jmax = intent?.getIntExtra("jmax", 50) ?: 50,
                    i1 = intent?.getStringExtra("i1")?.takeIf { it.isNotBlank() },
                    autoI1 = intent?.getBooleanExtra("autoI1", true) ?: true,
                    samplePerSubnet = intent?.getIntExtra("sample", 5) ?: 5,
                    full = intent?.getBooleanExtra("full", false) ?: false,
                    jobs = intent?.getIntExtra("jobs", scanJobs()) ?: scanJobs(),
                    timeoutSec = intent?.getIntExtra("timeout", 2) ?: 2,
                    tunPing = intent?.getBooleanExtra("tunPing", true) ?: true
                )
                val deadlineMs = (intent?.getIntExtra("deadline", 45) ?: 45) * 1000L

                val account = intent?.getStringExtra("account") ?: Warpscout.FALLBACK_ACCOUNT_JSON
                val list = runCatching {
                    Warpscout.scan(account, cfg, deadlineMs = deadlineMs) { phase, done, total ->
                        val now = System.currentTimeMillis()
                        if (now - lastWrite > 140 || (total > 0 && done >= total)) {
                            lastWrite = now
                            android.util.Log.d("Warpscout", "progress $phase $done/$total")
                            runCatching { progressFile?.writeText("$phase|$done|$total") }
                        }
                    }
                }.getOrElse {
                    android.util.Log.d("Warpscout", "scan failed: " + it)
                    emptyList()
                }
                val arr = JSONArray()
                for (e in list) {
                    arr.put(
                        JSONObject()
                            .put("host", e.host)
                            .put("port", e.port)
                            .put("ping", e.pingMs)
                            .put("tunnelPing", e.tunnelPingMs)
                            .put("loss", e.lossPct)
                            .put("speed", e.speedMbps)
                            .put("torn", e.torn)
                            .put("node", e.node ?: "")
                            .put("nodeLocation", e.nodeLocation ?: "")
                            .put("region", e.region ?: "")
                    )
                }
                if (out != null) File(out).writeText(JSONObject().put("error", Warpscout.lastError ?: "").put("items", arr).toString())
                android.util.Log.d("Warpscout", "service done: " + list.size)
            } finally {
                progressFile?.let { runCatching { it.delete() } }
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock?.release()
                }
                wakeLock = null
                runCatching { stopForeground(true) }
                runCatching {
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }
}