package dev.harwbrowse

import dev.harwbrowse.translation.Document
import dev.harwbrowse.translation.Semantic
import dev.harwbrowse.translation.WorldPolicy
import java.security.MessageDigest

// Trusted native inputs only. Never deserialize these from an app job, chat, page or tool.
// BrowserPolicy v1 / NetworkPolicy v1: the only supported recipient is local and offline.
// Neither readiness of a web route nor a translation permit authorizes AI disclosure.
internal enum class AiOperation { Observe, LocalFind }
internal enum class AiActor { Root, Explorer, Child, Worker, TranslationJob }
internal enum class AiTransport { InProcess, Peer, Provider, Unknown }
internal enum class AiPrivacy { Normal, Private, Unknown }
internal enum class AiRule { Inherit, Deny, AskOnce }
internal enum class AiSupport { Verified, Unverified, Unsupported, Revoked }
internal enum class AiEffect { Applied, Pending, Failed, Unknown }
internal enum class AiSource { PublicVisibleOriginal, Form, Sensitive, Hidden, Translated, Unknown }

// Identity equality also pins the authenticated channel and independent browser grant.
// The host replaces these local handles on reconnect, cancellation or re-issuance.
internal class AiChannel
internal class AiGrant {
    private val used = java.util.concurrent.atomic.AtomicBoolean()
    fun reserve() = used.compareAndSet(false, true)
}
internal data class AiSubject(
    val tenant: String, val owner: String, val user: String, val device: String,
    val installation: String, val session: String, val principal: String,
    val actor: AiActor, val channel: AiChannel
) {
    override fun toString() = "AiSubject(redacted)"
}

internal data class AiFence(
    val boot: String, val policy: Long, val profile: Long, val catalog: Long,
    val grants: Long, val network: Long, val route: Long, val isolation: Long,
    val permission: Long, val cancellation: Long, val evidence: Long
) {
    fun valid() = boot.isNotBlank() && listOf(policy, profile, catalog, grants, network,
        route, isolation, permission, cancellation, evidence).all { it in 1L until Long.MAX_VALUE }
    override fun toString() = "AiFence(redacted)"
}

// Exact scope checked against the host's independently sampled foreground document.
internal data class AiScope(
    val subject: AiSubject, val profile: String, val partition: String, val tab: String,
    val surface: EngineSlot, val lease: String, val top: String, val requester: String,
    val frame: String, val fence: AiFence
) {
    override fun toString() = "AiScope(redacted)"
}

// The article bridge can reuse its attempt key across multiple reads. Bind both
// permission and classification to one native Document instance. Only the foreground
// owner keeps that original alive. Grants must not extend the lifetime of page text.
internal class AiCapture(document: Document) {
    private val original = java.lang.ref.WeakReference(document)
    // Document is a data class with List fields. A read-only List may still have a
    // mutable backing list. Reject replacement even if the new rows compare equal.
    // Keep only weak identities so this grant cannot retain any original strings.
    private val rows = document.segments.takeIf { it.size in 1..8 }
        ?.map { java.lang.ref.WeakReference(it) }.orEmpty()
    private val bindings = document.admission.slots.takeIf { it.size in 1..8 }
        ?.map { java.lang.ref.WeakReference(it) }.orEmpty()

    fun matches(document: Document): Boolean {
        if (original.get() !== document || rows.isEmpty() || rows.size != bindings.size ||
            document.segments.size != rows.size || document.admission.slots.size != rows.size)
            return false
        return rows.indices.all {
            rows[it].get() === document.segments[it] &&
                bindings[it].get() === document.admission.slots[it]
        }
    }
}

internal data class AiPermission(
    val grant: AiGrant, val capture: AiCapture, val scope: AiScope, val operation: AiOperation,
    val transport: AiTransport, val expiresAt: Long,
    val global: AiRule, val profile: AiRule, val site: AiRule,
    val support: AiSupport, val effect: AiEffect,
    val hostAllows: Boolean, val toolAllows: Boolean
) {
    override fun toString() = "AiPermission(redacted)"
}

// A list of labels alone could survive a reordered or replaced projection.
// Bind each decision to the exact native capture, including its original source hash.
internal data class AiClassification(
    val scope: AiScope, val capture: AiCapture, val slot: SourceSlot, val source: AiSource
) {
    override fun toString() = "AiClassification(redacted)"
}

internal data class AiLive(
    val scope: AiScope, val permission: AiPermission?, val privacy: AiPrivacy,
    val foregroundUnlocked: Boolean, val committedUrl: String,
    val document: Document, val sources: List<AiClassification>
) {
    override fun toString() = "AiLive(redacted)"
}

internal object AiAccessPolicy {
    // LocalAccessPrompt renders the reviewed bytes directly. Reject invisible
    // formatting (including bidi overrides), malformed UTF-16 and line separators
    // on every displayed field. Never rewrite the approved text.
    fun reviewLiteral(text: String) = WorldPolicy.literal(text) && singleLine(text)

    private fun recipientLabel(value: String) =
        value.length in 1..128 && value == value.trim() && value.isNotBlank() &&
            singleLine(value) && java.text.Normalizer.isNormalized(value, java.text.Normalizer.Form.NFC)

    private fun singleLine(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val point = Character.codePointAt(value, index)
            when (Character.getType(point)) {
                Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
                Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt() -> return false
            }
            index += Character.charCount(point)
        }
        return true
    }

    // Read on the native owner thread. Freeze every mutable collection before review.
    // The host must positively classify each source before calling this port. Text
    // heuristics are only a second rejection barrier, never proof of public content.
    fun snapshot(live: AiLive, operation: AiOperation, channel: AiChannel, now: Long): AiLive? {
        val s = live.scope
        val who = s.subject
        val p = live.permission ?: return null
        if (who.channel !== channel || who.actor !in setOf(AiActor.Root, AiActor.Explorer) ||
            who.owner != who.user || !recipientLabel(who.principal) ||
            !live.foregroundUnlocked || live.privacy != AiPrivacy.Normal ||
            p.scope != s || p.operation != operation || p.transport != AiTransport.InProcess ||
            p.support != AiSupport.Verified || p.effect != AiEffect.Applied ||
            !p.hostAllows || !p.toolAllows || now < 0 || now >= p.expiresAt ||
            !s.fence.valid()) return null
        val rules = listOf(p.global, p.profile, p.site)
        if (AiRule.Deny in rules || AiRule.AskOnce !in rules) return null
        if (listOf(who.tenant, who.owner, who.device, who.installation, who.session,
                who.principal, s.partition, s.tab, s.lease, s.surface.surfaceRef).any {
                it.isBlank() || it.length > 256 || it.any { c -> c.isISOControl() }
            }) return null
        if (s.tab != s.surface.surfaceRef || s.profile != "normal" || s.frame != "top" || s.requester != s.top ||
            s.surface.epoch !in 1L until Long.MAX_VALUE ||
            s.surface.revision !in 1L until Long.MAX_VALUE ||
            !ArticleApproval.eligibleUrl(live.committedUrl, s.top)) return null

        val d = live.document
        val a = d.admission
        val memory = d.memory.binding.scope
        if (!p.capture.matches(d) || d.schema != 1 || d.origin != s.top || a.frame != s.frame ||
            a.surface != s.surface || a.lease != s.lease || a.generation !in 0L until Long.MAX_VALUE ||
            memory.profile != s.profile || memory.kind != ScopeStore.Kind.Site ||
            memory.id != s.top || d.memory.through != null ||
            listOf(a.group, a.attempt, a.resolutionStamp, a.permit).any { it.isBlank() } ||
            a.dependencies.isNotEmpty() || d.segments.size !in 1..8 ||
            a.slots.size != d.segments.size || live.sources.size != d.segments.size) return null

        val sources = live.sources.toList()
        val slots = a.slots.toList()
        val segments = d.segments.toList()
        if (sources.size != segments.size || slots.size != segments.size || segments.size !in 1..8) return null
        var previous = 0L
        for ((i, segment) in segments.withIndex()) {
            val slot = slots[i]
            val proof = sources[i]
            if (proof.source != AiSource.PublicVisibleOriginal || proof.scope != s ||
                proof.capture !== p.capture || proof.slot != slot) return null
            if (segment.semantic != Semantic.Prose && segment.semantic != Semantic.Heading ||
                segment.text.length > 240 || !reviewLiteral(segment.text) ||
                slot.alias != "n$i" || slot.bindingId <= previous || slot.bindingId > 4096 ||
                slot.protectedParent != slot.bindingId || slot.revision != a.generation ||
                slot.sourceHash != sourceHash(segment.text)) return null
            previous = slot.bindingId
        }
        return live.copy(sources = sources, document = d.copy(segments = segments,
            admission = a.copy(slots = slots, dependencies = emptyMap())))
    }

    // Same original UTF-8 digest as IsolatedWorldArticleBridge. Never exported.
    private fun sourceHash(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}
