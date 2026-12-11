package dev.codexpocket.app

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CollapsedCodeLines=12

@Composable internal fun MarkdownCodeBlock(code:String,language:String,ordinal:Int,onInteraction:()->Unit={}){
    // Identity comes from the containing message and block position, not its
    // changing text. Appending a streamed response must preserve reading choices.
    var expanded by rememberSaveable{mutableStateOf(false)}
    var wrap by rememberSaveable{mutableStateOf(true)}
    var clipped by remember{mutableStateOf(false)}
    var copied by remember(code){mutableStateOf(false)}
    var copyFailed by remember{mutableStateOf(false)}
    val clipboard=LocalClipboard.current
    val scope=rememberCoroutineScope()
    val horizontal=rememberScrollState()
    // CommonMark includes the final line terminator. Omit only its empty display
    // row; the original literal, including indentation and blank lines, is copied.
    val display=remember(code){code.removeSuffix("\n")}
    val lineCount=remember(code){if(code.isEmpty())0 else display.count{it=='\n'}+1}
    LaunchedEffect(copied){if(copied){delay(1800);copied=false}}
    Surface(
        modifier=Modifier.fillMaxWidth().testTag("code-block-$ordinal"),
        shape=RoundedCornerShape(12.dp),
        color=PocketPalette.subtle,
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)
    ){
        Column{
            Row(Modifier.fillMaxWidth().padding(start=12.dp,end=4.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f).padding(vertical=8.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                    Text(language.ifBlank{"代码"},fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurface)
                    Text("$lineCount 行",fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(
                    onClick={onInteraction();wrap=!wrap},
                    modifier=Modifier.heightIn(min=48.dp).testTag("code-wrap-$ordinal").semantics{
                        contentDescription=if(wrap)"关闭自动换行，左右滑动"else"开启自动换行"
                        stateDescription=if(wrap)"自动换行"else"横向滚动"
                    },
                    colors=ButtonDefaults.textButtonColors(contentColor=if(wrap)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant),
                    contentPadding=PaddingValues(horizontal=12.dp)
                ){Text("换行",fontSize=12.sp)}
                IconButton(
                    onClick={
                        onInteraction()
                        scope.launch{
                            try{
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(language.ifBlank{"代码"},code)))
                                copied=true;copyFailed=false
                            }catch(e:CancellationException){throw e}
                            catch(_:Exception){copyFailed=true}
                        }
                    },
                    modifier=Modifier.size(48.dp).testTag("code-copy-$ordinal").semantics{
                        contentDescription="复制代码"
                        stateDescription=if(copied)"已复制"else"复制完整代码块"
                        liveRegion=LiveRegionMode.Polite
                    }
                ){PocketIcon(if(copied)"检查"else"复制",Modifier.size(17.dp))}
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.fillMaxWidth().testTag("code-scroll-$ordinal")
                .then(if(wrap)Modifier else Modifier.horizontalScroll(horizontal))
                .padding(12.dp)){
                if(code.isEmpty())Text("空代码块",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                else SelectionContainer{
                    Text(display,modifier=Modifier.testTag("code-content-$ordinal").semantics{stateDescription=when{expanded->"已展开";clipped||lineCount>CollapsedCodeLines->"已收起";else->"完整代码"}},
                        fontFamily=FontFamily.Monospace,fontSize=13.sp,lineHeight=20.sp,
                        softWrap=wrap,maxLines=if(expanded)Int.MAX_VALUE else CollapsedCodeLines,
                        overflow=TextOverflow.Clip,color=MaterialTheme.colorScheme.onSurface,
                        onTextLayout={if(!expanded)clipped=it.hasVisualOverflow})
                }
            }
            if(!wrap&&horizontal.maxValue>0)Text("左右滑动查看代码",Modifier.padding(start=12.dp,end=12.dp,bottom=8.dp),fontSize=11.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(copyFailed)Text("复制失败，请重试或长按选择代码",Modifier.padding(horizontal=12.dp,vertical=8.dp).semantics{liveRegion=LiveRegionMode.Polite},fontSize=12.sp,color=MaterialTheme.colorScheme.error)
            if(expanded||clipped||lineCount>CollapsedCodeLines){
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
                TextButton(onClick={onInteraction();expanded=!expanded},
                    modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("code-expand-$ordinal"),
                    contentPadding=PaddingValues(horizontal=12.dp,vertical=10.dp)){
                    PocketIcon(if(expanded)"上拉"else"下拉",Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if(expanded)"收起代码"else"展开全部代码",fontSize=12.sp)
                }
            }
        }
    }
}
