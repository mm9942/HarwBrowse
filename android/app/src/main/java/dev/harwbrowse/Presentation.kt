package dev.harwbrowse

internal interface BrowserEnginePort {
    fun navigate(address: String)
    fun reload()
    fun previous()
    fun next()
}

@JvmInline internal value class RenderTarget(val id: String)
internal data class RenderTree(val target: RenderTarget, val revision: Long, val text: String, val schema: Int = 1)
internal fun interface RendererPort { fun commit(tree: RenderTree): Boolean }

internal class StatusRenderer(private val target: RenderTarget, private val paint: (String) -> Unit) : RendererPort {
    private var last = -1L
    override fun commit(tree: RenderTree): Boolean {
        if (tree.target != target || tree.schema != 1 || tree.revision <= last) return false
        last = tree.revision
        paint(tree.text)
        return true
    }
}

internal fun compileStatus(target: RenderTarget, revision: Long, state: String, route: Decision) =
    RenderTree(target, revision, "Lokale Demo · $state · ${route.label}")

// A surface observation carries no URL, page text or scripting authority.
internal data class EngineSlot(val surfaceRef: String, val epoch: Long, val revision: Long)
internal class SurfaceCompiler(private val surface: String) {
    private var slot = EngineSlot(surface, 0, 0)
    fun observe(begin: Boolean): EngineSlot {
        slot = slot.copy(epoch = slot.epoch + if (begin) 1 else 0, revision = slot.revision + 1)
        return slot
    }
}
