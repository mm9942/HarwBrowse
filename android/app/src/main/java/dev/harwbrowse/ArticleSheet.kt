package dev.harwbrowse

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.harwbrowse.translation.*
import dev.harwbrowse.account.*
import kotlinx.coroutines.*

@Composable
internal fun PageProviderSettings(defaults:DirectDefaults,window:Window) {
    DisposableEffect(window) {
        val secure=WindowManager.LayoutParams.FLAG_SECURE
        val already=window.attributes.flags and secure != 0
        window.addFlags(secure)
        onDispose { if(!already) window.clearFlags(secure) }
    }
    Text("OpenAI für Webseiten",style=MaterialTheme.typography.titleMedium)
    if(!defaults.linkChat) MenuRow("translate","Modell für mehrere Textblöcke wählen") {
        defaults.own=ArticleApproval.BATCH_MODEL
    }
    if(defaults.linkChat || (defaults.own.isNotBlank() && defaults.own!=ArticleApproval.BATCH_MODEL)) {
        Text("Für Einzeltexte muss die Modell-ID genau mit der API-Antwort übereinstimmen. Bei einem Alias kann die Anfrage kostenpflichtig sein, obwohl die App das Ergebnis verwirft.")
    }
    SessionKey(defaults.pageKey,{defaults.pageKey=it.take(512)},"API-Schlüssel für diese Sitzung")
    Text("Der Schlüssel bleibt im Arbeitsspeicher dieser Sitzung. Er wird weder im Profil gespeichert noch aus dem Chat übernommen.")
    if(!defaults.linkChat) DirectModelCatalogControls(defaults)
}

// Same window as the WebView. A dialog window would detach the foreground
// consent fence. The page remains in the layout throughout read, apply and undo.
@Composable internal fun BoxScope.ArticleSheet(
    tab:Tab, defaults:DirectDefaults, session:Session, account:TranslationAccount, provider:ChatGptProvider,
    siteAuto:SiteAutoTranslation?=null, selected:(Tab)->Boolean={false}, settings:()->Unit
) {
    val url=remember {tab.address}
    val slot=remember {tab.slot}
    val origin=remember {tab.origin}
    val model=defaults.resolve(session.model)
    var target by remember {mutableStateOf(defaults.target)}
    var status by remember {mutableStateOf("")}
    var running by remember {mutableStateOf<PageRun?>(null)}
    var task by remember {mutableStateOf<Job?>(null)}
    val scope=rememberCoroutineScope()
    val bridge=tab.article
    val visit=tab.paired
    val commands=(visit as? ControlledPageVisit)?.commands
    val activeVisit=tab.pairedRunning
    val localMode=defaults.useHarwProvider
    val direct=!localMode && account.provider==TranslationProvider.OpenAiApi
    val connected=direct && ArticleApproval.validKey(defaults.pageKey) && ArticleApproval.validModel(model)
    val planChoice=account.choiceOrNull()?.takeIf {
        !localMode &&
        it.provider==TranslationProvider.ChatGPT && provider.status().canTranslate
    }
    val termGeneration=LocalTerms.lookupGeneration
    var terms by remember(tab,slot,url,target,direct,model,termGeneration) {mutableStateOf<PageTermCheck?>(null)}
    val selectedTerms=terms
    DisposableEffect(selectedTerms) {
        onDispose {selectedTerms?.clear()}
    }
    fun dropTerms() {
        terms?.clear()
        terms=null
    }
    var requested by remember {mutableStateOf<TranslationChoice?>(null)}
    var localChoice by remember {mutableStateOf<HarwPageChoice?>(null)}
    var localLoading by remember {mutableStateOf(true)}
    var localRuntimeReady by remember {mutableStateOf(false)}
    var requestedLocal by remember {mutableStateOf<HarwPageChoice?>(null)}
    val autoRequested=remember(tab,slot){tab.takeAutoTranslation()}
    var automatic by remember {mutableStateOf<SiteAutoTranslation.Grant?>(null)}
    var enableAuto by remember(origin,target) {mutableStateOf(siteAuto?.prefers(origin,target)==true)}
    LaunchedEffect(tab,slot) {
        localRuntimeReady=HarwPageProvider.runtimeAvailable()
        localChoice=try {if(localRuntimeReady)HarwPageProvider.selected(tab.view.context.applicationContext) else null}
            catch(e:CancellationException) {throw e} catch(_:Exception) {null}
        localLoading=false
    }
    val accountStatuses by account.owner.accounts.collectAsState()
    val externalStatus=provider.status()
    val externalAccount=accountStatuses[TranslationProvider.ChatGPT]
    fun available(choice:HarwPageChoice)=choice.accountRef==null||
        (choice.provider=="chatgpt-plan"&&externalStatus.canTranslate&&externalStatus.accountRef==choice.accountRef&&
            externalAccount!=null&&externalAccount.accountRef==choice.accountRef&&externalAccount.eligible(android.os.SystemClock.elapsedRealtime())&&
            externalStatus.models.any{it.slug==choice.model})
    LaunchedEffect(autoRequested,localLoading,localChoice,localMode,tab.pagePrepared) {
        val choice=localChoice
        if(autoRequested&&localMode&&!localLoading&&choice!=null&&available(choice)&&
            siteAuto?.prefers(origin,target)==true&&selected(tab)&&tab.slot===slot&&
            tab.currentArticle(url)&&tab.pagePrepared&&tab.article==null) {
            automatic=siteAuto.grant(origin)?.takeIf {siteAuto.matches(origin,target,choice)}
            enableAuto=true
            if(automatic==null)siteAuto.pauseForReview(origin)
            requestedLocal=choice
        }
    }
    val inProgress=running!=null
    fun stop() {
        dropTerms()
        running?.stop()
        task?.cancel()
        running=null
        status="Angehalten. Bereits übermittelte Anfragen können Kosten verursachen."
    }
    fun hide() {
        dropTerms()
        if(inProgress) stop()
        tab.localAccess.dismiss()
        tab.dismissTranslation()
    }
    DisposableEffect(tab) {
        tab.view.clearFocus()
        val tree=tab.view.viewTreeObserver
        val listener=android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if(!focused) tab.suspendUi()
        }
        tree.addOnWindowFocusChangeListener(listener)
        onDispose {
            running?.stop()
            task?.cancel()
            tab.localAccess.dismiss()
            if(tree.isAlive) tree.removeOnWindowFocusChangeListener(listener)
        }
    }
    val local=tab.localAccess.review
    if(local!=null) {
        BackHandler {tab.localAccess.dismiss()}
        Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max=330.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                LocalAccessPrompt(tab.localAccess,local)
            }
        }
        return
    }
    requestedLocal?.let { choice ->
        HarwLocalPagePanel(tab,choice,target,::hide,provider,siteAuto,automatic,enableAuto,
            accountOwner=account.owner,openModels=settings)
        return
    }
    val reviewedChoice=requested
    if(reviewedChoice!=null) {
        VisiblePlanPanel(tab,account,reviewedChoice,provider,target,::hide)
        return
    }
    fun approvePage() {
        if(tab.paired!=null || tab.pairedRunning) return
        if(localMode) {
            val native=localChoice?.takeIf(::available) ?: return
            if(bridge==null && !inProgress && tab.pagePrepared && tab.slot===slot && tab.address==url &&
                tab.currentArticle(url) && ArticleApproval.foregroundEligibleUrl(url,origin)) {
                dropTerms(); automatic=null; enableAuto=enableAuto||siteAuto?.prefers(origin,target)==true; requestedLocal=native
            }
            return
        }
        if(planChoice!=null && account.isCurrent(planChoice) && tab.article==null) {
            requested=planChoice
            return
        }
        if(account.provider!=TranslationProvider.OpenAiApi || running!=null || tab.slot!==slot || tab.address!=url || tab.article!=null) return
        val key=defaults.pageKey
        if(!ArticleApproval.validKey(key) || defaults.resolve(session.model)!=model) return
        val permit=ArticleApproval.issue(slot,url,origin,model,target,true,tab.scripts,tab.currentArticle(url),true)
        if(permit==null || !tab.authorizeArticle(permit)) {
            permit?.revoke()
            android.widget.Toast.makeText(tab.view.context,"Keine Freigabe. Die Seite wurde geändert.",android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val live=checkNotNull(tab.article)
        val run=PageRun(tab,live,permit,key,{
            account.provider==TranslationProvider.OpenAiApi && defaults.pageKey==key && defaults.resolve(session.model)==model
        })
        val localCheck=terms?.takeIf { it.start(permit.initial) }
        if(localCheck==null) dropTerms()
        running=run
        status="Geladene Texte werden geprüft …"
        task=scope.launch {
            try {
                val outcome=run.run(localCheck) { if(running===run) status=it }
                if(running===run) {
                    val sections=live.sections
                    if(live.state!=WorldState.Applied || sections==0) dropTerms()
                    status=when(outcome) {
                        PageRunOutcome.NoEligibleText -> "Keine geeigneten Texte gefunden."
                        PageRunOutcome.Applied -> "Übersetzte Abschnitte · $sections"
                        PageRunOutcome.RequestLimitReached ->
                            "Anfragelimit erreicht. $sections Abschnitte übersetzt. Weitere Texte bleiben im Original."
                        PageRunOutcome.ReviewWindowExpired ->
                            "Seitenfreigabe abgelaufen. $sections Abschnitte übersetzt. Weitere Texte bleiben im Original."
                        PageRunOutcome.MoreTextUnavailable ->
                            "$sections Abschnitte übersetzt. Weitere Texte waren in dieser Ansicht nicht zugänglich."
                        PageRunOutcome.Interrupted ->
                            "Seitenfreigabe beendet. Bestätigte Abschnitte · $sections. Bereits gesendete Anfragen können Kosten verursachen."
                    }
                    if(outcome==PageRunOutcome.NoEligibleText)
                        android.widget.Toast.makeText(tab.view.context,status,android.widget.Toast.LENGTH_LONG).show()
                }
            } catch(e:CancellationException) {
                throw e
            } catch(_:Exception) {
                if(running===run) {
                    dropTerms()
                    status="Keine bestätigte Fortsetzung. Kosten möglich. Keine automatische Wiederholung."
                }
            }
            finally {
                run.stop()
                if(running===run) running=null
            }
        }
    }
    val unavailable=when {
        !tab.scripts -> "JavaScript ist aus. Es wird kein Seitentext gelesen."
        !tab.ready || tab.slot!==slot || tab.address!=url -> "Die Seite wurde geändert."
        !(if(localMode || planChoice!=null) ArticleApproval.foregroundEligibleUrl(url,origin)
            else ArticleApproval.eligibleUrl(url,origin)) -> ArticleApproval.unavailableReason(url,origin)
        localMode && localLoading -> "Modell wird geprüft …"
        localMode && !localRuntimeReady -> "Harwness-Schnittstelle auf diesem Gerät nicht verfügbar. Kein Modellversand möglich."
        localMode && localChoice==null -> "Wähle unter Modelle → Übersetzung einen verfügbaren Anbieter und ein Modell."
        localMode && localChoice?.let{!available(it)}==true -> "Das zugeordnete ChatGPT-Konto oder Modell ist nicht mehr verfügbar. Verbindung und Modelle prüfen."
        !localMode && !direct && planChoice==null -> "Keine Freigabe für den Seitenversand über diesen Anbieter."
        direct && !connected -> "Zugang und Modell in den Einstellungen auswählen."
        bridge==null && (!tab.pagePrepared || !tab.currentArticle(url)) ->
            tab.channelProblem(url)
        else -> null
    }
    val applied=!activeVisit && bridge?.undoAvailable()==true
    val haltedPermit=tab.permission
    fun recoverable():Boolean =
        bridge!=null && haltedPermit!=null && running==null && tab.sheet &&
            tab.article===bridge && tab.permission===haltedPermit && slot===tab.slot &&
            haltedPermit.initial.surface===slot && haltedPermit.initial.url==url &&
            tab.currentArticle(url) && canReloadStoppedPage(bridge.state,bridge.sections,haltedPermit.halted)
    val original=direct && !inProgress && bridge==null && tab.canReopenOriginal(slot,url)
    val reloadable=original || recoverable()
    val display=when {
        bridge?.state==WorldState.Restoring -> "Original wird wiederhergestellt …"
        activeVisit -> {
            val message=when(commands?.observation?.state) {
                TranslationJobState.Ready -> "Bereit"
                TranslationJobState.Pending -> "Wartet auf Freigabe oder Fortsetzung"
                TranslationJobState.Running -> "Übersetzung läuft"
                TranslationJobState.Blocked -> "Auftrag blockiert"
                TranslationJobState.Failed -> "Auftrag fehlgeschlagen"
                TranslationJobState.Cancelled -> "Auftrag abgebrochen"
                TranslationJobState.Completed -> "Ergebnis und Seite werden geprüft"
                null -> "Abschnitt wird geprüft"
            }
            "$message · ${bridge?.sections ?: 0} Abschnitte übersetzt"
        }
        inProgress -> status
        bridge?.state==WorldState.Applying -> "Die Änderung auf der Seite wird noch bestätigt …"
        bridge?.state==WorldState.Checking || bridge?.state==WorldState.Reading ->
            "Die Seitenprüfung wird abgeschlossen …"
        original -> "Das Original ist wieder sichtbar. Für eine neue Übersetzung öffne die Seite erneut. Eingaben können verloren gehen. Du entscheidest danach neu über die Übersetzung."
        reloadable -> "Angehalten. Kosten sind möglich. Erneutes Öffnen kann Eingaben verwerfen und startet keine Übersetzung."
        bridge!=null -> status.ifBlank {if(applied) "Übersetzte Abschnitte · "+bridge.sections else "Keine weitere Übertragung."}
        else -> null
    }
    val grouping=if(model==ArticleApproval.BATCH_MODEL)
        " Zusammengehörige Textteile werden innerhalb der Anfrage gruppiert." else ""
    val estimate=if(model==ArticleApproval.BATCH_MODEL) " Schätzung bis 0,43 USD je Anfrage zum hinterlegten Tarif, keine garantierte Preisgrenze." else ""
    val displayedProvider=when {
        visit!=null -> visit.grant.route.destination.model.takeIf { ArticleApproval.validModel(it) }
            ?.let { "Harw · $it" } ?: "Harw"
        tab.planModel!=null -> (if(tab.planIsHarwLocal) "Harwness · " else "ChatGPT · ")+tab.planModel
        tab.permission!=null -> "OpenAI · "+tab.permission?.initial?.route?.destination?.model
        localMode -> localChoice?.let {if(it.accountRef==null)"Harwness · ${it.provider} / ${it.model}" else "ChatGPT · ${it.model}"}
        planChoice!=null -> "ChatGPT · "+planChoice.model
        connected -> "OpenAI · "+model
        else -> null
    }
    LaunchedEffect(selectedTerms,bridge) {
        if(selectedTerms!=null) {
            delay(PageAllowance.DURATION)
            if(terms===selectedTerms) dropTerms()
        }
    }
    val localMenu:(@Composable ()->Unit)?=when {
        !direct || visit!=null || tab.planModel!=null || slot!==tab.slot || tab.address!=url -> null
        bridge==null && unavailable==null && !inProgress && selectedTerms==null -> ({
            key(tab,slot,url,target,model,termGeneration) {
                SelectPageTerms(tab.view.context.applicationContext,slot,url,target,termGeneration,
                    current={selected(tab) && tab.sheet && tab.slot===slot && tab.currentArticle(url)}) { chosen ->
                    if(tab.sheet && tab.slot===slot && tab.address==url && tab.article==null &&
                        account.provider==TranslationProvider.OpenAiApi && running==null &&
                        LocalTerms.lookupGeneration===termGeneration) terms=chosen
                    else chosen.clear()
                }
            }
        })
        selectedTerms==null -> null
        bridge==null -> ({
            TextButton({dropTerms()}) {Text("Lokaler Glossarvergleich ausgewählt · Entfernen")}
        })
        !inProgress && applied && bridge?.state==WorldState.Applied && haltedPermit!=null &&
            tab.currentArticle(url) && haltedPermit.halted -> ({
            val matches=selectedTerms?.report(haltedPermit.initial,bridge.sections)
            if(matches!=null) {
                Text("Lokaler Wortlautvergleich · einzelne Textstellen",style=MaterialTheme.typography.titleSmall)
                if(matches.isEmpty()) Text("Keine passenden Begriffe in den geprüften Textstellen.")
                for(match in matches) {
                    Text(match.description())
                }
                TextButton({dropTerms()}) {Text("Vergleich schließen")}
            }
        })
        else -> null
    }
    PageTranslationControls(origin,visit?.grant?.route?.target ?: tab.planTarget ?: tab.permission?.initial?.route?.target ?: target,
        displayedProvider,unavailable,null,applied,
        chooseTarget={target=it;defaults.target=it},chooseProvider=settings,review=::approvePage,dismiss=::hide,
        idleNotice=if(bridge==null && !inProgress) status.takeIf {it.isNotBlank()} else null,
        reloadStoppedPage=if(reloadable) ({
            if((original && tab.canReopenOriginal(slot,url) || recoverable()) &&
                !tab.reopenForTranslation(slot,url,haltedPermit) {selected(tab)}) {
                android.widget.Toast.makeText(tab.view.context,
                    "Seite konnte nicht erneut geöffnet werden.",android.widget.Toast.LENGTH_LONG).show()
            }
        }) else null,
        restoreOriginal=if(!inProgress && applied && bridge!=null) ({
            if(!tab.pairedRunning && tab.article===bridge && running==null && tab.sheet && slot===tab.slot && bridge.undoAvailable()) {
                dropTerms()
                val finished:(WorldState)->Unit={ state ->
                    // Terminal outcomes close the panel through the tab's invalidation handler.
                    if(tab.article===bridge && state!=WorldState.Restored)
                        status="Original konnte nicht bestätigt werden."
                }
                if(bridge.state==WorldState.Applied) bridge.restore(finished)
                else bridge.restoreEarlier(finished)
            }
        }) else null,
        reviewLabel=if(localMode) "Ganze Seite vorbereiten" else if(planChoice!=null) "Ausschnitt wählen" else null,
        directConsent=if(localMode || planChoice!=null) null else "Ich darf die geladenen öffentlichen Texte und Menüs auch außerhalb des Bildschirms an OpenAI senden.$grouping Die Website sieht die Übersetzung. Für diese Seite bis zu 3 Minuten, höchstens 8 Anfragen mit je 2.048 Ausgabetoken."+estimate,
        directStatus=display,stopDirect=if(inProgress) ::stop else null,
        jobMenu=if(!activeVisit || visit==null) ({
            if(bridge==null && !inProgress && tab.canRetryChannel(slot,url)) {
                TextButton({
                    if(!tab.retryChannel(slot,url) {selected(tab)})
                        android.widget.Toast.makeText(tab.view.context,"Seite konnte nicht erneut geöffnet werden.",android.widget.Toast.LENGTH_LONG).show()
                },Modifier.fillMaxWidth()) {Text("Seite für Übersetzung neu öffnen")}
                Text("Ein erneutes Öffnen verwirft eventuell Seiteneingaben. Es sendet keine Übersetzungsanfrage.",style=MaterialTheme.typography.bodySmall)
            }
            if(localMode&&siteAuto!=null&&tab.permission==null&&tab.paired==null) {
                Row(Modifier.fillMaxWidth().padding(end=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Diese Website immer übersetzen",style=MaterialTheme.typography.titleSmall)
                        Text("Verschlüsselt gespeichert · Anbieter je App-Sitzung bestätigen",style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked=enableAuto||siteAuto.prefers(origin,target),
                        enabled=siteAuto.enabled(origin)||(unavailable==null&&bridge==null&&!inProgress),
                        onCheckedChange={checked->enableAuto=checked;if(!checked)siteAuto.disable(origin)})
                }
                if(siteAuto.storageNotice.isNotBlank())Text(siteAuto.storageNotice,style=MaterialTheme.typography.bodySmall)
            }
            localMenu?.invoke()
        }) else ({
            val shown=commands?.observation
            Text("Schließen beendet die Seitenfreigabe. Ein Auftrag auf dem Server kann weiterlaufen.",
                style=MaterialTheme.typography.bodySmall)
            if(commands!=null && shown!=null) {
                val approved=visit.grant
                fun foreground()=selected(tab) && tab.sheet && tab.paired===visit && tab.pairedRunning &&
                    tab.article===bridge && bridge!=null && tab.currentArticle(url) &&
                    slot===tab.slot && visit.grant==approved && visit.current()==approved &&
                    (visit as? ControlledPageVisit)?.commands===commands
                val prompt=commands.prompt
                // Inline only. A separate window would revoke the visit on focus loss.
                DisposableEffect(commands,visit,bridge,slot,approved,prompt) {
                    onDispose { commands.dismiss(prompt) }
                }
                if(commands.notice.isNotBlank()) Text(commands.notice)
                if(prompt==null) {
                    TranslationJobControl.Action.entries.forEach { action ->
                        if(commands.shows(shown,action)) {
                            TextButton({ if(runCatching { foreground() }.getOrDefault(false)) commands.review(shown,action) }) {
                                Text(jobActionLabel(action))
                            }
                        }
                    }
                    if(!commands.terminal) TextButton({
                        scope.launch { commands.refresh(shown,::foreground) }
                    }, enabled=commands.ready(shown)) { Text("Status prüfen") }
                } else if(prompt.row===shown && commands.shows(shown,prompt.action)) {
                    Text(jobActionLabel(prompt.action)+" · Revision "+shown.revision+"?")
                    when(prompt.action) {
                        TranslationJobControl.Action.Resume -> Text("Die Fortsetzung kann weitere Kosten verursachen.")
                        TranslationJobControl.Action.Cancel -> Text("Ein bestätigter Abbruch ist endgültig. Bereits entstandene Kosten bleiben bestehen.")
                        TranslationJobControl.Action.Pause -> Text("Die Pause gilt erst nach Bestätigung durch Harw.")
                    }
                    TextButton({ scope.launch { commands.confirm(prompt,::foreground) } }) {
                        Text("Bestätigen")
                    }
                    TextButton({ commands.dismiss(prompt) }) { Text("Zurück") }
                }
            }
        }),
        providerMenu=if(localMode || visit!=null || direct || planChoice!=null) null else ({ CompactTranslationRoute(account,true,settings) }))
}

// Pending or uncertain renderer writes must settle. Already applied sections retain undo.
internal fun canReloadStoppedPage(state:WorldState,sections:Int,halted:Boolean):Boolean =
    halted && sections==0 && (state==WorldState.Ready || state==WorldState.Review)
