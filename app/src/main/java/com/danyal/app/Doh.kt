package com.danyal.app

import android.util.Log
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Резолв через DNS-over-HTTPS на 1.1.1.1 (по IP, без системного резолвера).
 * Нужен потому, что провайдер часто ломает или подменяет обычный DNS,
 * и тогда проверки «без обхода» врут: контроль не открывается, хотя сеть жива.
 */
object Doh : Dns {
    private const val TAG = "Doh"
    private const val ENDPOINT = "https://1.1.1.1/dns-query"

    private val cache = ConcurrentHashMap<String, List<InetAddress>>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    override fun lookup(hostname: String): List<InetAddress> {
        cache[hostname]?.let { return it }
        val resolved = dohLookup(hostname) ?: systemLookup(hostname)
        if (resolved.isNotEmpty()) cache[hostname] = resolved
        return resolved
    }

    private fun dohLookup(hostname: String): List<InetAddress>? {
        return try {
            val request = Request.Builder()
                .url("$ENDPOINT?name=$hostname&type=A")
                .header("accept", "application/dns-json")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.peekBody(65536).string()
                val answers = JSONObject(body).optJSONArray("Answer") ?: return null
                val ips = mutableListOf<InetAddress>()
                for (i in 0 until answers.length()) {
                    val answer = answers.optJSONObject(i) ?: continue
                    if (answer.optInt("type") != 1) continue
                    val data = answer.optString("data")
                    if (data.isNotEmpty()) {
                        InetAddress.getByName(data)?.let { ips.add(it) }
                    }
                }
                if (ips.isEmpty()) null else ips
            }
        } catch (e: Exception) {
            Log.w(TAG, "doh failed for $hostname: ${e.message}")
            null
        }
    }

    private fun systemLookup(hostname: String): List<InetAddress> = try {
        InetAddress.getAllByName(hostname).toList()
    } catch (e: Exception) {
        Log.w(TAG, "system lookup failed for $hostname: ${e.message}")
        emptyList()
    }
}