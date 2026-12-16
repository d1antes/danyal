package com.danyal.app

import mobileapi.Mobileapi
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Обёртка над Go-ядром warpscout (mobileapi). Ядро само делает UDP-хендшейки,
 * а также фазы awg-i1 / junk / sni внутри одного скана.
 */
object Warpscout {

    data class Ep(
        val host: String,
        val port: Int,
        val pingMs: Double,
        val tunnelPingMs: Double,
        val node: String?,
        val nodeLocation: String?,
        val region: String?,
        val lossPct: Double = 0.0,
        val speedMbps: Double = 0.0,
        val torn: Boolean = false
    )

    /** Параметры скана: всё, что ядро реально принимает в payload. */
    data class Cfg(
        val port: Int = 0,
        val jc: Int = 6,
        val jmin: Int = 10,
        val jmax: Int = 50,
        val i1: String? = null,
        val autoI1: Boolean = true,
        val samplePerSubnet: Int = 5,
        val full: Boolean = false,
        val jobs: Int = 96,
        val timeoutSec: Int = 2,
        val tunPing: Boolean = true,
        val mtu: Int = 1280
    )

    /** Запасной аккаунт: используется, только если регистрация не прошла. */
    const val FALLBACK_ACCOUNT_JSON = """{"id":"danyal","token":"danyal","private_key":"0BadGf7fgKBjN9fBiWjC6+7Q6E3ASmnXHHqX5E70t3s=","peer_public_key":"bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=","ipv4":"172.16.0.2"}"""

    var lastError: String? = null

    fun scan(
        accountJson: String,
        cfg: Cfg,
        timeoutSec: Int = 2,
        jobs: Int = 96,
        deadlineMs: Long = 40000,
        onProgress: ((phase: String, done: Int, total: Int) -> Unit)? = null
    ): List<Ep> {
        var seen = 0
        lastError = null
        val found = Collections.synchronizedList(mutableListOf<Ep>())
        val done = CountDownLatch(1)

        val payload = JSONObject()
            .put("protocol", "awg")
            .put("timeoutSec", cfg.timeoutSec)
        if (cfg.port > 0) payload.put("port", cfg.port)
            .put("jobs", cfg.jobs)
            .put("samplePerSubnet", cfg.samplePerSubnet)
            .put("full", cfg.full)
            .put("tunnelPingCount", if (cfg.tunPing) 5 else 0)
            .put("awgJunkCount", cfg.jc)
            .put("awgJunkMin", cfg.jmin)
            .put("awgJunkMax", cfg.jmax)
            .put("awgAutoI1", cfg.autoI1)
            .put("mtu", cfg.mtu)

        if (!cfg.i1.isNullOrBlank()) {
            payload.put("awgI1", cfg.i1)
        }

        val request = JSONObject()
            .put("schemaVersion", 1)
            .put("operation", "scan")
            .put("accountJson", accountJson)
            .put("payload", payload)

        Mobileapi.start(request.toString()) { raw ->
            try {
                val event = JSONObject(raw)
                when (event.optString("type")) {
                    "progress" -> {
                        onProgress?.invoke(
                            event.optString("phase"),
                            event.optInt("completed", 0),
                            event.optInt("total", 0)
                        )
                    }
                    "endpoint" -> {
                        val e = event.optJSONObject("endpoint")
                        if (e != null) collect(e, found)
                        seen++
                        onProgress?.invoke("endpoint", seen, 0)
                    }
                    "completed" -> {
                        val results = event.optJSONObject("payload")?.optJSONArray("results")
                        if (results != null) {
                            for (i in 0 until results.length()) collect(results.getJSONObject(i), found)
                        }
                    }
                    "error" -> {
                        val msg = event.optJSONObject("error")?.optString("message") ?: "scan error"
                        throw IllegalStateException(msg)
                    }
                }
            } catch (t: Throwable) {
                lastError = t.message
            } finally {
                val t = runCatching { JSONObject(raw).optString("type") }.getOrNull()
                if (t == "completed" || t == "error") done.countDown()
            }
        }

        done.await(deadlineMs, TimeUnit.MILLISECONDS)
        runCatching { Mobileapi.cancel() }
        val list = found.distinctBy { it.host }
            .sortedWith(
                compareBy(
                    { if (it.lossPct > 0) it.lossPct else 100.0 },
                    { if (it.tunnelPingMs > 0) it.tunnelPingMs else it.pingMs }
                )
            )
        android.util.Log.d("Warpscout", "scan done: working=${list.size} err=${lastError ?: "-"}")
        return list
    }

    /** warpscout register: получаем у Cloudflare настоящий WARP-аккаунт. */
    fun register(timeoutSec: Int = 12, deadlineMs: Long = 60000): String? {
        var account: String? = null
        val done = CountDownLatch(1)

        val payload = JSONObject()
            .put("fresh", true)
            .put("timeoutSec", timeoutSec)
            .put("ipv6", false)

        val request = JSONObject()
            .put("schemaVersion", 1)
            .put("operation", "register")
            .put("payload", payload)

        Mobileapi.start(request.toString()) { raw ->
            try {
                val event = JSONObject(raw)
                when (event.optString("type")) {
                    "completed" -> {
                        val body = event.optJSONObject("payload")
                        val nested = body?.optString("rawJson").orEmpty()
                        account = if (nested.isNotBlank()) nested else body?.toString()
                    }
                    "error" -> {
                        lastError = event.optJSONObject("error")?.optString("message") ?: "register error"
                    }
                }
            } catch (t: Throwable) {
                lastError = t.message
            } finally {
                val t = runCatching { JSONObject(raw).optString("type") }.getOrNull()
                if (t == "completed" || t == "error") done.countDown()
            }
        }

        done.await(deadlineMs, TimeUnit.MILLISECONDS)
        android.util.Log.d("Warpscout", "register done: ok=${account != null} err=${lastError ?: "-"}")
        return account
    }

    fun cancel() {
        runCatching { Mobileapi.cancel() }
    }

    /** Ядро занято прошлой операцией: Go-скан не отменяется мгновенно. */
    fun isBusyError(): Boolean = lastError?.contains("operation_active", true) == true

    private fun collect(e: JSONObject, out: MutableList<Ep>) {
        if (!e.optBoolean("working", false)) return
        val ep = e.optString("endpoint")
        if (ep.isBlank()) return
        val host = ep.substringBeforeLast(':', ep)
        val port = ep.substringAfterLast(':', "2408").toIntOrNull() ?: 2408
        out.add(
            Ep(
                host = host,
                port = port,
                pingMs = e.optDouble("endpointPingMs", 0.0),
                tunnelPingMs = e.optDouble("tunnelPingMs", 0.0),
                node = e.optString("node").takeIf { it.isNotBlank() },
                nodeLocation = e.optString("nodeLocation").takeIf { it.isNotBlank() },
                region = e.optString("region").takeIf { it.isNotBlank() },
                lossPct = e.optDouble("lossPercent", 0.0),
                speedMbps = e.optDouble("speedMbps", 0.0),
                torn = e.optBoolean("torn", false)
            )
        )
    }
}