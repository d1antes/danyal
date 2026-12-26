package com.danyal.app

import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Обновления без магазина: метаданные лежат в репозитории (raw.githubusercontent,
 * не API — API отдаёт 403 по лимиту на IP), APK — в Releases.
 * Установка через PackageInstaller: систему подтвердить придётся один раз.
 */
object Update {

    const val URL = "https://raw.githubusercontent.com/d1antes/danyal/main/dist/update.json"

    data class Info(
        val code: Int,
        val name: String,
        val apk: String,
        val sha256: String,
        val notes: String
    )

    fun currentCode(activity: Activity): Int = try {
        val pi = activity.packageManager.getPackageInfo(activity.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
    } catch (e: Exception) {
        0
    }

    /** Возвращает данные о новой версии или null, если обновляться некуда. */
    fun check(client: OkHttpClient, activity: Activity): Info? {
        val request = Request.Builder().url(URL).header("Cache-Control", "no-cache").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val text = response.body?.string().orEmpty()
            if (text.isBlank()) return null
            val json = JSONObject(text)
            val code = json.optInt("versionCode", 0)
            if (code <= currentCode(activity)) return null

            // В update.json есть карта "apks" по ABI: берём APK под свою архитектуру.
            // Если карта есть, но нашей ABI в ней нет — обновление не предлагаем,
            // иначе 32-битная приставка скачает arm64 и установка упадёт.
            val apk: String
            val sha: String
            if (json.optJSONObject("apks") != null) {
                val entry = pickAbi(json) ?: return null
                apk = entry.optString("url")
                sha = entry.optString("sha256").ifBlank { json.optString("sha256") }.lowercase()
            } else {
                apk = json.optString("url")
                sha = json.optString("sha256").lowercase()
            }
            if (apk.isBlank()) return null
            android.util.Log.d("Update", "abi=" + Build.SUPPORTED_ABIS.joinToString(",") + " code=$code apk=$apk")
            return Info(
                code = code,
                name = json.optString("versionName", code.toString()),
                apk = apk,
                sha256 = sha,
                notes = json.optString("notes")
            )
        }
    }

    /** Ищет в "apks" запись под одну из поддерживаемых устройством ABI. */
    private fun pickAbi(json: JSONObject): JSONObject? {
        val map = json.optJSONObject("apks") ?: return null
        for (abi in Build.SUPPORTED_ABIS) {
            val key = when {
                abi == "armeabi" || abi == "armeabi-v7a" || abi == "armv7l" -> "armeabi-v7a"
                else -> abi
            }
            val entry = map.optJSONObject(key) ?: continue
            if (entry.optString("url").isNotBlank()) return entry
        }
        return null
    }

    /** Скачивает APK и проверяет sha256. Возвращает файл или null. */
    fun download(
        client: OkHttpClient,
        info: Info,
        dst: File,
        onProgress: (Int) -> Unit
    ): File? {
        runCatching { if (dst.exists()) dst.delete() }
        val request = Request.Builder().url(info.apk).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            val total = body.contentLength()
            var read = 0L
            body.byteStream().use { input ->
                dst.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        read += n
                        if (total > 0) onProgress(((read * 100) / total).toInt())
                    }
                }
            }
        }
        if (info.sha256.isNotBlank() && sha256(dst) != info.sha256) {
            runCatching { dst.delete() }
            return null
        }
        return dst
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Ставит APK через сессию PackageInstaller (система покажет «Обновить»). */
    fun install(activity: Activity, file: File): Boolean {
        return try {
            val pm = activity.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !pm.canRequestPackageInstalls()) {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.packageName)
                    )
                )
                return false
            }
            android.util.Log.d("Update", "canRequest=" + pm.canRequestPackageInstalls() + " size=" + file.length())
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            val sessionId = pm.packageInstaller.createSession(params)
            val session = pm.packageInstaller.openSession(sessionId)
            session.openWrite("danyal.apk", 0, file.length()).use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
                session.fsync(out)
            }
            val pending = PendingIntent.getActivity(
                activity,
                sessionId,
                Intent(activity, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            session.commit(pending.intentSender)
            android.util.Log.d("Update", "commit sent, session=" + sessionId)
            session.close()
            true
        } catch (e: Exception) {
            android.util.Log.d("Update", "install failed: " + e.message)
            false
        }
    }
}