package dev.harwbrowse.tabs

import android.content.Context
import dev.harwbrowse.DormantTab
import dev.harwbrowse.LocalVault
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One owner per normal browser session. Call from the ledger's main thread.
 * Consent starts off each session. Never auto-import another vault or enable history.
 * Only mark user-authored captions and approved normal origins ALLOW_LAYOUT.
 */
internal class TabLedgerPersistence(private val store: Store) {
    constructor(context: Context) : this(DeviceStore(context.applicationContext))

    internal interface Store {
        val gate: Gate
        fun read(): List<String>?
        fun save(fields: List<String>): Boolean
        fun delete(): Boolean
    }

    private class DeviceStore(private val context: Context) : Store {
        override val gate get() = deviceGate
        override fun read() = vault.read(context)
        override fun save(fields: List<String>) = vault.save(context, fields)
        override fun delete() = vault.delete(context)
    }

    private companion object {
        // Serialize all owners of this process's single device vault, including activity recreation.
        val deviceGate = Gate()

        // Dedicated no-backup file, AAD and Keystore alias. Never reuse the legacy layout key.
        val vault = LocalVault("harw.normal.tab-ledger.v1") { fields ->
            fields.isNotEmpty() && TabLedger.restore(fields, true) { true } != null
        }
    }

    internal class Gate {
        val operations = Mutex()
        // The gate is process-wide. Do not keep the ledger or the policy's activity alive.
        var owner: WeakReference<TabLedger>? = null
    }

    private val gate = store.gate
    private var session: TabLedger? = null
    private var policy: ((DormantTab) -> Boolean?)? = null

    private fun anotherOwner(): Boolean = gate.owner?.get()?.let { it !== session } == true

    private fun stopWrites() {
        val previous = gate.owner?.get()
        previous?.cancelWake()
        if (session !== previous) session?.cancelWake()
        gate.owner = null
        policy = null
        session = null
    }

    private suspend fun replace(fields: List<String>): Boolean = withContext(Dispatchers.IO) {
        if (fields.isEmpty()) store.delete() else store.save(fields)
    }

    private fun checked(fields: List<String>, allowed: (DormantTab) -> Boolean?): TabLedger? {
        var uncertain = false
        val kept = TabLedger.restore(fields, true) { row ->
            val decision = allowed(row)
            if (decision == null) uncertain = true
            decision == true
        } ?: return null
        return if (uncertain) null else kept
    }

    // Only operate on the authenticated record. Never substitute the live list for a prune.
    private suspend fun prune(allowed: (DormantTab) -> Boolean?): TabLedger? {
        val fields = withContext(Dispatchers.IO) { store.read() } ?: return null
        val kept = checked(fields, allowed) ?: return null
        val remaining = kept.save(true)
        if (remaining != fields && !replace(remaining)) return null
        return kept
    }

    /**
     * Explicit durable opt-in and reconciliation. False means permanently remove this entry,
     * never a temporary UI filter. Null means unknown and aborts the entire operation.
     * Adopt the returned ledger as the sole live/sleeping owner. Null leaves writes disabled.
     */
    suspend fun enable(allowed: (DormantTab) -> Boolean?): TabLedger? = gate.operations.withLock {
        stopWrites()
        val restored = prune(allowed) ?: return@withLock null
        session = restored
        policy = allowed
        gate.owner = WeakReference(restored)
        restored
    }

    /**
     * Await on each durable grant/profile change, even before opt-in. The callback must consult
     * current grants on every invocation. Does not replay saved slots or turn on persistence.
     * A different active owner must handle this call itself. Otherwise, on false or a thrown
     * policy exception, writes remain disabled until successful reconciliation and opt-in.
     */
    suspend fun revokeDisallowed(allowed: (DormantTab) -> Boolean?): Boolean = withContext(NonCancellable) {
        gate.operations.withLock {
            if (anotherOwner()) return@withLock false
            val current = gate.owner?.get()
            stopWrites()
            if (prune(allowed) == null) return@withLock false
            if (current != null) {
                session = current
                policy = allowed
                gate.owner = WeakReference(current)
            }
            true
        }
    }

    /** Disabled and superseded owners perform no I/O. Check current grants again on every save. */
    suspend fun save(ledger: TabLedger): Boolean = gate.operations.withLock {
        if (gate.owner?.get() !== ledger || session !== ledger) return@withLock false
        val allowed = policy ?: return@withLock false
        var confirmed = false
        try {
            val filtered = checked(ledger.save(true), allowed) ?: return@withLock false
            confirmed = replace(filtered.save(true))
            confirmed
        } finally {
            if (!confirmed) stopWrites()
        }
    }

    /** Retire this owner without erasing a saved layout or fencing a newer activity. */
    suspend fun release() = withContext(NonCancellable) {
        gate.operations.withLock {
            if (gate.owner?.get() === session) gate.owner = null
            session?.cancelWake()
            session = null
            policy = null
        }
    }

    /** Use the current owner for all consent changes. A superseded caller cannot erase its successor. */
    suspend fun disable(): Boolean = withContext(NonCancellable) {
        gate.operations.withLock {
            if (anotherOwner()) return@withLock false
            stopWrites()
            withContext(Dispatchers.IO) { store.delete() }
        }
    }
}
