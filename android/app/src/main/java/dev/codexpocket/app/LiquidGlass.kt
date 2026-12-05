package dev.codexpocket.app

import android.os.Build
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private class GlassBackdrop(val layer:GraphicsLayer){var origin by mutableStateOf(Offset.Zero)}
private val LocalGlassBackdrop=staticCompositionLocalOf<GlassBackdrop?>{null}

/** A single recorded backdrop is shared by the glass. Text and controls never enter its blur. */
@Composable internal fun PocketBackdrop(content:@Composable ()->Unit){
    val layer=rememberGraphicsLayer()
    val backdrop=remember(layer){GlassBackdrop(layer)}
    val dark=MaterialTheme.colorScheme.background.luminance()<.5f
    Box(Modifier.fillMaxSize().onGloballyPositioned{backdrop.origin=it.positionInWindow()}){
        Canvas(Modifier.matchParentSize().drawWithContent{
            layer.record{this@drawWithContent.drawContent()}
            drawLayer(layer)
        }){
            drawRect(if(dark)Color(0xFF10141C)else Color(0xFFF0F3F8))
            fun wash(color:Color,center:Offset,radius:Float)=drawRect(Brush.radialGradient(listOf(color,Color.Transparent),center,radius))
            wash(if(dark)Color(0xFF1D3A63)else Color(0xFFC3DBF7),Offset(size.width*1.0f,size.height*.04f),size.maxDimension*.7f)
            wash(if(dark)Color(0xFF263945)else Color(0xFFD2E9E5),Offset(-size.width*.2f,size.height*.54f),size.maxDimension*.60f)
            wash(if(dark)Color(0xFF302A3D)else Color(0xFFE5DFEB),Offset(size.width*.9f,size.height*1.08f),size.maxDimension*.65f)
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
    val tint=if(dark)Color(0xFF202732).copy(alpha=if(strong).88f else .64f)else Color.White.copy(alpha=if(strong).86f else .55f)
    // API 33+ adds an optical pull along the bezel. Android 12 keeps the frost;
    // Android 10/11 keep a stable tinted surface without unsupported render effects.
    val lens=if(Build.VERSION.SDK_INT>=33)remember{NativeGlassLens()}else null
    onGloballyPositioned{position=it.positionInWindow()}
        .clip(shape)
        .drawWithCache{
            val r=radius.toPx()
            val rim=Brush.linearGradient(listOf(Color.White.copy(alpha=if(dark).30f else .95f),Color.White.copy(alpha=if(dark).04f else .20f),Color.White.copy(alpha=if(dark).17f else .70f)),Offset.Zero,Offset(size.width,size.height))
            val blur=22.dp.toPx()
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
                drawContent()
                val inset=.65.dp.toPx()
                drawRoundRect(rim,topLeft=Offset(inset,inset),size=Size((size.width-inset*2).coerceAtLeast(0f),(size.height-inset*2).coerceAtLeast(0f)),cornerRadius=androidx.compose.ui.geometry.CornerRadius((r-inset).coerceAtLeast(0f)),style=Stroke(.8.dp.toPx()))
            }
        }
}

@androidx.annotation.RequiresApi(33)
private class NativeGlassLens{
    private val shader=android.graphics.RuntimeShader("""
        uniform shader backdrop;
        uniform float2 extent;
        uniform float corner;
        half4 main(float2 p) {
            float2 centered=p-extent*.5;
            float2 q=abs(centered)-(extent*.5-corner);
            float distance=length(max(q,0.))+min(max(q.x,q.y),0.)-corner;
            float depth=max(-distance,0.);
            float band=min(min(extent.x,extent.y)*.3,28.);
            float edge=1.-clamp(depth/max(band,1.),0.,1.);
            float2 normal=centered/max(length(centered),1.);
            return backdrop.eval(p-normal*edge*edge*depth*.38);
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

@Composable internal fun PocketGlassPanel(modifier:Modifier=Modifier,radius:Dp=24.dp,strong:Boolean=false,content:@Composable ()->Unit){
    Surface(modifier.pocketGlass(radius,strong),shape=RoundedCornerShape(radius),color=Color.Transparent,contentColor=MaterialTheme.colorScheme.onSurface,content=content)
}
