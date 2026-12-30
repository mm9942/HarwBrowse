package dev.harwbrowse.account

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper

// Match Harw Android's normal external ACTION_VIEW task. No Custom Tab
// session, embedded WebView, browser identity substitution or URI logging.
internal fun externalSignInIntent(uri: Uri, browserPackage: String): Intent {
    check(browserPackage.isNotBlank())
    check(uri.scheme == "https" && uri.fragment == null &&
        ((uri.encodedAuthority == "auth.openai.com" && uri.encodedPath == "/api/accounts/authorize") ||
            uri.toString() == "https://chatgpt.com/settings/usage"))
    return Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        .setPackage(browserPackage).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

internal fun Activity.externalBrowser(): ExternalSignInBrowser? {
    fun selected(): String? {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.invalid/"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val receiver = packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo ?: return null
        val owner = receiver.packageName
        return owner.takeIf { it != packageName && it != "android" && receiver.exported && receiver.enabled }
    }
    val pin = runCatching { selected() }.getOrNull() ?: return null
    return ExternalSignInBrowser { uri ->
        check(Looper.myLooper() == Looper.getMainLooper() && !isFinishing && !isDestroyed &&
            hasWindowFocus() && pin == selected())
        val intent = externalSignInIntent(uri, pin)
        check(packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == pin)
        startActivity(intent)
    }
}
