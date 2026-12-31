package dev.codexpocket.app

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val PocketGreen = Color(0xFF306D4E)

object PocketPalette {
    @Composable private fun tone(light:Long,dark:Long)=Color(if(MaterialTheme.colorScheme.background.luminance()>.5f)light else dark)
    val muted:Color @Composable get()=tone(0xFF525965,0xFFB7BDC7)
    val subtle:Color @Composable get()=tone(0xFFE8EBF0,0xFF292C32)
    val lavender:Color @Composable get()=tone(0xFFEEF3FC,0xFF2A3549)
    val lavenderBorder:Color @Composable get()=tone(0xFFCCD9EF,0xFF455A7C)
    val bubbleBorder:Color @Composable get()=tone(0xFFD5E0F2,0xFF455A7C)
    val inputBorder:Color @Composable get()=tone(0xFF82B9FF,0xFF42454D)
    val errorBorder:Color @Composable get()=tone(0xFFEAC4C8,0xFF714951)
}

@Composable fun pocketSuccess():Color = if(MaterialTheme.colorScheme.background.luminance()>.5f)PocketGreen else Color(0xFF82B89D)

@Composable fun PocketTheme(appearance:String="system",content:@Composable ()->Unit) {
    val dark=when(appearance){"dark"->true;"light"->false;else->isSystemInDarkTheme()}
    val view=LocalView.current
    SideEffect{(view.context as? android.app.Activity)?.window?.let{window->
        androidx.core.view.WindowCompat.getInsetsController(window,view).apply{isAppearanceLightStatusBars=!dark;isAppearanceLightNavigationBars=!dark}
    }}
    val colors=if(dark)darkColorScheme(
        primary=Color(0xFF82B9FF),onPrimary=Color(0xFF172C50),primaryContainer=Color(0xFF2B3D58),onPrimaryContainer=Color(0xFFDFE9FB),
        secondary=Color(0xFF82B9FF),onSecondary=Color(0xFF172C50),secondaryContainer=Color(0xFF2A3549),onSecondaryContainer=Color(0xFFDFE9FB),
        tertiary=Color(0xFFD8B270),tertiaryContainer=Color(0xFF3B3020),onTertiaryContainer=Color(0xFFEBD3A5),
        background=Color(0xFF17181C),onBackground=Color(0xFFF5F5F7),surface=Color(0xFF22242A),onSurface=Color(0xFFF5F5F7),
        surfaceVariant=Color(0xFF2F3239),onSurfaceVariant=Color(0xFFB7BDC7),outline=Color(0xFF8895AB),outlineVariant=Color(0xFF42454D),
        surfaceContainerLowest=Color(0xFF10141C),surfaceContainerLow=Color(0xFF1E2025),surfaceContainer=Color(0xFF292C32),surfaceContainerHigh=Color(0xFF2F3239),surfaceContainerHighest=Color(0xFF42454D),
        error=Color(0xFFFFB4AC),errorContainer=Color(0xFF402522),onErrorContainer=Color(0xFFFFDAD4),surfaceTint=Color.Transparent
    )else lightColorScheme(
        primary=Color(0xFF005CBF),onPrimary=Color.White,primaryContainer=Color(0xFFDCEBFE),onPrimaryContainer=Color(0xFF153B68),
        secondary=Color(0xFF005CBF),onSecondary=Color.White,secondaryContainer=Color(0xFFEEF3FC),onSecondaryContainer=Color(0xFF005CBF),
        tertiary=Color(0xFF805912),tertiaryContainer=Color(0xFFFCF3E1),onTertiaryContainer=Color(0xFF725315),
        background=Color(0xFFF4F5F8),onBackground=Color(0xFF1D1D1F),surface=Color.White,onSurface=Color(0xFF1D1D1F),
        surfaceVariant=Color(0xFFE8EBF0),onSurfaceVariant=Color(0xFF525965),outline=Color(0xFF758298),outlineVariant=Color(0xFFD8DCE3),
        surfaceContainerLowest=Color.White,surfaceContainerLow=Color(0xFFF0F3F8),surfaceContainer=Color(0xFFE8EBF0),surfaceContainerHigh=Color(0xFFE7EDF6),surfaceContainerHighest=Color(0xFFD8DCE3),
        error=Color(0xFFAD3E4C),errorContainer=Color(0xFFFFF1F1),onErrorContainer=Color(0xFF903442),surfaceTint=Color.Transparent
    )
    MaterialTheme(colorScheme=colors,shapes=Shapes(extraSmall=RoundedCornerShape(8.dp),small=RoundedCornerShape(14.dp),medium=RoundedCornerShape(16.dp),large=RoundedCornerShape(24.dp),extraLarge=RoundedCornerShape(28.dp)),typography=Typography(
        bodyLarge=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=15.sp,lineHeight=24.sp),
        bodyMedium=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=14.sp,lineHeight=22.sp),
        bodySmall=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=12.sp,lineHeight=18.sp),
        titleLarge=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=22.sp,lineHeight=30.sp,fontWeight=FontWeight.SemiBold),
        titleMedium=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=16.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold),
        labelMedium=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=13.sp,lineHeight=19.sp,fontWeight=FontWeight.Medium),
        labelLarge=TextStyle(fontFamily=FontFamily.SansSerif,fontSize=14.sp,fontWeight=FontWeight.Medium)
    )){CompositionLocalProvider(LocalContentColor provides colors.onBackground){PocketBackdrop(content)}}
}

// Chat glyphs are converted directly from the supplied HTML's SVG assets.
@Composable fun PocketIcon(kind:String,modifier:Modifier=Modifier) {
    val sourceIcon=when(kind){
        "返回"->R.drawable.ref_back;"更多"->R.drawable.ref_more;"发送"->R.drawable.ref_send
        "附件"->R.drawable.ref_attachment;"运行配置"->R.drawable.ref_settings;"终端"->R.drawable.ref_terminal
        "项目","文件夹"->R.drawable.ref_folder;"异常"->R.drawable.ref_error
        else->null
    }
    if(sourceIcon!=null){Icon(painterResource(sourceIcon),contentDescription=null,modifier=modifier.size(22.dp));return}

    val color=LocalContentColor.current
    Canvas(modifier.size(22.dp)) {
        val s=size.minDimension;val stroke=Stroke(s*.08f,cap=StrokeCap.Round)
        fun line(x:Float,y:Float,x2:Float,y2:Float)=drawLine(color,Offset(x*s,y*s),Offset(x2*s,y2*s),s*.08f,cap=StrokeCap.Round)
        fun rect(x:Float,y:Float,w:Float,h:Float,r:Float=.08f)=drawRoundRect(color,Offset(s*x,s*y),Size(s*w,s*h),CornerRadius(s*r),style=stroke)
        when(kind){
            "项目","工作台","文件夹"->{val p=Path().apply{moveTo(.1f*s,.26f*s);quadraticTo(.1f*s,.19f*s,.18f*s,.19f*s);lineTo(.4f*s,.19f*s);lineTo(.51f*s,.32f*s);lineTo(.82f*s,.32f*s);quadraticTo(.9f*s,.32f*s,.9f*s,.4f*s);lineTo(.9f*s,.78f*s);quadraticTo(.9f*s,.85f*s,.82f*s,.85f*s);lineTo(.18f*s,.85f*s);quadraticTo(.1f*s,.85f*s,.1f*s,.78f*s);close()};drawPath(p,color,style=stroke)}
            "归档"->{rect(.1f,.15f,.8f,.2f,.04f);rect(.16f,.35f,.68f,.5f,.05f);line(.4f,.52f,.6f,.52f)}
            "恢复"->{line(.13f,.4f,.13f,.16f);line(.13f,.4f,.37f,.4f)
                drawArc(color,210f,286f,false,Offset(.16f*s,.16f*s),Size(.68f*s,.68f*s),style=stroke)}
            "终端"->{rect(.1f,.14f,.8f,.72f);line(.25f,.33f,.4f,.48f);line(.4f,.48f,.25f,.63f);line(.51f,.64f,.72f,.64f)}
            "会话"->{rect(.13f,.16f,.74f,.58f,.15f);line(.3f,.74f,.23f,.87f);line(.23f,.87f,.48f,.74f);for(x in listOf(.33f,.5f,.67f))drawCircle(color,s*.028f,Offset(s*x,s*.45f))}
            "电脑"->{rect(.1f,.13f,.8f,.58f);line(.5f,.72f,.5f,.88f);line(.3f,.88f,.7f,.88f)}
            "用户","用户组"->{
                val group=kind=="用户组"
                val center=if(group).38f else .5f
                val width=if(group).58f else .67f
                drawCircle(color,.18f*s,Offset(center*s,.31f*s),style=stroke)
                drawArc(color,180f,180f,false,Offset((center-width/2)*s,.61f*s),Size(width*s,.48f*s),style=stroke)
                if(group){
                    drawArc(color,-76f,152f,false,Offset(.47f*s,.13f*s),Size(.36f*s,.36f*s),style=stroke)
                    drawArc(color,-71f,71f,false,Offset(.45f*s,.61f*s),Size(.46f*s,.48f*s),style=stroke)
                }
            }
            "通知"->{
                val bell=Path().apply{
                    moveTo(.16f*s,.72f*s)
                    cubicTo(.34f*s,.5f*s,.13f*s,.18f*s,.5f*s,.18f*s)
                    cubicTo(.87f*s,.18f*s,.66f*s,.5f*s,.84f*s,.72f*s)
                    close()
                }
                drawPath(bell,color,style=stroke)
                line(.5f,.11f,.5f,.17f)
                drawArc(color,25f,130f,false,Offset(.4f*s,.69f*s),Size(.2f*s,.2f*s),style=stroke)
            }
            "搜索"->{drawCircle(color,s*.28f,Offset(s*.43f,s*.43f),style=stroke);line(.65f,.65f,.87f,.87f)}
            "新增"->{line(.5f,.2f,.5f,.8f);line(.2f,.5f,.8f,.5f)}
            "返回"->{line(.63f,.2f,.33f,.5f);line(.33f,.5f,.63f,.8f)}
            "展开"->{line(.36f,.25f,.61f,.5f);line(.61f,.5f,.36f,.75f)}
            "下拉"->{line(.25f,.37f,.5f,.62f);line(.5f,.62f,.75f,.37f)}
            "上拉"->{line(.25f,.62f,.5f,.37f);line(.5f,.37f,.75f,.62f)}
            "关闭"->{line(.25f,.25f,.75f,.75f);line(.75f,.25f,.25f,.75f)}
            "更多"->{for(x in listOf(.2f,.5f,.8f))drawCircle(color,s*.06f,Offset(s*x,s*.5f))}
            "发送"->{val p=Path().apply{moveTo(.24f*s,.15f*s);lineTo(.88f*s,.5f*s);lineTo(.24f*s,.85f*s);lineTo(.36f*s,.5f*s);close()};drawPath(p,color,style=stroke);line(.39f,.5f,.82f,.5f)}
            "前往"->{line(.16f,.5f,.84f,.5f);line(.56f,.23f,.84f,.5f);line(.84f,.5f,.56f,.77f)}
            "停止"->drawRoundRect(color,Offset(s*.25f,s*.25f),Size(s*.5f,s*.5f),CornerRadius(s*.06f))
            "继续"->drawPath(Path().apply{moveTo(.26f*s,.18f*s);quadraticTo(.26f*s,.09f*s,.35f*s,.14f*s);lineTo(.84f*s,.44f*s);quadraticTo(.93f*s,.5f*s,.84f*s,.56f*s);lineTo(.35f*s,.86f*s);quadraticTo(.26f*s,.91f*s,.26f*s,.82f*s);close()},color)
            "检查"->{line(.2f,.52f,.4f,.72f);line(.4f,.72f,.8f,.28f)}
            "网页"->{drawCircle(color,s*.38f,style=stroke);drawOval(color,Offset(.33f*s,.12f*s),Size(.34f*s,.76f*s),style=stroke);line(.13f,.5f,.87f,.5f)}
            "局域网"->{drawArc(color,215f,110f,false,Offset(s*.06f,s*.16f),Size(s*.88f,s*.88f),style=stroke);drawArc(color,215f,110f,false,Offset(s*.23f,s*.36f),Size(s*.54f,s*.54f),style=stroke);drawArc(color,215f,110f,false,Offset(s*.4f,s*.56f),Size(s*.2f,s*.2f),style=stroke);drawCircle(color,s*.04f,Offset(s*.5f,s*.86f))}
            "中继"->{rect(.15f,.12f,.7f,.31f,.06f);rect(.15f,.57f,.7f,.31f,.06f);drawCircle(color,s*.025f,Offset(s*.3f,s*.275f));drawCircle(color,s*.025f,Offset(s*.3f,s*.725f));line(.6f,.275f,.71f,.275f);line(.6f,.725f,.71f,.725f)}
            "扫码"->{line(.13f,.35f,.13f,.13f);line(.13f,.13f,.35f,.13f);line(.65f,.13f,.87f,.13f);line(.87f,.13f,.87f,.35f);line(.87f,.65f,.87f,.87f);line(.87f,.87f,.65f,.87f);line(.35f,.87f,.13f,.87f);line(.13f,.87f,.13f,.65f);rect(.3f,.3f,.13f,.13f,.01f);rect(.57f,.3f,.13f,.13f,.01f);rect(.3f,.57f,.13f,.13f,.01f);line(.57f,.57f,.7f,.57f);line(.7f,.57f,.7f,.7f)}
            "文件"->{val p=Path().apply{moveTo(.23f*s,.12f*s);lineTo(.59f*s,.12f*s);lineTo(.8f*s,.33f*s);lineTo(.8f*s,.88f*s);lineTo(.23f*s,.88f*s);close()};drawPath(p,color,style=stroke);line(.58f,.13f,.58f,.34f);line(.58f,.34f,.79f,.34f)}
            "编辑"->{val p=Path().apply{moveTo(.16f*s,.65f*s);lineTo(.68f*s,.14f*s);lineTo(.85f*s,.31f*s);lineTo(.34f*s,.82f*s);lineTo(.13f*s,.87f*s);close()};drawPath(p,color,style=stroke);line(.57f,.25f,.74f,.42f)}
            "删除"->{line(.14f,.26f,.86f,.26f);line(.38f,.15f,.62f,.15f);val p=Path().apply{moveTo(.25f*s,.29f*s);lineTo(.29f*s,.86f*s);lineTo(.71f*s,.86f*s);lineTo(.75f*s,.29f*s)};drawPath(p,color,style=stroke);line(.43f,.43f,.43f,.70f);line(.57f,.43f,.57f,.70f)}
            "图片"->{rect(.1f,.17f,.8f,.66f);drawCircle(color,s*.06f,Offset(s*.32f,s*.36f));line(.13f,.76f,.41f,.51f);line(.41f,.51f,.57f,.65f);line(.57f,.65f,.72f,.46f);line(.72f,.46f,.87f,.67f)}
            "复制"->{rect(.31f,.28f,.52f,.58f,.05f);line(.2f,.65f,.16f,.65f);line(.16f,.65f,.16f,.13f);line(.16f,.13f,.64f,.13f)}
            "附件"->{val p=Path().apply{moveTo(.66f*s,.32f*s);lineTo(.38f*s,.60f*s);cubicTo(.23f*s,.75f*s,.39f*s,.91f*s,.54f*s,.76f*s);lineTo(.81f*s,.49f*s);cubicTo(.98f*s,.32f*s,.74f*s,.08f*s,.57f*s,.25f*s);lineTo(.22f*s,.56f*s);cubicTo(.02f*s,.76f*s,.37f*s,.98f*s,.57f*s,.78f*s);lineTo(.83f*s,.52f*s)};drawPath(p,color,style=stroke)}
            "刷新"->{drawArc(color,35f,285f,false,Offset(s*.16f,s*.16f),Size(s*.68f,s*.68f),style=stroke);line(.86f,.2f,.86f,.43f);line(.86f,.43f,.64f,.43f)}
            "全屏"->{line(.16f,.39f,.16f,.16f);line(.16f,.16f,.39f,.16f);line(.61f,.84f,.84f,.84f);line(.84f,.84f,.84f,.61f);line(.61f,.16f,.84f,.16f);line(.84f,.16f,.84f,.39f);line(.16f,.61f,.16f,.84f);line(.16f,.84f,.39f,.84f)}
            "查看","只读"->{drawOval(color,Offset(s*.08f,s*.27f),Size(s*.84f,s*.46f),style=stroke);drawCircle(color,s*.12f,style=stroke)}
            "锁"->{rect(.23f,.42f,.54f,.45f);drawArc(color,180f,180f,false,Offset(s*.33f,s*.13f),Size(s*.34f,s*.58f),style=stroke)}
            "推理","任务"->{drawArc(color,140f,260f,false,Offset(s*.25f,s*.12f),Size(s*.5f,s*.56f),style=stroke);line(.34f,.61f,.38f,.77f);line(.66f,.61f,.62f,.77f);line(.38f,.77f,.62f,.77f);line(.42f,.88f,.58f,.88f)}
            "差异"->{line(.3f,.15f,.3f,.84f);line(.7f,.15f,.7f,.84f);line(.14f,.36f,.46f,.36f);line(.54f,.64f,.86f,.64f);line(.7f,.48f,.7f,.8f)}
            "时钟"->{drawCircle(color,s*.37f,style=stroke);line(.5f,.24f,.5f,.5f);line(.5f,.5f,.67f,.62f)}
            "用量"->{line(.17f,.87f,.17f,.62f);line(.39f,.87f,.39f,.42f);line(.61f,.87f,.61f,.22f);line(.83f,.87f,.83f,.12f)}
            "权限"->{val p=Path().apply{moveTo(.5f*s,.1f*s);lineTo(.82f*s,.25f*s);lineTo(.77f*s,.62f*s);lineTo(.5f*s,.89f*s);lineTo(.23f*s,.62f*s);lineTo(.18f*s,.25f*s);close()};drawPath(p,color,style=stroke);line(.36f,.48f,.46f,.59f);line(.46f,.59f,.66f,.37f)}
            "工具"->{rect(.15f,.15f,.27f,.27f,.04f);rect(.58f,.15f,.27f,.27f,.04f);rect(.15f,.58f,.27f,.27f,.04f);rect(.58f,.58f,.27f,.27f,.04f)}
            else->{drawCircle(color,s*.26f,style=stroke);drawCircle(color,s*.08f,style=stroke);for(i in 0..7){val a=i*Math.PI/4;drawLine(color,Offset((s*.5+s*.31*kotlin.math.cos(a)).toFloat(),(s*.5+s*.31*kotlin.math.sin(a)).toFloat()),Offset((s*.5+s*.42*kotlin.math.cos(a)).toFloat(),(s*.5+s*.42*kotlin.math.sin(a)).toFloat()),s*.06f,cap=StrokeCap.Round)}}
        }
    }
}

@Composable fun PocketAction(kind:String,label:String=kind,enabled:Boolean=true,onClick:()->Unit){
    val touch=remember{MutableInteractionSource()}
    IconButton(onClick=onClick,enabled=enabled,interactionSource=touch,modifier=Modifier.size(48.dp).liquidPress(touch).semantics{contentDescription=label}){PocketIcon(kind)}
}

@Composable internal fun PocketPrimaryButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,content:@Composable RowScope.()->Unit){
    val touch=remember{MutableInteractionSource()}
    Button(onClick=onClick,modifier=modifier.heightIn(min=48.dp).liquidPress(touch),enabled=enabled,
        interactionSource=touch,shape=RoundedCornerShape(15.dp),elevation=ButtonDefaults.buttonElevation(defaultElevation=0.dp,pressedElevation=1.dp),content=content)
}

@Composable internal fun PocketSwitch(checked:Boolean,onCheckedChange:(Boolean)->Unit,enabled:Boolean=true){
    val source=remember{MutableInteractionSource()}
    val c=MaterialTheme.colorScheme
    Switch(checked,onCheckedChange,enabled=enabled,interactionSource=source,
        modifier=Modifier.liquidPress(source).heightIn(min=48.dp),
        colors=SwitchDefaults.colors(checkedThumbColor=Color.White,checkedTrackColor=Color(0xFF086BC9),
            uncheckedTrackColor=c.surfaceContainerHighest,uncheckedThumbColor=c.onSurfaceVariant,uncheckedBorderColor=c.outlineVariant))
}

@Composable internal fun PocketSection(title:String){
    Text(title,Modifier.fillMaxWidth().padding(start=4.dp,top=16.dp,bottom=8.dp),style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
}

@Composable internal fun PocketSearchField(value:String,label:String,modifier:Modifier=Modifier,onChange:(String)->Unit){
    val colors=MaterialTheme.colorScheme
    OutlinedTextField(value,onChange,modifier.fillMaxWidth(),singleLine=true,shape=RoundedCornerShape(16.dp),
        colors=OutlinedTextFieldDefaults.colors(unfocusedContainerColor=colors.surface.copy(alpha=.6f),focusedContainerColor=colors.surface,unfocusedBorderColor=colors.outlineVariant),
        label={Text(label,style=MaterialTheme.typography.bodyMedium)},leadingIcon={PocketIcon("搜索",Modifier.size(20.dp))},
        trailingIcon=if(value.isEmpty())null else {{PocketAction("关闭","清空搜索"){onChange("")}}})
}

@Composable fun CodexMark(modifier:Modifier=Modifier){
    Image(painter=painterResource(R.drawable.codex_mark),contentDescription="Codex Pocket",modifier=modifier.size(28.dp))
}


@Composable internal fun PocketIconTile(kind:String,modifier:Modifier=Modifier,tint:Color=MaterialTheme.colorScheme.primary,filled:Boolean=false){
    Surface(modifier.size(42.dp),shape=RoundedCornerShape(14.dp),color=if(filled)tint else tint.copy(alpha=.10f),contentColor=if(filled)Color.White else tint){
        Box(contentAlignment=Alignment.Center){PocketIcon(kind,Modifier.size(22.dp))}
    }
}

@Composable fun PocketSheetHandle(){
    Box(Modifier.fillMaxWidth().padding(top=16.dp,bottom=12.dp),contentAlignment=Alignment.Center){
        Box(Modifier.size(width=36.dp,height=4.dp).background(MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(50)))
    }
}

// Original geometric POCKET lettering. Shared 5×7 grid with the desktop wordmark.
@Composable internal fun PocketWordmark(modifier:Modifier=Modifier){
    val ink=MaterialTheme.colorScheme.primary
    val rows=remember{listOf(
        listOf("11110","10001","10001","11110","10000","10000","10000"),
        listOf("01110","10001","10001","10001","10001","10001","01110"),
        listOf("01111","10000","10000","10000","10000","10000","01111"),
        listOf("10001","10010","10100","11000","10100","10010","10001"),
        listOf("11111","10000","10000","11110","10000","10000","11111"),
        listOf("11111","00100","00100","00100","00100","00100","00100")
    )}
    Canvas(modifier.aspectRatio(35f/7f).semantics{contentDescription="Pocket"}){
        val cell=size.width/35f
        rows.forEachIndexed{letter,glyph->glyph.forEachIndexed{y,row->row.forEachIndexed{x,bit->
            if(bit=='1')drawRect(ink,Offset((letter*6+x)*cell,y*cell),Size(cell*.88f,cell*.88f))
        }}}
    }
}
