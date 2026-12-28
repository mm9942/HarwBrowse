package dev.harwbrowse

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import androidx.compose.ui.unit.dp

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w500dp-h920dp")
class ChatPanelEntryTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun icon(label:String) {
        ui.onNodeWithContentDescription(label).performClick()
        ui.mainClock.advanceTimeBy(600)
    }

    private fun bounds()=ui.onNodeWithTag("chat-panel").fetchSemanticsNode().boundsInRoot
    private fun compare(actual:Rect,expected:Rect) {
        check(abs(actual.left-expected.left)<=2f && abs(actual.right-expected.right)<=2f &&
            abs(actual.top-expected.top)<=2f && abs(actual.bottom-expected.bottom)<=2f) {
            "Expected $expected, observed $actual"
        }
    }

    @Test fun dragAllEdgesKeepsOppositeEdgeAndDraft() {
        icon("Menü")
        ui.onNodeWithText("Chat").performScrollTo().performClick()
        ui.waitForIdle()
        ui.onNode(hasSetTextAction()).performTextInput("Lokaler Entwurf")
        icon("Fenster")
        ui.mainClock.autoAdvance=false
        val step=24f*ui.activity.resources.displayMetrics.density
        val before=bounds()
        ui.onNodeWithContentDescription("Chatfenster").performTouchInput {
            swipe(center,center-Offset(step,step),240)
        }
        ui.mainClock.advanceTimeBy(400)
        compare(bounds(),before.translate(Offset(-step,-step)))
        for(x in -1..1) for(y in -1..1) {
            if(x==0 && y==0) continue
            val start=bounds()
            val edge=ui.onNodeWithTag("chat-edge-$x-$y",useUnmergedTree=true)
            val delta=Offset(-x*step,-y*step)
            edge.performTouchInput {swipe(center,center+delta,240)}
            ui.mainClock.advanceTimeBy(400)
            compare(bounds(),Rect(start.left+if(x<0)step else 0f,start.top+if(y<0)step else 0f,
                start.right-(if(x>0)step else 0f),start.bottom-(if(y>0)step else 0f)))
            edge.performTouchInput {swipe(center,center-delta,240)}
            ui.mainClock.advanceTimeBy(400)
            compare(bounds(),start)
        }
        val last=bounds()
        icon("Blase");icon("Chat öffnen")
        compare(bounds(),last)
        icon("Vollbild")
        ui.onNodeWithText("Lokaler Entwurf").assertExists()
        ui.onNodeWithContentDescription("An Harw senden").assertIsNotEnabled()
    }
}
