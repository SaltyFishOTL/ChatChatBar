package com.example.chatbar.domain.image

import android.util.Log
import com.example.chatbar.DebugConfig

internal inline fun <T> studioPerf(metric: String, block: () -> T): T {
    if (!DebugConfig.SHOW_DEBUG_UI || System.getProperty("java.vm.name") != "Dalvik") return block()
    val started = System.nanoTime()
    try {
        return block()
    } finally {
        Log.d("StudioPerf", "$metric=${(System.nanoTime() - started) / 1_000_000}")
    }
}
