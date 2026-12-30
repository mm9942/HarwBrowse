package dev.harwbrowse.translation

import dev.harwbrowse.Admission
import dev.harwbrowse.SourceSlot
import org.json.JSONArray
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID

/** The sole compiled-document entry to the isolated world. A positive
 * projection is the already measured foreground, never the offscreen queue. */
internal class DocumentProjection private constructor(val bound:Int,val limit:Int) {
    fun command(): JSONArray = JSONArray().put(0).put(limit).put(0).put(bound)
        .put(true).put(false).put(2)
    companion object {
        fun forGrant(grant:WorldGrant):DocumentProjection? {
            if(!grant.loadedDocument || !grant.captureAllowed || !grant.shareWithPage ||
                !WorldPolicy.allowed(grant) || !permitsSiteUi(grant)) return null
            val bounds=grant.viewport
            return if(bounds!=null) DocumentProjection(bounds.heightPermille,16)
                else DocumentProjection(-2,512)
        }
    }
}

/**
 * Browser-owned dialect of the active WebView. The document owns DOM objects.
 * Only ordered text leaves cross this boundary. An edge from a text leaf to
 * its first sibling identifies a protected group, never a DOM selector.
 *
 * The visit includes the native tab handle, committed origin, document nonce,
 * epoch, revision, recipient and target. Keep that authority out of model input.
 * RenderIr remains the compatible, strictly smaller shared SDK projection.
 */
internal class RendererPageIr private constructor(
    private val visit: WorldGrant,
    val frame: RenderIr,
    val sources: List<SourceSlot>,
    val groups: List<Group>,
    val complete: Boolean
) {
    class Group(val id: Long, val semantic: Semantic, val range: IntRange)
    val originals = Collections.unmodifiableList(frame.slots.map { it.text })

    // Count only confirmed textual differences, never infer language or
    // semantic success from whitespace at the edges of an inline fragment.
    fun changedCount(values:List<String>):Int {
        require(values.size==originals.size)
        return values.indices.count { originals[it].trim()!=values[it].trim() }
    }

    fun current(grant: WorldGrant?, undo: Boolean = false): Boolean =
        grant != null && grant.surface === visit.surface && WorldPolicy.matches(visit, grant, undo)

    fun isInventoryOf(grant:WorldGrant) = visit===grant && grant.loadedDocument

    fun excerpt(channel: String, anchor: Long): Document {
        require(!visit.loadedDocument && channel.isNotEmpty() && sources.first().bindingId > anchor)
        val plan = Admission(visit.surface, "top", visit.navigation, "article-$anchor-${sources.last().bindingId}",
            visit.revision, channel, visit.route.destination.stamp, visit.permit, emptyMap(), sources)
        val segments = Collections.unmodifiableList(frame.slots.map { Segment(it.text, it.semantic) })
        return Document(visit.origin, plan, pageScope(visit, segments), segments)
    }

    // Retain only identity and original hashes of earlier committed sections.
    // Raw originals (including indentation) stay attached to the isolated DOM.
    val bindings: List<RendererBinding> = Collections.unmodifiableList(frame.slots.mapIndexed { i, slot ->
        RendererBinding(slot.id, slot.group, slot.semantic, sources[i].sourceHash)
    })

    companion object {
        fun compile(grant: WorldGrant, rows: JSONArray, limit: Int, anchor: Long, more: Boolean): RendererPageIr {
            require(WorldPolicy.allowed(grant) && grant.captureAllowed && grant.shareWithPage)
            require(grant.memory.binding.target == grant.route.target.code)
            require(grant.surface.epoch >= 0 && grant.surface.revision >= 0 && anchor in 0L..4095L)
            if (grant.loadedDocument) require(DocumentProjection.forGrant(grant)?.limit == limit && anchor == 0L)
            else if(grant.directExcerpt()) require(anchor==0L && limit==dev.harwbrowse.DirectPageProtocol.width(grant.route.destination.model))
            else require(limit in 1..16)
            require(rows.length() in 1..limit)
            val slots = ArrayList<RenderIrSlot>(rows.length())
            val sources = ArrayList<SourceSlot>(rows.length())
            val groups = mutableListOf<Group>()
            var groupStart = 0
            var total = 0
            for (i in 0 until rows.length()) {
                val row = rows.getJSONArray(i)
                require(row.length() == 4)
                // Strict casts reject strings, booleans, floating IDs and nulls.
                val text = row.get(0) as String
                val id = (row.get(1) as Int).toLong()
                val role = semantic(row.get(2) as String)
                if(grant.directExcerpt()) require(role==Semantic.Prose || role==Semantic.Heading || role==Semantic.Footnote)
                val group = (row.get(3) as Int).toLong()
                require(id in ((slots.lastOrNull()?.id ?: anchor) + 1)..4096L && WorldPolicy.literal(text))
                val inventory = grant.loadedDocument && grant.viewport == null
                total += if (inventory) text.toByteArray(Charsets.UTF_8).size else text.length
                require(total <= (if (inventory) 128 * 1024 else 4096))
                require(validInlineMember(id, group, role, sources.lastOrNull(), slots.lastOrNull()?.semantic))
                if (group == id && i > 0) {
                    groups.add(Group(slots[groupStart].group, slots[groupStart].semantic, groupStart until i))
                    groupStart = i
                }
                slots.add(RenderIrSlot(id, group, role, text))
                sources.add(SourceSlot("n$i", id, grant.revision, rendererDigest(text), group))
            }
            groups.add(Group(slots[groupStart].group, slots[groupStart].semantic, groupStart until slots.size))
            val frame = RenderIr(grant.surface.surfaceRef, grant.navigation, grant.surface.epoch,
                grant.revision, Collections.unmodifiableList(slots))
            return RendererPageIr(grant, frame, Collections.unmodifiableList(sources),
                Collections.unmodifiableList(groups), !more)
        }
    }
}

private fun semantic(tag: String) = when (tag) {
    "p" -> Semantic.Prose
    "h" -> Semantic.Heading
    "menu" -> Semantic.Menu
    "nav" -> Semantic.Navigation
    "button" -> Semantic.Button
    "label" -> Semantic.Label
    "note" -> Semantic.Footnote
    else -> error("Unsupported text role")
}

private fun Semantic.tag() = when (this) {
    Semantic.Prose -> "p"
    Semantic.Heading -> "h"
    Semantic.Menu -> "menu"
    Semantic.Navigation -> "nav"
    Semantic.Button -> "button"
    Semantic.Label -> "label"
    Semantic.Footnote -> "note"
}

internal fun rendererDigest(text: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    val digits = "0123456789abcdef"
    return buildString(64) {
        for (byte in bytes) {
            append(digits[(byte.toInt() ushr 4) and 15])
            append(digits[byte.toInt() and 15])
        }
    }
}

internal class RendererBinding(
    val id: Long, val group: Long, val semantic: Semantic, val originalDigest: String
)

/**
 * A one-use receipt for a WebView command. This describes an asynchronous
 * operation. It does not implement the synchronous HarwRendererOwner v2 API.
 * The isolated renderer compares all IDs and before-images in the write turn.
 * Native code checks the correlated readback, including all previous sections
 * on restore. A lost, mismatched or malformed write response is uncertain.
 */
internal class RendererReceipt private constructor(
    private val slots: List<RendererBinding>, private val output: List<String>?, private val probe: Boolean,
    private val written:RendererPageIr?=null
) {
    private val ticket = UUID.randomUUID().toString()
    private var consumed = false
    private var observed = false
    private var confirmed = false

    // In-process and once only, following complete readback. A check, undo,
    // ambiguous write or another document with the same strings cannot
    // trigger an observer. No data from the observer is sent back to a model.
    fun observeApplied(grant:WorldGrant,frame:RenderIr,observe:(List<String>)->Unit):Boolean {
        if(observed || !confirmed || written==null || output==null ||
            !written.isInventoryOf(grant) || written.frame!==frame) return false
        observed=true
        observe(output)
        return true
    }

    fun evidence(): JSONArray = JSONArray().put(ticket).put(JSONArray().apply {
        for (s in slots) put(JSONArray().put(s.id).put(s.group).put(s.semantic.tag()))
    })

    fun accept(row: JSONArray, key: String): Boolean {
        check(!consumed)
        consumed = true
        require(row.length() in 3..4 && row.get(0) == key && row.get(2) == ticket)
        val accepted = row.get(1) as Boolean
        if (!accepted || probe) {
            require(row.length() == 3)
            return accepted
        }
        require(row.length() == 4)
        val actual = row.getJSONArray(3)
        require(actual.length() == slots.size)
        for (i in slots.indices) {
            val text = actual.get(i) as String
            require(WorldPolicy.literal(text))
            if (output != null) require(text == output[i])
            else require(rendererDigest(text) == slots[i].originalDigest)
        }
        confirmed=true
        return true
    }

    companion object {
        fun probe(page: RendererPageIr) = RendererReceipt(page.bindings, null, true)
        fun write(page: RendererPageIr, values: List<String>): RendererReceipt {
            val snapshot = values.toList()
            require(snapshot.size == page.bindings.size && snapshot.all(WorldPolicy::literal))
            return RendererReceipt(page.bindings, Collections.unmodifiableList(snapshot), false, page)
        }
        fun restore(committed: List<RendererBinding>): RendererReceipt {
            require(committed.size in 1..512 && committed.zipWithNext().all { (a, b) -> a.id < b.id })
            return RendererReceipt(committed.toList(), null, false)
        }
    }
}
