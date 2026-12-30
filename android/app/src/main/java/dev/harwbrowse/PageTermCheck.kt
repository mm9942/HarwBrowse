package dev.harwbrowse

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import dev.harwbrowse.translation.*
import kotlinx.coroutines.*

// A private, transient comparison. The user assigns this page to one section.
// This does not create a Work ID, change the page's scope, certify a reading
// frontier or authorize any part of the notebook for model or page disclosure.
internal class PageTermCheck private constructor(
    private val slot:EngineSlot, private val url:String, private val target:Target,
    private val site:TermSite, private val fresh:()->Boolean, private val elapsed:()->Long,
    private var terms:List<LocalTerm>
) {
    private var owner:WorldGrant?=null
    private var started=elapsed()
    private var last=0
    private var lastNode=0L
    private var closed=false
    private val counts=linkedMapOf<LocalTerm,Pair<Int,Int>>()

    fun start(grant:WorldGrant):Boolean {
        if(closed || owner!=null || elapsed()-started !in 0L until PageAllowance.DURATION || !fresh() || !WorldPolicy.allowed(grant) || !grant.captureAllowed ||
            !grant.shareWithPage || grant.surface!==slot || grant.url!=url ||
            grant.revision!=slot.revision || grant.origin!=site.origin || grant.memory.binding.source!="und" ||
            grant.route.target!=target || grant.route.destination.route!="https://api.openai.com/v1/responses" ||
            grant.memory.through!=null || grant.memory.binding.scope!=
                ScopeStore.Scope("normal",ScopeStore.Kind.Site,grant.origin) ||
            grant.memory.binding.target!=target.code) {
            clear()
            return false
        }
        started=elapsed()
        owner=grant
        return true
    }

    private fun live(grant:WorldGrant):Boolean {
        if(!closed && owner===grant && fresh() && elapsed()-started in 0L until PageAllowance.DURATION)
            return true
        clear()
        return false
    }

    // Called synchronously after both the renderer and the direct permit
    // acknowledged a write. Keep only local row counters, no page text.
    fun acknowledged(grant:WorldGrant,document:Document,change:TextChange,number:Int) {
        if(!live(grant)) return
        val plan=document.admission
        if(number!=last+1 || number !in 1..PageAllowance.MAX ||
            plan.surface!==slot || plan.permit!=grant.permit || plan.frame!="top" || plan.lease!=grant.navigation ||
            plan.resolutionStamp!=grant.route.destination.stamp || plan.generation!=grant.revision ||
            document.schema!=1 || document.origin!=site.origin || plan!=change.admission ||
            change.admission.surface!==slot || plan.slots.size !in 1..8 ||
            plan.slots.any {it.revision!=grant.revision || it.sourceHash.isBlank()} ||
            plan.slots.size!=document.segments.size || change.expected.size!=change.replacement.size ||
            document.segments.map {it.text}!=change.expected) {
            clear()
            return
        }
        for(node in plan.slots) {
            if(node.bindingId<=lastNode || node.bindingId>4096) {
                clear()
                return
            }
            lastNode=node.bindingId
        }
        last=number
        if(document.memory!=grant.memory) {
            val key=grant.memory.binding
            val ui=ScopeStore.Key(key.copy(scope=key.scope.copy(kind=ScopeStore.Kind.SiteUi)))
            if(document.memory!=ui) clear()
            return
        }
        document.segments.forEachIndexed { i,segment ->
            if(segment.semantic!=Semantic.Prose && segment.semantic!=Semantic.Heading) return@forEachIndexed
            // A protected inline run can span links and whitespace-only nodes.
            // Never stitch it into an inferred occurrence.
            val group=plan.slots[i].protectedParent
            if(plan.slots.count {it.protectedParent==group}!=1) return@forEachIndexed
            for(term in terms) if(segment.text.contains(term.source)) {
                val (seen,matched)=counts[term] ?: (0 to 0)
                // A relationship note is context for the reader. Its absence
                // from a translation says nothing about translation quality.
                val hit=if(term.kind!="Beziehung" && change.replacement[i].contains(term.value)) 1 else 0
                counts[term]=(seen+1) to (matched+hit)
            }
        }
    }

    class Match(val term:LocalTerm,val seen:Int,val matched:Int) {
        fun description()=if(term.kind=="Beziehung")
            "Eigene Beziehungsnotiz · "+term.source+" → "+term.value
        else term.source+" → "+term.value+" · "+matched+" von "+seen+" wörtlich gefunden"
    }

    fun report(grant:WorldGrant,sections:Int):List<Match>? {
        if(!live(grant) || sections<1 || last!=sections) return null
        return counts.map { (term,n) -> Match(term,n.first,n.second) }
    }

    fun clear() {
        closed=true
        counts.clear()
        terms=emptyList()
        owner=null
    }

    companion object {
        fun select(snapshot:LocalTerms.Snapshot,slot:EngineSlot,url:String,target:Target,
                   fresh:()->Boolean,elapsed:()->Long):PageTermCheck? {
            if(!fresh() || snapshot.revision<=0 || snapshot.rows.size !in 1..128) return null
            val site=snapshot.scope.site ?: return null
            if(!snapshot.scope.valid() || snapshot.section.isBlank() ||
                site.targetCode!=target.code || !ArticleApproval.eligibleUrl(url,site.origin)) return null
            val rows=LocalTerms.select(snapshot.rows,snapshot.scope,snapshot.section).filter {
                it.kind in setOf("Name","Alias","Begriff","Beziehung") &&
                    WorldPolicy.literal(it.source) && WorldPolicy.literal(it.value)
            }
            if(rows.isEmpty()) return null
            return PageTermCheck(slot,url,target,site,fresh,elapsed,rows)
        }
    }
}

@Composable
internal fun SelectPageTerms(context:Context,slot:EngineSlot,url:String,target:Target,
                             generation:Any,current:()->Boolean,accept:(PageTermCheck)->Unit) {
    val origin=directOrigin(url) ?: return
    if(!ArticleApproval.eligibleUrl(url,origin)) return
    val site=TermSite(origin,target.code)
    var open by remember {mutableStateOf(false)}
    if(!open) {
        TextButton({open=true}) {Text("Mit lokalem Glossar vergleichen")}
        return
    }
    val scope=rememberCoroutineScope()
    var series by remember {mutableStateOf("")}
    var work by remember {mutableStateOf("")}
    var choices by remember {mutableStateOf<List<LocalTerms.Section>?>(null)}
    var busy by remember {mutableStateOf(false)}
    fun fresh()=current() && LocalTerms.lookupGeneration===generation
    Text("Vergleich auf diesem Gerät · "+origin+" · "+target.name,
        style=MaterialTheme.typography.titleSmall)
    Text("Wähle einen bereits gelesenen Abschnitt aus deinem Glossar. Namen, Aliasse, Begriffe und Beziehungsnotizen bleiben auf dem Gerät. Die Übersetzung wird nicht verändert.",
        style=MaterialTheme.typography.bodySmall)
    OutlinedTextField(series,{series=it; choices=null},Modifier.fillMaxWidth(),
        enabled=!busy,singleLine=true,label={Text("Serie")})
    OutlinedTextField(work,{work=it; choices=null},Modifier.fillMaxWidth(),
        enabled=!busy,singleLine=true,label={Text("Werk")})
    TextButton({
        if(!fresh()) return@TextButton
        val selectedSeries=series
        val selectedWork=work
        busy=true
        scope.launch {
            try {
                val rows=withContext(Dispatchers.IO) {LocalTerms.sections(context,site,selectedSeries,selectedWork)}
                if(fresh()) choices=rows
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {choices=emptyList()}
            finally {busy=false}
        }
    },enabled=!busy && series.isNotBlank() && work.isNotBlank() &&
        series.length<=72 && work.length<=72 && series==series.trim() && work==work.trim()) {
        Text("Gespeicherte Abschnitte anzeigen")
    }
    if(choices?.isEmpty()==true) Text("Kein verwendbarer Abschnitt. Prüfe die Website und die Zielsprache im lokalen Glossar.")
    choices.orEmpty().forEach { choice ->
        TextButton({
            if(!fresh()) return@TextButton
            busy=true
            scope.launch {
                try {
                    val snap=withContext(Dispatchers.IO) {
                        LocalTerms.read(context,choice.scope,choice.section)
                    }
                    val token=snap.incarnation
                    val check=if(!choice.current(snap)) null else PageTermCheck.select(snap,slot,url,target,
                        {fresh() && LocalTerms.incarnation===token},SystemClock::elapsedRealtime)
                    if(check==null) choices=emptyList() else accept(check)
                } catch(e:CancellationException) {throw e}
                catch(_:Exception) {choices=emptyList()}
                finally {busy=false}
            }
        },enabled=!busy) {
            Text("Einmal vergleichen · "+choice.scope.edition+" · "+choice.scope.language+" · "+choice.section)
        }
    }
    TextButton({open=false},enabled=!busy) {Text("Abbrechen")}
}
