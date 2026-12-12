package com.danyal.app

import mobileapi.Mobileapi
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Мост к Go-ядру warpscout (mobileapi). Скан идёт UDP-handshake'ами,
 * без поднятия туннеля на каждый адрес.
 */
object Warpscout {

    data class Ep(
        val host: String,
        val port: Int,
        val pingMs: Double,
        val tunnelPingMs: Double,
        val node: String?,
        val nodeLocation: String?,
        val region: String?
    )

    /** Запасной вшитый аккаунт: используется, только если регистрация не прошла. */
    const val FALLBACK_ACCOUNT_JSON = """{"id":"danyal","token":"danyal","private_key":"0BadGf7fgKBjN9fBiWjC6+7Q6E3ASmnXHHqX5E70t3s=","peer_public_key":"bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=","ipv4":"172.16.0.2"}"""

    var lastError: String? = null

    fun scan(
        accountJson: String,
        jc: Int,
        jmin: Int,
        jmax: Int,
        i1: String,
        timeoutSec: Int = 2,
        jobs: Int = 48,
        deadlineMs: Long = 40000,
        onProgress: ((phase: String, done: Int, total: Int) -> Unit)? = null
    ): List<Ep> {
        var seen = 0
        val found = Collections.synchronizedList(mutableListOf<Ep>())
        val done = CountDownLatch(1)

        val payload = JSONObject()
            .put("protocol", "awg")
            .put("port", 2408)
            .put("timeoutSec", timeoutSec)
            .put("jobs", jobs)
            .put("samplePerSubnet", 2)
            .put("full", false)
            .put("tunnelPingCount", 5)
            .put("awgJunkCount", jc)
            .put("awgJunkMin", jmin)
            .put("awgJunkMax", jmax)
            .put("awgAutoI1", true)
            .put("mtu", 1280)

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
        val list = found.distinctBy { it.host }
            .sortedBy { if (it.tunnelPingMs > 0) it.tunnelPingMs else it.pingMs }
        android.util.Log.d("Warpscout", "scan done: working=${list.size} err=${lastError ?: "-"}")
        return list
    }

    /** warpscout register: получает у Cloudflare персональный WARP-аккаунт. */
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
                region = e.optString("region").takeIf { it.isNotBlank() }
            )
        )
    }
}