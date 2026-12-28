package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.key.Key as WindowKey
import androidx.compose.ui.input.key.KeyEvent as WindowKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CoroutineScope
import kotlin.math.roundToInt
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight

internal enum class PanelSize(val label:String,val icon:String) {
    Compact("Kompakt","minimize"), Auto("Automatisch","browser"), Large("Groß","maximize")
}

internal enum class ChatView { Web, Full, Panel, Bubble }

internal fun ChatView.forProfile(privateMode:Boolean):ChatView =
    if(privateMode) ChatView.Web else this

// Use for both menu variants. Minimizing keeps the conversation available for reopening.
internal fun ChatView.chatMenuItem():Triple<String,String,String> =
    if(this==ChatView.Panel || this==ChatView.Full) Triple("close","Chat schließen","closeChat")
    else Triple("chat","Chat","chat")

internal fun adjust(r: Rect, dx: Float, dy: Float, x: Int, y: Int,
                    w: Float, h: Float, minW: Float, minH: Float): Rect {
    require(w >= minW && h >= minH)
    if (x == 0 && y == 0) {
        val l = (r.left + dx).coerceIn(0f, (w - r.width).coerceAtLeast(0f))
        val t = (r.top + dy).coerceIn(0f, (h - r.height).coerceAtLeast(0f))
        return Rect(l, t, l + r.width, t + r.height)
    }
    return Rect(
        if (x < 0) (r.left + dx).coerceIn(0f, (r.right - minW).coerceAtLeast(0f)) else r.left,
        if (y < 0) (r.top + dy).coerceIn(0f, (r.bottom - minH).coerceAtLeast(0f)) else r.top,
        if (x > 0) (r.right + dx).coerceIn((r.left + minW).coerceAtMost(w), w) else r.right,
        if (y > 0) (r.bottom + dy).coerceIn((r.top + minH).coerceAtMost(h), h) else r.bottom
    )
}

@Composable
internal fun ChatLayer(mode:ChatView, session:Session, scope:CoroutineScope, viewportWidth:Dp, viewportHeight:Dp, openTabs:()->Unit, hideBubble:Boolean=false, account:dev.harwbrowse.account.TranslationAccount?=null,provider:ChatGptProvider?=null, change:(ChatView)->Unit) {
    // Main supplies the actual dock and inset reservation. Do not stack floating surfaces.
    if(mode==ChatView.Web || (hideBubble && mode!=ChatView.Full)) return
    fun closeChat() {
        session.pane=""
        change(ChatView.Web)
    }
    if(mode==ChatView.Full) {
        ChatTab(session,scope,{change(ChatView.Bubble)},openTabs,closeChat=::closeChat,account=account,provider=provider) {change(ChatView.Panel)}
        return
    }
    var saved by session.frame
    // The caller already reserves the dock plus clearance for the floating window.
    BoxWithConstraints(Modifier.fillMaxSize().padding(start=10.dp,end=10.dp,top=10.dp,
        bottom=if(mode==ChatView.Panel)0.dp else 10.dp)) {
        val density = LocalDensity.current
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        // Three controls plus the drag target each need 48 dp between the two 36 dp corners.
        val mw = with(density) { 264.dp.toPx() }
        val mh = minOf(h,with(density) { 225.dp.toPx() })
        // Keep the same editor mounted when the keyboard leaves a slightly shorter window.
        val fits = w >= mw && h >= with(density) { 192.dp.toPx() }
        val initialW=with(density){viewportWidth.toPx()*.84f}
        val initialH=with(density){viewportHeight.toPx()*.54f}
        val limitW=with(density){368.dp.toPx()}
        val limitH=with(density){438.dp.toPx()}
        fun placeFrame(r:Rect?):Rect {
            val rw=(r?.width ?: minOf(limitW,initialW)).coerceAtLeast(mw).coerceAtMost(w)
            val rh=(r?.height ?: minOf(limitH,initialH)).coerceAtLeast(mh).coerceAtMost(h)
            val l=(r?.left ?: (w-rw-with(density){6.dp.toPx()})).coerceIn(0f,w-rw)
            val t=(r?.top ?: (h-rh-with(density){22.dp.toPx()})).coerceIn(0f,h-rh)
            return Rect(l,t,l+rw,t+rh)
        }
        var rect by remember(w,h,density,initialW,initialH) { mutableStateOf(placeFrame(saved)) }
        var sizes by remember(mode,w,h) {mutableStateOf(false)}
        var touched by remember(w,h) { mutableStateOf<Pair<Int,Int>?>(null) }
        var last by remember {mutableStateOf(0 to 0)}
        var hold by remember {mutableStateOf(false)}
        var tap by remember {mutableStateOf(0L)}
        LaunchedEffect(tap) { if(hold) {delay(280);hold=false} }
        val glow by animateFloatAsState(if(touched!=null || hold)1f else 0f,
            tween(if(touched!=null || hold)45 else 160),label="Kontur")
        val threshold=with(density){3.dp.toPx()}
        fun Modifier.drag(x:Int,y:Int) = pointerInput(w,h,density,initialW,initialH,x,y) {
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false)
                if(touched!=null) return@awaitEachGesture
                val start=rect
                hold=false
                last=x to y
                touched=last
                var moved=false
                var released=false
                var delta=Offset.Zero
                try {
                    while(true) {
                        val event=awaitPointerEvent().changes.firstOrNull {it.id==down.id} ?: break
                        if(!event.pressed) {released=true;break}
                        // Both event coordinates use the same local frame, even between layout passes.
                        delta += event.position-event.previousPosition
                        if(!moved && delta.getDistance()<threshold) continue
                        moved=true
                        event.consume()
                        rect=adjust(start,delta.x,delta.y,x,y,w,h,mw,mh)
                        saved=rect
                    }
                } finally {
                    touched=null
                    if(released && !moved && (x!=0 || y!=0)) {hold=true;tap++}
                }
            }
        }
        fun applyRect(next:Rect):Boolean {
            if(next==rect || touched!=null) return false
            rect=next
            saved=next
            return true
        }
        fun preset(width:Int,height:Int):Boolean {
            val rw=with(density){width.dp.toPx()}.coerceIn(mw,w)
            val rh=with(density){height.dp.toPx()}.coerceIn(mh,h)
            val l=(rect.right-rw).coerceIn(0f,w-rw)
            val t=(rect.bottom-rh).coerceIn(0f,h-rh)
            return applyRect(Rect(l,t,l+rw,t+rh))
        }
        fun choose(size:PanelSize):Boolean = when(size) {
            PanelSize.Compact -> preset(280,260)
            PanelSize.Large -> preset(490,590)
            PanelSize.Auto -> {
                if(touched!=null) false else {
                    // Auto follows the viewport again, including after the keyboard disappears.
                    saved=null
                    rect=placeFrame(null)
                    true
                }
            }
        }
        val keyStep=with(density){12.dp.toPx()}
        fun windowKey(event:WindowKeyEvent):Boolean {
            if(event.type!=KeyEventType.KeyDown || event.isCtrlPressed || event.isAltPressed ||
                event.isMetaPressed || touched!=null) return false
            val delta=when(event.key) {
                WindowKey.Enter,WindowKey.Spacebar -> {sizes=true;return true}
                WindowKey.DirectionLeft -> Offset(-keyStep,0f)
                WindowKey.DirectionRight -> Offset(keyStep,0f)
                WindowKey.DirectionUp -> Offset(0f,-keyStep)
                WindowKey.DirectionDown -> Offset(0f,keyStep)
                else -> return false
            }
            val edge=if(event.isShiftPressed)1 else 0
            applyRect(adjust(rect,delta.x,delta.y,edge,edge,w,h,mw,mh))
            return true
        }
        val step=with(density){24.dp.toPx()}
        fun move(name:String,x:Int,y:Int)=CustomAccessibilityAction(name) {
            applyRect(adjust(rect,x*step,y*step,0,0,w,h,mw,mh))
        }
        fun resize(name:String,x:Int,y:Int)=CustomAccessibilityAction(name) {
            val rw=(rect.width+x*step).coerceIn(mw,w)
            val rh=(rect.height+y*step).coerceIn(mh,h)
            val l=rect.left.coerceAtMost(w-rw)
            val t=rect.top.coerceAtMost(h-rh)
            applyRect(Rect(l,t,l+rw,t+rh))
        }
        when {
            mode == ChatView.Bubble -> {
                Surface(Modifier.align(Alignment.BottomEnd).size(48.dp),shape=RoundedCornerShape(24.dp),
                    color=MaterialTheme.colorScheme.primaryContainer,shadowElevation=2.dp,
                    border=BorderStroke(1.dp,MaterialTheme.colorScheme.primary.copy(alpha=.45f))) {
                    ActionIcon("chat","Chat öffnen",tint=MaterialTheme.colorScheme.primary) {change(ChatView.Panel)}
                }
            }
            !fits -> ChatTab(session,scope,{ change(ChatView.Bubble) },openTabs,
                closeChat=::closeChat,compactFallback=true,account=account,provider=provider) { change(ChatView.Full) }
            else -> Surface(Modifier.layout { measurable, limits ->
                // Size and place using one frame, even if several moves arrive before remeasurement.
                val frame = rect
                val left = frame.left.roundToInt()
                val top = frame.top.roundToInt()
                val width = (frame.right.roundToInt()-left).coerceIn(1,limits.maxWidth)
                val height = (frame.bottom.roundToInt()-top).coerceIn(1,limits.maxHeight)
                val panel = measurable.measure(Constraints.fixed(width,height))
                layout(limits.maxWidth,limits.maxHeight) { panel.place(left,top) }
            }.testTag("chat-panel")
                .drawWithContent {
                    drawContent()
                    val (x,y)=last
                    if(x!=0 || y!=0) {
                        val d=2.dp.toPx()
                        drawRoundRect(Brush.radialGradient(0f to Color(0xFFFF80C2),.31f to Color(0xFFFF80C2),
                            1f to Color(0x00FF80C2),center=Offset(size.width*(x+1)/2,size.height*(y+1)/2),radius=58.dp.toPx()),
                            topLeft=Offset(d,d),size=Size(size.width-2*d,size.height-2*d),
                            cornerRadius=CornerRadius(20.dp.toPx()),style=Stroke(d),alpha=glow)
                    }
                }
                .border(1.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(22.dp)),
                shape=RoundedCornerShape(22.dp),shadowElevation=3.dp) {
                Box(Modifier.fillMaxSize()) {
                    // Keep toolbar targets out of both the 20 dp edge bands and 36 dp corners.
                    Column(Modifier.fillMaxSize().padding(20.dp)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).height(48.dp).semantics(mergeDescendants=true) {
                                contentDescription="Chatfenster"
                                onClick("Fenstergröße wählen") {sizes=true;true}
                                stateDescription="${(rect.width/density.density).roundToInt()} × ${(rect.height/density.density).roundToInt()} dp"
                                customActions=listOf(
                                    move("Nach links",-1,0),move("Nach rechts",1,0),
                                    move("Nach oben",0,-1),move("Nach unten",0,1),
                                    resize("Breiter",1,0),resize("Schmaler",-1,0),
                                    resize("Höher",0,1),resize("Niedriger",0,-1),
                                    CustomAccessibilityAction("Kompakt") {choose(PanelSize.Compact)},
                                    CustomAccessibilityAction("Groß") {choose(PanelSize.Large)},
                                    CustomAccessibilityAction("Automatisch") {choose(PanelSize.Auto)})
                            }.onPreviewKeyEvent(::windowKey).focusable()
                                .pointerInput(mode,w,h) {detectTapGestures(onDoubleTap={sizes=true})}
                                .drag(0,0),contentAlignment=Alignment.CenterStart) {
                                if(rect.width/density.density < 216f + 42f*density.fontScale) {
                                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
                                        Glyph("chat",Modifier.size(20.dp))
                                    }
                                } else Text("Chat",fontWeight=FontWeight.SemiBold,fontSize=15.sp,
                                    maxLines=1,color=MaterialTheme.colorScheme.primary)
                                DropdownMenu(expanded=sizes,onDismissRequest={sizes=false}) {
                                    PanelSize.entries.forEach { size ->
                                        DropdownMenuItem(text={Text(size.label)},onClick={
                                            sizes=false
                                            choose(size)
                                        })
                                    }
                                }
                            }
                            ChatButton("minimize","Blase") {change(ChatView.Bubble)}
                            ChatButton("maximize","Vollbild") {change(ChatView.Full)}
                            ChatButton("close","Chat schließen",::closeChat)
                        }
                        ChatTab(session,scope,::closeChat,openTabs,chooseSize={choose(it)},account=account,provider=provider,panel=null)
                    }
                    for (x in -1..1) for (y in -1..1) if (x!=0 || y!=0) {
                        val ax = when(x) { -1 -> Alignment.Start; 1 -> Alignment.End; else -> Alignment.CenterHorizontally }
                        val ay = when(y) { -1 -> Alignment.Top; 1 -> Alignment.Bottom; else -> Alignment.CenterVertically }
                        val align = object:Alignment {
                            override fun align(size:IntSize,space:IntSize,layoutDirection:LayoutDirection) =
                                IntOffset(ax.align(size.width,space.width,LayoutDirection.Ltr),ay.align(size.height,space.height))
                        }
                        val size = when {
                            x==0 -> Modifier.fillMaxWidth().padding(horizontal=36.dp).height(20.dp)
                            y==0 -> Modifier.fillMaxHeight().padding(vertical=36.dp).width(20.dp)
                            else -> Modifier.size(36.dp)
                        }
                        Box(Modifier.align(align).then(size).testTag("chat-edge-$x-$y").drag(x,y))
                    }
                }
            }
        }
    }
}
