package com.danyal.app

import android.app.Application

/** Ловит необработанные исключения (в т.ч. вне onCreate) и сохраняет стек для показа на экране. */
class DanyalApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { Crash.save(this, Crash.format(e)) }
            prev?.uncaughtException(t, e)
        }
    }
}
