package dev.harwbrowse

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import androidx.compose.ui.unit.dp

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ChromeParityTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun shell() {
        ui.onNodeWithText("Neuer Tab").assertIsDisplayed()
        listOf("Geräteliste löschen","Ersetzen","Ausblenden","Verlauf dieser Sitzung","Noch keine Lesezeichen")
            .forEach {ui.onNodeWithText(it).assertDoesNotExist()}
        val controls=listOf("Neuer Tab","Adresse","Zurück","Vor","Tabs","Menü").map {
            ui.onNodeWithContentDescription(it).assertIsDisplayed().assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot
        }
        val address=controls[1]
        val icons=controls.filterIndexed {i,_->i!=1}
        check(icons.zipWithNext().all {(a,b)->a.right<=b.left && a.top==b.top})
        check(address.bottom<=icons.first().top)
        check(address.left<=icons.first().left && address.right>=icons.last().right)
        ui.onNodeWithContentDescription("Adresse").assertHeightIsAtLeast(52.dp)
        ui.onNodeWithContentDescription("Adresse").performClick()
        ui.onNodeWithContentDescription("Vollständige Adresse").assertIsFocused()
        ui.onNode(hasSetTextAction()).performTextInput("http://sample.onion")
        ui.onNodeWithContentDescription("Öffnen").performClick()
        ui.onNodeWithText("HTTPS-Ziel nicht verfügbar").assertExists()
    }
    @Test @Config(qualifiers="w320dp-h820dp") fun width320()=shell()
    @Test @Config(qualifiers="w390dp-h820dp") fun width390()=shell()
    @Test @Config(qualifiers="w412dp-h820dp") fun width412()=shell()
    @Test @Config(qualifiers="w500dp-h820dp") fun width500()=shell()
    @Test fun quickOrderIgnoresManagerPinAndSelection() {
        val a=TabRow("a","https://safe.invalid","A",0,8L,30L,true,"a")
        val b=a.copy(id="b",created=1,pinned=false,selected=1L)
        val newest=b.copy(id="c",created=2,origin="https://safe.invalid:9443")
        val group=quickProjection(listOf(a,b,newest),true).single()
        check(group.map {it.id}==listOf("c","b","a"))
        check(quickKey(group.first(),true)==quickKey(b,true))
        check(quickProjection(listOf(a,b),true)==listOf(listOf(b,a)))
        check(quickProjection(listOf(a,b),false)==listOf(listOf(b),listOf(a)))
    }
}
