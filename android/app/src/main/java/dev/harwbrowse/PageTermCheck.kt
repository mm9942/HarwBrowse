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
    private val fresh:()->Boolean, private val elapsed:()->Long,
    private var terms:List<LocalTerm>
) {
    private var owner:WorldGrant?=null
    private var started=0L
    private var last=0
    private var closed=false
    private val counts=linkedMapOf<LocalTerm,Pair<Int,Int>>()

    fun start(grant:WorldGrant):Boolean {
        if(closed || owner!=null || !fresh() || !WorldPolicy.allowed(grant) || !grant.captureAllowed ||
            !grant.shareWithPage || grant.surface!==slot || grant.url!=url ||
            grant.route.target!=target || grant.route.destination.route!="https://api.openai.com/v1/responses" ||
            grant.memory.through!=null || grant.memory.binding.scope!=
                ScopeStore.Scope("normal",ScopeStore.Kind.Site,grant.origin) ||
            grant.memory.binding.target!=(if(target==Target.Deutsch) "de" else "en")) {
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
            document.origin!=grant.origin || plan!=change.admission || plan.slots.size !in 1..8 ||
            plan.slots.size!=document.segments.size || change.expected.size!=change.replacement.size ||
            document.segments.map {it.text}!=change.expected) {
            clear()
            return
        }
        last=number
        if(document.memory!=grant.memory) return
        document.segments.forEachIndexed { i,segment ->
            if(segment.semantic!=Semantic.Prose && segment.semantic!=Semantic.Heading) return@forEachIndexed
            // A protected inline run can span links and whitespace-only nodes.
            // Never stitch it into an inferred occurrence.
            val group=plan.slots[i].protectedParent
            if(plan.slots.count {it.protectedParent==group}!=1) return@forEachIndexed
            for(term in terms) if(segment.text.contains(term.source)) {
                val (seen,matched)=counts[term] ?: (0 to 0)
                val hit=if(change.replacement[i].contains(term.value)) 1 else 0
                counts[term]=(seen+1) to (matched+hit)
            }
        }
    }

    class Match(val term:LocalTerm,val seen:Int,val matched:Int)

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
            if(!snapshot.scope.valid() || snapshot.section.isBlank()) return null
            val rows=LocalTerms.select(snapshot.rows,snapshot.scope,snapshot.section).filter {
                it.kind in setOf("Name","Alias","Begriff") &&
                    WorldPolicy.literal(it.source) && WorldPolicy.literal(it.value)
            }
            if(rows.isEmpty()) return null
            return PageTermCheck(slot,url,target,fresh,elapsed,rows)
        }
    }
}

@Composable
internal fun SelectPageTerms(context:Context,slot:EngineSlot,url:String,target:Target,
                             generation:Any,accept:(PageTermCheck)->Unit) {
    var open by remember {mutableStateOf(false)}
    if(!open) {
        TextButton({open=true}) {Text("Mit lokalem Glossar vergleichen")}
        return
    }
    val scope=rememberCoroutineScope()
    val fields=remember {mutableStateListOf("","","","","")}
    var busy by remember {mutableStateOf(false)}
    var unavailable by remember {mutableStateOf(false)}
    Text("Ordne diese Seite einmalig einem Abschnitt zu. Verglichen werden nur eigene Namen, Aliasse und Begriffe für "+target.name+". Die Einträge bleiben auf dem Gerät.",
        style=MaterialTheme.typography.bodySmall)
    listOf("Serie","Werk","Ausgabe","Quellsprache","Abschnitt").forEachIndexed {i,label ->
        OutlinedTextField(fields[i],{fields[i]=it.take(72);unavailable=false},Modifier.fillMaxWidth(),
            enabled=!busy,singleLine=true,label={Text(label)})
    }
    val binding=TermScope(fields[0],fields[1],fields[2],fields[3])
    val section=fields[4]
    if(unavailable) Text("Kein passender Abschnitt mit verwendbaren Einträgen verfügbar.")
    TextButton({
        busy=true
        scope.launch {
            try {
                val snap=withContext(Dispatchers.IO) {LocalTerms.read(context,binding,section)}
                val check=PageTermCheck.select(snap,slot,url,target,
                    {LocalTerms.lookupGeneration===generation && LocalTerms.incarnation===snap.incarnation},
                    SystemClock::elapsedRealtime)
                if(check==null) unavailable=true else accept(check)
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {unavailable=true}
            finally {busy=false}
        }
    },enabled=!busy && binding.valid() && section.isNotBlank() && section==section.trim()) {
        Text("Nur für diese Übersetzung auswählen")
    }
    TextButton({fields.indices.forEach {fields[it]=""};open=false;unavailable=false},enabled=!busy) {Text("Abbrechen")}
}
