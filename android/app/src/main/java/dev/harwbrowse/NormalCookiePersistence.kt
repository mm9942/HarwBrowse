package dev.harwbrowse

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Normal profile only. Never read or duplicate a cookie value. WebView owns
 * expiry, HttpOnly, SameSite and storage. Private-profile retirement stays separate. */
internal object NormalCookiePersistence {
    private const val KEY="normal-site-cookies"
    private val worker=ThreadPoolExecutor(1,1,30L,TimeUnit.SECONDS,LinkedBlockingQueue()).apply {
        allowCoreThreadTimeOut(true)
    }
    private val queued=AtomicBoolean(false)
    private val dirty=AtomicBoolean(false)

    fun restorePolicy(context:Context) {
        val prefs=context.getSharedPreferences("browser-options",Context.MODE_PRIVATE)
        runCatching {CookieManager.getInstance().setAcceptCookie(prefs.getBoolean(KEY,true))}
    }
    fun savePolicy(context:Context,enabled:Boolean) {
        context.getSharedPreferences("browser-options",Context.MODE_PRIVATE).edit().putBoolean(KEY,enabled).apply()
    }

    /** Coalesce frequent page commits; blocking disk flush never runs on UI. A
     * request made during a flush must schedule another durability point. */
    fun request() {
        val cookies=runCatching{CookieManager.getInstance()}.getOrNull()?:return
        dirty.set(true)
        if(!queued.compareAndSet(false,true))return
        worker.execute {
            try {
                do {dirty.set(false);runCatching{cookies.flush()}} while(dirty.get())
            } finally {
                queued.set(false)
                if(dirty.get())Handler(Looper.getMainLooper()).post{request()}
            }
        }
    }

    /** An explicit normal-profile cookie deletion is durably flushed before
     * reporting completion. Rejected/failed flush is not claimed successful. */
    fun afterClear(cookies:CookieManager,done:(Boolean)->Unit) {
        worker.execute {
            val result=runCatching{cookies.flush()}.isSuccess
            Handler(Looper.getMainLooper()).post {done(result)}
        }
    }
}
