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
    private fun dock(address:String) {
        val controls=listOf("Neuer Tab",address,"Einstellungen","Menü","Tabs","Schnellaktionen").map { label ->
            ui.onNodeWithContentDescription(label).assertIsDisplayed()
                .assertWidthIsAtLeast(if(label==address) 52.dp else 34.dp)
                .assertHeightIsAtLeast(if(label==address || label=="Tabs" || label=="Schnellaktionen")48.dp else 40.dp)
                .fetchSemanticsNode().boundsInRoot
        }
        check(controls.zipWithNext().all {(a,b)->a.right<=b.left &&
            kotlin.math.abs(a.center.y-b.center.y)<=1f})
        check(kotlin.math.abs(controls[4].height-controls[5].height)<=2f)
        ui.onNodeWithContentDescription("Neuer Tab").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Zurück").assertDoesNotExist()
        ui.onNodeWithContentDescription("Vor").assertDoesNotExist()
    }
    private fun shell() {
        ui.onNodeWithText("Neuer Tab").assertIsDisplayed()
        listOf("Geräteliste löschen","Ersetzen","Ausblenden","Verlauf dieser Sitzung","Noch keine Lesezeichen")
            .forEach {ui.onNodeWithText(it).assertDoesNotExist()}
        dock("Adresse")
        ui.onNodeWithContentDescription("Adresse").assertHeightIsAtLeast(52.dp)
        ui.onNodeWithContentDescription("Website-Informationen").assertDoesNotExist()
        ui.onNodeWithContentDescription("Adresse").performClick()
        dock("Vollständige Adresse")
        val field=ui.onNodeWithContentDescription("Vollständige Adresse").assertIsFocused()
        field.performTextInput("http://sample.onion")
        field.performImeAction()
        ui.onNodeWithText("HTTPS-Ziel nicht verfügbar").assertExists()
    }
    @Test @Config(qualifiers="w320dp-h820dp") fun width320()=shell()
    @Test @Config(qualifiers="w390dp-h820dp") fun width390()=shell()
    @Test @Config(qualifiers="w412dp-h820dp") fun width412()=shell()
    @Test @Config(qualifiers="w500dp-h820dp") fun width500()=shell()
    @Test @Config(qualifiers="w800dp-h360dp") fun shortLandscape()=shell()

    @Test @Config(qualifiers="w390dp-h820dp") fun menuOwnsNavigationAndNewTab() {
        ui.onNodeWithContentDescription("Menü").performClick()
        ui.onNodeWithText("Zurück").assertIsDisplayed().assertIsNotEnabled()
        ui.onNodeWithText("Vorwärts").assertIsDisplayed().assertIsNotEnabled()
        ui.onNode(hasText("Neuer Tab") and hasClickAction()).performScrollTo().assertIsEnabled().performClick()
        ui.onNodeWithContentDescription("Tabs").assert(SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"2 Tabs"))
        ui.onNodeWithContentDescription("Tabs").performClick()
        ui.onNodeWithText("Offene Tabs").assertIsDisplayed()
        ui.onNodeWithContentDescription("Tab hinzufügen").assertExists()
    }
    @Test @Config(qualifiers="w390dp-h820dp") fun outerQuickActionsAndInnerMenuAreIndependent() {
        ui.onNodeWithContentDescription("Schnellaktionen").performClick()
        ui.onNodeWithContentDescription("Chat").assertIsDisplayed()
        ui.onNodeWithText("Zurück").assertDoesNotExist()
        ui.onNodeWithContentDescription("Menü").performClick()
        ui.onNodeWithContentDescription("Erweitertes Menü").assertDoesNotExist()
        ui.onNodeWithText("Zurück").assertIsDisplayed()
        ui.onNodeWithContentDescription("Schnellaktionen").performClick()
        ui.onNodeWithText("Zurück").assertDoesNotExist()
        ui.onNodeWithContentDescription("Erweitertes Menü").performClick()
        ui.onNodeWithText("Zurück").assertIsDisplayed()
    }
    private fun rightAlignedMenu() {
        val outer = ui.onNodeWithContentDescription("Schnellaktionen").fetchSemanticsNode().boundsInRoot
        ui.onNodeWithContentDescription("Menü").performClick()
        val row = ui.onNode(hasText("Tabs verwalten") and hasClickAction())
            .performScrollTo().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        check(kotlin.math.abs(row.right - outer.right) <= 2f) {
            "Menu right edge ${row.right} must align with outer dock edge ${outer.right}"
        }
    }
    @Test @Config(qualifiers="w390dp-h820dp") fun menuAlignedRight390()=rightAlignedMenu()
    @Test @Config(qualifiers="w500dp-h820dp") fun menuAlignedRight500()=rightAlignedMenu()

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
