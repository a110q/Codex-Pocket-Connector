package dev.codexpocket.app

import android.text.Spanned
import android.widget.TextView
import android.content.Context
import android.view.View.MeasureSpec
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.Table
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.Document
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.IndentedCodeBlock

sealed interface MarkdownPart {
    data class Prose(val content:Spanned):MarkdownPart
    data class Grid(val table:Table):MarkdownPart
    data class Code(val text:String,val language:String):MarkdownPart
    data class Citation(val name:String,val link:String):MarkdownPart
}
internal fun markdownParts(markwon:Markwon,text:String,fileCitations:Boolean=false):List<MarkdownPart> = buildList {
    val citations=if(fileCitations&&":codex-file-citation{" in text)FileCitationMarkup(text) else null
    val document=citations?.parse(markwon)?:markwon.parse(text)
    var prose=Document()
    fun flush(){
        if(prose.firstChild==null)return
        val rendered=markwon.render(prose)
        if(citations==null)add(MarkdownPart.Prose(rendered)) else citations.appendParts(rendered,this)
        prose=Document()
    }
    var node=document.firstChild
    while(node!=null){
        val next=node.next
        when(node){
            is TableBlock->{flush();Table.parse(markwon,node)?.let{add(MarkdownPart.Grid(it))}}
            is FencedCodeBlock->{flush();add(MarkdownPart.Code(node.literal,node.info.orEmpty().trim().takeWhile{!it.isWhitespace()}))}
            is IndentedCodeBlock->{flush();add(MarkdownPart.Code(node.literal,""))}
            else->{node.unlink();prose.appendChild(node)}
        }
        node=next
    }
    flush()
}
// Lazy prefetch may measure an AndroidView at a different width before placing
// it in its final Compose bounds. Rebuild TextView's cached text layout at the
// placed width, including its height, instead of drawing the narrow cache.
internal class MarkdownTextView(context:Context):TextView(context){
    override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int){
        super.onLayout(changed,left,top,right,bottom)
        val available=right-left-compoundPaddingLeft-compoundPaddingRight
        if(available>0&&layout!=null&&layout.width!=available){
            // Bypass any cached result for the prefetch width, but still let
            // View.measure update the framework's measurement and layout flags.
            forceLayout()
            measure(MeasureSpec.makeMeasureSpec(right-left,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED))
            super.onLayout(true,left,top,right,bottom)
            requestLayout()
        }
    }
}
@Composable internal fun MarkdownSpanned(content:Spanned,color:Int,linkColor:Int,modifier:Modifier=Modifier,alignment:Table.Alignment?=null,strong:Boolean=false,imageSupport:MarkdownImageSupport?=null){
    var width by remember{mutableIntStateOf(1)}
    val rendered=imageSpanned(content,imageSupport,width,LocalDensity.current.density)
    AndroidView(modifier=modifier.fillMaxWidth().onSizeChanged{width=it.width},factory={MarkdownTextView(it).apply{
        textSize=15.5f;includeFontPadding=false;setFallbackLineSpacing(false);setTextIsSelectable(true)
        movementMethod=android.text.method.LinkMovementMethod.getInstance()
        setLineHeight(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,25f,resources.displayMetrics).toInt())
    }},update={
        it.setTextColor(color);it.setLinkTextColor(linkColor);it.text=rendered;it.setTypeface(null,if(strong)android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        it.gravity=when(alignment){Table.Alignment.CENTER->android.view.Gravity.CENTER_HORIZONTAL;Table.Alignment.RIGHT->android.view.Gravity.RIGHT;else->android.view.Gravity.LEFT}
    })
}
@Composable internal fun MarkdownTable(table:Table,color:Int,linkColor:Int,imageSupport:MarkdownImageSupport?=null){
    val rows=table.rows()
    val count=rows.maxOfOrNull{it.columns().size}?:0
    if(count==0)return
    val widths=(0 until count).map{column->
        val length=rows.maxOf{it.columns().getOrNull(column)?.content()?.length?:0}
        (if(count<=2)maxOf(140,minOf(220,80+length*6))else maxOf(128,minOf(220,60+length*5))).dp
    }
    val scroll=rememberScrollState()
    val wide=scroll.maxValue in 1 until Int.MAX_VALUE
    Column(Modifier.fillMaxWidth()){
        Surface(shape=RoundedCornerShape(10.dp),border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),color=MaterialTheme.colorScheme.surface){
            Column(Modifier.horizontalScroll(scroll).semantics{contentDescription=if(wide)"表格，可横向滚动"else"表格"}){
                rows.forEachIndexed{index,row->
                    if(index>0)HorizontalDivider()
                    Surface(color=if(row.header())MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface){
                        Row(Modifier.height(IntrinsicSize.Min)){
                            (0 until count).forEach{column->
                                if(column>0)VerticalDivider()
                                val cell=row.columns().getOrNull(column)
                                Box(Modifier.width(widths[column]).fillMaxHeight().padding(horizontal=12.dp,vertical=10.dp)){
                                    cell?.let{MarkdownSpanned(it.content(),color,linkColor,Modifier.fillMaxWidth(),it.alignment(),row.header(),imageSupport)}
                                }
                            }
                        }
                    }
                }
            }
        }
        if(wide)Text("左右滑动查看表格",Modifier.padding(top=4.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
