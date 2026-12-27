package dev.harwbrowse.account

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper

// No third-party callback activity or embedded WebView. Only a system-selected
// external browser with its own exported Custom Tabs service can receive the URI.
internal fun Activity.externalBrowser():ExternalCustomTab? {
    val service="android.support.customtabs.action.CustomTabsService"
    fun selected():String? {
        val probe=Intent(Intent.ACTION_VIEW,Uri.parse("https://example.invalid/"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val receiver=packageManager.resolveActivity(probe,PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo ?: return null
        val owner=receiver.packageName
        if(owner==packageName || owner=="android" || !receiver.exported || !receiver.enabled) return null
        val endpoint=packageManager.resolveService(Intent(service).setPackage(owner),0)
            ?.serviceInfo ?: return null
        return owner.takeIf { endpoint.enabled && endpoint.exported &&
            endpoint.packageName==owner && endpoint.applicationInfo.uid==receiver.applicationInfo.uid }
    }
    val pin=runCatching { selected() }.getOrNull() ?: return null
    return ExternalCustomTab { uri ->
        check(Looper.myLooper()==Looper.getMainLooper() && !isFinishing && !isDestroyed &&
            hasWindowFocus() && pin==selected())
        check(uri.scheme=="https" && uri.fragment==null &&
            ((uri.encodedAuthority=="auth.openai.com" && uri.encodedPath=="/api/accounts/authorize") ||
                uri.toString()=="https://chatgpt.com/settings/usage"))
        val intent=Intent(Intent.ACTION_VIEW,uri).addCategory(Intent.CATEGORY_BROWSABLE)
            .setPackage(pin).putExtras(Bundle().apply {
                putBinder("android.support.customtabs.extra.SESSION",null)
            })
        check(packageManager.resolveActivity(intent,PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName==pin)
        startActivity(intent)
    }
}
