package com.danyal.app

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Date

/**
 * Самодиагностика для устройств без adb (ТВ-приставки): сохраняет стек падения
 * в SharedPreferences и в crash.txt, чтобы показать его на экране при следующем запуске.
 */
object Crash {
    private const val PREFS = "danyal"
    private const val KEY = "last_crash"
    private const val FILE = "crash.txt"

    fun format(t: Throwable): String {
        val sw = StringWriter()
        PrintWriter(sw).use { t.printStackTrace(it) }
        return buildString {
            appendLine("time=" + Date())
            appendLine("device=" + Build.MANUFACTURER + " " + Build.MODEL + " sdk=" + Build.VERSION.SDK_INT)
            appendLine("abis=" + Build.SUPPORTED_ABIS.joinToString(","))
            appendLine("thread=" + Thread.currentThread().name)
            append(sw)
        }
    }

    fun save(context: Context, text: String) {
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, text).commit()
        }
        val dirs = listOfNotNull(context.filesDir, runCatching { context.getExternalFilesDir(null) }.getOrNull())
        for (dir in dirs) runCatching { File(dir, FILE).writeText(text) }
    }

    fun last(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)?.takeIf { it.isNotBlank() }

    fun clear(context: Context) {
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).commit() }
    }
}
