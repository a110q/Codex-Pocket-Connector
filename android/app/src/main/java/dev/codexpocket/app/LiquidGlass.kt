package dev.codexpocket.app

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private class GlassBackdrop(val layer:GraphicsLayer){var origin by mutableStateOf(Offset.Zero)}
private val LocalGlassBackdrop=staticCompositionLocalOf<GlassBackdrop?>{null}

/** A single recorded backdrop is shared by the glass. Text and controls never enter its blur. */
@Composable internal fun PocketBackdrop(content:@Composable ()->Unit){
    val layer=rememberGraphicsLayer()
    val backdrop=remember(layer){GlassBackdrop(layer)}
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    val horizon=remember(dark){
        val stops=if(dark)listOf(0xFF26374C,0xFF1B2431,0xFF17181C,0xFF191B21,0xFF222530)
            else listOf(0xFFCCDFEF,0xFFE7F0F8,0xFFF6F8FB,0xFFF4F5F8,0xFFDFE6F2)
        Brush.linearGradient(stops.map{Color(it)})
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned{backdrop.origin=it.positionInWindow()}){
        Canvas(Modifier.matchParentSize().drawWithContent{
            layer.record{this@drawWithContent.drawContent()}
            drawLayer(layer)
        }){
            drawRect(horizon)
        }
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop){content()}
    }
}

/** Rounded, frosted glass with a real sampled backdrop and a lit, continuous rim. */
internal fun Modifier.pocketGlass(radius:Dp=24.dp,strong:Boolean=false)=composed{
    val backdrop=LocalGlassBackdrop.current
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    val layer=rememberGraphicsLayer()
    var position by remember{mutableStateOf(Offset.Zero)}
    val shape=RoundedCornerShape(radius)
    val tint=if(dark)Color(0xFF303641).copy(alpha=if(strong).90f else .63f)else Color(0xFFF9FAFC).copy(alpha=if(strong).86f else .52f)
    // API 33+ adds an optical pull along the bezel. Android 12 keeps the frost;
    // Android 10/11 keep a stable tinted surface without unsupported render effects.
    val lens=if(Build.VERSION.SDK_INT>=33)remember{NativeGlassLens()}else null
    onGloballyPositioned{position=it.positionInWindow()}
        .clip(shape)
        .drawWithCache{
            val r=radius.toPx().coerceAtMost(size.minDimension/2)
            val rim=Brush.linearGradient(listOf(Color.White.copy(alpha=if(dark).30f else .95f),Color.White.copy(alpha=if(dark).04f else .20f),Color.White.copy(alpha=if(dark).17f else .70f)),Offset.Zero,Offset(size.width,size.height))
            val blur=8.dp.toPx()
            val sheen=Brush.verticalGradient(listOf(Color.White.copy(alpha=if(dark).065f else .38f),Color.Transparent,Color.Black.copy(alpha=if(dark).055f else .018f)))
            val effect=if(lens!=null)lens.effect(size,r,blur)else if(Build.VERSION.SDK_INT>=31)BlurEffect(blur,blur,TileMode.Clamp)else null
            layer.renderEffect=effect
            onDrawWithContent{
                if(backdrop!=null&&!backdrop.layer.isReleased){
                    layer.record{
                        translate(backdrop.origin.x-position.x,backdrop.origin.y-position.y){drawLayer(backdrop.layer)}
                    }
                    drawLayer(layer)
                }
                drawRect(tint)
                drawRect(sheen)
                drawContent()
                val inset=.65.dp.toPx()
                drawRoundRect(rim,topLeft=Offset(inset,inset),size=Size((size.width-inset*2).coerceAtLeast(0f),(size.height-inset*2).coerceAtLeast(0f)),cornerRadius=androidx.compose.ui.geometry.CornerRadius((r-inset).coerceAtLeast(0f)),style=Stroke(.8.dp.toPx()))
            }
        }
}

@androidx.annotation.RequiresApi(33)
private class NativeGlassLens{
    // Rounded variant of bilalgursen/liquid-glass controls/glass/refractionMap.ts (MIT).
    private val shader=android.graphics.RuntimeShader("""
        uniform shader backdrop;
        uniform float2 extent;
        uniform float corner;
        half4 main(float2 p) {
            float2 centered=p-extent*.5;
            float2 q=abs(centered)-(extent*.5-corner);
            float distance=length(max(q,0.))+min(max(q.x,q.y),0.)-corner;
            float halfSize=max(min(extent.x,extent.y)*.5,1.);
            float ratio=clamp(1.-abs(distance)/halfSize,0.,1.);
            float k=.053*pow(ratio,8.)*(1.-smoothstep(-.5,1.5,distance));
            float2 normal=centered/max(length(centered),.0001);
            return backdrop.eval(p-normal*k*extent);
        }
    """.trimIndent())
    fun effect(size:Size,radius:Float,blur:Float):RenderEffect{
        shader.setFloatUniform("extent",size.width,size.height)
        shader.setFloatUniform("corner",radius.coerceAtMost(size.minDimension/2))
        return android.graphics.RenderEffect.createChainEffect(
            android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"backdrop"),
            android.graphics.RenderEffect.createBlurEffect(blur,blur,android.graphics.Shader.TileMode.CLAMP)
        ).asComposeRenderEffect()
    }
}

// Upstream PRESS: omega 16, damping .6. Compose scales the animation with system settings.
@Composable internal fun Modifier.liquidPress(source:MutableInteractionSource):Modifier {
    val pressed by source.collectIsPressedAsState()
    val amount=animateFloatAsState(if(pressed)1f else 0f,spring(dampingRatio=.6f,stiffness=256f),label="玻璃按压")
    return graphicsLayer {
        val p=amount.value.coerceIn(-.12f,1.15f)
        scaleX=1f+p*.025f
        scaleY=1f+p*.045f
    }
}

/** Shared sliding highlight for segmented controls. The track and buttons use the same weights. */
@Composable internal fun Modifier.liquidSelection(weights:List<Float>,page:()->Float):Modifier {
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    val well=if(dark)Color.Black.copy(alpha=.21f)else Color(0xFF172A40).copy(alpha=.07f)
    val tint=if(dark)Color(0xFF455267)else Color.White
    val highlight=Color.White.copy(alpha=if(dark).28f else .96f)
    return drawWithCache {
        val pad=4.dp.toPx()
        val unit=(size.width-2*pad).coerceAtLeast(0f)/weights.sum()
        val starts=weights.runningFold(pad){x,weight->x+weight*unit}
        val height=(size.height-2*pad).coerceAtLeast(0f)
        val radius=CornerRadius(height/2)
        val edge=Stroke(1.dp.toPx())
        val shine=Brush.verticalGradient(listOf(highlight,Color.Transparent,highlight.copy(alpha=.25f)))
        val fill=Brush.verticalGradient(listOf(tint,tint.copy(alpha=.78f)))
        onDrawBehind {
            drawRoundRect(well,cornerRadius=CornerRadius(size.height/2))
            val value=page().coerceIn(0f,weights.lastIndex.toFloat())
            val from=value.toInt();val to=(from+1).coerceAtMost(weights.lastIndex)
            val fraction=value-from
            val swell=4*fraction*(1-fraction)*2.dp.toPx()
            val start=androidx.compose.ui.util.lerp(starts[from],starts[to],fraction)-swell
            val end=androidx.compose.ui.util.lerp(starts[from+1],starts[to+1],fraction)+swell
            val pos=Offset(if(layoutDirection==LayoutDirection.Ltr)start else size.width-end,pad-swell/2)
            val bounds=Size(end-start,height+swell)
            drawRoundRect(Color.Black.copy(alpha=.07f),pos+Offset(0f,1.dp.toPx()),bounds,radius)
            drawRoundRect(fill,pos,bounds,radius)
            drawRoundRect(shine,pos,bounds,radius,style=edge)
        }
    }
}

@Composable internal fun PocketGlassPanel(modifier:Modifier=Modifier,radius:Dp=24.dp,strong:Boolean=false,content:@Composable ()->Unit){
    Surface(modifier.pocketGlass(radius,strong),shape=RoundedCornerShape(radius),color=Color.Transparent,contentColor=MaterialTheme.colorScheme.onSurface,content=content)
}
