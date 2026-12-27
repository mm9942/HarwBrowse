package dev.harwbrowse.adapter

import uniffi.harw_app_adapter.LocalPreview
import uniffi.harw_app_adapter.Outcome
import uniffi.harw_app_adapter.SlotValue
import uniffi.harw_app_adapter.Surface
import uniffi.harw_app_adapter.openLocalPreview

// Optional source set only. The owning app verifies ABI and SDK provenance before loading.
// Synthetic fixture exclusively. No website input or provider operation.
internal class BrowserPreview private constructor(private val client:LocalPreview) : AutoCloseable {
    private var active = true
    private var started = false
    private val operation=1uL

    companion object {
        const val exactText="HarwBrowse preview"
        private const val document=7uL
        private const val revision=1uL
        fun open(approved:Boolean):BrowserPreview? {
            if (!approved) return null
            return openLocalPreview(1u.toUShort(),Surface.BROWSER,document,revision,true)?.let(::BrowserPreview)
        }
    }

    @Synchronized fun start():Outcome {
        check(active && !started)
        started=true
        return client.start(operation,document,revision,listOf(SlotValue(1uL,exactText)))
    }
    suspend fun observe():Outcome {
        synchronized(this) { check(active && started) }
        val result=client.observe(operation)
        synchronized(this) { check(active) }
        return result
    }
    @Synchronized fun review(displayed:String):Outcome {
        check(active && started && displayed==exactText)
        return client.review(operation,document,revision)
    }
    @Synchronized fun cancel():Outcome {
        check(active && started)
        return client.cancel(operation)
    }
    @Synchronized override fun close() {
        if (!active) return
        active=false
        try { client.revoke() } finally { client.close() }
    }
}
