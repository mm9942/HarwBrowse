package dev.harwbrowse

import android.content.Context
import android.os.SystemClock
import dev.harwbrowse.siwc.*
import dev.harwbrowse.translation.Preview
import dev.harwbrowse.translation.Request
import dev.harwbrowse.translation.Result
import java.security.MessageDigest
import dev.harwbrowse.translation.TranslationRoute
import dev.harwbrowse.translation.WorldGrant
import dev.harwbrowse.translation.WorldPolicy
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject
import org.json.JSONArray

internal enum class ChatGptPhase { UNAVAILABLE, DISCONNECTED, CONNECTING, CONNECTED, EXPIRED, REVOKED }
internal enum class ChatGptSignOut { CONFIRMED, LOCAL_ONLY, STORAGE_FAILED, UNAVAILABLE }
internal data class ChatGptStatus(
    val phase: ChatGptPhase, val canConnect: Boolean, val canDisconnect: Boolean,
    val models: List<PlanModel> = emptyList(),
    // Local projection revision only. The owner compares snapshots across resume.
    val revision: Long = 0,
    // Stable elapsed-clock ceiling derived by the authenticated provider, never by UI.
    val grantUntilElapsedMs: Long = 0,
    // Local HMAC alias, never a service subject or access/refresh token.
    val accountRef: String? = null
) {
    val canTranslate: Boolean get() = phase == ChatGptPhase.CONNECTED &&
        models.isNotEmpty() && grantUntilElapsedMs > 0 &&
        SystemClock.elapsedRealtime() < grantUntilElapsedMs
}

// Token exchange already caps service lifetime at one day. Bind a monotonic
// ceiling once when the exact credential and model catalog are verified.
internal fun opaquePlanAccount(seed:ByteArray,client:String,subject:String):String {
    require(seed.size==32 && client.isNotBlank() && subject.isNotBlank())
    val mac=javax.crypto.Mac.getInstance("HmacSHA256")
    mac.init(javax.crypto.spec.SecretKeySpec(seed,"HmacSHA256"))
    mac.update("harwbrowse.external-account.v1".encodeToByteArray())
    for(field in listOf(client,subject)) {
        val bytes=field.encodeToByteArray()
        mac.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
        mac.update(bytes);bytes.fill(0)
    }
    return mac.doFinal().joinToString(""){(it.toInt()and 255).toString(16).padStart(2,'0')}
}

internal fun planGrantDeadline(expires: Long, now: Long, elapsed: Long): Long {
    if (now < 0 || elapsed < 0 || expires <= now) return 0
    val seconds = expires - now
    if (seconds !in 1..86_400L) return 0
    val millis = seconds * 1000L
    return if (elapsed <= Long.MAX_VALUE - millis) elapsed + millis else 0
}

// Persist an unusable binding before spending a rotating refresh token. A crash,
// network error or interrupted commit leaves the stored grant disconnect-only.
internal fun <T> rotateGrant(binding: List<String>, saveBinding: (List<String>) -> Boolean,
                            exchange: () -> T, saveGrant: (T) -> Boolean): T {
    require(binding.size == 3 && binding.none { it.isBlank() })
    check(saveBinding(binding + "reauthorize"))
    val next = exchange()
    check(saveGrant(next))
    check(saveBinding(binding))
    return next
}

// One normal-profile owner in the browser process. No WebView, site credential,
// chat, host default or API-key fallback. Only explicit UI events start network work.
internal class ChatGptProvider private constructor(private val app: Context?) {
    constructor() : this(null)

    companion object {
        private var owner: ChatGptProvider? = null
        private val revisions = AtomicLong()

        // Provision only in a deployment eligible for the documented free local flow.
        // Never derive eligibility from a page, remote configuration or a user toggle.
        @Synchronized fun eligibleLocalApp(context: Context): ChatGptProvider =
            owner ?: ChatGptProvider(context.applicationContext).also { owner = it }

        private val registration = LocalVault("harw.normal.siwc.registration.v1") { v ->
            (v.size == 3 || (v.size == 4 && v[3] == "reauthorize")) && v[0].startsWith("urn:uuid:") && v[0].length == 45 &&
                (isSiwcClientId(v[1]) || (v[1].isEmpty() && v[2].isEmpty())) && v[2].length <= 1024
        }
        private val accountSeed=LocalVault("harw.normal.siwc.account-alias.v1") { v ->
            v.size==1 && v[0].matches(Regex("[0-9a-f]{64}"))
        }
        private val vault = LocalVault("harw.normal.siwc.grant.v1") {
            runCatching { Credentials.decode(it) }.isSuccess
        }
        private fun now() = Instant.now().epochSecond
        private fun id() = UUID.randomUUID().toString()
    }

    private val lock = Mutex()
    private val signingOut = AtomicBoolean()
    @Volatile private var activeCall: PlanPageApproval.PlanCall? = null
    private val externalEpoch=AtomicLong()
    private val activeExternalAbort=AtomicReference<(() -> Unit)?>()
    // A catalog is valid only with its exact verified registration AND access token.
    // Keep no token or account identifier in the UI projection or local compiler route.
    private fun catalogPin(record: Credentials): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        for (field in listOf(record.client, record.subject, record.accessSubject, record.scope, record.access)) {
            val bytes = field.encodeToByteArray()
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
            bytes.fill(0)
        }
        return digest.digest()
    }

    private fun externalAccountRef(context:Context,account:Credentials):String {
        val record=checkNotNull(accountSeed.read(context))
        val seed=if(record.isEmpty()) {
            val value=ByteArray(32).also{java.security.SecureRandom().nextBytes(it)}
            val encoded=value.joinToString(""){(it.toInt()and 255).toString(16).padStart(2,'0')}
            try{check(accountSeed.save(context,listOf(encoded)));value}catch(e:Throwable){value.fill(0);throw e}
        }else record.single().chunked(2).map{it.toInt(16).toByte()}.toByteArray()
        return try{opaquePlanAccount(seed,account.client,account.subject)}finally{seed.fill(0)}
    }

    private class State(val phase: ChatGptPhase, val expires: Long = 0,
                        val models: List<PlanModel> = emptyList(), val session: String = id(),
                        val revision: Long = revisions.incrementAndGet(), val catalogPin: ByteArray? = null,
                        val accountRef:String?=null) {
        val grantUntilElapsedMs = if (catalogPin != null && models.isNotEmpty())
            planGrantDeadline(expires, now(), SystemClock.elapsedRealtime()) else 0L
    }
    @Volatile private var state = State(ChatGptPhase.UNAVAILABLE)
    @Volatile private var attempt: Job? = null
    @Volatile private var selection: TranslationRoute? = null

    fun status(): ChatGptStatus {
        val seen = state
        if (signingOut.get()) return ChatGptStatus(ChatGptPhase.UNAVAILABLE, false, false,
            revision = seen.revision)
        val phase = if (seen.phase == ChatGptPhase.CONNECTED && (now() >= seen.expires ||
            (seen.grantUntilElapsedMs > 0 && SystemClock.elapsedRealtime() >= seen.grantUntilElapsedMs)))
            ChatGptPhase.EXPIRED else seen.phase
        return ChatGptStatus(phase,
            app != null && phase in setOf(ChatGptPhase.DISCONNECTED, ChatGptPhase.EXPIRED, ChatGptPhase.REVOKED),
            app != null && phase != ChatGptPhase.CONNECTING && phase != ChatGptPhase.DISCONNECTED,
            if (phase == ChatGptPhase.CONNECTED) seen.models.toList() else emptyList(), seen.revision,
            if (app != null && phase == ChatGptPhase.CONNECTED && seen.catalogPin != null)
                seen.grantUntilElapsedMs else 0L,
            if(phase==ChatGptPhase.CONNECTED && seen.catalogPin!=null && seen.models.isNotEmpty())
                seen.accountRef else null)
    }

    private fun record(context: Context): Credentials? {
        val saved = checkNotNull(vault.read(context))
        if (saved.isEmpty()) return null
        val account = Credentials.decode(saved)
        val reg = checkNotNull(registration.read(context))
        check(reg.size >= 3 && reg[1] == account.client && reg[2] == account.subject)
        return account
    }

    // Do not revive a denied or possibly consumed rotating grant on resume.
    // Keep it only for disconnect. Successful reauthorization clears the marker.
    private fun requireLogin(context: Context) {
        selection = null
        state = State(ChatGptPhase.UNAVAILABLE)
        val marked = runCatching {
            val reg = checkNotNull(registration.read(context))
            registration.save(context, reg.take(3) + "reauthorize")
        }.getOrDefault(false)
        if (marked || vault.delete(context)) state = State(ChatGptPhase.EXPIRED)
    }

    // Local restoration only. Never starts a login, renewal or model lookup on resume.
    suspend fun restore(): ChatGptStatus = withContext(Dispatchers.IO) {
        val context = app ?: return@withContext status()
        if (signingOut.get() || !lock.tryLock()) return@withContext status()
        try {
            selection = null
            state = try {
                val account = record(context)
                if (account == null) State(ChatGptPhase.DISCONNECTED)
                else if (checkNotNull(registration.read(context)).size == 4) State(ChatGptPhase.EXPIRED)
                else State(ChatGptPhase.CONNECTED, account.expiry)
            } catch (_: Exception) { State(ChatGptPhase.UNAVAILABLE) }
            status()
        } finally { lock.unlock() }
    }

    fun cancelLogin() { attempt?.cancel() }

    // The launcher belongs to native UI and must explicitly target an external system browser.
    suspend fun connect(onStage: (SiwcStage) -> Unit = {}, onRejected: () -> Unit = {}, openBrowser: (String) -> Unit): ChatGptStatus = coroutineScope {
        val context = app ?: return@coroutineScope status()
        if (!lock.tryLock()) return@coroutineScope status()
        try {
            if (!status().canConnect) return@coroutineScope status()
            val old = state
            selection = null
            attempt = currentCoroutineContext().job
            state = State(ChatGptPhase.CONNECTING)
            try {
                val reg = withContext(Dispatchers.IO) {
                    checkNotNull(registration.read(context)).ifEmpty {
                        listOf("urn:uuid:" + id(), "", "").also { check(registration.save(context, it)) }
                    }
                }
                val next = signInWithChatgpt(reg[0], reg[1].takeIf { it.isNotEmpty() }, reg[2].takeIf { it.isNotEmpty() },
                    openBrowser, onStage, onRejected) { issued ->
                    if (reg[1].isEmpty()) check(registration.save(context, listOf(reg[0], issued, "")))
                    else check(reg[1] == issued)
                }
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable + Dispatchers.IO) {
                    val binding = listOf(reg[0], next.client, next.subject)
                    check(registration.save(context, binding + "reauthorize"))
                    check(vault.save(context, next.encode()))
                    check(registration.save(context, binding))
                    state = State(ChatGptPhase.CONNECTED, next.expiry)
                    onStage(SiwcStage.Stored)
                }
            } catch (e: CancellationException) {
                if (state.phase == ChatGptPhase.CONNECTING) state = old
                throw e
            } catch (failure: SiwcFailure) {
                state = old
                throw failure
            } catch (_: Exception) {
                state = old
                throw SiwcFailure()
            } finally { attempt = null }
            status()
        } finally { lock.unlock() }
    }

    // Prompt separately for model discovery. Serialize replacement of rotating refresh tokens.
    suspend fun loadModels(): ChatGptStatus = withContext(Dispatchers.IO) {
        val context = app ?: return@withContext status()
        if (signingOut.get() || !lock.tryLock()) return@withContext status()
        try {
            if (state.phase != ChatGptPhase.CONNECTED) return@withContext status()
            selection = null
            val binding = registration.read(context)
            if (binding == null || binding.size != 3) {
                state = State(if (binding?.size == 4) ChatGptPhase.EXPIRED else ChatGptPhase.UNAVAILABLE)
                return@withContext status()
            }
            var account = try { checkNotNull(record(context)) } catch (_: Exception) {
                state = State(ChatGptPhase.UNAVAILABLE)
                return@withContext status()
            }
            state = State(ChatGptPhase.CONNECTED, account.expiry)
            if (account.expiry <= now() + 60 && now() >= account.earliest) {
                withContext(NonCancellable) {
                    try {
                        val replacement = rotateGrant(binding,
                            saveBinding = { registration.save(context, it) },
                            exchange = { renew(account) },
                            saveGrant = { vault.save(context, it.encode()) })
                        account = replacement
                        state = State(ChatGptPhase.CONNECTED, replacement.expiry)
                    } catch (_: Exception) {
                        requireLogin(context)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (status().phase == ChatGptPhase.CONNECTED) {
                val discovered = catalog(account)
                currentCoroutineContext().ensureActive()
                state = State(ChatGptPhase.CONNECTED, account.expiry, discovered,
                    catalogPin = catalogPin(account),accountRef=if(discovered.isNotEmpty())externalAccountRef(context,account)else null)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: PlanUnauthorized) { requireLogin(context) }
        catch (_: Exception) { state = State(ChatGptPhase.CONNECTED, state.expires) }
        finally { lock.unlock() }
        status()
    }

    suspend fun disconnect(): ChatGptSignOut {
        val context = app ?: return ChatGptSignOut.UNAVAILABLE
        if (!signingOut.compareAndSet(false, true)) return ChatGptSignOut.UNAVAILABLE
        clearSelection()
        cancelLogin()
        return try {
            withContext(NonCancellable + Dispatchers.IO) {
                lock.withLock {
                    selection = null
                    state = State(ChatGptPhase.UNAVAILABLE)
                    val old = runCatching { record(context) }.getOrNull()
                    // Invalidate all local access before remote work. Retain the host and issued
                    // client binding for reauthorization, never restore tokens from another file.
                    if (!vault.delete(context)) return@withLock ChatGptSignOut.STORAGE_FAILED
                    val confirmed = old != null && runCatching { revoke(old) }.isSuccess
                    state = State(if (confirmed) ChatGptPhase.REVOKED else ChatGptPhase.DISCONNECTED)
                    if (confirmed) ChatGptSignOut.CONFIRMED else ChatGptSignOut.LOCAL_ONLY
                }
            }
        } finally { signingOut.set(false) }
    }

    // Creating a route gives no permission to send. Every selection replaces older previews.
    fun previewRoute(model: String, target: Target, limit: Usage): TranslationRoute? {
        val seen = state
        clearSelection()
        if (signingOut.get() || lock.isLocked || seen.phase != ChatGptPhase.CONNECTED || seen.expires <= now() ||
            seen.models.none { it.slug == model } || limit.requests != 1 || limit.tokens <= 0) return null
        return TranslationRoute(Destination(seen.session, "openai-chatgpt-plan", model, id()), target, limit)
            .also { selection = it }
    }

    fun clearSelection() {
        selection = null
        activeCall?.abort()
        externalEpoch.incrementAndGet()
        activeExternalAbort.getAndSet(null)?.invoke()
    }

    /** Exact account owner + catalogue revision. This is not a request approval;
     * callers must separately obtain consent and a native one-shot batch. */
    internal class ExternalLease internal constructor(
        internal val owner:ChatGptProvider,internal val accountRef:String,internal val model:String,
        internal val revision:Long,internal val epoch:Long
    )

    fun externalLease(accountRef:String,model:String):ExternalLease? {
        val seen=status()
        if(lock.isLocked||!seen.canTranslate||seen.accountRef!=accountRef||seen.models.none{it.slug==model})return null
        clearSelection()
        return ExternalLease(this,accountRef,model,seen.revision,externalEpoch.get()).takeIf(::externalLive)
    }
    fun externalLive(lease:ExternalLease):Boolean {
        val seen=status()
        return lease.owner===this && lease.epoch==externalEpoch.get() && seen.revision==lease.revision &&
            seen.canTranslate && seen.accountRef==lease.accountRef && seen.models.any{it.slug==lease.model}
    }
    fun retireExternal(lease:ExternalLease) {
        if(lease.owner===this && externalEpoch.compareAndSet(lease.epoch,lease.epoch+1)) {
            activeExternalAbort.getAndSet(null)?.invoke()
        }
    }

    /** Send exactly one previously compiled payload from the native IR owner.
     * The browser never lends credentials to the compiler, renderer or model.
     * An interrupted/uncertain transmission is never automatically repeated. */
    suspend fun externalResponse(lease:ExternalLease,input:String,instruction:String,outputLimit:Int,
                                 documentCount:Int?=null,analysisRole:PlanAnalysisRole?=null,nativeCurrent:()->Boolean):CompletedPlanText=withContext(Dispatchers.IO) {
        val context=checkNotNull(app)
        check(input.isNotBlank()&&input.encodeToByteArray().size<=192*1024&&
            instruction.length in 1..4096 && outputLimit in 1..65536)
        if(!lock.tryLock())throw PlanResponseFailure(TranslationDispatchFault.RouteUnavailable)
        val stopped=AtomicBoolean(false)
        val socket=AtomicReference<HttpsURLConnection?>()
        val abort:()->Unit={
            stopped.set(true)
            socket.get()?.let{conn->Dispatchers.IO.asExecutor().execute{runCatching{conn.disconnect()}}}
        }
        try {
            val currentState=state
            val job=currentCoroutineContext().job
            fun admit(){
                job.ensureActive()
                if(stopped.get()||state!==currentState||!externalLive(lease)||!nativeCurrent())
                    throw PlanResponseFailure(TranslationDispatchFault.RouteUnavailable)
            }
            admit()
            val account=checkNotNull(record(context))
            check(checkNotNull(registration.read(context)).size==3 && hasPlan(account.scope) &&
                account.expiry==currentState.expires &&
                MessageDigest.isEqual(checkNotNull(currentState.catalogPin),catalogPin(account)))
            check(activeExternalAbort.compareAndSet(null,abort))
            val body=externalPlanRequest(lease.model,input,instruction,documentCount,analysisRole).toString()
            check(!body.contains(account.access)&&!body.contains(account.refresh)&&!body.contains(account.identity))
            val result=suspendCancellableCoroutine<CompletedPlanText>{continuation->
                continuation.invokeOnCancellation{abort()}
                continuation.resumeWith(runCatching{
                    val stream=postPlanResponse(account.access,body.encodeToByteArray(),{socket.set(it)},::admit,::admit)
                    completedPlanText(stream,lease.model,outputLimit.toLong())
                })
            }
            admit()
            result
        }catch(e:PlanUnauthorized){requireLogin(context);throw e}
        catch(e:PlanResponseFailure){
            // Only confirmed invalid authorization requires sign-in again.
            // A 403 policy or 429 quota rejection never discards valid credentials.
            if(e.fault==TranslationDispatchFault.PlanAuth && e.httpStatus==401)requireLogin(context)
            throw e
        }
        finally{activeExternalAbort.compareAndSet(abort,null);lock.unlock()}
    }

    private var spentStamp: String? = null
    private val sender = Any()

    // Only this owner can enter the network call, even if another native caller
    // obtains a reference to the locally reviewed preview or a PlanCall.
    internal fun issuedHere(proof: Any): Boolean = proof === sender && lock.isLocked

    // Call on the foreground controller immediately after the second DOM probe.
    // Consuming the route here also prevents two approvals for one operation.
    @Synchronized fun bindPage(approval: PlanPageApproval, request: Request): (suspend () -> Result)? {
        val context = app ?: return null
        val selected = selection ?: return null
        val seen = state
        val stamp = selected.destination.stamp
        if (!status().canTranslate || seen.catalogPin == null || request.route != selected ||
            spentStamp == stamp || lock.isLocked) return null
        val call = approval.bind(this, request) ?: return null
        if (selection !== selected || state !== seen || spentStamp == stamp) return null
        spentStamp = stamp
        val once = AtomicBoolean()
        return suspend {
            if (!once.compareAndSet(false, true)) call.denied()
            else {
                val receipt = withContext(Dispatchers.IO) {
                    if (!lock.tryLock()) return@withContext call.denied()
                    try {
                        val job = currentCoroutineContext().job
                        fun checkLive(session: String, routeStamp: String) {
                            job.ensureActive()
                            check(selection === selected && state === seen && seen.session == session &&
                                stamp == routeStamp && now() < seen.expires && status().canTranslate)
                        }
                        checkLive(selected.destination.account, stamp)
                        val account = checkNotNull(record(context))
                        check(checkNotNull(registration.read(context)).size == 3)
                        check(account.expiry == seen.expires &&
                            MessageDigest.isEqual(checkNotNull(seen.catalogPin), catalogPin(account)))
                        // Never rotate or choose another credential mid-approval.
                        activeCall = call
                        suspendCancellableCoroutine<Result> { continuation ->
                            continuation.invokeOnCancellation { call.abort() }
                            continuation.resumeWith(runCatching {
                                call.execute(this@ChatGptProvider, sender, account, ::checkLive)
                            })
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: PlanUnauthorized) {
                        requireLogin(context)
                        call.unknown()
                    } catch (_: Exception) {
                        // Delivery may already have occurred. Never replay an uncertain operation.
                        call.unknown()
                    } finally {
                        activeCall = null
                        lock.unlock()
                    }
                }
                if (receipt.outcome != Outcome.Accepted) receipt
                else withContext(Dispatchers.Main.immediate) {
                    if (selection === selected && state === seen && !lock.isLocked &&
                        status().canTranslate && call.currentForDelivery()) receipt else call.unknown()
                }
            }
        }
    }

    fun review(grant: WorldGrant, shown: Preview, request: Request): ChatGptReview? {
        val route = selection ?: return null
        if (lock.isLocked || status().phase != ChatGptPhase.CONNECTED ||
            route.destination.account != state.session || grant.route != route ||
            !WorldPolicy.allowed(grant) || !ArticleApproval.eligibleForRoute(grant.url, grant.origin, route.destination.route) ||
            !grant.captureAllowed || !grant.shareWithPage || !grant.restoreAllowed ||
            grant.memory.binding.scope.profile != "normal" || request.schema != 1 ||
            shown.route != route || request.route != route || shown.digest != request.digest ||
            request.operation.isBlank() || request.digest.isBlank() || shown.index != 0 || shown.count != 1 ||
            request.rows.size !in 1..8 || shown.rows.size != request.rows.size ||
            request.rows.sumOf { it.text.length } > 4096 ||
            request.rows.indices.any { i ->
                val row = request.rows[i]
                row.id != "n$i" || row.id != shown.rows[i].id || row.text != shown.rows[i].text ||
                    !WorldPolicy.literal(row.text)
            }) return null
        return ChatGptReview {
            selection === route && !lock.isLocked && status().phase == ChatGptPhase.CONNECTED &&
                state.session == route.destination.account && it == grant
        }
    }
}

// No page data or account secrets leave this local check.
internal class ChatGptReview(private val current: (WorldGrant) -> Boolean) {
    private val used = AtomicBoolean()
    fun confirm(live: WorldGrant) = used.compareAndSet(false, true) && current(live)
}
