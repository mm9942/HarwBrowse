package dev.harwbrowse

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import androidx.compose.ui.unit.dp

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.WindowInsets
import java.io.File
import org.robolectric.annotation.GraphicsMode

// Opt-in only. Capture the isolated activity, never the desktop, clipboard or a live website.
// Use a fresh private directory per revision. No production storage or external provider setup.
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivateShellCaptureTest {
    private val revision=System.getenv("HARWBROWSE_CAPTURE_REVISION").orEmpty()
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    private fun record(width:Int,height:Int,scale:Float=1f,section:String="shell") {
        check(revision.matches(Regex("[a-f0-9]{40}")))
        val harness=File("../private-capture/PrivateShellCaptureTest.kt")
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(harness.readBytes())
            .joinToString("") {"%02x".format(it)}
        val output=File("build/private-v10/$revision/$digest/${width}x${height}-$scale/$section")
        check(output.mkdirs()) {"Use a fresh private evidence folder"}
        ui.mainClock.autoAdvance=false
        if(scale!=1f) {
            ui.runOnUiThread {
                val resources=ui.activity.resources
                val config=android.content.res.Configuration(resources.configuration)
                config.fontScale=scale
                @Suppress("DEPRECATION")
                resources.updateConfiguration(config,resources.displayMetrics)
            }
            ui.activityRule.scenario.recreate()
        }
        fun icon(name:String) {
            ui.onNodeWithContentDescription(name).performClick()
            ui.mainClock.advanceTimeBy(600)
        }
        fun click(name:String) {
            ui.onNodeWithText(name).performScrollTo().performClick()
            ui.mainClock.advanceTimeBy(600)
        }
        var fixtureFrame=false
        fun capture(name:String) {
            ui.mainClock.advanceTimeBy(600)
            ui.runOnIdle {
                val view=ui.activity.window.decorView
                val config=view.resources.configuration
                val density=view.resources.displayMetrics.density
                check(config.screenWidthDp==width && config.screenHeightDp==height && config.fontScale==scale)
                check(view.width>0 && view.height>0)
                val web=findWebView(view)
                check(web==null) {"Unexpected WebView in isolated capture"}
                val bars=view.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())
                val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    val first=bitmap.getPixel(0,0)
                    check((0 until bitmap.height step 5).any {y ->
                        (0 until bitmap.width step 5).any {x->bitmap.getPixel(x,y)!=first}
                    }) {"Uniform capture rejected"}
                    File(output,"$name.png").outputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                    }
                    File(output,"$name.txt").writeText(
                        "Robolectric API 35 native graphics, shell only, no Chromium page proof, injected presentation=$fixtureFrame\nrevision=$revision harness=$digest\n"+
                        "requestedDp=${width}x${height} actualDp=${config.screenWidthDp}x${config.screenHeightDp} webPx=${web?.width}x${web?.height}\npixels=${view.width}x${view.height} density=$density fontScale=$scale systemBars=$bars\n")
                } finally {bitmap.recycle()}
            }
        }
        ui.onNodeWithText("Neuer Tab").assertExists()
        if(section=="shell") {
        capture("home")
        icon("Adresse");capture("address");icon("Adresse schließen")
        icon("Menü");icon("Erweitertes Menü");capture("menu")
        click("Einstellungen");capture("09-settings")
        return
        }
        if(section!="fixture") {
        icon("Menü");icon("UIA-Chat")
        ui.onNode(hasSetTextAction()).performTextInput("Synthetischer Entwurf")
        capture("10-chat")
        icon("Fenster")
        if(ui.onAllNodesWithTag("chat-panel").fetchSemanticsNodes().isEmpty()) {
            check(height<=460) {"Unexpected fallback to full chat"}
            capture("11-compact-fallback")
            icon("Zur Website")
        } else {
            capture("11-panel")
            for((label,suffix) in listOf("Kompakt" to "compact","Groß" to "large","Automatisch" to "auto")) {
                if(section!=suffix) continue
                icon("Gespräche")
                ui.mainClock.autoAdvance=true
                ui.onNodeWithText(label).performScrollTo()
                ui.mainClock.autoAdvance=false
                capture("11-sizes-$suffix")
                ui.onNodeWithText(label).performClick()
                ui.mainClock.advanceTimeBy(600)
                ui.onNodeWithText("Synthetischer Entwurf").assertExists()
                capture("11-panel-$suffix")
            }
            icon("Blase")
        }
        capture("12-bubble")
        icon("Tabs");ui.onNodeWithContentDescription("Chat-Tab schließen").assertExists()
        capture("internal-tab")
        return
        }

        // MainActivity frames above are genuine app entry points. Everything below is a
        // separate presentation-only composition of the shipping UI components.
        val frame=mutableStateOf(1)
        fixtureFrame=true
        ui.runOnUiThread {
            val host=ui.activity
            host.setContent { Fixture(frame.value,host) }
        }
        fun show(index:Int) {
            ui.runOnIdle {frame.value=index}
            ui.mainClock.advanceTimeBy(600)
        }
        fun viewport()=ui.onNodeWithTag("local-page").fetchSemanticsNode().boundsInRoot
        show(1)
        ui.onNodeWithText("Favoriten").assertExists()
        capture("01-populated-home")
        show(2)
        val bounds=viewport()
        capture("02-launcher")
        show(3)
        check(viewport()==bounds)
        capture("03-dock")
        show(4)
        check(viewport()==bounds)
        ui.onNodeWithContentDescription("Erweitertes Menü").assertIsDisplayed()
        capture("04-rail")
        show(8)
        ui.onNodeWithText("Tabs verwalten").assertExists()
        capture("08-manager")
        show(5)
        ui.onNodeWithText("+2").assertExists()
        ui.onNodeWithText("Aktiv · Tab 1").assertExists()
        capture("05-group")
        icon("Weitere Tabs anzeigen")
        ui.onNodeWithText("Am Fluss · 1").assertExists()
        capture("06-expanded")
        val rest=ui.onNodeWithText("Ruhende Tabs · 1")
        if(!rest.isDisplayed()) rest.performScrollTo()
        rest.performClick()
        ui.mainClock.advanceTimeBy(600)
        ui.onNode(hasText("https://book.invalid") and hasClickAction()).performScrollTo()
        capture("07-sleeping")
        show(12)
        val launcher=ui.onNodeWithContentDescription("Browser & Tabs").fetchSemanticsNode().boundsInRoot
        val bubble=ui.onNodeWithContentDescription("UIA öffnen").fetchSemanticsNode().boundsInRoot
        check(launcher.right<=bubble.left && kotlin.math.abs(launcher.bottom-bubble.bottom)<=2*ui.activity.resources.displayMetrics.density)
        val beforeExpand=viewport()
        capture("12-launcher-bubble")
        show(13)
        check(viewport()==beforeExpand)
        val dock=ui.onNodeWithContentDescription("Menü").fetchSemanticsNode().boundsInRoot
        check(ui.onNodeWithContentDescription("UIA öffnen").fetchSemanticsNode().boundsInRoot.bottom<=dock.top)
        capture("12-dock-bubble")
    }

    @Test @Config(qualifiers="w390dp-h844dp")
    fun policyRefusalIsIndependentOfPictures() {
        ui.mainClock.autoAdvance=false
        val url="https://book.invalid/chapter/1"
        check(directOrigin(url)=="https://book.invalid" && allowsNavigation(false,url))
        val workerReady=ui.runOnIdle {
            // Read the startup decision only. Never install a client or override the decision.
            MainActivity::class.java.getDeclaredField("networkReady").apply {isAccessible=true}.getBoolean(ui.activity)
        }
        println("Synthetic HTTPS syntax accepted, worker startup ready=$workerReady")
        ui.onNodeWithContentDescription("Adresse").performClick()
        ui.mainClock.advanceTimeBy(600)
        fun refused(target:String) {
            val editor=ui.onNodeWithContentDescription("Vollständige Adresse")
            editor.performTextReplacement(target)
            ui.mainClock.advanceTimeBy(600)
            editor.assertTextEquals(target)
            ui.onNodeWithContentDescription("Öffnen").performClick()
            ui.mainClock.advanceTimeBy(600)
            ui.onNodeWithText("HTTPS-Ziel nicht verfügbar").assertExists()
            ui.onNodeWithContentDescription("Browser & Tabs").assertDoesNotExist()
            ui.runOnIdle {check(findWebView(ui.activity.window.decorView)==null)}
        }
        if(!workerReady) refused(url)
        refused("https://blocked.onion/")
    }

    private fun findWebView(view:View):WebView? {
        if(view is WebView) return view
        if(view is ViewGroup) for(i in 0 until view.childCount)
            findWebView(view.getChildAt(i))?.let {return it}
        return null
    }

    // Test composition only. Never attach a WebView, set an origin, dispatch a navigation,
    // synthesize a page commit or promote the synthetic rows to browser authority.
    @Composable
    private fun Fixture(frame:Int, activity:MainActivity) {
            val scheme = darkColorScheme(
                surface = Color(0xFF0E0D11), onSurface = Color(0xFFFFF5F9),
                surfaceContainer = Color(0xFF19161E), surfaceContainerLow = Color(0xFF151218),
                onSurfaceVariant = Color(0xFFC6B7C5), outlineVariant = Color(0xFF463746),
                primaryContainer = Color(0xFF421E36), tertiaryContainer = Color(0xFF172D25),
                onTertiaryContainer = Color(0xFFC4F0E0),
                primary = Color(0xFFFF80C2), onPrimary = Color(0xFF2B0920)
            )

        MaterialTheme(colorScheme=scheme) {
            val tabs=remember {List(3) {Tab(activity,demo=false,networkReady=false,scripts=false,historyLog=OriginHistory())}}
            DisposableEffect(tabs) {onDispose {tabs.forEach {it.dispose()}}}
            val site="https://book.invalid"
            val rows=tabs.mapIndexed {i,t->TabRow(t.id,site,"Am Fluss · ${i+1}",i,0L,1L,false,"Lesen")}
            val rest=listOf(DormantTab(site,false,"Lesen","",""))
            val session=remember {Session().also {it.current.draft="Synthetischer Entwurf"}}
            val scope=rememberCoroutineScope()
            Surface(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    val width=maxWidth
                    val height=maxHeight
                    val dock=when(frame) {
                        2,12 -> Dock.Idle
                        4 -> Dock.Quick
                        5 -> Dock.Tabs
                        else -> Dock.Expanded
                    }
                    var measured by remember {mutableStateOf(0)}
                    val bottom=with(LocalDensity.current){measured.toDp()}
                    when(frame) {
                        1 -> Box(Modifier.fillMaxSize().padding(bottom=bottom)) {
                            BrowserHome(listOf(site,"https://garden.invalid","https://river.invalid"),
                                listOf("Lesen" to tabs),listOf(site),{},{},{},{})
                        }
                        8 -> TabOverview(tabs,rows,tabs.first(),emptyList(),TabSort.Newest,"",{},{},{},{},{},
                            rest,{},{},true,false,{},{})
                        else -> {
                            Column(Modifier.fillMaxSize().testTag("local-page").verticalScroll(rememberScrollState()).padding(18.dp),
                                verticalArrangement=Arrangement.spacedBy(16.dp)) {
                                Text("Lokale Ansicht · ohne WebView",color=scheme.primary)
                                Text("Am Fluss",style=MaterialTheme.typography.headlineMedium)
                                repeat(16) {
                                    Text("Der Wind bewegt das Schilf am Ufer. Unter der Brücke gleitet ein Boot durch den Morgendunst.")
                                }
                            }
                            if(frame==12 || frame==13) Box(Modifier.fillMaxSize().padding(bottom=if(frame==13)bottom else 0.dp)) {
                                ChatLayer(ChatView.Bubble,session,scope,width,height,openTabs={}) {}
                            }
                            if(frame==4 || frame==5) Box(Modifier.fillMaxSize().padding(bottom=bottom).background(Color(0x33080710))) {
                                if(frame==4) BrowserMenu(true,false,false,false,true,false,false) {}
                                else QuickTabSwitcher(tabs,tabs.first(),rows,true,rest,true,false,{},{},{},{})
                            }
                        }
                    }
                    if(frame!=8) Box(Modifier.align(Alignment.BottomCenter).onSizeChanged {measured=it.height}) {
                        BrowserDock(dock,if(frame==1)"" else site,"",5,false,false,true,{false},frame==12 || frame==13) {}
                    }
                }
            }
        }
    }
    @Test @Config(qualifiers="w320dp-h820dp") fun narrowCompact()=record(320,820,section="compact")
    @Test @Config(qualifiers="w320dp-h820dp") fun narrowLarge()=record(320,820,section="large")
    @Test @Config(qualifiers="w320dp-h820dp") fun narrowAuto()=record(320,820,section="auto")
    @Test @Config(qualifiers="w320dp-h820dp") fun narrowFixture()=record(320,820,section="fixture")
    @Test @Config(qualifiers="w320dp-h820dp") fun narrow()=record(320,820)
    @Test @Config(qualifiers="w390dp-h844dp") fun regular()=record(390,844)
    @Test @Config(qualifiers="w412dp-h915dp") fun large()=record(412,915)
    @Test @Config(qualifiers="w500dp-h920dp") fun wide()=record(500,920)
    @Test @Config(qualifiers="w412dp-h915dp") fun enlargedText()=record(412,915,1.5f)
    @Test @Config(qualifiers="w820dp-h390dp-land") fun landscape()=record(820,390)
}
