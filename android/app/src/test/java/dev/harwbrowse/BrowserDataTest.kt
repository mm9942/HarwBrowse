package dev.harwbrowse

import android.content.Intent
import android.webkit.CookieManager
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class BrowserDataTest {
    @Test fun selectionIsUntrustedAndBounded() {
        fun request(value:CharSequence)=Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT,value)
        check(selection(request(android.text.SpannableString("Text")))=="Text")
        check(selection(request("x").setAction(Intent.ACTION_SEND))==null)
        check(selection(request("x").setType("text/html"))==null)
        for (bad in listOf("","a".repeat(4001),"a\u202eb","a\u0000b")) check(selection(request(bad))==null)
    }
    @Test fun cookiePolicyUsesPlatformReadback() {
        val data=WebData()
        val cookies=CookieManager.getInstance()
        val initial=cookies.acceptCookie()
        try {
            for (value in listOf(false,true)) {
                data.setPolicy(value)
                check(data.requested==value && data.permitted==cookies.acceptCookie())
            }
            if (!data.supported) {
                data.erase(Erase.Sites)
                check(data.pending==null && data.result=="Nicht unterstützt")
            }
        } finally { cookies.setAcceptCookie(initial) }
    }
    @Test fun noPathOrDraftMetadata() {
        val a="https://a.invalid"
        check(SavedItems.origins(listOf("Lokale Demo",a,"$a/x?q=y","https://x.onion",a))==listOf(a,a))
        check(!SavedItems.validTabs(List(9){a}))
        check(!SavedItems.validDraft(listOf("text","key")))
        check(!SavedItems.validDraft(listOf("空".repeat(6000))))
        check(SavedItems.validDraft(listOf("Entwurf")))
    }
}
