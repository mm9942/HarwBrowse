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
    if(!defaults.linkChat) MenuRow("translate","GPT-6 Luna für mehrere Textstellen wählen") {
        defaults.own=DirectPageProtocol.STRUCTURED
    }
    if(defaults.own==DirectPageProtocol.LEGACY && !defaults.linkChat)
        Text("GPT-4.1 mini wird laut Anbieter am 14. Januar 2027 abgeschaltet. Wähle bei Bedarf selbst ein anderes Modell.")
    if(defaults.linkChat || (defaults.own.isNotBlank() && DirectPageProtocol.width(defaults.own)==1)) {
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
    siteAuto:SiteAutoTranslation?=null, openSeparate:(Tab,EngineSlot,String)->Unit,
    selected:(Tab)->Boolean={false},
    directTransport:(String,String,()->Unit)->String=Standalone::guardedPost, settings:()->Unit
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
    val direct=defaults.route==PageProviderRoute.Direct
    val connected=defaults.directReady(session.model)
    val planChoice=account.choiceOrNull()?.takeIf {
        defaults.route==PageProviderRoute.Account &&
        it.provider==TranslationProvider.ChatGPT && provider.status().canTranslate
    }
    val termGeneration=LocalTerms.lookupGeneration
    var terms by remember(tab,slot,url,target,defaults.route,model,termGeneration) {mutableStateOf<PageTermCheck?>(null)}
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
    var preferExcerpt by remember(tab,slot) {mutableStateOf(false)}
    var excerpt by remember(tab,slot) {mutableStateOf(false)}
    val mustReview=ArticleApproval.requiresForegroundReview(url) || localChoice?.let {needsExcerpt(url,it)}==true
    val visibleOnly=mustReview || preferExcerpt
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
        if(autoRequested&&localMode&&!localLoading&&choice!=null&&!visibleOnly&&available(choice)&&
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
        tab.view.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(tab.view.windowToken,0)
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
        HarwLocalPagePanel(tab,choice,target,::hide,provider,
            if(visibleOnly)null else siteAuto,if(visibleOnly)null else automatic,enableAuto&&!visibleOnly,
            accountOwner=account.owner,openModels=settings,excerpt=visibleOnly,
            localCheck=selectedTerms?.takeIf { automatic==null && choice.accountRef==null },
            onComparison={ requestedLocal=null;automatic=null })
        return
    }
    val reviewedChoice=requested
    if(reviewedChoice!=null) {
        VisiblePlanPanel(tab,account,reviewedChoice,provider,target,::hide)
        return
    }
    if(excerpt) {
        DirectExcerptPanel(tab,slot,url,origin,model,target,defaults.pageKey,selectedTerms,directTransport,
            current={ key ->
                selected(tab) && tab.sheet && tab.slot===slot && tab.address==url && defaults.target==target &&
                    defaults.route==PageProviderRoute.Direct && defaults.pageKey==key &&
                    defaults.directReady(session.model) && defaults.resolve(session.model)==model
            }, dismiss=::hide, finished={message,compared ->
                if(!compared) dropTerms()
                status=message
                excerpt=false
            })
        return
    }
    fun approvePage() {
        if(tab.paired!=null || tab.pairedRunning || !selected(tab) || !tab.sheet ||
            tab.slot!==slot || tab.address!=url || defaults.target!=target) return
        if(localMode) {
            val native=localChoice?.takeIf(::available) ?: return
            if(bridge==null && !inProgress && tab.pagePrepared && tab.slot===slot && tab.address==url &&
                tab.currentArticle(url) && ArticleApproval.foregroundEligibleUrl(url,origin)) {
                if(native.accountRef!=null) dropTerms()
                automatic=null; enableAuto=enableAuto||siteAuto?.prefers(origin,target)==true; requestedLocal=native
            }
            return
        }
        if(planChoice!=null && account.isCurrent(planChoice) && tab.article==null) {
            requested=planChoice
            return
        }
        if(!defaults.directReady(session.model) || running!=null || tab.slot!==slot || tab.address!=url || tab.article!=null) return
        val key=defaults.pageKey
        if(!ArticleApproval.validKey(key) || defaults.resolve(session.model)!=model) return
        if(preferExcerpt) {
            if(tab.pagePrepared && tab.currentArticle(url) && ArticleApproval.eligibleUrl(url,origin)) excerpt=true
            return
        }
        val permit=ArticleApproval.issue(slot,url,origin,model,target,true,tab.scripts,tab.currentArticle(url),true)
        if(permit==null || !tab.authorizeArticle(permit)) {
            permit?.revoke()
            android.widget.Toast.makeText(tab.view.context,"Keine Freigabe. Die Seite wurde geändert.",android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val live=checkNotNull(tab.article)
        val run=PageRun(tab,live,permit,key,{
            defaults.route==PageProviderRoute.Direct && defaults.target==target && selected(tab) &&
                defaults.pageKey==key && defaults.resolve(session.model)==model
        },directTransport)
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
                    status=permit.notice(live.confirmedTextCount,live.changedTextCount)
                        ?: outcome.notice(live.confirmedTextCount,live.changedTextCount,sections)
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
        localMode && !localRuntimeReady -> "Harwness ist hier nicht verfügbar. Wähle in den Einstellungen einen eingerichteten Seitenanbieter."
        localMode && localChoice==null -> "Wähle unter Modelle → Übersetzung einen verfügbaren Anbieter und ein Modell."
        localMode && localChoice?.let{!available(it)}==true -> "Das zugeordnete ChatGPT-Konto oder Modell ist nicht mehr verfügbar. Verbindung und Modelle prüfen."
        !localMode && !direct && planChoice==null -> "ChatGPT benötigt eine bestätigte Verbindung und ein freigegebenes Modell."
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
            "$message · "+pageTextCoverage(bridge?.confirmedTextCount ?: 0,bridge?.changedTextCount ?: 0)
        }
        inProgress -> status
        bridge?.state==WorldState.Applying -> "Die Änderung auf der Seite wird noch bestätigt …"
        bridge?.state==WorldState.Checking || bridge?.state==WorldState.Reading ->
            "Die Seitenprüfung wird abgeschlossen …"
        original -> "Das Original ist wieder sichtbar. Für eine neue Übersetzung öffne die Seite erneut. Eingaben können verloren gehen. Du entscheidest danach neu über die Übersetzung."
        reloadable -> "Angehalten. Kosten sind möglich. Erneutes Öffnen kann Eingaben verwerfen und startet keine Übersetzung."
        bridge!=null -> haltedPermit?.notice(bridge.confirmedTextCount,bridge.changedTextCount)
            ?: status.ifBlank { if(applied) {
                pageTextCoverage(bridge.confirmedTextCount,bridge.changedTextCount)+
                    if(bridge.incomplete)" Weitere Texte bleiben im Original." else ""
            } else "Keine weitere Übertragung." }
        else -> null
    }
    val grouping=if(DirectPageProtocol.width(model)>1)
        " Zusammengehörige Textteile werden innerhalb der Anfrage gruppiert." else ""
    val estimate=directEstimate(model)
    val displayedProvider=when {
        visit!=null -> visit.grant.route.destination.model.takeIf { ArticleApproval.validModel(it) }
            ?.let { "Harw · $it" } ?: "Harw"
        tab.planModel!=null -> (if(tab.planIsHarwLocal) "Harwness · " else "ChatGPT · ")+tab.planModel
        tab.permission!=null -> "OpenAI · "+tab.permission?.initial?.route?.destination?.model
        localMode -> localChoice?.let {if(it.accountRef==null)"Harwness · ${it.provider} / ${it.model}" else "ChatGPT · ${it.model}"}
        planChoice!=null -> "ChatGPT · "+planChoice.model
        direct -> if(connected) "OpenAI · "+model else "OpenAI API direkt"
        defaults.route==PageProviderRoute.Account -> "ChatGPT · Konto und Modell"
        else -> null
    }
    LaunchedEffect(selectedTerms,bridge) {
        if(selectedTerms!=null) {
            delay(PageAllowance.DURATION)
            if(terms===selectedTerms) dropTerms()
        }
    }
    val mayCompareDocument=localMode && localChoice?.let { it.accountRef==null && it.provider!="chatgpt-plan" }==true
    val localMenu:(@Composable ()->Unit)?=when {
        (!direct && !mayCompareDocument) || visit!=null || slot!==tab.slot || tab.address!=url -> null
        bridge==null && unavailable==null && !inProgress && selectedTerms==null -> ({
            key(tab,slot,url,target,model,defaults.route,termGeneration) {
                SelectPageTerms(tab.view.context.applicationContext,slot,url,target,termGeneration,
                    current={selected(tab) && tab.sheet && tab.slot===slot && tab.currentArticle(url) &&
                        defaults.target==target && (if(mayCompareDocument)defaults.useHarwProvider else defaults.route==PageProviderRoute.Direct)},
                    inventory=mayCompareDocument) { chosen ->
                    if(tab.sheet && tab.slot===slot && tab.address==url && tab.article==null &&
                        (if(mayCompareDocument)defaults.useHarwProvider else defaults.route==PageProviderRoute.Direct) && running==null &&
                        LocalTerms.lookupGeneration===termGeneration) terms=chosen
                    else chosen.clear()
                }
            }
        })
        selectedTerms==null -> null
        bridge==null -> ({
            TextButton({dropTerms()}) {Text("Lokaler Glossarvergleich ausgewählt · Entfernen")}
        })
        !inProgress && applied && bridge?.state==WorldState.Applied && tab.currentArticle(url) &&
            ((direct && haltedPermit?.halted==true) || (mayCompareDocument && tab.planIsHarwLocal)) -> ({
            val matches=if(mayCompareDocument) selectedTerms.documentReport(slot,url,bridge.confirmedTextCount)
                else haltedPermit?.let {selectedTerms.report(it.initial,bridge.sections)}
            if(matches!=null) {
                Text("Lokaler Vergleich · bestätigte Textstellen ohne verknüpfte Gruppen",style=MaterialTheme.typography.titleSmall)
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
        reviewLabel=if(localMode) (if(visibleOnly)"Ausschnitt prüfen" else "Ganze Seite vorbereiten")
            else if(planChoice!=null) "Ausschnitt wählen"
            else if(direct && preferExcerpt) "Lesetext lokal prüfen" else null,
        directConsent=if(localMode || planChoice!=null) null else if(preferExcerpt)
            "Ich darf den sichtbaren öffentlichen Lesetext prüfen. Die Vorschau bleibt auf diesem Gerät. Erst nach Bestätigung geht genau dieser Ausschnitt an OpenAI."
            else "Ich darf die geladenen öffentlichen Texte und Menüs auch außerhalb des Bildschirms an OpenAI senden.$grouping Die Website sieht die Übersetzung. Für diese Seite bis zu 3 Minuten, höchstens 8 Anfragen mit je 2.048 Ausgabetoken."+estimate,
        directStatus=display,stopDirect=if(inProgress) ::stop else null,
        jobMenu=if(!activeVisit || visit==null) ({
            if(bridge==null && !inProgress && tab.canReviewInNewTab(slot,url)) {
                Text("Die aktuelle Adresse wird separat aufgerufen. Dieser Tab bleibt erhalten. Über eine Übersetzung entscheidest du danach.",style=MaterialTheme.typography.bodySmall)
                TextButton({
                    if(selected(tab) && tab.canReviewInNewTab(slot,url))openSeparate(tab,slot,url)
                },Modifier.fillMaxWidth()) {Text("Adresse in neuem Tab prüfen")}
            }
            if(bridge==null && !inProgress && tab.canRetryChannel(slot,url)) {
                TextButton({
                    if(!tab.retryChannel(slot,url) {selected(tab)})
                        android.widget.Toast.makeText(tab.view.context,"Seite konnte nicht erneut geöffnet werden.",android.widget.Toast.LENGTH_LONG).show()
                },Modifier.fillMaxWidth()) {Text("Seite für Übersetzung neu öffnen")}
                Text("Ein erneutes Öffnen verwirft eventuell Seiteneingaben. Es sendet keine Übersetzungsanfrage.",style=MaterialTheme.typography.bodySmall)
            }
            if(direct && connected && unavailable==null && bridge==null && !inProgress) {
                PreferenceSwitch("Nur sichtbaren Lesetext prüfen",preferExcerpt) { preferExcerpt=it }
            }
            if(localMode && !localLoading && localChoice!=null && bridge==null && !inProgress) {
                if(mustReview) {
                    ArticleApproval.siteReviewNotice(url)?.let {Text(it,style=MaterialTheme.typography.bodySmall)}
                    Text("Nur die sichtbaren Textstellen werden lokal zur Freigabe angezeigt.",style=MaterialTheme.typography.bodySmall)
                } else {
                    PreferenceSwitch("Nur sichtbaren Ausschnitt prüfen",preferExcerpt) { checked ->
                        preferExcerpt=checked
                        if(checked) { enableAuto=false;siteAuto?.pauseForReview(origin) }
                    }
                }
            }
            if(localMode&&!visibleOnly&&siteAuto!=null&&tab.permission==null&&tab.paired==null) {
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
        providerMenu=null)
}

// Pending or uncertain renderer writes must settle. Already applied sections retain undo.
internal fun canReloadStoppedPage(state:WorldState,sections:Int,halted:Boolean):Boolean =
    halted && sections==0 && (state==WorldState.Ready || state==WorldState.Review)
