package dev.codexpocket.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.*

/** Shared by the in-app pet and the small, non-focusable overlay. No bitmap frames or timers offscreen. */
internal class PocketPetView(context: Context) : View(context) {
    var mood = PetMood.SLEEP
        set(value) {
            if (field == value) return
            field = value
            start = SystemClock.uptimeMillis()
            invalidate()
        }
    var moving = true
        set(value) { if (value != field) { field = value; invalidate() } }
    var reaction: CatReaction? = null
        set(value) {
            if (field === value) return
            field = value
            reactionStart = SystemClock.uptimeMillis()
            invalidate()
        }
    private var reactionStart = 0L
    private val art = CatArt(context)
    private var start = SystemClock.uptimeMillis()
    override fun onDraw(canvas: Canvas) {
        val animate = moving && isShown && windowVisibility == VISIBLE && ValueAnimator.areAnimatorsEnabled()
        val seconds = if (animate) (SystemClock.uptimeMillis() - start) / 1000f else .38f
        val phase = if (animate) ((SystemClock.uptimeMillis()-reactionStart)/1450f).coerceIn(0f,1f) else .5f
        art.draw(canvas, width, height, mood, seconds, reaction?.gesture, phase)
        if (animate) postInvalidateDelayed(if (reaction == null && (mood == PetMood.SLEEP || mood == PetMood.OFFLINE)) 95 else 50)
    }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate()
    }
}


/** Unscaled layers from the app's own launcher illustration. See scripts/generate-android-pet.py. */
private class PetSprites(context: Context) {
    private fun Context.layer(id: Int) = BitmapFactory.decodeResource(resources, id)
    val face = context.layer(R.drawable.pet_face)
    val cloak = context.layer(R.drawable.pet_cloak)
    val left = context.layer(R.drawable.pet_left)
    val right = context.layer(R.drawable.pet_right)
    val closedEye = context.layer(R.drawable.pet_eye)
    val closedMouth = context.layer(R.drawable.pet_mouth)
    val cover = context.layer(R.drawable.pet_cover)
}

internal class CatArt(context: Context) {
    companion object {
        // All the in-app views and the overlay are painted on the main thread.
        private var sprites: PetSprites? = null
    }
    private val art = sprites ?: PetSprites(context).also { sprites = it }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val path = Path()
    private val ink = 0xff171632.toInt()
    private val navy = 0xff272a60.toInt()
    private val gold = 0xffffd582.toInt()
    private val light = 0xfffff2c4.toInt()
    private val blue = 0xff4fcbff.toInt()
    private val metal = LinearGradient(0f,-96f,0f,90f,0xff586ee2.toInt(),navy,Shader.TileMode.CLAMP)
    private val fur = LinearGradient(73f,515f,128f,887f,
        intArrayOf(0xffffead6.toInt(),0xffc9c6df.toInt(),0xff565675.toInt(),0xff323351.toInt()),
        floatArrayOf(0f,.21f,.48f,1f),Shader.TileMode.CLAMP)

    private fun pen(color: Int, w: Float = 0f, shader: Shader? = null): Paint {
        paint.style = if (w > 0f) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = w
        paint.shader = shader
        paint.color = color
        return paint
    }
    private inline fun Canvas.layer(x: Float, y: Float, angle: Float = 0f, block: Canvas.() -> Unit) {
        val saved = save()
        translate(x,y)
        if (angle != 0f) rotate(angle)
        block()
        restoreToCount(saved)
    }
    private fun Canvas.sprite(bitmap: Bitmap, x: Float, y: Float, w: Float = bitmap.width*2f, h: Float = bitmap.height*2f) {
        bounds.set(x, y, x+w, y+h)
        drawBitmap(bitmap, null, bounds, bitmapPaint)
    }
    private fun Canvas.star(x: Float, y: Float, r: Float) = layer(x,y) {
        path.rewind()
        path.moveTo(0f,-r)
        for (i in 0..3) {
            val dx = when(i) { 0 -> r; 2 -> -r; else -> 0f }
            val dy = when(i) { 1 -> r; 3 -> -r; else -> 0f }
            path.quadTo((dx-dy)*.15f, (dx+dy)*.15f, dx, dy)
        }
        drawPath(path,pen(ink,16f))
        drawPath(path,pen(gold))
        scale(.62f,.62f)
        drawPath(path,pen(light))
    }
    private fun Canvas.tail(sway: Float) = layer(166f,905f,sway) {
        translate(-166f,-905f)
        path.rewind()
        path.moveTo(215f,937f)
        path.cubicTo(23f,863f,238f,725f,130f,630f)
        path.cubicTo(-64f,511f,133f,394f,215f,589f)
        path.cubicTo(284f,748f,167f,794f,277f,870f)
        path.close()
        drawPath(path,pen(ink,13f))
        drawPath(path,pen(Color.WHITE, shader=fur))
    }
    private fun Canvas.headset() {
        layer(895f,370f,-18f) {
            drawRoundRect(-27f,-81f,55f,80f,39f,39f,pen(ink))
            drawRoundRect(-5f,-64f,55f,63f,26f,26f,pen(gold))
        }
        layer(299f,497f,-19f) {
            drawRoundRect(-60f,-119f,84f,117f,54f,54f,pen(ink))
            drawRoundRect(-79f,-93f,41f,98f,48f,48f,pen(gold))
            drawRoundRect(-68f,-81f,30f,87f,40f,40f,pen(Color.WHITE,shader=metal))
            drawLine(-34f,-32f,-34f,26f,pen(blue,15f))
        }
        path.rewind()
        path.moveTo(306f,558f)
        path.quadTo(399f,670f,537f,540f)
        drawPath(path,pen(ink,22f))
        drawPath(path,pen(gold,6f))
        layer(539f,535f,-24f) {
            drawRoundRect(-41f,-23f,44f,23f,21f,21f,pen(ink))
            drawCircle(16f,0f,11f,pen(blue))
        }
    }
    private fun Canvas.book(laptop: Boolean, wave: Float) = layer(350f,674f,-14f) {
        // Keep the navy and gold book cover from the icon on the miniature laptop lid.
        val edge = if (laptop) blue else gold
        drawRoundRect(-10f,-12f,741f,429f,48f,48f,pen(ink))
        drawRoundRect(0f,0f,731f,419f,41f,41f,pen(edge))
        drawRoundRect(13f,14f,717f,405f,31f,31f,pen(ink))
        if (!laptop) {
            drawRoundRect(17f,5f,700f,37f,13f,13f,pen(light))
            drawRoundRect(22f,26f,709f,400f,28f,28f,pen(ink))
            drawLine(51f,45f,51f,386f,pen(gold,13f))
        }
        sprite(art.cover,if (laptop) 29f else 68f,if (laptop) 22f else 38f,
            if (laptop) 665f else 621f,if (laptop) 373f else 355f)
        star(56f,156f,32f+wave*6f)
        if (laptop) {
            drawRoundRect(-82f,387f,815f,462f,36f,36f,pen(ink))
            drawRoundRect(-67f,400f,800f,447f,28f,28f,pen(blue))
            drawRoundRect(258f,395f,460f,422f,14f,14f,pen(navy))
            drawCircle(683f,422f,12f,pen(light))
        }
    }
    private fun Canvas.signal(mood: PetMood, t: Float, wave: Float) = layer(1065f,240f+wave*24f) {
        val color = when(mood) {
            PetMood.WAIT -> gold
            PetMood.ERROR -> 0xffff8480.toInt()
            PetMood.OFFLINE -> 0xffccd2e8.toInt()
            else -> Color.WHITE
        }
        drawCircle(0f,0f,128f,pen(ink))
        drawCircle(0f,0f,111f,pen(color))
        when(mood) {
            PetMood.SYNC -> drawArc(-65f,-65f,65f,65f,t*165f,249f,false,pen(navy,29f))
            PetMood.OFFLINE -> drawLine(-53f,0f,53f,0f,pen(ink,30f))
            else -> {
                paint.textSize=200f
                drawText(if (mood==PetMood.WAIT) "?" else "!",0f,72f,pen(ink))
            }
        }
    }
    private fun Canvas.task(x: Float,y: Float,tilt: Float) = layer(x,y,tilt) {
        drawRoundRect(-107f,-86f,107f,87f,33f,33f,pen(ink))
        drawRoundRect(-91f,-70f,91f,71f,23f,23f,pen(0xffe3f4ff.toInt()))
        drawLine(-54f,-24f,52f,-24f,pen(navy,19f))
        drawLine(-54f,22f,13f,22f,pen(0xff4363cd.toInt(),19f))
    }
    private fun Canvas.heart(x: Float, y: Float, size: Float) = layer(x,y) {
        scale(size,size)
        path.reset()
        path.moveTo(0f,75f)
        path.cubicTo(-175f,-32f,-55f,-122f,0f,-55f)
        path.cubicTo(55f,-122f,175f,-32f,0f,75f)
        drawPath(path,pen(ink,30f))
        drawPath(path,pen(0xffff94ad.toInt()))
    }
    private fun Canvas.fish(x: Float, y: Float, size: Float) = layer(x,y,-10f) {
        scale(size,size)
        path.reset()
        path.moveTo(53f,0f)
        path.lineTo(150f,-67f)
        path.lineTo(150f,67f)
        path.close()
        drawPath(path,pen(ink,26f))
        drawPath(path,pen(gold))
        drawOval(-125f,-70f,95f,70f,pen(ink,26f))
        drawOval(-125f,-70f,95f,70f,pen(gold))
        drawCircle(-70f,-10f,16f,pen(ink))
    }
    fun draw(c: Canvas, width: Int, height: Int, mood: PetMood, t: Float,
             gesture: CatGesture? = null, phase: Float = 0f) = with(c) {
        val s = min(width/1250f,height/1290f)
        val saved = save()
        translate((width-1250f*s)/2f,(height-1290f*s)/2f)
        scale(s,s)
        translate(0f,136f)
        val busy = mood==PetMood.BUSY
        val sleep = mood==PetMood.SLEEP
        val typing = busy || mood==PetMood.WORK
        val done = mood==PetMood.DONE
        val wave = sin(t*if(busy) 7f else 3.4f)
        val breath = sin(t*2.3f)
        val response = sin(phase*PI.toFloat()).coerceAtLeast(0f)
        val petting = if (gesture == CatGesture.STROKE) response else 0f
        val highFive = if (gesture == CatGesture.HIGH_FIVE) response else 0f
        val bounce = if (done) -abs(sin(t*4.1f))*73f else -highFive*64f
        val nod = when {
            sleep -> 37f + breath*18f
            busy -> abs(wave)*23f
            typing -> wave*12f
            else -> breath*10f
        }
        drawOval(121f,993f,1150f,1080f,pen(0x35141139))
        layer(0f,bounce) {
            tail(if (sleep) 3f*breath else 7f*wave)
            sprite(art.cloak,32f,116f)
            val tilt = when (mood) {
                PetMood.WAIT -> -5f + wave*3f
                PetMood.ERROR -> 5f
                PetMood.BUSY -> wave*3f
                PetMood.SLEEP -> 4f
                else -> wave
            }
            layer(598f,462f+nod+petting*32f,tilt+petting*9f) {
                translate(-598f,-462f)
                sprite(art.face,90f,-48f)
                if (petting>.2f || sleep || mood==PetMood.OFFLINE || t%3.5f>3.34f) sprite(art.closedEye,638f,236f)
                if (sleep || mood==PetMood.ERROR || mood==PetMood.OFFLINE || mood==PetMood.SYNC)
                    sprite(art.closedMouth,558f,432f)
                if (typing) headset()
            }
            val tap = if (typing) sin(t*if (busy) 24f else 13f)*if (busy) 53f else 36f else 0f
            val lift = if (done) 52f+wave*33f else 0f
            val ask = mood == PetMood.WAIT
            val paw = max(highFive*190f,if (ask) 104f+wave*36f else lift)
            val reach = max(highFive*104f,if (ask) 52f+wave*9f else 0f)
            // Forearms stay behind the cover as the paws lift off the keyboard.
            if (ask || done || highFive>0f) {
                drawLine(854f,546f,879f+reach,539f-paw,pen(ink,110f))
                drawLine(854f,546f,879f+reach,539f-paw,pen(0xffe8dce6.toInt(),98f))
                if (done) drawLine(493f,648f,490f,631f-lift,pen(0xffe8dce6.toInt(),97f))
            }
            book(typing,wave)
            sprite(art.left,388f,552f+min(0f,tap)-lift)
            sprite(art.right,768f+reach,454f+min(0f,-tap)-paw)
        }
        when (gesture) {
            CatGesture.STROKE -> heart(233f,258f-phase*205f,.55f+response*.56f)
            CatGesture.FISH -> {
                val approach=(phase*1.65f).coerceAtMost(1f)
                if (phase<.67f) fish(954f-approach*340f,803f-approach*358f,1f-approach*.45f)
                else heart(225f,142f,response+.35f)
            }
            CatGesture.HIGH_FIVE -> star(1095f,480f-highFive*178f,44f+highFive*50f)
            null -> Unit
        }
        when(mood) {
            PetMood.SLEEP -> for (i in 0..1) {
                val phase = (t*.42f+i*.5f)%1f
                paint.textSize = 135f+phase*75f
                val x = 993f+phase*135f
                val y = 295f-250f*phase
                drawText("Z",x,y,pen(ink,31f))
                drawText("Z",x,y,pen(Color.WHITE))
            }
            PetMood.DONE -> {
                star(199f,64f+wave*36f,76f)
                star(1077f,134f,99f+wave*22f)
                star(1134f,389f+wave*27f,49f)
            }
            PetMood.WORK -> star(1071f,168f+wave*22f,79f+wave*16f)
            PetMood.BUSY -> {
                task(179f,71f+wave*40f,-13f)
                task(1065f,163f-wave*44f,13f)
            }
            else -> signal(mood,t,wave)
        }
        restoreToCount(saved)
    }
}
