package dev.harwbrowse

import android.webkit.ServiceWorkerController

// One per Activity startup, on the main thread, before constructing any Tab.
// No URLs, deferred loads, or alternate network clients are retained here.
internal class WorkerStartup {
    enum class Status(val message: String) {
        PENDING("Worker-Schutz noch nicht eingerichtet"),
        INSTALLED("Worker-Schutz eingerichtet"),
        UNSUPPORTED("WebView oder Worker-Schutz nicht unterstützt"),
        PROVIDER_FAILED("WebView-Dienst nicht verfügbar"),
        CLIENT_FAILED("Worker-Schutz konnte nicht eingerichtet werden")
    }

    var status = Status.PENDING
        private set
    private var retried = false
    val canRetry: Boolean get() = !retried &&
        (status == Status.PROVIDER_FAILED || status == Status.CLIENT_FAILED)

    fun start(): Status {
        if (status == Status.PENDING) status = install()
        return status
    }

    // Explicit action only while still on the startup failure screen.
    // Never enable network loads on a previously constructed offline WebView.
    fun retry(): Status {
        if (canRetry) {
            retried = true
            status = install()
        }
        return status
    }

    private fun install(): Status {
        val controller = try {
            ServiceWorkerController.getInstance()
        } catch (_: UnsupportedOperationException) {
            return Status.UNSUPPORTED
        } catch (_: RuntimeException) {
            return Status.PROVIDER_FAILED
        }
        return try {
            controller.setServiceWorkerClient(WorkerGate)
            Status.INSTALLED
        } catch (_: UnsupportedOperationException) {
            Status.UNSUPPORTED
        } catch (_: RuntimeException) {
            Status.CLIENT_FAILED
        }
    }
}
