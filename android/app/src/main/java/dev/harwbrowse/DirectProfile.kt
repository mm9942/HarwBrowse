package dev.harwbrowse

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** No endpoint, key, chat model value, account, content or approval in this format. */
internal data class DirectProfile(val target:Target, val linked:Boolean, val own:String) {
    fun encode():List<String> {
        require(if(linked) own.isEmpty() else ArticleApproval.validModel(own) &&
            !own.startsWith("sk-",ignoreCase=true))
        return listOf("v1","openai.responses",target.profileToken,if(linked) "chat-id" else "own",own)
    }
    fun applyTo(d:DirectDefaults) {
        encode()
        d.target=target
        d.own=own
        d.linkChat=linked
    }
    companion object {
        fun from(d:DirectDefaults)=DirectProfile(d.target,d.linkChat,if(d.linkChat) "" else d.own)
        fun decode(lines:List<String>):DirectProfile {
            require(lines.size==5)
            return DirectProfile(requireNotNull(Target.fromProfileToken(lines[2])),lines[3]=="chat-id",lines[4])
                .also {require(it.encode()==lines)}
        }
    }
}

private val directProfileVault=LocalVault("harw.normal.direct-profile.v1") {
    it.isEmpty() || runCatching {DirectProfile.decode(it)}.isSuccess
}

@Composable internal fun DirectProfileActions(context:Context,defaults:DirectDefaults) {
    val scope=rememberCoroutineScope()
    var busy by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf("")}
    var remove by remember {mutableStateOf(false)}
    val current=DirectProfile.from(defaults)
    fun execute(io:()->DirectProfile?, complete:(DirectProfile?)->String) {
        if(busy) return
        busy=true
        remove=false
        message=""
        scope.launch {
            try {
                val result=withContext(Dispatchers.IO) { io() }
                message=complete(result)
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {message="Vorgang nicht bestätigt. Speicher und Gerätesperre prüfen."}
            finally {busy=false}
        }
    }
    Text("Optional verschlüsselt auf diesem Gerät speichern. Beim Laden werden nur Zielsprache und Modellauswahl für neue Anfragen übernommen. Jede Übertragung bleibt einzeln freigabepflichtig.")
    MenuRow("edit","Vorgaben speichern",!busy && runCatching {current.encode()}.isSuccess) {
        execute({check(directProfileVault.save(context,current.encode())); null}) {
            "Ausgewählte Vorgaben gespeichert."
        }
    }
    MenuRow("history","Gespeicherte Vorgaben laden",!busy) {
        execute({
            val rows=checkNotNull(directProfileVault.read(context))
            if(rows.isEmpty()) null else DirectProfile.decode(rows)
        }) { profile ->
            when {
                profile==null -> "Keine Vorgaben gespeichert."
                DirectProfile.from(defaults)!=current -> "Auswahl zwischenzeitlich geändert. Erneut laden."
                else -> {profile.applyTo(defaults); "Vorgaben geladen."}
            }
        }
    }
    MenuRow("close",if(remove) "Löschen bestätigen" else "Gespeicherte Vorgaben löschen",!busy) {
        if(!remove) remove=true else execute({check(directProfileVault.delete(context)); null}) {
            "Lokale Kopie und Schlüssel gelöscht. Die Sitzung bleibt unverändert."
        }
    }
    if(remove) MenuRow("back","Abbrechen"){remove=false}
    if(message.isNotBlank()) Text(message)
}
