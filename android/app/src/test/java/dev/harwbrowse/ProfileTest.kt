package dev.harwbrowse

import org.junit.Assert.*
import org.junit.Test

class ProfileTest {
    @Test fun noImplicitFallback() {
        for (m in listOf(Mode.ASK, Mode.API, Mode.SIGNIN, Mode.REMOTE)) {
            assertTrue(Profile(Mode.UIA).resolve(m) is Decision.Blocked)
        }
    }

    @Test fun explicitUiaOnly() {
        val own = Profile(Mode.OWN, cloud = true)
        assertFalse((own.resolve() as Decision.Mock).literary)
        assertTrue((own.resolve(Mode.UIA) as Decision.Mock).literary)
        assertEquals(own.resolve().label, own.copy(cloud = false).resolve().label)
    }

    @Test fun remoteRequiresPermissionAndRevision() {
        val initial = Profile(Mode.REMOTE, literary = true)
        assertNull(initial.sync(0, false))
        val updated = initial.sync(0, true)!!
        assertNull(updated.sync(0, true))
        assertTrue((updated.resolve() as Decision.Mock).literary)
        assertTrue(updated.resolve(Mode.API) is Decision.Blocked)
    }
}

class PresentationTest {
    @Test fun onlyFreshMatchingTargetsPaint() {
        val target = RenderTarget("a")
        val output = mutableListOf<String>()
        val renderer = StatusRenderer(target) { output.add(it) }
        val tree = compileStatus(target, 2, "Original", Profile().resolve())
        assertTrue(renderer.commit(tree))
        assertFalse(renderer.commit(tree))
        assertFalse(renderer.commit(tree.copy(revision = 1)))
        assertFalse(renderer.commit(tree.copy(revision = 3, schema = 2)))
        assertFalse(renderer.commit(tree.copy(revision = 3, target = RenderTarget("b"))))
        assertEquals(listOf(tree.text), output)
    }
}

class SurfaceTest {
    @Test fun retainSurfaceAcrossNavigation() {
        val compiler = SurfaceCompiler("surface")
        val start = compiler.observe(true)
        val finish = compiler.observe(false)
        assertEquals(start.epoch, finish.epoch)
        assertTrue(finish.revision > start.revision)
        val next = compiler.observe(true)
        assertTrue(next.epoch > finish.epoch)
        assertEquals(start.surfaceRef, next.surfaceRef)
    }
}
