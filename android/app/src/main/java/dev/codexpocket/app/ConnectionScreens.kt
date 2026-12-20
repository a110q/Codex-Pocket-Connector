package dev.codexpocket.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable fun ConnectionChooser(onCloud:()->Unit,onLan:()->Unit,onSelfHost:()->Unit,onBack:(()->Unit)?=null){
    val colors=MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(),color=Color.Transparent){
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            CodexMark(Modifier.size(28.dp))
            Text("Codex Pocket",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            onBack?.let{PocketAction("关闭","返回工作空间",onClick=it)}
        }
        Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("选择连接方式",style=MaterialTheme.typography.titleLarge)
            Text("选择手机与电脑的连接方式，之后仍可切换。",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
        }
        Surface(Modifier.fillMaxWidth(),color=colors.surface,shape=MaterialTheme.shapes.medium){
            Column{
                ConnectionModeCard("公网连接","外出或跨网络使用 · 需登录已批准的账号","网页",onCloud)
                HorizontalDivider(Modifier.padding(start=68.dp,end=16.dp),color=colors.outlineVariant)
                ConnectionModeCard("局域网直连","同一 Wi-Fi 或局域网使用 · 无需账号审批","局域网",onLan)
                HorizontalDivider(Modifier.padding(start=68.dp,end=16.dp),color=colors.outlineVariant)
                ConnectionModeCard("自建中继","连接自己部署的中继服务","中继",onSelfHost)
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.Top){
            CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant){PocketIcon("电脑",Modifier.padding(top=2.dp).size(16.dp))}
            Text("请保持电脑、Codex 和电脑连接器运行。",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
        }
        UpdateEntry()
    }}
}

@Composable private fun ConnectionModeCard(title:String,description:String,icon:String,onClick:()->Unit){
    val colors=MaterialTheme.colorScheme
    val touch=remember{MutableInteractionSource()}
    Surface(onClick=onClick,interactionSource=touch,modifier=Modifier.fillMaxWidth(),color=Color.Transparent,contentColor=colors.onSurface){
        Row(Modifier.fillMaxWidth().heightIn(min=84.dp).padding(horizontal=14.dp,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
            PocketIconTile(icon,Modifier.liquidPress(touch),colors.onSurfaceVariant)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(title,style=MaterialTheme.typography.titleMedium)
                Text(description,fontSize=13.sp,lineHeight=19.sp,color=colors.onSurfaceVariant)
            }
            CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant){PocketIcon("展开",Modifier.size(20.dp))}
        }
    }
}

@Composable fun ConnectionSetupHeader(title:String,onBack:()->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=58.dp).padding(start=4.dp,end=20.dp),verticalAlignment=Alignment.CenterVertically){
        PocketAction("返回","返回选择连接方式",onClick=onBack)
        Text(title,fontSize=18.sp,fontWeight=FontWeight.SemiBold)
    }
    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
}

@Composable fun ConnectionGuide(local:Boolean,onBack:()->Unit,onScan:()->Unit,currentService:String?=null,onUseCurrent:(()->Unit)?=null){
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()){
        ConnectionSetupHeader(if(local)"局域网直连"else"自建中继",onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(20.dp)){
            Text("无需登录或账号审批，扫码后由电脑确认。",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            val steps=if(local)listOf(
                "检查网络" to "手机和电脑需接入同一局域网。",
                "在电脑选择「局域网直连」" to "连接 Codex 后，打开「配对手机」二维码。",
                "手机扫码，电脑确认" to "核对设备后，在电脑点击「允许连接」。"
            )else listOf(
                "在电脑选择「自建中继」" to "填写中继地址和公开证书，点击「验证并使用自建中继」。",
                "连接 Codex，显示配对码" to "服务验证通过后，在电脑进入「配对手机」。",
                "手机扫码，电脑确认" to "核对中继地址，在电脑上确认配对请求。"
            )
            steps.forEachIndexed{index,(title,description)->
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Surface(color=MaterialTheme.colorScheme.primaryContainer,shape=MaterialTheme.shapes.small,modifier=Modifier.size(30.dp)){
                        Box(contentAlignment=Alignment.Center){Text("${index+1}",fontSize=14.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.primary)}
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Text(title,fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.Medium)
                        Text(description,fontSize=13.sp,lineHeight=21.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if(!local&&currentService!=null)Surface(color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(12.dp),border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
                Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("已配置的自建服务",fontSize=13.sp,fontWeight=FontWeight.Medium)
                    Text(currentService,fontSize=13.sp,lineHeight=21.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Column(Modifier.padding(start=24.dp,end=24.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            PocketPrimaryButton(onClick=onScan,modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)){
                PocketIcon("扫码",Modifier.size(22.dp));Spacer(Modifier.width(10.dp));Text(if(local)"扫码连接电脑"else"扫码配置服务",fontSize=16.sp,fontWeight=FontWeight.SemiBold)
            }
            if(!local&&currentService!=null&&onUseCurrent!=null)OutlinedButton(onClick=onUseCurrent,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=MaterialTheme.shapes.medium){Text("使用已配对电脑")}
        }
    }
}
