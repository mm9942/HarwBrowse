package dev.harwbrowse.translation

import dev.harwbrowse.Admission
import dev.harwbrowse.Destination
import dev.harwbrowse.Outcome
import dev.harwbrowse.PresentationFence
import dev.harwbrowse.Purpose
import dev.harwbrowse.Role
import dev.harwbrowse.ScopeStore
import dev.harwbrowse.Target
import dev.harwbrowse.Usage
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID

private fun digest(vararg parts: String): String {
    val hash = MessageDigest.getInstance("SHA-256")
    for (part in parts) {
        val bytes = part.toByteArray(Charsets.UTF_8)
        if (parts.size > 1) {
            for (shift in 24 downTo 0 step 8) hash.update((bytes.size ushr shift).toByte())
        }
        hash.update(bytes)
    }
    return hash.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

internal enum class Semantic { Menu, Button, Navigation, Label, Heading, Prose, Footnote }
internal class Segment(val text: String, val semantic: Semantic) {
    override fun equals(other: Any?) = other is Segment && other.text == text && other.semantic == semantic
    override fun hashCode() = 31 * text.hashCode() + semantic.hashCode()
}

// One ordered HTRL scope/block. Host keeps the original plan handle and node IDs local.
// Admission.attempt identifies this capture. Each outbound batch gets its own operation ID.
internal data class Document(
    val origin: String, val admission: Admission, val memory: ScopeStore.Key,
    val segments: List<Segment>, val schema: Int = 1
)

internal data class TranslationRoute(val destination: Destination, val target: Target, val limit: Usage) {
    val role = Role.Translate
    val purpose = Purpose.TranslationOnly
}

// Gate must come from the trusted owner, never from a page or provider.
internal data class Live(val document: Document, val route: TranslationRoute,
                         val scriptsEnabled: Boolean, val authorized: Boolean)

// Renderer-derived live dialect. The native compiler in Harwness receives
// these exact IDs, groups, roles and literals, not DOM selectors or model code.
internal data class RenderIrSlot(val id:Long,val group:Long,val semantic:Semantic,val text:String)
internal data class RenderIr(val surface:String,val navigation:String,val epoch:Long,val revision:Long,
    val slots:List<RenderIrSlot>)

internal class Literal(val id: String, val text: String)
internal class Preview internal constructor(
    val route: TranslationRoute, val digest: String, val index: Int, val count: Int,
    val rows: List<Literal>, val inlineRuns: List<IntRange> = emptyList(),
    val renderIr:RenderIr?=null
)
internal class Request internal constructor(
    val operation: String, val digest: String, val route: TranslationRoute,
    val rows: List<Literal>, val schema: Int = 1, val inlineRuns: List<IntRange> = emptyList()
)
internal class Result(
    val operation: String, val digest: String, val resolutionStamp: String,
    val outcome: Outcome, val rows: List<Literal>, val schema: Int = 1
)

internal enum class Phase {
    Review, Pending, Backpressure, Unknown, Invalid, Stale, Ready, Applying,
    Applied, Restoring, RestoreFailed, Restored
}

// Opaque local command. The trusted adapter must recheck the plan + every node and
// expected value in the same turn as the all-or-none nodeValue write.
internal class TextChange internal constructor(
    val admission: Admission, val expected: List<String>, val replacement: List<String>
)

// Owner-thread reducer. Keep one instance per protected group, discard on navigation.
// No transport, persistence, HTML, page scripting or agent capability.
internal class PageTranslation(document: Document, private val route: TranslationRoute) {
    // A replacement capture can have identical IDs and text. Bind the
    // owner's handle as well as a snapshot of its mutable collections.
    private val captured = document
    private val saved = document.copy(
        segments = document.segments.toList(),
        admission = document.admission.copy(slots = document.admission.slots.toList(),
            dependencies = document.admission.dependencies.toMap())
    )
    private val plan = saved.admission
    private val originals = saved.segments.map { it.text }
    private val fence = PresentationFence()
    private val ticket: PresentationFence.Ticket
    private val batches = mutableListOf<IntRange>()
    private val answers = mutableListOf<String>()
    private var batch = 0
    private var preview: Preview? = null
    private var pending: Request? = null
    private var writing: TextChange? = null
    private val manifest: String
    var phase = Phase.Review
        private set

    init {
        require(saved.schema == 1 && saved.origin.isNotBlank())
        require(plan.slots.size == originals.size && originals.size in 1..128)
        val d = route.destination
        require(saved.memory.binding.target == route.target.code)
        require(listOf(d.account, d.route, d.model, d.stamp).none { it.isBlank() })
        require(d.stamp == plan.resolutionStamp && route.limit.requests == 1 && route.limit.tokens > 0)
        val fields = mutableListOf("page/1", saved.origin, plan.surface.surfaceRef,
            plan.surface.epoch.toString(), plan.surface.revision.toString(), plan.frame,
            plan.lease, plan.group, plan.generation.toString(), plan.attempt, plan.permit,
            d.account, d.route, d.model, d.stamp, route.target.code, route.limit.tokens.toString(),
            route.limit.micros.toString(), plan.dependencies.size.toString())
        with(saved.memory.binding) {
            fields.addAll(listOf(scope.profile, scope.kind.name, scope.id, scope.work.orEmpty(), source, target))
            if(scope.kind==ScopeStore.Kind.ForegroundPage) {
                require(foregroundLiteralRoute(route.destination.route) && saved.memory.through==null && scope.id==plan.lease)
            } else require(saved.segments.all {
                (it.semantic in setOf(Semantic.Menu, Semantic.Navigation, Semantic.Button, Semantic.Label)) ==
                    (scope.kind == ScopeStore.Kind.SiteUi)
            })
        }
        saved.memory.through?.let {
            fields.addAll(listOf(it.edition, it.orderRevision, it.sourceRevision,
                it.chapter.toString(), it.paragraph.toString()))
        }
        plan.dependencies.toSortedMap().forEach { (key, value) -> fields.addAll(listOf(key, value.toString())) }
        // A parent may recur after a nested link. Close the entire interval
        // before placing any of its slots in a separately approved request.
        val last = plan.slots.indices.associateBy { plan.slots[it].protectedParent }
        var start = 0
        var size = 0
        var groupStart = 0
        var groupEnd = 0
        var groupSize = 0
        plan.slots.forEachIndexed { i, slot ->
            val text = originals[i]
            require(text.length in 1..4096 && text.isNotBlank() && text.toByteArray().toString(Charsets.UTF_8) == text)
            require(slot.sourceHash == digest(text) && slot.alias == "n$i")
            fields.addAll(listOf(slot.alias, slot.bindingId.toString(), slot.revision.toString(),
                slot.protectedParent.toString(), slot.sourceHash, saved.segments[i].semantic.name))
            groupEnd = maxOf(groupEnd, last.getValue(slot.protectedParent))
            groupSize += text.length
            require(i - groupStart < 16 && groupSize <= 4096) {
                "Protected group exceeds a single request"
            }
            if (i == groupEnd) {
                if (i - start >= 16 || size + groupSize > 4096) {
                    batches.add(start until groupStart)
                    start = groupStart
                    size = 0
                }
                size += groupSize
                groupStart = i + 1
                groupSize = 0
            }
        }
        batches.add(start until originals.size)
        manifest = digest(*fields.toTypedArray())
        ticket = fence.begin(plan)
    }

    private fun rows(): List<Literal> = Collections.unmodifiableList(
        batches[batch].map { Literal(plan.slots[it].alias, originals[it]) }
    )

    // Local offsets only. The manifest already binds every protected parent,
    // slot, role and original literal. Do not serialize the native identifiers.
    private fun inlineRuns(): List<IntRange> {
        val range = batches[batch]
        val positions = range.groupBy { plan.slots[it].protectedParent }
        val runs = positions.values.mapNotNull { members ->
            val first = members.first()
            val last = members.last()
            val role = saved.segments[first].semantic
            if (first == last || last - first + 1 != members.size ||
                (role != Semantic.Heading && role != Semantic.Prose) ||
                members.any { saved.segments[it].semantic != role }) null
            else (first - range.first)..(last - range.first)
        }
        return Collections.unmodifiableList(runs)
    }

    private fun current(live: Live): Boolean {
        if (live.scriptsEnabled && live.authorized && live.document === captured &&
            saved == live.document && route == live.route) return true
        invalidate()
        return false
    }

    fun invalidate() {
        preview = null
        pending = null
        fence.invalidate()
        if (phase !in setOf(Phase.Applied, Phase.RestoreFailed, Phase.Applying, Phase.Restoring, Phase.Restored)) {
            answers.clear()
            phase = Phase.Stale
        }
    }

    fun review(live: Live): Preview? {
        if (phase != Phase.Review || !current(live)) return null
        val ir=if(saved.memory.binding.scope.kind==ScopeStore.Kind.ForegroundPage && batches.size==1)
            RenderIr(plan.surface.surfaceRef,plan.lease,plan.surface.epoch,plan.surface.revision,
                Collections.unmodifiableList(plan.slots.zip(saved.segments).map { (slot, segment) ->
                    RenderIrSlot(slot.bindingId,slot.protectedParent,segment.semantic,segment.text)
                })) else null
        return Preview(route, digest(manifest, batch.toString()), batch, batches.size, rows(), inlineRuns(),ir)
            .also { preview = it }
    }

    // Only on a user gesture approving this exact preview. Rebuild rows from frozen inputs.
    fun approve(live: Live, shown: Preview): Request? {
        if (phase != Phase.Review || !current(live) || shown !== preview) return null
        val runs = inlineRuns()
        if (runs != shown.inlineRuns) { invalidate(); return null }
        preview = null
        phase = Phase.Pending
        return Request(UUID.randomUUID().toString(), shown.digest, route, rows(), inlineRuns = runs)
            .also { pending = it }
    }

    fun receive(live: Live, result: Result): Phase {
        // The result can be a duplicate from an earlier batch. The owner's
        // observation of a changed source or memory revision still counts.
        when (phase) {
            Phase.Review, Phase.Pending, Phase.Backpressure, Phase.Ready -> if (!current(live)) return phase
            else -> return phase
        }
        val request = pending ?: return phase
        if (result.operation != request.operation) return phase
        pending = null
        phase = when {
            result.schema != 1 || result.digest != request.digest ||
                result.resolutionStamp != route.destination.stamp -> Phase.Unknown
            result.outcome == Outcome.AckUnknown -> Phase.Unknown
            result.outcome == Outcome.NotProcessed && result.rows.isEmpty() -> Phase.Backpressure
            result.outcome != Outcome.Accepted -> Phase.Invalid
            else -> accept(live, result.rows)
        }
        if (phase == Phase.Invalid || phase == Phase.Unknown) {
            answers.clear()
            fence.invalidate()
        }
        return phase
    }

    // Only a trusted, definitively unprocessed attempt can be retried. No timer or loop.
    fun retry(live: Live): Preview? {
        if (phase != Phase.Backpressure || !current(live)) return null
        phase = Phase.Review
        return review(live)
    }

    private fun accept(live: Live, values: List<Literal>): Phase {
        val range = batches[batch]
        if (values.size != range.count()) return Phase.Invalid
        for ((offset, row) in values.withIndex()) {
            if (row.id != plan.slots[range.first + offset].alias ||
                row.text.length !in 1..4096 || row.text.isBlank() ||
                row.text.toByteArray().toString(Charsets.UTF_8) != row.text ||
                row.text.any { it == '<' || it == '>' || (it.isISOControl() && it !in "\n\t") }
            ) return Phase.Invalid
            answers.add(row.text)
        }
        batch++
        if (batch < batches.size) return Phase.Review
        val ordered = answers.mapIndexed { i, text -> plan.slots[i].alias to text }
        return if (fence.resume(ticket, live.document.admission, live.authorized, ordered) == null)
            Phase.Invalid else Phase.Ready
    }

    fun apply(live: Live): TextChange? {
        if (phase != Phase.Ready || !current(live)) return null
        phase = Phase.Applying
        return change(originals, answers)
    }

    // Local restoration needs no export grant. The renderer must still verify identity and values.
    fun restore(surface: dev.harwbrowse.EngineSlot, scriptsEnabled: Boolean): TextChange? {
        if (phase != Phase.Applied && phase != Phase.RestoreFailed) return null
        if (!scriptsEnabled || surface !== plan.surface) {
            phase = Phase.RestoreFailed
            return null
        }
        phase = Phase.Restoring
        return change(answers, originals)
    }

    private fun change(before: List<String>, after: List<String>) =
        TextChange(plan.copy(slots = Collections.unmodifiableList(plan.slots),
            dependencies = Collections.unmodifiableMap(plan.dependencies)),
            Collections.unmodifiableList(before.toList()), Collections.unmodifiableList(after.toList())).also { writing = it }

    // Report only a definite write or definite no-write, never guess after a lost callback.
    fun complete(change: TextChange, written: Boolean): Phase {
        if (writing !== change) return phase
        writing = null
        phase = when (phase) {
            Phase.Applying -> if (written) Phase.Applied else Phase.Stale
            Phase.Restoring -> if (written) Phase.Restored else Phase.RestoreFailed
            else -> phase
        }
        return phase
    }
}
