package dev.harwbrowse

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Test

class BrowserContentInsetsTest {
    private val density=Density(1f)
    @Test fun cameraCutoutIsNeverCoveredInImmersiveBrowser() {
        val safe=WindowInsets(left=12,top=42,right=8,bottom=18)
        val cutout=WindowInsets(left=0,top=42,right=0,bottom=0)
        val actual=browserContentInsets(safe,cutout)
        check(actual.getTop(density)==42)
        check(actual.getLeft(density,LayoutDirection.Ltr)==12)
        check(actual.getRight(density,LayoutDirection.Ltr)==8)
        check(actual.getBottom(density)==18)
    }
    @Test fun noFixedTopGapAndNoDoublePadding() {
        val none=WindowInsets(0,0,0,0)
        check(browserContentInsets(none,none).getTop(density)==0)
        val transient=WindowInsets(0,60,0,0)
        val punchHole=WindowInsets(0,42,0,0)
        check(browserContentInsets(transient,punchHole).getTop(density)==60)
        check(browserContentInsets(punchHole,transient).getTop(density)==60)
    }
    @Test fun landscapeAndCutoutEvenIfSafeDrawingHasNotPropagated() {
        val safe=WindowInsets(0,0,0,20)
        val cutout=WindowInsets(32,44,0,0)
        val actual=browserContentInsets(safe,cutout)
        check(actual.getLeft(density,LayoutDirection.Ltr)==32)
        check(actual.getTop(density)==44)
        check(actual.getBottom(density)==20)
    }
}
