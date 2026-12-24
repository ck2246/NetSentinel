package com.kai.netsentinel

import android.app.Application
import com.kai.netsentinel.core.SentinelRuntime

class SentinelApp : Application() {
    lateinit var runtime: SentinelRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = SentinelRuntime(this)
    }
}
