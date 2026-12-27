package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import kotlinx.coroutines.*

@Composable
internal fun ChatApi(session:Session) {
    Text("OpenAI · api.openai.com · Nur im Arbeitsspeicher. Kein ChatGPT-Login.")
    OutlinedTextField(session.model,{ value ->
        if(!value.startsWith("sk-",true) && (session.token.isEmpty() || !value.contains(session.token)))
            session.model=value.take(128)
    },singleLine=true,label={Text("Modell-ID")})
    SessionKey(session.token,{session.token=it.take(512)},"Schlüssel für den Chat")

}

@Composable
internal fun ChatButton(icon:String,label:String,action:()->Unit) {
    IconButton(onClick=action,modifier=Modifier.size(48.dp).semantics {contentDescription=label}) {
        Glyph(icon,Modifier.size(20.dp))
    }
}

@Composable
private fun ChatLayout(mini:Boolean,content:@Composable ColumnScope.(Boolean,Boolean)->Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short=maxHeight < (if(mini) 204.dp else 320.dp)
        // Reserve the title's scaled width before committing to five 48 dp buttons.
        val overflow=maxWidth < 256.dp + 46.dp * LocalDensity.current.fontScale
        Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally) {
            content(short,overflow)
        }
    }
}

@Composable
internal fun ChatTab(session:Session, scope:CoroutineScope, close:()->Unit, openTabs:()->Unit, chooseSize:((PanelSize)->Unit)?=null,
    closeChat:()->Unit=close,compactFallback:Boolean=false,panel:(()->Unit)?) {
    val chat=session.current
    val c=MaterialTheme.colorScheme
    val mini=panel==null
    val empty=chat.lines.isEmpty() && session.pane.isEmpty()
    val exchange=chat.exchange
    val configured=exchange?.canSend ?: (ArticleApproval.validKey(session.token) &&
        ArticleApproval.validModel(session.model) && !session.model.contains(session.token))
    val validText=exchange!=null || session.canSendDirect(chat.draft)
    val recipient=if(exchange==null) "OpenAI" else "Harw · "+exchange.name
    fun conversations() {session.pane=if(session.pane.isEmpty()) "list" else ""}
    fun send(approval:ChatApproval) {
        val prompt=approval.text
        if(!approval.matches(session,chat,prompt) || chat.busy || prompt.isBlank()) return
        if(exchange!=null) {
            scope.launch(start=CoroutineStart.UNDISPATCHED) { exchange.send(chat,prompt,approval) }
            return
        }
        scope.launch(start=CoroutineStart.UNDISPATCHED) { session.sendDirect(chat,approval) }
    }
    Surface(Modifier.fillMaxSize()) {
        ChatLayout(mini) { short,overflow ->
            if(panel!=null) {
                Row(Modifier.fillMaxWidth().background(c.surfaceContainerLow)
                    .heightIn(min=if(compactFallback || short)48.dp else 68.dp)
                    .padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    ChatButton("back","Zur Website",close)
                    Text(exchange?.name ?: "Chat",Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.SemiBold,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(overflow) {
                        var menu by remember {mutableStateOf(false)}
                        Box {
                            ChatButton("more","Weitere Chat-Aktionen") {menu=true}
                            DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                                DropdownMenuItem(text={Text("Tabs")},onClick={menu=false;openTabs()})
                                DropdownMenuItem(text={Text("Gespräche")},onClick={menu=false;conversations()})
                            }
                        }
                    } else {
                        ChatButton("tabs","Tabs",openTabs)
                        ChatButton("chat","Gespräche",::conversations)
                    }
                    if(compactFallback) ChatButton("maximize","Vollbild",panel)
                    else ChatButton("browser","Fenster",panel)
                    ChatButton("close","Chat schließen",closeChat)
                }
                HorizontalDivider(color=c.outlineVariant)
            }
            key(chat,session.pane) {
                val scroll=rememberScrollState()
                if(session.pane=="" && !empty) LaunchedEffect(chat.lines.size) {scroll.scrollTo(scroll.maxValue)}
                Column(Modifier.weight(1f).widthIn(max=720.dp).fillMaxWidth().verticalScroll(scroll)
                    .padding(horizontal=if(mini) 4.dp else 16.dp,vertical=if(short) 2.dp else if(mini) 6.dp else 16.dp),
                    verticalArrangement=Arrangement.spacedBy(if(mini) 10.dp else 16.dp,
                        if(empty) Alignment.CenterVertically else Alignment.Top)) {
                    when(session.pane) {
                        "list" -> {
                            MenuRow("back","Zum Gespräch") {session.pane=""}
                            MenuRow("plus",if(exchange==null)"Neues Gespräch" else "Neues OpenAI-Gespräch",session.chats.size<12) {
                                session.current=Conversation().also {session.chats.add(it)}
                                session.pane=""
                            }
                            session.chats.forEachIndexed {i,item->
                                val title=item.exchange?.let {"Harw · "+it.name+" · "+(i+1)}
                                    ?: item.lines.firstOrNull()?.removePrefix("Du · ")?.replace('\n',' ')?.take(64)?.ifBlank{"Gespräch ${i+1}"} ?: "Gespräch ${i+1}"
                                MenuRow("chat",title+" · "+java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT).format(java.util.Date(item.createdAt))) {session.current=item;session.pane=""}
                            }
                            if(chooseSize!=null) {
                                Text("Fenstergröße",color=c.primary,style=MaterialTheme.typography.labelLarge)
                                PanelSize.entries.forEach {size->
                                    MenuRow(size.icon,size.label) {chooseSize(size);session.pane=""}
                                }
                            }
                            if(exchange==null) MenuRow("settings","Chat-Einstellungen") {session.pane="api"}
                            else Text("Harw · "+exchange.name+" · Entwurf nur in dieser Sitzung")
                            Text("Lokale Gespräche werden auf diesem Gerät verschlüsselt gespeichert.",style=MaterialTheme.typography.bodySmall)
                            if(session.historyNotice.isNotBlank()) Text(session.historyNotice,color=c.error,style=MaterialTheme.typography.bodySmall)
                            if(exchange==null) MenuRow("edit","Entwurf speichern oder laden") {session.pane="draft"}
                            MenuRow("close","Gespräch löschen",!chat.busy) {session.pane="delete"}
                        }
                        "delete" -> {
                            MenuRow("close","Löschen bestätigen",!chat.busy) {
                                exchange?.disconnect(chat)
                                session.chats.remove(chat)
                                if(session.chats.isEmpty()) session.chats.add(Conversation())
                                session.current=session.chats.first()
                                session.pane=""
                            }
                            MenuRow("back","Abbrechen") {session.pane=""}
                        }
                        "draft" -> DraftControls(session)
                        "api" -> ChatApi(session)
                        else -> {
                            if(empty) {
                                Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,
                                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                    if(!mini && !short) Box(Modifier.size(56.dp).background(c.primaryContainer,CircleShape),
                                        contentAlignment=Alignment.Center) {
                                        CompositionLocalProvider(LocalContentColor provides c.primary) {Glyph("chat",Modifier.size(28.dp))}
                                    }
                                    if(!short || configured) Text("Wie kann ich helfen?",fontSize=if(mini || short)18.sp else 24.sp,
                                        lineHeight=if(mini || short)23.sp else 30.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center)
                                    if(configured || exchange!=null) Text(if(exchange!=null) recipient else "OpenAI · "+session.model,color=c.onSurfaceVariant,
                                        style=MaterialTheme.typography.bodyMedium,textAlign=TextAlign.Center,
                                        maxLines=2,overflow=TextOverflow.Ellipsis)
                                    else TextButton(onClick={session.pane="api"},modifier=Modifier.heightIn(min=48.dp)) {
                                        Text("Chat einrichten",textAlign=TextAlign.Center)
                                    }
                                }
                            }
                            chat.lines.forEach {line->
                                val mine=line.startsWith("Du ·")
                                Surface(Modifier.align(if(mine) Alignment.End else Alignment.Start)
                                    .padding(start=if(mine)16.dp else 0.dp,end=if(mine)0.dp else 16.dp),
                                    shape=RoundedCornerShape(16.dp),color=if(mine)c.primaryContainer else c.surfaceContainer,
                                    contentColor=c.onSurface) {
                                    Text(line,Modifier.padding(horizontal=14.dp,vertical=10.dp),
                                        fontSize=15.sp,lineHeight=22.sp)
                                }
                            }
                        }
                    }
                }
            }
            if(session.pane!="" && session.pane!="list") {
                Box(Modifier.padding(bottom=if(mini)16.dp else 0.dp)) {
                    MenuRow("back","Zum Gespräch") {session.pane=""}
                }
            }
            else if(session.pane=="") {
                if(exchange==null) {
                    val notice=when {
                        chat.busy -> "Antwort ausstehend …"
                        chat.directNotice.isNotBlank() -> chat.directNotice
                        configured && chat.draft.isNotBlank() && !validText ->
                            "Nachricht prüfen. Zugangsdaten oder ungültige Zeichen können nicht gesendet werden."
                        else -> ""
                    }
                    if(notice.isNotEmpty()) Text(notice,Modifier.padding(horizontal=16.dp),
                        style=MaterialTheme.typography.bodySmall)
                }
                if(exchange!=null && exchange.notice.isNotBlank()) {
                    Text(exchange.notice,Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.bodySmall)
                    if(exchange.awaiting) MenuRow("chat","Bestätigte Antwort abrufen",exchange.canRead && !chat.busy) {
                        scope.launch(start=CoroutineStart.UNDISPATCHED) {exchange.read(chat)}
                    }
                }
                Row(Modifier.widthIn(max=720.dp).fillMaxWidth()
                    // In a short window, clear the two resize corners horizontally.
                    .padding(horizontal=if(mini && !short)0.dp else 16.dp,vertical=if(mini || short)0.dp else 8.dp)
                    .padding(bottom=if(mini) {if(short)0.dp else 16.dp} else 6.dp)
                    .clip(RoundedCornerShape(26.dp)).background(c.surfaceContainer)
                    .border(1.dp,c.outlineVariant,RoundedCornerShape(26.dp))
                    .padding(start=if(mini)0.dp else 16.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(mini) ChatButton("more","Gespräche",::conversations)
                    androidx.compose.foundation.text.BasicTextField(chat.draft,{chat.draft=it.take(16000)},Modifier.weight(1f).heightIn(min=48.dp).semantics {contentDescription="Nachricht"},
                        maxLines=if(short) 1 else if(mini || compactFallback) 2 else 4,enabled=!chat.busy && (exchange==null || exchange.canSend),
                        textStyle=MaterialTheme.typography.bodyMedium.copy(color=c.onSurface,fontSize=15.sp),
                        cursorBrush=androidx.compose.ui.graphics.SolidColor(c.primary),
                        decorationBox={inner->Box(Modifier.heightIn(min=48.dp).padding(vertical=8.dp),contentAlignment=Alignment.CenterStart) {
                            if(chat.draft.isEmpty()) Text("Nachricht",maxLines=1,overflow=TextOverflow.Ellipsis,color=c.onSurfaceVariant)
                            inner()
                        }})
                    ActionIcon("send","An $recipient senden",!chat.busy && chat.draft.isNotBlank() && configured && validText,
                        tint=c.primary) {session.pane="confirm"}
                }
            }
            if(session.pane=="confirm") {
                val reviewed=remember(session) {ChatApproval(session)}
                val model=remember(chat) {if(exchange==null) session.model else ""}
                AlertDialog(onDismissRequest={session.pane=""},
                    title={Text("An $recipient senden?")},
                    text={Text(if(exchange==null)
                        "Nur diese Nachricht geht an api.openai.com · $model. Kein Verlauf oder Seiteninhalt. Kosten möglich."
                        else "Nur diese Nachricht an die freigegebene Harw-Sitzung senden. Kein Seiteninhalt oder lokaler Verlauf. Kosten möglich.")},
                    confirmButton={TextButton({session.pane="";send(reviewed)},
                        enabled=configured && validText && reviewed.matches(session,chat,reviewed.text)) {Text("Senden")}},
                    dismissButton={TextButton({session.pane=""}) {Text("Abbrechen")}})
            }
        }
    }
}
