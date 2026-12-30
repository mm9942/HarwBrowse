package dev.harwbrowse

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun Glyph(name:String,modifier:Modifier=Modifier) {
    val ink=LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        val pen=Stroke(1.8f,cap=StrokeCap.Round,join=StrokeJoin.Round)
        fun path(block:Path.()->Unit)=drawPath(Path().apply(block),ink,style=pen)
        fun line(vararg p:Int)=path {
            moveTo(p[0].toFloat(),p[1].toFloat())
            for(i in 2 until p.size step 2) lineTo(p[i].toFloat(),p[i+1].toFloat())
        }
        fun ring(x:Float,y:Float,r:Float)=drawCircle(ink,r,Offset(x,y),style=pen)
        fun arc(start:Float,sweep:Float)=drawArc(ink,start,sweep,false,Offset(4f,4f),Size(16f,16f),style=pen)
        scale(size.width/24f,size.height/24f,Offset.Zero) {
            when(name) {
                "plus" -> {line(4,12,20,12);line(12,4,12,20)}
                "back" -> line(15,5,8,12,15,19)
                "forward" -> line(9,5,16,12,9,19)
                "down" -> line(5,9,12,16,19,9)
                "up" -> line(5,15,12,8,19,15)
                "close" -> {line(6,6,18,18);line(18,6,6,18)}
                "menu" -> for(v in listOf(5f,12f,19f)) drawCircle(ink,1.65f,Offset(12f,v))
                "more" -> for(y in listOf(6,12,18)) {line(4,y,5,y);line(9,y,20,y)}
                "tabs" -> {
                    drawRoundRect(ink,Offset(7f,7f),Size(14f,14f),CornerRadius(3f),style=pen)
                    path { moveTo(3f,16f);lineTo(3f,6f);quadraticBezierTo(3f,3f,6f,3f);lineTo(16f,3f) }
                }
                "browser" -> {
                    drawRoundRect(ink,Offset(2f,4f),Size(20f,16f),CornerRadius(4f),style=pen)
                    line(2,10,22,10);line(6,7,9,7);line(12,7,13,7)
                }
                "home" -> line(3,10,12,3,21,10,21,20,15,20,15,14,9,14,9,20,3,20,3,10)
                "settings" -> {
                    ring(12f,12f,3f)
                    path {
                        for(i in 0 until 32) {
                            val a=(i-0.5)*Math.PI/16
                            val r=if(i%4<2) 10.0 else 7.6
                            val x=(12+cos(a)*r).toFloat()
                            val y=(12+sin(a)*r).toFloat()
                            if(i==0) moveTo(x,y) else lineTo(x,y)
                        }
                        close()
                    }
                }
                "chat" -> {
                    path { moveTo(4f,4f);lineTo(20f,4f);quadraticBezierTo(22f,4f,22f,6f)
                        lineTo(22f,16f);quadraticBezierTo(22f,18f,20f,18f);lineTo(10f,18f)
                        lineTo(4f,22f);lineTo(4f,18f);quadraticBezierTo(2f,18f,2f,16f)
                        lineTo(2f,6f);quadraticBezierTo(2f,4f,4f,4f);close() }
                    line(7,9,17,9);line(7,13,14,13)
                }
                "history" -> {arc(210f,315f);line(3,4,3,9,8,9);line(12,8,12,12,15,14)}
                "star", "starFilled" -> {
                    val star=Path().apply {moveTo(12f,3f);lineTo(15f,9f);lineTo(22f,10f);lineTo(17f,15f);lineTo(18f,21f);lineTo(12f,18f);lineTo(6f,21f);lineTo(7f,15f);lineTo(2f,10f);lineTo(9f,9f);close()}
                    if(name=="starFilled") drawPath(star,ink) else drawPath(star,ink,style=pen)
                }
                "refresh" -> {
                    // A continuous clockwise arrow with its tangent arrowhead.
                    path {moveTo(20f,11f);cubicTo(20f,15.4f,16.4f,19f,12f,19f)
                        cubicTo(7.6f,19f,4f,15.4f,4f,11f);cubicTo(4f,6.6f,7.6f,3f,12f,3f)
                        cubicTo(14.5f,3f,17f,4.2f,20f,7f)}
                    line(20,3,20,7,16,7)
                }
                "terminal" -> {
                    drawRoundRect(ink,Offset(3f,3.75f),Size(18f,16.5f),CornerRadius(2.25f),style=Stroke(1.5f,cap=StrokeCap.Round,join=StrokeJoin.Round))
                    path {moveTo(6.75f,7.5f);lineTo(9.75f,9.75f);lineTo(6.75f,12f);moveTo(11.25f,12f);lineTo(14.25f,12f)}
                }
                "translate" -> {
                    line(2,6,14,6);line(8,3,8,6)
                    path {moveTo(12f,6f);quadraticBezierTo(10f,14f,3f,17f)
                        moveTo(5f,9f);quadraticBezierTo(7f,13f,11f,15f)}
                    line(12,21,17,10,22,21);line(14,17,20,17)
                }
                "search" -> {ring(10f,10f,7f);line(15,15,21,21)}
                "pin" -> {line(9,3,15,3,15,9,19,14,5,14,9,9,9,3);line(12,14,12,21)}
                "send" -> {line(3,3,22,12,3,21,6,12,3,3);line(6,12,15,12)}
                "maximize" -> {line(4,10,4,4,10,4);line(14,4,20,4,20,10)
                    line(4,14,4,20,10,20);line(14,20,20,20,20,14)}
                "minimize" -> line(5,17,19,17)
                "edit" -> {line(4,16,16,4,20,8,8,20,3,21,4,16);line(13,7,17,11)}
                "eye" -> {
                    path {moveTo(2f,12f);cubicTo(7f,3f,17f,3f,22f,12f);cubicTo(17f,21f,7f,21f,2f,12f);close()}
                    ring(12f,12f,3f)
                }
            }
        }
    }
}

@Composable
internal fun ActionIcon(icon:String,label:String,enabled:Boolean=true,
                        tint:Color=MaterialTheme.colorScheme.onSurface,action:()->Unit) {
    IconButton(action,Modifier.size(48.dp).semantics { contentDescription=label },enabled=enabled,
        colors=IconButtonDefaults.iconButtonColors(contentColor=tint)) { Glyph(icon) }
}
