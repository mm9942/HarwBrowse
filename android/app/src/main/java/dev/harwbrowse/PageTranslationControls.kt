package dev.harwbrowse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.semantics.Role as UiRole
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.harwbrowse.translation.PageJobPipeline
import dev.harwbrowse.translation.PageJobStep
import dev.harwbrowse.translation.TranslationJobObservation
import dev.harwbrowse.translation.TranslationJobState

/**
 * Mount in the existing tab overlay above the measured dock, keyed to the document.
 * With directConsent the primary button confirms the disclosed page request. No text or credentials enter this UI.
 * Supply only the job for this tab and slot. Delivered does not mean applied to the page.
 */
@Composable
internal fun BoxScope.PageTranslationControls(
    origin:String,
    sourceLanguage:String?,
    target:Target,
    providerLabel:String?,
    unavailable:String?,
    job:PageJobPipeline?,
    applied:Boolean,
    chooseTarget:(Target)->Unit,
    chooseProvider:()->Unit,
    review:()->Unit,
    dismiss:()->Unit,
    refresh:(()->Unit)?=null,
    cancel:((TranslationJobObservation)->Unit)?=null,
    restoreOriginal:(()->Unit)?=null,
    directConsent:String?=null,
    directStatus:String?=null,
    stopDirect:(()->Unit)?=null,
    reviewLabel:String?=null,
    idleNotice:String?=null,
    reloadStoppedPage:(()->Unit)?=null,
    jobMenu:(@Composable ()->Unit)?=null,
    providerMenu:(@Composable ()->Unit)?=null
) {
    if(directOrigin(origin)!=origin) {
        LaunchedEffect(origin) {dismiss()}
        return
    }
    val c=MaterialTheme.colorScheme
    val observed=job?.progress
    val step=job?.step
    val canObserve=step==PageJobStep.Submitted || step==PageJobStep.ObserveOnly
    val running=!applied && unavailable.isNullOrBlank() && canObserve && observed?.state==TranslationJobState.Running
    val canStop=canObserve && cancel!=null && observed!=null && observed.state in setOf(
        TranslationJobState.Pending,TranslationJobState.Ready,TranslationJobState.Running,TranslationJobState.Blocked)
    val idle=job==null && !applied && directStatus==null && stopDirect==null
    val canRestore=applied && restoreOriginal!=null
    val canReload=job==null && !applied && stopDirect==null && directStatus!=null && reloadStoppedPage!=null
    val hasActiveAction=stopDirect!=null || canRestore || canStop || canReload
    val hasProvider=!providerLabel.isNullOrBlank()
    val status=when {
        directStatus!=null -> directStatus
        applied -> "Übersetzung auf dieser Seite"
        !unavailable.isNullOrBlank() -> unavailable
        step==PageJobStep.Delivered -> "Seitenprüfung ausstehend"
        step==PageJobStep.Committed -> "Ergebnis hinterlegt"
        step==PageJobStep.Prepared -> "Freigabe ausstehend"
        observed?.state==TranslationJobState.Cancelled -> "Übersetzung gestoppt"
        observed?.state==TranslationJobState.Failed -> "Übersetzung fehlgeschlagen"
        step==PageJobStep.Closed -> "Auftrag geschlossen"
        idle -> idleNotice
        else -> when(observed?.state) {
            TranslationJobState.Ready -> "Bereit"
            TranslationJobState.Pending -> "Wartet auf Freigabe oder Fortsetzung"
            TranslationJobState.Running -> "Übersetzung läuft"
            TranslationJobState.Completed -> "Auftrag abgeschlossen"
            TranslationJobState.Blocked -> "Übersetzung blockiert"
            else -> "Status unbestätigt"
        }
    }
    var expanded by remember(origin,target,idle) {mutableStateOf(false)}
    // Start each actionable phase at the top, without jumping on every progress update.
    val scroll=key(origin,idle,stopDirect!=null,canRestore,canStop) {rememberScrollState()}
    BackHandler {if(expanded) expanded=false else dismiss()}
    if(stopDirect==null) Box(Modifier.matchParentSize().clickable(
        interactionSource=remember {MutableInteractionSource()},indication=null,onClick=dismiss
    ).clearAndSetSemantics {})
    BoxWithConstraints(Modifier.align(Alignment.BottomCenter).padding(horizontal=12.dp,vertical=10.dp)
        .widthIn(max=440.dp).fillMaxWidth()) {
        val stack=maxWidth<316.dp || LocalDensity.current.fontScale>1.2f
        val cap=if(maxHeight<330.dp)maxHeight else minOf(maxHeight,maxOf(232.dp,maxHeight*.62f))
        Surface(Modifier.fillMaxWidth().heightIn(max=cap).semantics {paneTitle="Seite übersetzen"},
            shape=RoundedCornerShape(22.dp),color=c.surfaceContainer,
            border=BorderStroke(1.dp,c.outlineVariant),shadowElevation=3.dp) {
            Column(Modifier.verticalScroll(scroll).padding(start=14.dp,end=10.dp,bottom=10.dp,top=6.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalContentColor provides c.primary) { Glyph("translate",Modifier.size(21.dp)) }
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Text("Seite übersetzen",Modifier.semantics {heading()},fontSize=16.sp,lineHeight=21.sp,
                            fontWeight=FontWeight.SemiBold)
                        Text(origin,fontSize=13.sp,lineHeight=18.sp,color=c.onSurfaceVariant)
                    }
                    ActionIcon("close",if(stopDirect!=null) "Anhalten und schließen" else "Übersetzung ausblenden",action=dismiss)
                }
                // Keep stop and undo ahead of long status messages, even with large text.
                if(hasActiveAction) {
                    val action=Modifier.fillMaxWidth().padding(end=4.dp,top=4.dp).heightIn(min=48.dp)
                    when {
                        stopDirect!=null -> OutlinedButton(stopDirect,action) {Text("Anhalten")}
                        canRestore && restoreOriginal!=null -> Button(restoreOriginal,action) {Text("Original anzeigen")}
                        canStop && observed!=null && cancel!=null ->
                            OutlinedButton({cancel(observed)},action) {Text("Stoppen")}
                    }
                }
                if(running || stopDirect!=null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=8.dp,end=4.dp),
                    color=c.primary,trackColor=c.primaryContainer)
                Row(Modifier.fillMaxWidth().padding(end=4.dp,top=8.dp,bottom=4.dp)
                    .background(c.surfaceContainerLow,RoundedCornerShape(15.dp)).padding(horizontal=10.dp,vertical=4.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(sourceLanguage?.takeIf {it.isNotBlank()} ?: "Seitensprache",Modifier.weight(1f),
                        fontSize=14.sp,lineHeight=19.sp,maxLines=2,overflow=TextOverflow.Ellipsis,color=c.onSurfaceVariant)
                    Glyph("forward",Modifier.size(16.dp))
                    if(idle) {
                        Box(Modifier.weight(1f)) {
                            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clip(RoundedCornerShape(12.dp))
                                .clickable(role=UiRole.Button,onClickLabel="Zielsprache ändern") {expanded=!expanded},
                                verticalAlignment=Alignment.CenterVertically) {
                                Text(target.name,Modifier.weight(1f),fontSize=14.sp,fontWeight=FontWeight.Medium,
                                    lineHeight=19.sp,color=c.primary,maxLines=2,overflow=TextOverflow.Ellipsis)
                                Glyph(if(expanded)"up" else "down",Modifier.size(16.dp))
                            }
                        }
                    } else Text(target.name,Modifier.weight(1f).padding(vertical=8.dp),color=c.primary,
                        fontSize=14.sp,lineHeight=19.sp)
                }
                if(expanded && idle) {
                    // Same window as the page. A focused popup could invalidate a live grant.
                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                        Target.entries.forEach { choice ->
                            Row(Modifier.fillMaxWidth().heightIn(min=48.dp).selectable(choice==target,
                                role=UiRole.RadioButton,onClick={expanded=false;if(choice!=target)chooseTarget(choice)}),
                                verticalAlignment=Alignment.CenterVertically) {
                                RadioButton(selected=choice==target,onClick=null)
                                Text(choice.name,Modifier.padding(start=10.dp),fontSize=15.sp)
                            }
                        }
                    }
                }
                if(idle && directConsent!=null && unavailable.isNullOrBlank() && hasProvider)
                    Text(directConsent,Modifier.padding(top=8.dp,end=6.dp),fontSize=13.sp,lineHeight=18.sp)
                if(status!=null) {
                    Text(status,Modifier.padding(top=6.dp,bottom=6.dp,end=8.dp).semantics { liveRegion=LiveRegionMode.Polite },
                        fontSize=14.sp,lineHeight=20.sp,color=c.onSurface)
                }
                if(canReload && reloadStoppedPage!=null) {
                    OutlinedButton(reloadStoppedPage,Modifier.fillMaxWidth().padding(end=4.dp).heightIn(min=48.dp)) {
                        Text("Seite erneut öffnen")
                    }
                }
                jobMenu?.invoke()
                @Composable fun provider(modifier:Modifier) {
                    Row(modifier.heightIn(min=48.dp).clip(RoundedCornerShape(12.dp))
                        .then(if(idle)Modifier.clickable(role=UiRole.Button,onClick=chooseProvider) else Modifier),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        if(idle) Glyph("settings",Modifier.size(17.dp))
                        Text(providerLabel?.takeIf {it.isNotBlank()} ?: (if(idle)"Anbieter wählen" else "Anbieter unbekannt"),Modifier.weight(1f),
                            fontSize=13.sp,lineHeight=18.sp,color=if(idle)c.primary else c.onSurfaceVariant,
                            maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                }
                @Composable fun primary() {
                    when {
                        idle && hasProvider && unavailable.isNullOrBlank() ->
                            Button(review,Modifier.heightIn(min=48.dp)) {
                                Text(reviewLabel ?: if(directConsent!=null) "Kostenpflichtig übersetzen" else "Übersetzen")
                            }
                        step==PageJobStep.Prepared && unavailable.isNullOrBlank() ->
                            Button(review,Modifier.heightIn(min=48.dp)) {Text("Prüfen")}
                    }
                }
                if(hasActiveAction) provider(Modifier.fillMaxWidth())
                else if(providerMenu!=null && idle) providerMenu()
                else if(idle || stack) {
                    Surface(Modifier.fillMaxWidth().padding(end=4.dp,top=6.dp), shape=RoundedCornerShape(16.dp),
                        color=c.surfaceContainerLow) { provider(Modifier.fillMaxWidth().padding(horizontal=12.dp)) }
                    if(idle && hasProvider && unavailable.isNullOrBlank()) {
                        Button(review,Modifier.fillMaxWidth().padding(end=4.dp,top=8.dp).heightIn(min=50.dp)) {
                            Text(reviewLabel ?: if(directConsent!=null) "Kostenpflichtig übersetzen" else "Übersetzen")
                        }
                    } else Box(Modifier.align(Alignment.End)) {primary()}
                } else Row(Modifier.fillMaxWidth().padding(end=4.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    provider(Modifier.weight(1f))
                    primary()
                }
                if(canObserve && refresh!=null) TextButton(refresh,Modifier.heightIn(min=48.dp)) {Text("Status prüfen")}
            }
        }
    }
}
