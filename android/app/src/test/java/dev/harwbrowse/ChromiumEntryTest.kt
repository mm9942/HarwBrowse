package dev.harwbrowse

import android.net.Uri
import android.net.http.SslCertificate
import android.webkit.WebView
import android.view.ViewGroup
import org.robolectric.shadow.api.Shadow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.*
import dev.harwbrowse.account.rememberChatGptAccount
import dev.harwbrowse.translation.WorldState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowWebView
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.util.Date
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val SOURCE="https://reading.example.org"
private const val ADDRESS="$SOURCE/page"
private const val MODEL=DirectPageProtocol.STRUCTURED

// Desktop Chromium is a test transport, not evidence of a particular Android
// system WebView, browser signature, TLS chain or Android service-worker setup.
// AndroidX delivery, window dimensions and certificate callback are simulated.
@Implements(WebView::class)
class FixtureWebView : ShadowWebView() {
    @RealObject private lateinit var web:WebView

    // Android 15 WebView delegates setFrame to the system engine, absent in
    // this runtime. Give the fixture the same base View geometry as its host.
    @Implementation
    fun setFrame(left:Int,top:Int,right:Int,bottom:Int):Boolean =
        Shadow.directlyOn<Boolean,android.view.View>(web,android.view.View::class.java,"setFrame",
            ClassParameter.from(Int::class.javaPrimitiveType,left),
            ClassParameter.from(Int::class.javaPrimitiveType,top),
            ClassParameter.from(Int::class.javaPrimitiveType,right),
            ClassParameter.from(Int::class.javaPrimitiveType,bottom))

    // Stock Robolectric has no system WebView provider to measure its surface.
    // Respect the exact bounds supplied by AndroidView; do not replace the
    // actual visible rectangle, insets, panel position or foreground checks.
    @Implementation
    fun onMeasure(width:Int,height:Int) {
        ReflectionHelpers.callInstanceMethod<Void?>(android.view.View::class.java,web,"setMeasuredDimension",
            ClassParameter.from(Int::class.javaPrimitiveType,android.view.View.MeasureSpec.getSize(width)),
            ClassParameter.from(Int::class.javaPrimitiveType,android.view.View.MeasureSpec.getSize(height)))
    }

    @Implementation
    @Suppress("DEPRECATION")
    fun getCertificate():SslCertificate=SslCertificate("CN=reading.example.org","CN=Fixture",Date(0),Date(1))
}

@Implements(WebViewFeature::class,isInAndroidSdk=false)
class FixtureFeature {
    companion object {
        @JvmStatic @Implementation
        fun isFeatureSupported(feature:String)=feature==WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD
    }
}

@Implements(WebViewCompat::class,isInAndroidSdk=false)
class FixtureChannel {
    companion object {
        lateinit var channel:ChromiumPipe
        @JvmStatic @Implementation
        fun getExecutionWorld(view:WebView,name:String):JavaScriptExecutionWorld {
            channel.worldName=name
            return JavaScriptExecutionWorld(name,view)
        }
        @JvmStatic @Implementation
        fun addWebMessageListener(view:WebView,name:String,origins:Set<String>,world:JavaScriptExecutionWorld,
                                  listener:WebViewCompat.WebMessageListener) {
            check(origins==setOf(SOURCE))
            channel.signal=name
            channel.view=view
            channel.listener=listener
        }
        @JvmStatic @Implementation
        fun addJavaScriptOnEvent(view:WebView,source:String,event:Int,origins:Set<String>,
                                 world:JavaScriptExecutionWorld):ScriptHandler {
            check(origins==setOf(SOURCE) && channel.view===view && event==WebViewCompat.INJECTION_EVENT_DOCUMENT_START)
            channel.bootstrap=source
            return ScriptHandler {}
        }
        @JvmStatic @Implementation
        fun removeWebMessageListener(view:WebView,world:JavaScriptExecutionWorld,name:String) {}
    }
}

class ChromiumPipe(executable:String):JavaScriptReplyProxy(),AutoCloseable {
    private val driver=File("../../tests/webview/isolated-world-driver.cjs").canonicalFile
    private val process=ProcessBuilder("node",driver.path).apply {
        check(driver.isFile && File(executable).isAbsolute && File(executable).canExecute())
        environment().keys.retainAll(setOf("PATH","NODE_PATH","TMPDIR","LANG"))
        environment()["HARWBROWSE_TEST_CHROMIUM"]=executable
        redirectError(ProcessBuilder.Redirect.INHERIT)
    }.start()
    private val sink=process.outputStream.bufferedWriter()
    private val source=process.inputStream.bufferedReader()
    lateinit var worldName:String
    lateinit var signal:String
    lateinit var bootstrap:String
    lateinit var listener:WebViewCompat.WebMessageListener
    lateinit var view:WebView
    var issued=0
        private set

    @Synchronized private fun send(op:String,extra:JSONObject=JSONObject()):JSONObject {
        sink.write(extra.put("op",op).toString())
        sink.newLine()
        sink.flush()
        return JSONObject(checkNotNull(source.readLine()) {"Chromium driver ended before replying"})
    }
    private fun deliver(message:JSONObject) {
        val events=message.getJSONArray("events")
        for(i in 0 until events.length()) {
            listener.onPostMessage(view,WebMessageCompat(events.getString(i)),Uri.parse(SOURCE),true,this)
        }
    }
    fun open()=deliver(send("open",JSONObject().put("url",ADDRESS).put("world",worldName)
        .put("signal",signal).put("source",bootstrap)))
    fun snapshot():JSONObject=send("inspect").getJSONObject("value")
    fun extend()=deliver(send("extend"))
    fun mutate() {
        val message=send("mutate")
        // Delay notification until Android has a chance to receive a stale response.
        // A fresh check in the Chromium write turn must independently reject it.
        check(message.has("events"))
    }
    override fun executeJavaScript(script:String,receiver:WebViewOutcomeReceiver<String,JavaScriptExecutionException>?) {
        issued++
        val r=send("issue",JSONObject().put("source",script))
        deliver(r)
        checkNotNull(receiver).onResult(JSONObject.quote(r.getString("value")))
    }
    override fun postMessage(message:String):Unit=error("unapproved API")
    override fun postMessage(message:ByteArray):Unit=error("unapproved API")
    override fun close() {
        sink.close()
        if(!process.waitFor(10,TimeUnit.SECONDS)) {
            process.destroy()
            error("Local renderer failed to close")
        }
        check(process.exitValue()==0)
        source.close()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w390dp-h720dp",instrumentedPackages=["androidx.webkit"],
    shadows=[FixtureChannel::class,FixtureFeature::class,FixtureWebView::class,RecordingWorkerController::class])
class ChromiumEntryTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private lateinit var tab:Tab
    private lateinit var pipe:ChromiumPipe
    private val requests=AtomicInteger()
    private var changeDuringDelivery=false
    private val source=listOf("港の朝","青い","小舟","が来た。","夕暮れ")
    private val target=listOf("Morgen am Hafen","Ein blaues ","Boot"," kam an.","Abend")
    private var longStory=false
    private var repeatFirst=false
    private var firstDelivery:String?=null
    private val chapter=source+listOf("レナはノアという港町に着いた。","風がやんだ。","海は静かだった。",
        "ノアという子がレナを迎えた。","澪は「","地図へ","」とささやいた。","小舟が揺れた。","雲が流れた。","灯りがともった。","波が光った。")
    private val translated=target+listOf("Rena kam in der Hafenstadt Noa-Bucht an.","Der Wind legte sich.","Das Meer war ruhig.",
        "Das Kind Noa begrüßte Rena.","澪 flüsterte: „","Zur Karte",".“","Ein Boot schaukelte.","Wolken zogen vorbei.","Ein Licht ging an.","Die Wellen glitzerten.")
    private val apiKey="local-synthetic-transport"

    // This is the only provider in this fixture. Real credentials and HTTP
    // are not used. Assert the actual serialized request before replying.
    private fun translate(key:String,body:String,consume:()->Unit):String {
        check(key==apiKey)
        consume()
        val request=requests.incrementAndGet()
        check(request in 1..(if(longStory)2 else 1))
        val raw=JSONObject(body)
        check(raw.opt("model")==MODEL && raw.getBoolean("store")==false && !raw.has("tools"))
        check(listOf(apiKey,SOURCE,"unshared","非公開","保護された場所","ATTR-NUR-LOKAL","/karte").none {it in body})
        val rows=JSONArray(raw.getString("input"))
        if(longStory) check(rows.length()==8) else check(rows.length() in 4..5)
        val offset=(request-1)*8
        val batch=fixtureBatch(body)
        for(i in 0 until rows.length()) {
            val row=rows.getJSONObject(i)
            check(row.length()==2 && row.getString("id")=="n$i" && row.getString("text")==chapter[offset+i])
            row.put("text",translated[offset+i])
        }
        if(changeDuringDelivery) pipe.mutate()
        val output=JSONObject().put("batch",batch).put("target","de").put("slots",rows).toString()
        if(request==1) firstDelivery=output else {
            check(batch!=JSONObject(checkNotNull(firstDelivery)).getString("batch"))
            val before=pipe.snapshot()
            check(before.getString("later")==target.last() &&
                before.getJSONArray("continuation").getString(3)==chapter[8])
        }
        val literal=JSONObject().put("type","output_text")
            .put("text",if(repeatFirst) checkNotNull(firstDelivery) else output)
        val message=JSONObject().put("type","message").put("role","assistant")
            .put("status","completed").put("content",JSONArray().put(literal))
        return JSONObject().put("id","local-$request").put("status","completed").put("model",MODEL)
            .put("output",JSONArray().put(message)).toString()
    }

    @Before fun open() {
        val chrome=System.getenv("HARWBROWSE_TEST_CHROMIUM")
        Assume.assumeTrue("Set HARWBROWSE_TEST_CHROMIUM to the reviewed local Chromium binary",!chrome.isNullOrBlank())
        pipe=ChromiumPipe(checkNotNull(chrome))
        FixtureChannel.channel=pipe
        val host=ui.activity
        val defaults=DirectDefaults().apply {
            select(PageProviderRoute.Direct)
            own=MODEL
            pageKey=apiKey
        }
        ui.runOnIdle {
            host.findViewById<ViewGroup>(android.R.id.content).removeAllViews()
            tab=Tab(host,false,true,true,OriginHistory())
        }
        // Let the compose rule own this composition and its frame clock.
        ui.setContent {
                MaterialTheme {
                    val plan=remember {ChatGptProvider.eligibleLocalApp(host.applicationContext)}
                    val account=rememberChatGptAccount(host.lifecycle,plan,host.getSharedPreferences("fixture",0),null)
                    val session=remember {Session()}
                    Box(Modifier.fillMaxSize()) {
                        AndroidView(factory={tab.view},modifier=Modifier.fillMaxSize())
                        if(tab.sheet) ArticleSheet(tab,defaults,session,account,plan,openSeparate={_,_,_->error("navigation")},
                            selected={it===tab},directTransport=::translate,settings={error("unexpected settings")})
                    }
                }
        }
        ui.runOnIdle {
            val view=tab.view
            val box=view.parent as ViewGroup
            val root=host.findViewById<ViewGroup>(android.R.id.content)
            check(view.width>0 && view.height>0) {
                "Missing fixture layout. Android root "+root.width+"x"+root.height+
                    " holder "+box.width+"x"+box.height+" measured "+box.measuredWidth+"x"+box.measuredHeight+
                    " web "+view.measuredWidth+"x"+view.measuredHeight
            }
            check(tab.tryNavigate(ADDRESS))
            val web=tab.view
            check(web.url==ADDRESS && web===pipe.view)
            web.webViewClient.onPageStarted(web,ADDRESS,null)
            pipe.open()
            check(!tab.ready && pipe.issued==0)
            web.webViewClient.onPageCommitVisible(web,ADDRESS)
            web.webViewClient.onPageFinished(web,ADDRESS)
            check(tab.pagePrepared && tab.currentArticle(ADDRESS)) {"Fixture did not reach committed foreground tab"}
            tab.sheet=true
        }
        ui.waitForIdle()
        check(pipe.issued==0 && requests.get()==0)
    }

    @After fun cleanup() {
        try {
            if(::tab.isInitialized) ui.runOnIdle {tab.dispose()}
        } finally {
            if(::pipe.isInitialized) pipe.close()
        }
    }

    private fun click(label:String) {
        val node=ui.onNode(hasText(label) and hasClickAction())
        try {node.performScrollTo().performClick()}
        catch(e:AssertionError) {throw AssertionError("Action "+label+" · "+diagnostic(),e)}
        ui.waitForIdle()
    }
    private fun diagnostic():String {
        val v=tab.view
        val rect=android.graphics.Rect()
        val insets=androidx.core.view.ViewCompat.getRootWindowInsets(v)
        val opts=androidx.core.view.WindowInsetsCompat.Type.ime()
        val labels=ui.onAllNodes(hasText("",substring=true)).fetchSemanticsNodes().flatMap {
            it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty()
        }.map {it.text.take(85)}
        return "WebView="+v.width+"x"+v.height+" rect="+v.getLocalVisibleRect(rect)+" "+rect+
            " insets="+(insets!=null)+" ime="+insets?.isVisible(opts)+"/"+insets?.getInsets(opts)?.bottom+
            " current="+tab.currentArticle(ADDRESS)+" prepared="+tab.pagePrepared+" sheet="+tab.sheet+
            " article="+tab.article?.state+" pending="+(tab.permission?.halted==false)+
            " commands="+pipe.issued+" sends="+requests.get()+" UI="+labels
    }
    // Compose's frame clock does not dispatch Handler.post from the IO
    // handoff on the PAUSED Android looper. Drive both queues under Robolectric.
    private fun settled(condition:()->Boolean) {
        try {
            ui.waitUntil(8000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                condition()
            }
        } catch(e:ComposeTimeoutException) {throw AssertionError(diagnostic(),e)}
        ui.waitForIdle()
    }
    private fun preview() {
        click("Nur sichtbaren Lesetext prüfen")
        click("Lesetext lokal prüfen")
        settled { tab.article?.state==WorldState.Review || !tab.sheet || ui.onAllNodesWithText("Kein sicher messbarer",substring=true).fetchSemanticsNodes().isNotEmpty() }
        check(pipe.issued==1 && tab.article?.state==WorldState.Review) {diagnostic()}
        ui.onNodeWithText("1. 港の朝").assertExists()
        ui.onNodeWithText("夕暮れ",substring=true).assertDoesNotExist()
        check(requests.get()==0 && pipe.issued==1)
    }
    private fun stable(browser:JSONObject) {
        check(browser.getString("link")=="/boat" && browser.getString("form")=="unshared" &&
            browser.getString("secret")=="非公開" && browser.getString("lang")=="ja" && browser.getInt("y")==0)
    }
    private fun verifyAndRestore(excerpt:Boolean) {
        settled { tab.article==null || tab.permission?.halted==true }
        ui.mainClock.advanceTimeByFrame()
        ui.waitForIdle()
        ui.runOnIdle {
            check(tab.article?.state==WorldState.Applied && tab.permission?.halted==true &&
                tab.article?.undoAvailable()==true && tab.sheet) {"Missing undo on "+tab.article?.state}
        }
        check(requests.get()==1 && pipe.issued==4)
        val state=pipe.snapshot()
        stable(state)
        check(state.getString("heading")==target[0] && state.getString("line")=="Ein blaues Boot kam an.")
        check(state.getString("later")==if(excerpt) source.last() else target.last())
        settled { ui.onAllNodesWithText("Original anzeigen").fetchSemanticsNodes().isNotEmpty() }
        click("Original anzeigen")
        settled {tab.article==null && tab.permission==null}
        val original=pipe.snapshot()
        stable(original)
        check(original.getString("heading")==source[0] && original.getString("line")=="青い小舟が来た。" &&
            original.getString("later")==source.last() && requests.get()==1 && pipe.issued==5)
    }

    @Test fun reviewThenTranslateOnlyMeasuredTextAndRestore() {
        preview()
        click("Nur diese Texte kostenpflichtig übersetzen")
        verifyAndRestore(true)
    }
    @Test fun documentActionTranslatesLoadedTextBeyondViewWithoutScrolling() {
        click("Kostenpflichtig übersetzen")
        verifyAndRestore(false)
    }
    @Test fun mutationDuringProviderResponseDoesNotWriteOrSendAgain() {
        changeDuringDelivery=true
        click("Kostenpflichtig übersetzen")
        settled {tab.article==null || tab.permission?.halted==true}
        val state=pipe.snapshot()
        stable(state)
        check(requests.get()==1 && state.getString("heading")==source.first() &&
            state.getString("line")=="改訂後小舟が来た。" && state.getString("later")==source.last())
    }
    private fun chapterFlow(replay:Boolean) {
        longStory=true
        repeatFirst=replay
        ui.runOnIdle {pipe.extend()}
        val original=pipe.snapshot()
        click("Kostenpflichtig übersetzen")
        settled {tab.article==null || tab.permission?.halted==true}
        val expected=if(replay) translated.take(8)+chapter.drop(8) else translated
        val page=pipe.snapshot()
        stable(page)
        check(requests.get()==2 && tab.article?.sections==(if(replay)1 else 2)) { diagnostic() }
        check(page.getString("heading")==expected.first() && page.getString("later")==expected[4])
        val text=page.getJSONArray("continuation")
        val paragraphs=expected.subList(5,9)+expected.subList(9,12).joinToString("")+expected.drop(12)
        check((0 until text.length()).map(text::getString)==paragraphs)
        check(page.getString("map")==original.getString("map").replace("地図へ",expected[10]))
        settled { ui.onAllNodesWithText("Original anzeigen").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Kostenpflichtig übersetzen").assertDoesNotExist()
        click("Original anzeigen")
        settled {tab.article==null && tab.permission==null}
        val restored=pipe.snapshot()
        stable(restored)
        check(requests.get()==2 && restored.toString()==original.toString())
    }
    @Test fun consecutiveBatchesStayInTheirSlotsAndRestoreEveryOriginal()=chapterFlow(false)
    @Test fun wrongBatchWithSameAliasShapeStopsWithoutReplayAndEarlierChangesCanBeUndone()=chapterFlow(true)

    @Test fun revokeBeforeApprovalDoesNotDiscloseOrRewrite() {
        preview()
        ui.onNode(hasText("Schließen") and hasClickAction()).assertIsDisplayed().performClick()
        ui.runOnIdle { check(tab.article==null && tab.permission==null) }
        check(requests.get()==0 && pipe.snapshot().getString("heading")==source.first())
    }
}
