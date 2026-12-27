package dev.harwbrowse

import android.os.SystemClock
import android.os.Looper
import androidx.compose.material3.*
import androidx.compose.runtime.*

// Controller belongs to a single tab. Only an authenticated native owner can supply
// the matching independent classification, grant, local channel and consumer.
internal class LocalAccessController {
    private val gestures=AiGesture.Issuer()
    private var broker:AiDocumentAccess?=null
    private var recipient:((AiPage)->Unit)?=null
    var review by mutableStateOf<AiReview?>(null)
        private set

    fun offer(tab:Tab,owner:AiNativeAuthority,channel:AiChannel,request:AiRead,
              receive:(AiPage)->Unit):Boolean {
        check(Looper.myLooper()==Looper.getMainLooper())
        if(tab.localAccess!==this || broker!=null) return false
        val bridge=tab.article ?: return false
        val slot=tab.slot
        val access=AiDocumentAccess(AiNativeAuthority {
            val live=owner.current() ?: return@AiNativeAuthority null
            live.takeIf {tab.sheet && tab.slot==slot && live.scope.surface==slot &&
                tab.id==live.scope.tab && tab.origin==live.scope.top &&
                tab.article===bridge && tab.currentArticle(live.committedUrl) &&
                bridge.ownsOriginal(live.document)}
        },gestures)
        broker=access
        val sheet=access.review(channel,request)
        if(sheet==null || broker!==access) {
            access.stop()
            if(broker===access) dismiss()
            return false
        }
        recipient=receive
        review=sheet
        return true
    }

    fun dismiss() {
        broker?.stop()
        broker=null
        recipient=null
        review=null
    }

    fun approve(sheet:AiReview) {
        if(review!==sheet) return
        val active=broker ?: return
        val deliver=recipient ?: return
        val gesture=gestures.confirm(sheet,SystemClock.elapsedRealtime())
        val page=try {
            val ticket=active.respond(sheet,gesture) ?: return
            active.take(ticket,sheet.subject.channel)
        } finally { dismiss() }
        if(page!=null) deliver(page)
    }
}

@Composable
internal fun LocalAccessPrompt(controller:LocalAccessController,sheet:AiReview) {
    Text("Einmaliger lokaler Zugriff",style=MaterialTheme.typography.titleLarge)
    Text(sheet.origin)
    Text("Lokaler Empfänger · "+sheet.subject.principal)
    when(val request=sheet.request) {
        is AiRead.LocalFind -> Text("Wörtliche Suche · "+request.literal)
        AiRead.Observe -> Text("Sichtbare Originaltexte")
    }
    Text("Nur diese Auszüge werden einmal lokal übergeben. Keine Freigabe für externe Modelle.")
    sheet.excerpts.forEach {Text(it.untrustedOriginal)}
    if(sheet.excerpts.isEmpty()) Text("Keine Treffer")
    Button({controller.approve(sheet)}) {Text("Einmal erlauben")}
    TextButton({controller.dismiss()}) {Text("Ablehnen")}
}
