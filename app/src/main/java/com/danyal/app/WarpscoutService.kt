package com.danyal.app

import android.app.Service
import android.content.Intent
import android.os.IBinder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Скан warpscout живёт в отдельном процессе (:ws), потому что второй Go-рантайм
 * (libgojni) в главном процессе конфликтует с Go-рантаймом amneziawg (libam-go)
 * и роняет приложение по SIGSEGV.
 */
class WarpscoutService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val op = intent?.getStringExtra("op") ?: "scan"
        val jc = intent?.getIntExtra("jc", 6) ?: 6
        val jmin = intent?.getIntExtra("jmin", 10) ?: 10
        val jmax = intent?.getIntExtra("jmax", 50) ?: 50
        val i1 = intent?.getStringExtra("i1") ?: ""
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

                val account = intent?.getStringExtra("account") ?: Warpscout.FALLBACK_ACCOUNT_JSON
                val list = runCatching {
                    Warpscout.scan(account, jc, jmin, jmax, i1) { phase, done, total ->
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
                            .put("node", e.node ?: "")
                            .put("nodeLocation", e.nodeLocation ?: "")
                            .put("region", e.region ?: "")
                    )
                }
                if (out != null) File(out).writeText(arr.toString())
                android.util.Log.d("Warpscout", "service done: " + list.size)
            } finally {
                progressFile?.let { runCatching { it.delete() } }
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }
}