package dev.harwbrowse

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*
import org.json.JSONArray

// User-authored notebook only. Never assign a Harw work or attest reading from a URL.
// A website is an additional restriction. A path, tab group or URL never
// decides membership of a story. Legacy rows remain notebook-only.
internal data class TermSite(val origin:String,val targetCode:String) {
    fun valid()=origin.length<=261 && directOrigin(origin)==origin &&
        targetCode.matches(Regex("[a-z]{2,3}(-[A-Za-z0-9]{2,8})*"))
}
internal data class TermScope(val series:String,val work:String,val edition:String,val language:String,
                             val site:TermSite?=null) {
    fun valid()=listOf(series,work,edition,language).all(::shortTerm) && (site==null || site.valid())
}
private fun shortTerm(s:String)=s.length in 1..72 && s==s.trim() && s.isNotBlank() &&
    s.none {it.isISOControl() || it in "<>@"}
internal data class LocalTerm(val scope:TermScope,val section:String,val kind:String,val source:String,val value:String) {
    fun encode():String {
        require(scope.valid() && kind in kinds && listOf(section,source,value).all(::shortTerm))
        val row=JSONArray(listOf(scope.series,scope.work,scope.edition,scope.language,section,kind,source,value))
        scope.site?.let { row.put(it.origin).put(it.targetCode) }
        return row.toString()
    }
    companion object {
        val kinds=listOf("Name","Alias","Begriff","Beziehung","Fakt")
        fun decode(line:String):LocalTerm {
            val a=JSONArray(line)
            val site=when(a.length()) {
                8 -> null
                10 -> TermSite(a.getString(8),a.getString(9))
                else -> error("Invalid glossary row")
            }
            val item=LocalTerm(TermScope(a.getString(0),a.getString(1),a.getString(2),a.getString(3),site),
                a.getString(4),a.getString(5),a.getString(6),a.getString(7))
            require(item.encode()==line)
            return item
        }
    }
}
// In-process snapshots are never serialized. Deleting the vault can reset its
// counter to zero, so a numeric revision alone cannot authorize a later edit.
internal class NotebookRevision {
    var incarnation by mutableStateOf(Any())
        private set
    private var erasing=false
    fun open(pending:Boolean):Any {
        check(!pending && !erasing)
        return incarnation
    }
    fun validate(expected:Any,revision:Long,current:Long,pending:Boolean) {
        check(expected===open(pending) && revision==current && revision in 0L until Long.MAX_VALUE)
    }
    fun forget(mark:(Boolean)->Boolean,delete:()->Boolean):Boolean {
        erasing=true
        incarnation=Any()
        // The marker contains no scope or content and is cleared only after
        // key and file deletion are both confirmed. Retry erasure on failure.
        val ok=runCatching { mark(true) && delete() && mark(false) }.getOrDefault(false)
        erasing=!ok
        return ok
    }
}

internal object LocalTerms {
    private val revision=NotebookRevision()
    private fun pending(c:Context)=c.getSharedPreferences("harw.terms.lifecycle",Context.MODE_PRIVATE)
    private const val ERASE="erase-pending"
    val incarnation get()=revision.incarnation
    // Revoke lookups before *any* write, including a failed save or key erase.
    // This is separate from the durable revision used to coordinate edits.
    var lookupGeneration by mutableStateOf(Any())
        private set
    fun deletionPending(c:Context)=pending(c).getBoolean(ERASE,false)
    private val vault=LocalVault("harw.normal.manual-terms.v1") { lines ->
        lines.size<=129 && (lines.isEmpty() || runCatching {
            require(lines.first().toLong()>0)
            lines.drop(1).forEach {LocalTerm.decode(it)}
        }.isSuccess)
    }
    class Snapshot(val revision:Long,val scope:TermScope,val section:String,val rows:List<LocalTerm>,
        val incarnation:Any)
    // Reveal only section labels within this user-selected story and site.
    // No inferred order, remembered page grant or automatic future lookup.
    data class Section(val scope:TermScope,val section:String,val revision:Long,val incarnation:Any) {
        fun current(snapshot:Snapshot)=scope==snapshot.scope && section==snapshot.section &&
            revision==snapshot.revision && incarnation===snapshot.incarnation
    }
    internal fun choices(rows:List<LocalTerm>,site:TermSite,series:String,work:String,
                         version:Long,token:Any):List<Section> {
        require(site.valid() && shortTerm(series) && shortTerm(work))
        return rows.filter {
            it.scope.site==site && it.scope.series==series && it.scope.work==work && it.kind!="Fakt"
        }.map {Section(it.scope,it.section,version,token)}.distinct()
    }
    @Synchronized fun sections(c:Context,site:TermSite,series:String,work:String):List<Section> {
        val token=revision.open(deletionPending(c))
        val lines=checkNotNull(vault.read(c))
        return choices(lines.drop(1).map(LocalTerm::decode),site,series,work,
            lines.firstOrNull()?.toLong()?:0L,token)
    }
    // Exact manually selected section only. No inferred through-position or cross-edition reuse.
    fun select(rows:List<LocalTerm>,scope:TermScope,section:String)=
        rows.filter {it.scope==scope && it.section==section}
    @Synchronized fun read(c:Context,scope:TermScope,section:String):Snapshot {
        require(scope.valid() && shortTerm(section))
        val token=revision.open(pending(c).getBoolean(ERASE,false))
        val lines=checkNotNull(vault.read(c))
        return Snapshot(lines.firstOrNull()?.toLong()?:0,scope,section,
            select(lines.drop(1).map(LocalTerm::decode),scope,section),token)
    }
    @Synchronized fun edit(c:Context,expected:Snapshot,item:LocalTerm,remove:Boolean):Snapshot {
        require(item.scope==expected.scope && item.section==expected.section)
        val marker=pending(c).getBoolean(ERASE,false)
        check(expected.incarnation===revision.open(marker))
        val lines=checkNotNull(vault.read(c))
        revision.validate(expected.incarnation,expected.revision,lines.firstOrNull()?.toLong()?:0L,marker)
        if(remove) require(item in expected.rows)
        val rows=lines.drop(1).map(LocalTerm::decode).filterNot {
            it.scope==item.scope && it.section==item.section && it.kind==item.kind && it.source==item.source
        }.toMutableList()
        if(!remove) rows.add(item)
        require(rows.size<=128)
        lookupGeneration=Any()
        check(vault.save(c,listOf((expected.revision+1).toString())+rows.map {it.encode()}))
        return read(c,item.scope,item.section)
    }
    @Synchronized fun erase(c:Context):Boolean {
        lookupGeneration=Any()
        return revision.forget(
            { active -> pending(c).edit().putBoolean(ERASE,active).commit() },
            { vault.delete(c) }
        )
    }
}

@Composable internal fun TermNotebook(c:Context) {
    val scope=rememberCoroutineScope()
    val fields=remember {mutableStateListOf("","","","","","","")}
    var bindSite by remember {mutableStateOf(false)}
    var origin by remember {mutableStateOf("")}
    var target by remember {mutableStateOf(Target.Deutsch)}
    fun resetSelection() {
        fields[5]=""
        fields[6]=""
    }
    var kind by remember {mutableStateOf(LocalTerm.kinds.first())}
    var snapshot by remember {mutableStateOf<LocalTerms.Snapshot?>(null)}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf(false)}
    var confirm by remember {mutableStateOf(false)}
    var enabled by remember {mutableStateOf(false)}
    val generation=LocalTerms.incarnation
    LaunchedEffect(generation) {
        if(snapshot?.incarnation!==generation) {
            snapshot=null
            origin=""
            bindSite=false
            fields.indices.forEach {fields[it]=""}
            confirm=false
        }
    }
    fun runEdit(action:()->LocalTerms.Snapshot?) {
        if(busy) return
        busy=true; error=false
        scope.launch {
            try {
                val result=withContext(Dispatchers.IO){action()}
                snapshot=result?.takeIf {it.incarnation===LocalTerms.incarnation}
            }
            catch(e:CancellationException){throw e}
            catch(_:Exception){snapshot=null;error=true}
            finally {busy=false}
        }
    }
    Text("Lokales Glossar · nur dieses Android-App-Profil")
    Text("Manuelle Notizen werden verschlüsselt auf diesem Gerät gespeichert. Nur der gewählte Abschnitt wird angezeigt. Kein automatischer Versand oder Abgleich mit Harw.")
    if(LocalTerms.deletionPending(c))
        Text("Die letzte Löschung wurde nicht bestätigt. Wiederhole die Löschung, um das Glossar wieder zu öffnen.")
    PreferenceSwitch("Glossar für diese Ansicht öffnen",enabled) {
        if(!busy) { enabled=it; snapshot=null; origin=""; bindSite=false; fields.indices.forEach {i->fields[i]=""} }
    }
    if(enabled) {
        PreferenceSwitch("Für den Vergleich auf einer Website speichern",bindSite) {
            if(!busy) { bindSite=it; snapshot=null; resetSelection() }
        }
        if(bindSite) {
            Text("Gib die genaue HTTPS-Adresse ohne Pfad ein. Beim direkten API-Übersetzen kannst du diesen Abschnitt auf derselben Website erneut auswählen. Beziehungen bleiben persönliche Hinweise.")
            OutlinedTextField(origin,{value->
                origin=value
                snapshot=null
                resetSelection()
            },Modifier.fillMaxWidth(),enabled=!busy,singleLine=true,label={Text("Website · https://lesen.example.org")})
            if(origin.isNotEmpty() && (directOrigin(origin)!=origin || !ArticleApproval.eligibleUrl(origin+"/",origin)))
                Text("Gib eine unterstützte HTTPS-Website ohne Pfad, Port oder abschließenden Schrägstrich ein.")
            TargetLanguagePicker(target,!busy) { choice ->
                target=choice
                snapshot=null
                resetSelection()
            }
        } else Text("Notizen ohne Website bleiben nur hier im Glossar.")
        listOf("Serie","Werk","Ausgabe","Quellsprache","Abschnitt","Ausdruck","Eintrag").forEachIndexed { i,label ->
            OutlinedTextField(fields[i],{v->
                fields[i]=if(i<5) v else v.take(72)
                if(i<5) {snapshot=null;resetSelection()}
            },Modifier.fillMaxWidth(),enabled=!busy,singleLine=true,label={Text(label)})
            if(i==4) {
                val site=if(bindSite) TermSite(origin,target.code) else null
                val binding=TermScope(fields[0],fields[1],fields[2],fields[3],site)
                val section=fields[4]
                MenuRow("history","Abschnitt öffnen",!busy && binding.valid() && shortTerm(section) &&
                    (site==null || ArticleApproval.eligibleUrl(origin+"/",origin))) {
                    runEdit {LocalTerms.read(c,binding,section)}
                }
            }
        }
        LocalTerm.kinds.forEach { k -> FilterChip(kind==k,{kind=k},{Text(k)},enabled=!busy) }
        snapshot?.takeIf {it.incarnation===generation}?.let { current ->
            val row=LocalTerm(current.scope,current.section,kind,fields[5],fields[6])
            MenuRow("edit","Speichern oder korrigieren",!busy && shortTerm(row.source) && shortTerm(row.value)) {
                runEdit {LocalTerms.edit(c,current,row,false)}
            }
            current.rows.forEach { item ->
                Text("${item.kind} · ${item.source} → ${item.value}")
                MenuRow("edit","Bearbeiten",!busy){kind=item.kind;fields[5]=item.source;fields[6]=item.value}
                MenuRow("close","Eintrag löschen",!busy){runEdit {LocalTerms.edit(c,current,item,true)}}
            }
        }
    }
    if(error) Text("Änderung nicht bestätigt. Abschnitt neu öffnen oder Löschung erneut versuchen.")
    MenuRow("close",if(confirm)"Alle lokalen Glossare endgültig löschen" else "Alle lokalen Glossare löschen",!busy) {
        if(!confirm) confirm=true else {
            confirm=false;enabled=false;snapshot=null;fields.indices.forEach {fields[it]=""}
            runEdit {check(LocalTerms.erase(c)); null}
        }
    }
    if(confirm) TextButton({confirm=false}) {Text("Abbrechen")}
}
