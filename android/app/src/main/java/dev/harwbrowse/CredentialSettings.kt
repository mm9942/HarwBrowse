package dev.harwbrowse

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.webkit.WebViewFeature

/** Browser is a consumer, never a CredentialProviderService. These are
 * public system settings entry points without URL, account or package data. */
internal fun openCredentialSettings(tryOpen:(String)->Boolean):Boolean =
    listOf(Settings.ACTION_SYNC_SETTINGS,Settings.ACTION_SETTINGS).any(tryOpen)

internal fun openAndroidCredentialSettings(context:Context):Boolean =
    openCredentialSettings { action ->
        runCatching {
            val intent=Intent(action)
            // Do not hand login/provider navigation to an arbitrary app with a
            // matching intent filter. Explicitly resolve a system handler.
            val info=context.packageManager.resolveActivity(intent,
                PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY)?.activityInfo
                ?:return@runCatching false
            val flags=info.applicationInfo?.flags ?:return@runCatching false
            if(flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)==0)
                return@runCatching false
            intent.component=ComponentName(info.packageName,info.name)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

internal enum class AutofillAvailability { Unavailable, NeedsProvider, Enabled, Unknown }
internal enum class PasskeyAvailability { Unavailable, BrowserApiAvailable, Unknown }
internal data class NativeCredentialAvailability(val autofill:AutofillAvailability,val passkeys:PasskeyAvailability)

internal fun nativeCredentialAvailability(context:Context):NativeCredentialAvailability {
    val autofill=runCatching {
        val manager=context.getSystemService(AutofillManager::class.java)
        when {
            manager==null || !manager.isAutofillSupported -> AutofillAvailability.Unavailable
            manager.isEnabled -> AutofillAvailability.Enabled
            else -> AutofillAvailability.NeedsProvider
        }
    }.getOrDefault(AutofillAvailability.Unknown)
    val passkeys=runCatching {
        if(Build.VERSION.SDK_INT>=34 && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION))
            PasskeyAvailability.BrowserApiAvailable else PasskeyAvailability.Unavailable
    }.getOrDefault(PasskeyAvailability.Unknown)
    return NativeCredentialAvailability(autofill,passkeys)
}

internal data class CredentialPreferences(val autofill:Boolean=true,val passkeys:Boolean=true) {
    fun allows(kind:SiteCredential)=when(kind){
        SiteCredential.AUTOFILL->autofill
        SiteCredential.PASSKEY->passkeys
    }
    companion object {
        const val AUTOFILL="native-autofill-enabled"
        const val PASSKEYS="native-passkeys-enabled"
        fun read(context:Context):CredentialPreferences {
            val prefs=context.getSharedPreferences("browser-options",Context.MODE_PRIVATE)
            return CredentialPreferences(prefs.getBoolean(AUTOFILL,true),prefs.getBoolean(PASSKEYS,true))
        }
        fun set(context:Context,kind:SiteCredential,enabled:Boolean) {
            context.getSharedPreferences("browser-options",Context.MODE_PRIVATE).edit()
                .putBoolean(if(kind==SiteCredential.AUTOFILL)AUTOFILL else PASSKEYS,enabled).apply()
        }
    }
}

@Composable
internal fun CredentialSettingsPane(changed:()->Unit,open:()->Unit) {
    val context=LocalContext.current
    var availability by remember(context){mutableStateOf(nativeCredentialAvailability(context))}
    val lifecycle=(context as? ComponentActivity)?.lifecycle
    DisposableEffect(lifecycle,context) {
        val observer=LifecycleEventObserver { _,event ->
            if(event==Lifecycle.Event.ON_RESUME) availability=nativeCredentialAvailability(context)
        }
        lifecycle?.addObserver(observer)
        onDispose {lifecycle?.removeObserver(observer)}
    }
    Text("Passwortmanager",style=MaterialTheme.typography.titleLarge)
    Text("Android verwaltet Proton Pass, Google Passwortmanager und andere installierte Anbieter.")
    MenuRow("settings","Android-Passwortmanager öffnen",action=open)
    Text("Wähle dort den Anbieter unter „Passwörter, Passkeys und Autofill“. Die genaue Android-Menübezeichnung kann abweichen.",
        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    var choices by remember(context){mutableStateOf(CredentialPreferences.read(context))}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("Passwort-Autofill",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        Switch(choices.autofill,{CredentialPreferences.set(context,SiteCredential.AUTOFILL,it);choices=CredentialPreferences.read(context);changed()})
    }
    Text(when(availability.autofill) {
        AutofillAvailability.Enabled->"Android-Ausfülldienst aktiv"
        AutofillAvailability.NeedsProvider->"Kein Ausfülldienst aktiv"
        AutofillAvailability.Unavailable->"Android-Autofill nicht verfügbar"
        AutofillAvailability.Unknown->"Status des Android-Ausfülldienstes nicht geprüft"
    })
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("Passkeys",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        Switch(choices.passkeys,{CredentialPreferences.set(context,SiteCredential.PASSKEY,it);choices=CredentialPreferences.read(context);changed()})
    }
    Text(when(availability.passkeys) {
        PasskeyAvailability.BrowserApiAvailable->"WebAuthn-Browser-Schnittstelle verfügbar"
        PasskeyAvailability.Unavailable->"WebAuthn-Browser-Schnittstelle nicht verfügbar"
        PasskeyAvailability.Unknown->"WebAuthn-Schnittstelle nicht geprüft"
    })
    Text("Kompatibilität entscheidet der Passwortmanager. Eine verfügbare Schnittstelle bestätigt noch keine Browser- oder Anbieterfreigabe.",
        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    MenuRow("refresh","Status erneut prüfen") {availability=nativeCredentialAvailability(context)}
    Text("Auf normalen HTTPS-Seiten sind beide Funktionen standardmäßig aktiv. Android entscheidet über jede Anmeldung. Anmeldedaten werden nicht an Übersetzung oder Chat weitergegeben. Im privaten Profil bleiben beide Funktionen gesperrt.",
        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
