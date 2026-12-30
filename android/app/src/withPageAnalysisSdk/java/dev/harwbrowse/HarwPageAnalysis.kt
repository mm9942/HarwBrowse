package dev.harwbrowse

import android.content.Context
import dev.harw.mobile.AndroidPlatformKeystore
import dev.harw.mobile.HarwOperationLifetime
import dev.harwbrowse.translation.RenderIr
import dev.harwbrowse.siwc.PlanAnalysisRole
import dev.harwbrowse.siwc.PlanResponseFailure
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.harw_mobile_ffi.*

/** Compiled only with a separately verified common SDK export. The host
 * never serializes findings, builds a prompt or obtains a provider key. */
internal object HarwPageAnalysis {
    // Selected only for the digest-pinned SDK that exports the verified fence.
    val available = true

    suspend fun configuration(context: Context, owner: ChatGptProvider?, approval: PageAccountApproval): PageRoleConfiguration =
        withContext(Dispatchers.IO) {
            check(HarwPageProvider.runtimeAvailable())
            val app = context.applicationContext
            val status = owner?.status()
            ProviderStore(app.filesDir.absolutePath, AndroidPlatformKeystore(app)).use { store ->
                val options = mutableMapOf<PageAnalysisRole, PageRoleOption>()
                PageAnalysisRole.entries.forEach { role ->
                    val assignment = store.appModelAssignment(role.function())
                    options[role] = when (val choice = assignment.selection) {
                        AppModelChoice.Disabled -> return@forEach
                        is AppModelChoice.Exact -> {
                            val available = !assignment.unavailable && assignment.provider == choice.provider &&
                                assignment.model == choice.model
                            PageRoleOption(HarwPageChoice(choice.provider, choice.model),
                                if (available) null else PageRoleBlock.LocalUnavailable)
                        }
                        is AppModelChoice.External -> {
                            val route = HarwPageChoice(choice.provider, choice.model, choice.account)
                            PageRoleOption(route, approval.block(route, status))
                        }
                        else -> PageRoleOption(null, PageRoleBlock.Unsupported)
                    }
                }
                PageRoleConfiguration(options)
            }
        }

    suspend fun prepare(
        context: Context, frame: RenderIr, target: String, translation: HarwPageChoice,
        roles: Set<PageAnalysisRole>, owner: ChatGptProvider?, approval: PageAccountApproval, current: () -> Boolean
    ): PageAnalysisJob {
        check(available && HarwPageProvider.runtimeAvailable())
        val retained = AtomicReference<NativeAnalysisJob?>()
        try {
            val job = withContext(Dispatchers.IO) {
                val app = context.applicationContext
                val ranges = analysisRanges(frame, roles)
                val store = ProviderStore(app.filesDir.absolutePath, AndroidPlatformKeystore(app))
                val job = try {
                    val assignments = (roles.map { it.function() } + AppFunction.TRANSLATION)
                        .associateWith { store.exact(it) }
                    check(translation == assignments.getValue(AppFunction.TRANSLATION))
                    val status = owner?.status()
                    check(approval.accepts(assignments.values, status))
                    val grants = buildList {
                        add(AdapterCapability.ANALYZE_CONTENT)
                        if (roles.any { assignments.getValue(it.function()).accountRef != null })
                            add(AdapterCapability.EXTERNAL_ANALYSIS)
                        add(if (translation.accountRef == null) AdapterCapability.TRANSLATE_DOCUMENT
                            else AdapterCapability.EXTERNAL_DOCUMENT)
                    }
                    val session = store.registerAppAdapter(AdapterManifest(1u, app.packageName, grants), grants)
                    try {
                        val fence = session.captureRoleFence(assignments.keys.toList())
                        try {
                            check(fence.isCurrent() && assignments.all { (role, expected) -> store.exact(role) == expected })
                            NativeAnalysisJob(store, session, fence, target, assignments, owner, approval, current)
                        } catch (e: Throwable) {
                            fence.close()
                            throw e
                        }
                    } catch (e: Throwable) {
                        try { session.revoke() } finally { session.close() }
                        throw e
                    }
                } catch (e: Throwable) {
                    store.close()
                    throw e
                }
                job.also {
                    retained.set(it)
                    it.prepare(frame, roles, ranges)
                }
            }
            retained.set(null)
            return job
        } finally {
            // A prompt cancellation may discard the IO dispatcher result.
            retained.getAndSet(null)?.close()
        }
    }
}

private fun PageAnalysisRole.function() = when (this) {
    PageAnalysisRole.Terminology -> AppFunction.TERMINOLOGY
    PageAnalysisRole.Continuity -> AppFunction.CONTINUITY
    PageAnalysisRole.Verification -> AppFunction.VERIFICATION
}

private fun RenderIr.content() = ContentFrame(ContentSource.PAGE, HarwPageProvider.frame(this))

private fun ProviderStore.exact(role: AppFunction): HarwPageChoice {
    val current = appModelAssignment(role)
    return when (val selection = current.selection) {
        is AppModelChoice.Exact -> {
            check(!current.unavailable && current.provider == selection.provider && current.model == selection.model)
            HarwPageChoice(selection.provider, selection.model)
        }
        // ExternalOwnerRequired is expected from the local-only resolver.
        // Live identity and catalogue checks belong to the Browser owner.
        is AppModelChoice.External -> HarwPageChoice(selection.provider, selection.model, selection.account)
        else -> error("Exact assignment required")
    }
}

private class NativeAnalysisJob(
    private val store: ProviderStore,
    private val session: AppAdapterSession,
    private val fence: RoleFence,
    private val target: String,
    private val assignments: Map<AppFunction, HarwPageChoice>,
    private val owner: ChatGptProvider?,
    private val approval: PageAccountApproval,
    private val current: () -> Boolean
) : PageAnalysisJob {
    private var analysis: AnalysisPermit? = null
    private var document: LocalDocumentPermit? = null
    private var verifier: AnalysisPermit? = null
    private lateinit var firstReview: AnalysisReview
    private lateinit var checkReview: AnalysisReview
    private lateinit var actualChecks: List<AnalysisCall>
    private lateinit var candidate: List<LocalPagePatch>
    private val translation = assignments.getValue(AppFunction.TRANSLATION)
    private var externalDocument: ExternalDocumentPermit? = null
    private val activeLease = AtomicReference<ChatGptProvider.ExternalLease?>()
    override lateinit var review: PageAnalysisReview
        private set

    // Revoke concurrently on navigation/close. Dispose handles only after
    // the last blocking native call, including a call that lost its coroutine.
    private val lifetime = HarwOperationLifetime({
        try { activeLease.getAndSet(null)?.let { it.owner.retireExternal(it) } }
        finally { try { fence.cancel() } finally { session.revoke() } }
    }, {
        try {
            try { verifier?.close() } finally { externalDocument?.close() }
        } finally {
            try { document?.close() } finally {
                try { analysis?.close() } finally {
                    try { fence.close() } finally { try { session.close() } finally { store.close() } }
                }
            }
        }
    })
    override fun close() = lifetime.close()

    override fun accountCurrent() = approval.accepts(assignments.values, owner?.status())

    // Assignment epochs are a workflow-wide snapshot, not a fresh permit.
    // The FFI check can touch the keystore and disk, so never call it on Main.
    override suspend fun rolesCurrent(): Boolean = lifetime.onIo {
        accountCurrent() && fence.isCurrent()
    }

    private suspend fun <T> leased(choice: HarwPageChoice,
        send: suspend (ChatGptProvider, ChatGptProvider.ExternalLease) -> T): T {
        val provider = checkNotNull(owner)
        check(current() && accountCurrent() && rolesCurrent() && activeLease.get() == null)
        val lease = checkNotNull(provider.externalLease(checkNotNull(choice.accountRef), choice.model))
        try {
            check(activeLease.compareAndSet(null, lease) && provider.externalLive(lease) && lease.revision == approval.providerRevision && accountCurrent())
            return send(provider, lease)
        } finally {
            activeLease.compareAndSet(lease, null)
            provider.retireExternal(lease)
        }
    }

    // externalResponse calls synchronously on Dispatchers.IO, including just
    // before writing. Query the live foreground frame only on Main. The full
    // isolated-world probe runs before transport and again before acceptance.
    private fun admitted(native: () -> Boolean): Boolean {
        if (!runBlocking(Dispatchers.Main.immediate) { current() }) return false
        return lifetime.whileActive({ false }) { accountCurrent() && fence.isCurrent() && native() && fence.isCurrent() }
    }

    private suspend fun <T> onIo(block: () -> T): T = lifetime.onIo {
        try {
            check(accountCurrent() && fence.isCurrent() && assignments.all { (role, expected) -> store.exact(role) == expected })
            val result = block()
            check(accountCurrent() && fence.isCurrent())
            result
        } catch (e: MobileException.Internal) {
            throw TranslationDispatchException(TranslationDispatchFault.fromNativeDetail(e.detail))
        }
    }

    private fun LocalDocumentReview.budget(): HarwDocumentReview {
        check(sourceLocale == "und" && targetLocale == target)
        val choice = HarwPageChoice(provider, model)
        check(assignments.getValue(AppFunction.TRANSLATION) == choice)
        return HarwDocumentReview(choice, endpoint, valuesCount.toInt(), plannedRequests.toInt(),
            totalInputBytes.toInt(), reservedOutputTokens.toInt(), parallelism.toInt())
    }

    private fun ExternalDocumentReview.budget(): HarwDocumentReview {
        check(sourceLocale == "und" && targetLocale == target && parallelism == 1u)
        check(translation == HarwPageChoice(provider, model, account))
        return HarwDocumentReview(translation, PLAN_ANALYSIS_ENDPOINT, valuesCount.toInt(), plannedRequests.toInt(),
            totalInputBytes.toInt(), reservedOutputTokens.toInt())
    }

    private fun preparePass(content: ContentFrame, patches: List<LocalPagePatch>, ranges: List<AnalysisRange>): AnalysisPermit {
        val input = AnalysisInput(content, patches)
        val tasks = ranges.map { AnalysisPartition(it.role.function(), it.first.toUInt(), it.count.toUInt()) }
        val routes = tasks.map { it.role }.distinct().mapNotNull { role ->
            val choice = assignments.getValue(role)
            choice.accountRef?.let { ExternalAnalysisRoute(role, choice.provider, it, choice.model) }
        }
        return if (routes.isEmpty()) session.prepareAnalysis("und", target, input, tasks)
        else session.prepareExternalAnalysis("und", target, input, tasks, routes)
    }

    private fun AnalysisReview.calls(ranges: List<AnalysisRange>): List<AnalysisCall> {
        check(source == ContentSource.PAGE && sourceLocale == "und" && targetLocale == target)
        check(requests.size == ranges.size && plannedRequests.toInt() == ranges.size &&
            parallelism.toInt() in 1..minOf(2, ranges.size))
        val rows = requests.zip(ranges).map { (row, expected) ->
            val role = expected.role.function()
            check(row.partition.role == role && row.partition.first.toInt() == expected.first &&
                row.partition.count.toInt() == expected.count)
            val choice = HarwPageChoice(row.provider, row.model, row.account)
            val endpoint = if (choice.accountRef == null) row.endpoint else {
                check(row.endpoint.isEmpty() && parallelism == 1u)
                PLAN_ANALYSIS_ENDPOINT
            }
            check(choice == assignments.getValue(role) && row.inputBytes.toInt() in 1..ANALYSIS_BYTES)
            AnalysisCall(expected, choice, endpoint, row.inputBytes.toInt(), row.outputLimit.toInt())
        }
        check(rows.sumOf { it.inputBytes } == totalInputBytes.toInt() &&
            rows.sumOf { it.outputLimit } == reservedOutputTokens.toInt())
        return rows
    }

    fun prepare(frame: RenderIr, roles: Set<PageAnalysisRole>,
                ranges: List<AnalysisRange>) {
        check(accountCurrent() && fence.isCurrent())
        val account = translation.accountRef
        val content = frame.content()
        val (checks, pre) = ranges.partition { it.role == PageAnalysisRole.Verification }
        val calls = mutableListOf<AnalysisCall>()
        val budget = if (pre.isEmpty()) {
            if (account == null) session.prepareDocument("und", target, content.frame)
                .also { document = it }.review().budget()
            else session.prepareExternalDocument(translation.provider, account, translation.model, "und", target, content.frame)
                .also { externalDocument = it }.review().budget()
        } else {
            val permit = preparePass(content, emptyList(), pre).also { analysis = it }
            firstReview = permit.review()
            calls += firstReview.calls(pre)
            if (account == null) session.previewDocumentWithHints(content, permit).budget()
            else session.previewExternalDocumentWithHints(translation.provider, account, translation.model, content, permit).budget()
        }
        if (checks.isNotEmpty()) {
            // No SDK verifier quote exists without a complete patch. Resolve
            // the actual route and model limit locally with an identity patch.
            // Destroy this unsent permit. Reserve the full per-call byte cap.
            val identity = content.frame.literals.map { LocalPagePatch(it.id, it.group, it.role, it.text) }
            preparePass(content, identity, checks).use { probe ->
                try {
                    calls += probe.review().calls(checks).map { it.copy(inputBytes = ANALYSIS_BYTES) }
                } finally { probe.cancel() }
            }
        }
        check(accountCurrent() && fence.isCurrent())
        review = PageAnalysisReview(frame, target, roles, budget, calls)
    }

    private suspend fun runRow(
        permit: AnalysisPermit, approved: AnalysisReview, index: Int, patches: List<LocalPagePatch>,
        capture: suspend () -> RenderIr
    ) {
        val row = approved.requests[index]
        val choice = assignments.getValue(row.partition.role)
        suspend fun input() = AnalysisInput(capture().content(), patches)
        val original = input()
        if (choice.accountRef == null) {
            onIo { permit.executeConfirmed(approved, index.toUInt(), original) }
            return
        }
        val batch = onIo { permit.takeConfirmedBatch(approved, index.toUInt(), original) }
        val receipt = batch.receipt
        val expected = if (permit === analysis) review.before[index] else actualChecks[index]
        check(reviewedExternalRow(expected, approved.reviewId, index, receipt.reviewId, receipt.index,
            HarwPageChoice(receipt.provider, receipt.model, receipt.account),
            batch.inputJson.encodeToByteArray().size, batch.outputLimit))
        check(expected.range.role.function() == row.partition.role)
        val responseRole = when (row.partition.role) {
            AppFunction.TERMINOLOGY -> PlanAnalysisRole.Terminology
            AppFunction.CONTINUITY -> PlanAnalysisRole.Continuity
            AppFunction.VERIFICATION -> PlanAnalysisRole.Verification
            else -> error("Unsupported analysis partition")
        }
        leased(choice) { provider, lease ->
            val probed = input()
            val answer = try {
                provider.externalResponse(lease, batch.inputJson, batch.instruction, batch.outputLimit.toInt(),
                    documentCount = null, analysisRole = responseRole) {
                    admitted { permit.isCurrent(probed, receipt) }
                }
            } catch (e: PlanResponseFailure) {
                throw TranslationDispatchException(e.fault, index + 1, approved.requests.size, e.httpStatus,
                    e.requestId, e.reportedTokens, e.approvedTokens, e.reasoningTokens)
            }
            val live = input()
            check(provider.externalLive(lease))
            onIo {
                check(provider.externalLive(lease))
                permit.acceptBatch(live, receipt, answer.text, answer.outputTokens.toULong())
            }
        }
    }

    override suspend fun analyze(index: Int, capture: suspend () -> RenderIr) =
        runRow(checkNotNull(analysis), firstReview, index, emptyList(), capture)

    override suspend fun finishAnalysis(fresh: RenderIr) = onIo {
        val permit = checkNotNull(analysis)
        val content = fresh.content()
        val results = permit.finishConfirmed(AnalysisInput(content, emptyList()))
        check(results.map { it.partition } == firstReview.requests.map { it.partition })
        // The same live session consumes the sealed native evidence once.
        val account = translation.accountRef
        check(accountCurrent())
        if (account == null) session.prepareDocumentWithHints(content, permit)
            .also { document = it }.review().budget()
        else session.prepareExternalDocumentWithHints(translation.provider, account, translation.model, content, permit)
            .also { externalDocument = it }.review().budget()
    }

    private suspend fun translateExternal(capture: suspend () -> RenderIr): List<LocalPagePatch> =
        leased(translation) { provider, lease ->
            val permit = checkNotNull(externalDocument)
            val budget = onIo { permit.review().budget() }
            check(review.accepts(budget))
            dispatchExternalDocumentBatches(
                requests = budget.requests,
                verify = { capture() === review.frame },
                ownerCurrent = { provider.externalLive(lease) && accountCurrent() },
                take = { index ->
                    val live = HarwPageProvider.frame(capture())
                    onIo { permit.takeConfirmedBatch(live, index.toUInt()) }
                },
                request = { batch ->
                    val live = HarwPageProvider.frame(capture())
                    provider.externalResponse(lease, batch.inputJson, batch.instruction,
                        batch.outputLimit.toInt(), batch.count.toInt()) {
                        admitted { permit.isCurrent(live) }
                    }
                },
                accept = { index, answer ->
                    val live = HarwPageProvider.frame(capture())
                    onIo {
                        check(provider.externalLive(lease))
                        permit.acceptBatch(live, index.toUInt(), answer.text, answer.outputTokens.toULong())
                    }
                }
            )
            val live = HarwPageProvider.frame(capture())
            onIo {
                check(provider.externalLive(lease))
                permit.finishConfirmed(live)
            }
        }

    override suspend fun translate(capture: suspend () -> RenderIr): List<String> {
        val frame = HarwPageProvider.frame(capture())
        candidate = if (translation.accountRef != null) translateExternal(capture) else onIo {
            val permit = checkNotNull(document)
            check(review.accepts(permit.review().budget()))
            permit.executeConfirmed(frame).patches
        }
        check(candidate.size == frame.literals.size && candidate.zip(frame.literals).all { (patch, row) ->
            patch.id == row.id && patch.group == row.group && patch.role == row.role
        })
        return candidate.map { it.value }
    }

    override suspend fun prepareChecks(fresh: RenderIr) = onIo {
        val ranges = review.checks.map { it.range }
        val permit = preparePass(fresh.content(), candidate, ranges).also { verifier = it }
        checkReview = permit.review()
        checkReview.calls(ranges).also { actualChecks = it }
    }

    override suspend fun verify(index: Int, capture: suspend () -> RenderIr) =
        runRow(checkNotNull(verifier), checkReview, index, candidate, capture)

    override suspend fun finishChecks(fresh: RenderIr) = onIo {
        val results = checkNotNull(verifier).finishConfirmed(AnalysisInput(fresh.content(), candidate))
        check(results.map { it.partition } == checkReview.requests.map { it.partition })
        results.zip(review.checks).all { (result, call) ->
            result.findings.size == call.range.count && result.findings.withIndex().all { (offset, finding) ->
                val ordinal = call.range.first + offset
                finding is AnalysisFinding.Check && finding.ordinal.toInt() == ordinal &&
                    finding.slotId == fresh.slots[ordinal].id.toULong() && finding.verdict == VerificationKind.OK
            }
        }
    }
}
