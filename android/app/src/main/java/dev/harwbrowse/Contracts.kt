package dev.harwbrowse

// Trusted host supplies verified identity and edition order. No global lookup.
internal class ScopeStore {
    enum class Kind { SiteUi, Site, Topic, NovelWork, ForegroundPage }
    data class Scope(val profile:String, val kind:Kind, val id:String, val work:String? = null) {
        init {
            require(profile.isNotBlank() && id.isNotBlank())
            if (kind == Kind.NovelWork) require(!work.isNullOrBlank()) else require(work == null)
        }
    }
    data class Binding(val scope:Scope, val source:String, val target:String) {
        init { require(source.isNotBlank() && target.isNotBlank()) }
    }
    data class Position(val edition:String, val orderRevision:String, val sourceRevision:String,
                        val chapter:Long, val paragraph:Int) {
        init {
            require(listOf(edition,orderRevision,sourceRevision).none { it.isBlank() })
            require(chapter >= 0 && paragraph >= 0)
        }
        fun visibleAt(p:Position) = edition == p.edition && orderRevision == p.orderRevision &&
            sourceRevision == p.sourceRevision &&
            (chapter < p.chapter || chapter == p.chapter && paragraph <= p.paragraph)
    }
    data class Key(val binding:Binding, val through:Position? = null) {
        init { require((binding.scope.kind == Kind.NovelWork) == (through != null)) }
    }
    data class Snapshot(val revision:Long, val value:String?)
    private data class Edit(val at:Position?, val term:String, val value:String?)
    private val rows = mutableMapOf<Binding,MutableList<Edit>>()
    @Synchronized fun read(key:Key, term:String):Snapshot {
        require(term.isNotBlank())
        if(key.binding.scope.kind==Kind.ForegroundPage) return Snapshot(0,null)
        val history = rows[key.binding].orEmpty()
        val latest = history.lastOrNull {
            it.term == term && (it.at == null || it.at.visibleAt(requireNotNull(key.through)))
        }
        return Snapshot(history.size.toLong(),latest?.value)
    }
    @Synchronized fun correct(key:Key, expected:Long, term:String, value:String?):Long? {
        require(term.isNotBlank() && (value == null || value.isNotBlank()))
        if(key.binding.scope.kind==Kind.ForegroundPage) return null
        if (rows[key.binding].orEmpty().size.toLong() != expected) return null
        val history = rows.getOrPut(key.binding) { mutableListOf() }
        history.add(Edit(key.through,term,value))
        return history.size.toLong()
    }
}

internal data class SourceSlot(val alias:String, val bindingId:Long, val revision:Long,
                               val sourceHash:String, val protectedParent:Long)
internal data class Admission(val surface:EngineSlot, val frame:String, val lease:String,
    val group:String, val generation:Long, val attempt:String, val resolutionStamp:String,
    val permit:String, val dependencies:Map<String,Long>, val slots:List<SourceSlot>)

// One group per owner thread. Caller must apply synchronously to text nodes.
internal class PresentationFence {
    class Ticket internal constructor()
    private var pending:Pair<Ticket,Admission>? = null
    fun invalidate() { pending = null }
    fun begin(input:Admission):Ticket {
        invalidate()
        val slots = input.slots.toList()
        require(slots.size in 1..128)
        require(slots.all { it.alias.isNotBlank() && it.sourceHash.isNotBlank() })
        require(slots.distinctBy { it.alias }.size == slots.size)
        require(slots.distinctBy { it.bindingId }.size == slots.size)
        require(listOf(input.frame,input.group,input.lease,input.permit,input.attempt,
            input.resolutionStamp,input.surface.surfaceRef).none { it.isBlank() })
        return Ticket().also { pending = it to input.copy(slots=slots,dependencies=input.dependencies.toMap()) }
    }
    fun resume(ticket:Ticket, live:Admission, authorized:Boolean, values:List<Pair<String,String>>):List<String>? {
        val (expected,saved) = pending ?: return null
        if (expected !== ticket) return null
        invalidate()
        if (!authorized || saved != live || values.size != saved.slots.size) return null
        if (values.map { it.first } != saved.slots.map { it.alias }) return null
        val literals = values.map { it.second }
        if (literals.any { value -> value.length !in 1..4096 || value.any {
            it == '<' || it == '>' || (it.isISOControl() && it !in "\n\t")
        } }) return null
        return literals
    }
}

