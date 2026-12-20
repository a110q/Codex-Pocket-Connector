package dev.codexpocket.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.time.*
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun ConnectionBadge(model:PocketModel,compact:Boolean=false,heading:String?=null,onClick:()->Unit){
    var expanded by remember{mutableStateOf(false)}
    Column(Modifier.heightIn(min=48.dp).clickable{expanded=true}.semantics{contentDescription="快速切换电脑";stateDescription=if(model.connected)"已连接"else model.status},verticalArrangement=Arrangement.Center){
        if(heading!=null)Text(heading,fontSize=18.sp,lineHeight=24.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
        Row(Modifier.widthIn(max=if(compact)148.dp else 260.dp).heightIn(min=if(heading==null)48.dp else 20.dp).padding(end=8.dp),verticalAlignment=Alignment.CenterVertically){
            Box(Modifier.size(6.dp).background(if(model.connected)pocketSuccess() else PocketPalette.muted,RoundedCornerShape(50)))
            Spacer(Modifier.width(7.dp))
            Text(model.profile?.computerName()?:"我的电脑",modifier=Modifier.weight(1f,false),maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(!model.connected){Spacer(Modifier.width(4.dp));Text(if(model.status.contains("离线"))"离线"else"未连接",style=MaterialTheme.typography.bodySmall,color=PocketPalette.muted)}
            Spacer(Modifier.width(6.dp));CompositionLocalProvider(LocalContentColor provides PocketPalette.muted){PocketIcon("下拉",Modifier.size(12.dp))}
        }
    }
    if(expanded)ModalBottomSheet(onDismissRequest={expanded=false},containerColor=MaterialTheme.colorScheme.surface,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),shape=RoundedCornerShape(topStart=26.dp,topEnd=26.dp)){
        Column(Modifier.fillMaxWidth().heightIn(max=600.dp).verticalScroll(rememberScrollState()).padding(horizontal=16.dp).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("切换连接的电脑",Modifier.padding(bottom=4.dp),fontSize=16.sp,fontWeight=FontWeight.SemiBold)
            model.computers.forEach{computer->
                val current=computer.optString("hostId")==model.profile?.optString("hostId")
                Surface(onClick={if(model.switchComputer(computer.getString("hostId")))expanded=false},enabled=current||model.canSwitchComputer,
                    color=if(current)MaterialTheme.colorScheme.primaryContainer.copy(alpha=.5f)else PocketPalette.subtle,
                    shape=MaterialTheme.shapes.medium,border=BorderStroke(1.dp,if(current)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)){
                    Row(Modifier.fillMaxWidth().heightIn(min=54.dp).padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text(computer.computerName(),fontSize=14.sp,fontWeight=if(current)FontWeight.SemiBold else FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text(if(current)model.status else if(PocketConnection.isLanPairing(computer))"局域网 · 已保存"else"公网远程 · 已保存",fontSize=12.sp,color=PocketPalette.muted)
                        }
                        Spacer(Modifier.width(8.dp));Text(if(current)if(model.connected)"已连接"else"当前"else"切换",fontSize=12.sp,color=if(current&&model.connected)pocketSuccess()else PocketPalette.muted)
                    }
                }
            }
            TextButton(onClick={expanded=false;onClick()},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(12.dp)){PocketIcon("电脑",Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("管理电脑与名称")}
        }
    }
}

internal fun threadTime(thread:JSONObject,completedAt:Long?=null):String{
    val raw=thread.optString("updatedAt").ifBlank{thread.optString("recencyAt")}
    return try{
        val instant=Instant.ofEpochMilli(completedAt?:threadTimestamp(raw)?:return "")
        val date=instant.atZone(ZoneId.systemDefault());val today=LocalDate.now()
        val time=date.format(DateTimeFormatter.ofPattern("HH:mm"))
        when(date.toLocalDate()){today->time;today.minusDays(1)->if(completedAt!=null)"昨天 $time" else "昨天";else->date.format(DateTimeFormatter.ofPattern("M月d日"))}
    }catch(_:Exception){""}
}

private enum class WorkspaceFilter(val label:String){
    ALL("全部"),RUNNING("运行中"),PENDING("待我处理"),COMPLETED("刚完成")
}

// Archive has one fewer page. Replace the pager and its lazy item provider together,
// so a pending measurement of page four never indexes the three archive filters.
@Composable internal fun ThreadList(model:PocketModel,onNew:()->Unit,onProjectNew:(String)->Unit,activeOnly:Boolean=false,
    completionSource:SourceKey?,onCompletionSource:(SourceKey?)->Unit,
    onCreate:()->Unit={},onOpenPending:(JSONObject)->Unit={model.openThread(it)})=key(model.showArchived){
    val search=if(activeOnly)model.taskSearch else model.projectSearch
    val query=search.trim()
    val focus=LocalFocusManager.current
    fun updateSearch(v:String){if(activeOnly)model.taskSearch=v else model.projectSearch=v}
    var searching by rememberSaveable(activeOnly){mutableStateOf(search.isNotBlank())}
    val filters=remember{WorkspaceFilter.entries.filterNot{model.showArchived && it==WorkspaceFilter.COMPLETED}}
    val pager=rememberPagerState(pageCount={filters.size})
    val pagerScope=rememberCoroutineScope()
    val filter=filters[pager.currentPage]
    var menu by remember{mutableStateOf(false)}
    val keyboardOpen=WindowInsets.ime.getBottom(LocalDensity.current)>0
    val compactSearch=keyboardOpen&&searching
    val width=LocalConfiguration.current.screenWidthDp
    val fontScale=LocalDensity.current.fontScale
    val largeText=fontScale>1.2f || width<356
    fun closeSearch(){focus.clearFocus();searching=false;updateSearch("")}
    var now by remember(model.threads){mutableLongStateOf(System.currentTimeMillis())}
    val sources=remember(model.projects){WorkspaceSources(model.projects)}
    val available=remember(model.threads,model.showArchived){model.threads.filter{it.optBoolean("archived")==model.showArchived}}
    val sourceByThread=remember(available,sources){available.associateWith{sources.resolve(it)}}
    fun matches(t:JSONObject)=sourceByThread.getValue(t).matches(t,query)
    val allThreads=if(activeOnly)available.filter{threadActivity(it).actionable} else available
    val completed=remember(model.threads,now,model.showArchived){
        available.mapNotNull{thread->thread.recentCompletionAt(now)?.let{thread to it}}
            .sortedByDescending{it.second}.toMap()
    }
    val completionGroups=remember(completed,sourceByThread){completed.keys.groupBy{sourceByThread.getValue(it).key}}
    val selectedSource=completionGroups[completionSource]?.firstOrNull()?.let(sourceByThread::getValue)
    // Never leave an invisible filter behind when its last chat starts again or ages out.
    LaunchedEffect(completionSource,selectedSource,pager.settledPage){
        if(completionSource!=null && (selectedSource==null || filters[pager.settledPage]!=WorkspaceFilter.COMPLETED))onCompletionSource(null)
    }
    // Age out the oldest result even when no further socket updates arrive.
    LaunchedEffect(model.threads,completed){
        val oldest=completed.values.lastOrNull()?:return@LaunchedEffect
        delay(oldest+COMPLETION_WINDOW_MS-System.currentTimeMillis())
        now=System.currentTimeMillis()
    }
    fun rows(option:WorkspaceFilter)=when(option){
        WorkspaceFilter.ALL->allThreads
        WorkspaceFilter.RUNNING->allThreads.filter{threadActivity(it)==ThreadActivity.RUNNING}
        WorkspaceFilter.PENDING->allThreads.filter{threadActivity(it).needsUserAction}
        WorkspaceFilter.COMPLETED->completionGroups[completionSource]?:completed.keys.toList()
    }
    Column(Modifier.fillMaxSize()){
        if(!compactSearch)Row(Modifier.fillMaxWidth().padding(start=12.dp,end=8.dp,top=4.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
            val searchAction=if(searching)"收起搜索"else"展开搜索"
            Surface(onClick={if(searching)closeSearch()else searching=true},color=MaterialTheme.colorScheme.surface,
                contentColor=MaterialTheme.colorScheme.onSurfaceVariant,shape=RoundedCornerShape(15.dp),
                modifier=Modifier.weight(1f).padding(end=8.dp).heightIn(min=48.dp).semantics{contentDescription=searchAction;role=Role.Button}){
                Row(Modifier.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    PocketIcon(if(searching)"返回"else"搜索",Modifier.size(18.dp))
                    Text(if(searching)"收起"else if(largeText)"搜索"else"搜索项目或对话",style=MaterialTheme.typography.bodyMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            PocketPrimaryButton(onClick=onCreate,enabled=model.connected&&!model.busy&&model.pendingOperation==null,modifier=Modifier.semantics{contentDescription="新建对话"}){
                PocketIcon("新增",Modifier.size(18.dp));Spacer(Modifier.width(4.dp));Text("新建",style=MaterialTheme.typography.labelLarge)
            }
            Box{
                PocketAction("更多","工作空间选项"){menu=true}
                DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                    DropdownMenuItem(text={Text(if(activeOnly)"所有对话"else"任务动态")},onClick={menu=false;onNew()})
                    if(!activeOnly)DropdownMenuItem(text={Text(if(model.showArchived)"返回全部对话"else"已归档")},enabled=model.connected,onClick={menu=false;model.toggleArchived()})
                    DropdownMenuItem(text={Text("刷新项目与对话")},enabled=model.connected,onClick={menu=false;model.refresh()})
                }
            }
        }
        val stackCounts=largeText || (filters.size==4 && (fontScale>1.05f || width<380 || available.size>=100))
        val weights=remember(filters){filters.map{it.label.length.toFloat().coerceAtLeast(2.25f)}}
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp)
            .liquidSelection(weights){pager.currentPage+pager.currentPageOffsetFraction}.padding(4.dp),verticalAlignment=Alignment.CenterVertically){
            filters.forEachIndexed{index,option->
                val count=rows(option).count(::matches)
                val countLabel=if(option!=WorkspaceFilter.ALL&&count==0&&!model.runtimeStatusAvailable)"—"else"$count"
                Surface(onClick={pagerScope.launch{pager.animateScrollToPage(index,animationSpec=androidx.compose.animation.core.tween(200))}},color=Color.Transparent,contentColor=if(filter==option)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,shape=RoundedCornerShape(13.dp),modifier=Modifier.weight(weights[index]).heightIn(min=48.dp).semantics{contentDescription="筛选${option.label}对话";selected=filter==option;role=Role.Tab;stateDescription=if(filter==option)"已选中"else"未选中"}){
                    if(stackCounts)Column(Modifier.fillMaxWidth().padding(vertical=4.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                        val labelStyle=if(width<350 && fontScale>1.35f)MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
                        Text(option.label,Modifier.fillMaxWidth(),textAlign=TextAlign.Center,style=labelStyle,fontWeight=if(filter==option)FontWeight.SemiBold else FontWeight.Normal)
                        Text(countLabel,style=MaterialTheme.typography.bodySmall)
                    }else Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                        Row(Modifier.padding(horizontal=3.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            Text(option.label,Modifier.weight(1f,false),style=MaterialTheme.typography.labelLarge,fontWeight=if(filter==option)FontWeight.SemiBold else FontWeight.Normal)
                            Text(countLabel,style=MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        model.runtimeStatusNotice?.let{Text(it,Modifier.padding(horizontal=20.dp,vertical=4.dp).testTag("runtime-status-notice"),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        if(model.connected)model.projectListIssue?.let{Text(it,Modifier.padding(horizontal=20.dp,vertical=4.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        if(searching)TextField(search,::updateSearch,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp).padding(bottom=8.dp).heightIn(min=52.dp).semantics{contentDescription="搜索项目或对话"},placeholder={Text("搜项目、目录或对话",fontSize=14.sp)},leadingIcon={if(compactSearch)PocketAction("返回","收起搜索",onClick=::closeSearch)else PocketIcon("搜索",Modifier.size(20.dp))},trailingIcon={if(search.isNotBlank())PocketAction("关闭","清空搜索"){updateSearch("")}},singleLine=true,shape=MaterialTheme.shapes.medium,colors=TextFieldDefaults.colors(focusedContainerColor=MaterialTheme.colorScheme.surface.copy(alpha=.80f),unfocusedContainerColor=MaterialTheme.colorScheme.surface.copy(alpha=.65f),focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent))
        HorizontalPager(pager,modifier=Modifier.weight(1f).fillMaxWidth().testTag("workspace-pages"),verticalAlignment=Alignment.Top,key={filters[it].name}){page->
            val pageFilter=filters[page]
            val threads=rows(pageFilter)
            val flat=activeOnly||pageFilter==WorkspaceFilter.COMPLETED
            val openThread:(JSONObject)->Unit=if(pageFilter==WorkspaceFilter.PENDING)onOpenPending else model::openThread
            val shown=threads.filter(::matches)
            val groups=if(flat)emptyMap() else shown.groupBy{sourceByThread.getValue(it).project}
            val visible=if(flat)emptyList() else model.projects.filter{p->
                p in groups || (pageFilter==WorkspaceFilter.ALL && sources.project(p).label.contains(query,true))
            }
            val standalone=groups[null].orEmpty()
            val list=rememberLazyListState()
            val lastChat=if(!activeOnly && !model.showArchived && pageFilter==WorkspaceFilter.ALL && !searching && query.isEmpty())model.recentThread else null
            val resumeKey=lastChat?.let(::threadIdentity)
            var previousResume by remember{mutableStateOf(resumeKey)}
            // Keep a top-of-list user at the top when search restores the first row. Otherwise
            // LazyColumn anchors to the first project and hides the newly inserted shortcut.
            if(previousResume!=resumeKey){
                val atTop=list.firstVisibleItemIndex==0 && list.firstVisibleItemScrollOffset==0
                SideEffect{
                    previousResume=resumeKey
                    if(atTop && resumeKey!=null)list.requestScrollToItem(0)
                }
            }
            LazyColumn(Modifier.fillMaxSize().then(if(page==pager.currentPage)Modifier else Modifier.clearAndSetSemantics{}).testTag("workspace-list-${pageFilter.name}").navigationBarsPadding(),state=list,contentPadding=PaddingValues(start=12.dp,end=12.dp,bottom=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                lastChat?.let { recent ->
                        item(key="resume:"+threadIdentity(recent)){
                            val project=sourceByThread.getValue(recent).label
                            Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClickLabel="回到上次对话"){
                                model.recentThread?.takeIf{threadIdentity(it)==threadIdentity(recent)}?.let(model::openThread)
                            }.testTag("resume-chat").heightIn(min=64.dp).padding(horizontal=8.dp,vertical=8.dp),
                                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary){PocketIcon("时钟",Modifier.size(20.dp))}
                                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                                    Text("回到上次对话 · $project",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary,maxLines=1,overflow=TextOverflow.Ellipsis)
                                    Text(recent.label(),style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                }
                                PocketIcon("前往",Modifier.size(18.dp))
                            }
                            HorizontalDivider(Modifier.padding(horizontal=8.dp),color=MaterialTheme.colorScheme.outlineVariant)
                        }
                }
                if(flat){
                    if(pageFilter==WorkspaceFilter.COMPLETED && (shown.isNotEmpty() || selectedSource!=null))item(key="completion-window"){
                        val options=completionGroups.values.map{group->sourceByThread.getValue(group.first()) to group.count(::matches)}
                        CompletionHeader(options,selectedSource){choice->
                            focus.clearFocus();onCompletionSource(choice);list.requestScrollToItem(0)
                        }
                    }
                    if(shown.isEmpty())item{WorkspaceEmpty(pageFilter,search,activeOnly,model.runtimeStatusAvailable,keyboardOpen)}
                    items(shown,key=::threadIdentity){thread->
                        WorkspaceThread(thread,model,sourceByThread.getValue(thread),false,if(pageFilter==WorkspaceFilter.COMPLETED)completed[thread] else null){openThread(thread)}
                    }
                }else{
                    visible.forEach{project->
                        val id=project.optString("projectId");val children=groups[project].orEmpty()
                        val open=id !in model.collapsedProjects||search.isNotBlank()||pageFilter!=WorkspaceFilter.ALL
                        item(key="project:$id"){
                            ProjectHeading(project,sources.project(project).label,children.size,children.count{threadActivity(it)==ThreadActivity.RUNNING},children.count{threadActivity(it).waiting},children.count(model::hasUnseenCompletion),open,model.connected,onToggle={model.collapsedProjects=if(id in model.collapsedProjects)model.collapsedProjects-id else model.collapsedProjects+id},onNew={onProjectNew(id)})
                        }
                        if(open){
                            if(children.isEmpty())item{Text("暂无对话，从项目菜单新建",Modifier.padding(start=51.dp,top=8.dp,bottom=18.dp),fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                            items(children,key={"project-chat:"+it.optString("hostId")+it.optString("id")}){WorkspaceThread(it,model,sourceByThread.getValue(it),true){openThread(it)}}
                        }
                        item(key="divider:$id"){Spacer(Modifier.height(14.dp))}
                    }
                    if(standalone.isNotEmpty()){
                        val title=if(standalone.any{sourceByThread.getValue(it).key.kind!=SourceKind.INDEPENDENT})"其他对话" else "独立对话"
                        item{Text(title,Modifier.padding(horizontal=8.dp,vertical=8.dp),fontSize=12.sp,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                        items(standalone,key={"independent:"+it.optString("hostId")+it.optString("id")}){WorkspaceThread(it,model,sourceByThread.getValue(it),false){openThread(it)}}
                    }
                    if(visible.isEmpty()&&standalone.isEmpty())item{WorkspaceEmpty(pageFilter,search,false,model.runtimeStatusAvailable,keyboardOpen)}
                }
            }
        }
    }
}

@Composable private fun CompletionHeader(
    options: List<Pair<ThreadSource, Int>>, current: ThreadSource?, choose: (SourceKey?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val all = "全部来源"
    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
        Text("最近 24 小时",Modifier.padding(vertical=8.dp),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if (options.size > 1 || current != null) {
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f),contentAlignment=Alignment.CenterEnd) {
                TextButton(onClick={expanded=true}, modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="按来源筛选"},
                    contentPadding=PaddingValues(horizontal=4.dp)) {
                    Text(current?.label ?: all,Modifier.weight(1f,false),maxLines=1,overflow=TextOverflow.Ellipsis)
                    Spacer(Modifier.width(5.dp));PocketIcon("下拉",Modifier.size(16.dp))
                }
                DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
                    val choices = listOf(null to options.sumOf { it.second }) + options.filter { it.second > 0 }
                    choices.forEach { (source,count) ->
                        val chosen = source?.key == current?.key
                        val tint = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        DropdownMenuItem(
                            text={Text(source?.label ?: all,color=tint,maxLines=2,overflow=TextOverflow.Ellipsis)},
                            leadingIcon={CompositionLocalProvider(LocalContentColor provides tint){PocketIcon(if(chosen)"检查" else source?.icon ?: "工作台",Modifier.size(18.dp))}},
                            trailingIcon={Text("$count",color=tint)},modifier=Modifier.semantics{selected=chosen},
                            onClick={expanded=false;choose(source?.key)},
                        )
                    }
                }
            }
        }
    }
}

@Composable private fun WorkspaceEmpty(filter:WorkspaceFilter,search:String,activeOnly:Boolean,runtimeAvailable:Boolean,keyboardOpen:Boolean){
    if(search.isBlank() && filter==WorkspaceFilter.COMPLETED){
        EmptyState(if(runtimeAvailable)"最近 24 小时没有完成的对话" else "暂无已确认完成的对话",
            "Codex 回复完成后，对话会在这里保留 24 小时，点开就能接着聊。",compact=keyboardOpen)
        return
    }
    if(search.isBlank()&&!runtimeAvailable&&(activeOnly||filter!=WorkspaceFilter.ALL)){
        EmptyState("正在确认对话状态","状态同步后，运行中和等待处理的对话会显示在这里。",compact=keyboardOpen)
        return
    }
    val title=when{search.isNotBlank()->"没有找到相关对话";filter==WorkspaceFilter.RUNNING->"暂无运行中的对话";filter==WorkspaceFilter.PENDING->"暂无需要你处理的对话";activeOnly->"暂无待处理任务";else->"你的工作空间"}
    EmptyState(title,if(search.isNotBlank())"换个关键词或筛选试试。"else if(filter==WorkspaceFilter.PENDING)"需要审批或回答的对话会自动显示在这里。"else if(filter!=WorkspaceFilter.ALL)"状态变化后会自动显示在这里。"else"连接电脑后，项目与对话会同步到这里。",compact=keyboardOpen||search.isNotBlank())
}

@Composable private fun ProjectHeading(project:JSONObject,name:String,count:Int,running:Int,waiting:Int,completed:Int,open:Boolean,connected:Boolean,onToggle:()->Unit,onNew:()->Unit){
    var menu by remember{mutableStateOf(false)};var path by remember{mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().padding(start=8.dp),verticalAlignment=Alignment.CenterVertically){
        Row(Modifier.weight(1f).clickable(onClick=onToggle).heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
            PocketIcon(if(open)"下拉" else "展开",Modifier.size(14.dp));Spacer(Modifier.width(6.dp))
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant){PocketIcon("项目",Modifier.size(18.dp))}
            Spacer(Modifier.width(8.dp));Text(name,Modifier.weight(1f,false),fontSize=15.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp));Text("$count",style=MaterialTheme.typography.bodySmall,color=PocketPalette.muted)
            if(!open&&running>0){Spacer(Modifier.width(5.dp));ProjectActivityCount("$running 运行",if(connected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,"${name}：$running 个运行中${if(connected)""else"，上次状态"}")}
            if(!open&&waiting>0){Spacer(Modifier.width(5.dp));ProjectActivityCount("$waiting 等待",if(connected)MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,"${name}：$waiting 个等待处理${if(connected)""else"，上次状态"}")}
            if(completed>0){Spacer(Modifier.width(6.dp));CompletionDot("${name}：$completed 个任务刚完成，未查看")}
        }
        Box{
            PocketAction("更多","${name} 项目选项"){menu=true}
            DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
                DropdownMenuItem(text={Text("新建对话")},enabled=connected,onClick={menu=false;onNew()})
                DropdownMenuItem(text={Text("查看项目路径")},onClick={menu=false;path=true})
            }
        }
    }
    if(path)AlertDialog(onDismissRequest={path=false},title={Text(name)},text={androidx.compose.foundation.text.selection.SelectionContainer{Text(project.optString("path").ifBlank{"桌面未提供项目路径"},fontSize=14.sp)}},confirmButton={TextButton(onClick={path=false}){Text("完成")}})
}

@Composable private fun CompletionDot(description:String){
    Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary,RoundedCornerShape(50)).semantics{contentDescription=description})
}

@Composable private fun ProjectActivityCount(text:String,color:Color,description:String){
    Surface(shape=RoundedCornerShape(6.dp),color=color.copy(alpha=.10f),modifier=Modifier.semantics{contentDescription=description}){
        Text(text,Modifier.padding(horizontal=5.dp,vertical=2.dp),fontSize=12.sp,fontWeight=FontWeight.Medium,color=color,maxLines=1)
    }
}

@Composable private fun ThreadActivityMarker(activity:ThreadActivity,connected:Boolean){
    val color=when{
        !connected->MaterialTheme.colorScheme.onSurfaceVariant
        activity==ThreadActivity.RUNNING->MaterialTheme.colorScheme.primary
        activity.waiting->MaterialTheme.colorScheme.tertiary
        activity==ThreadActivity.ERROR->MaterialTheme.colorScheme.error
        else->MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(Modifier.size(22.dp),contentAlignment=Alignment.Center){
        if(activity==ThreadActivity.RUNNING&&connected)CircularProgressIndicator(Modifier.size(18.dp),color=color,trackColor=color.copy(alpha=.22f),strokeWidth=2.dp)
        else CompositionLocalProvider(LocalContentColor provides color){
            PocketIcon(when{activity.inFlight->"时钟";activity==ThreadActivity.ERROR->"任务";else->"会话"},Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun WorkspaceThread(thread:JSONObject,model:PocketModel,source:ThreadSource,nested:Boolean,completedAt:Long?=null,onOpen:()->Unit){
    var menu by remember{mutableStateOf(false)};var deleting by remember{mutableStateOf(false)};var rename by remember{mutableStateOf(false)}
    var details by remember{mutableStateOf(false)}
    val activity=threadActivity(thread);val running=activity==ThreadActivity.RUNNING
    val deleteBlock=model.threadManagementBlock()
    val managementLabel=threadManagementLabel(thread)
    val accent=when{!model.connected->MaterialTheme.colorScheme.onSurfaceVariant;running->MaterialTheme.colorScheme.primary;activity.waiting->MaterialTheme.colorScheme.tertiary;else->MaterialTheme.colorScheme.error}
    Row(Modifier.fillMaxWidth().heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically){
        if(nested)Spacer(Modifier.width(20.dp))
        Box(Modifier.weight(1f)){
        Surface(shape=RoundedCornerShape(12.dp),color=Color.Transparent,modifier=Modifier.fillMaxWidth().combinedClickable(onClick=onOpen,onLongClick={menu=true},onLongClickLabel="管理对话").semantics{contentDescription="${thread.label()}，${if(!model.connected&&activity.actionable)"上次状态："else""}${activity.label}"}){
            Row(Modifier.fillMaxWidth().heightIn(min=52.dp).padding(horizontal=8.dp,vertical=7.dp),verticalAlignment=Alignment.CenterVertically){
                if(activity.actionable){ThreadActivityMarker(activity,model.connected);Spacer(Modifier.width(8.dp))}
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text(thread.label(),style=MaterialTheme.typography.bodyLarge,fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(!nested && (completedAt!=null || source.key.kind!=SourceKind.INDEPENDENT)){
                        val tint=MaterialTheme.colorScheme.onSurfaceVariant
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                            CompositionLocalProvider(LocalContentColor provides tint){PocketIcon(source.icon,Modifier.size(15.dp))}
                            Text(source.label,style=MaterialTheme.typography.labelMedium,color=tint,maxLines=1,overflow=TextOverflow.MiddleEllipsis)
                        }
                    }
                    if(managementLabel!=null)Text(managementLabel,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    else if(activity.actionable)Text((if(model.connected)""else"上次状态 · ")+activity.label,style=MaterialTheme.typography.labelMedium,color=accent)
                    if(managementLabel==null && model.connected)model.progressFor(thread)?.let{progress->
                        Text(progress,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                }
                if(model.hasUnseenCompletion(thread)){Spacer(Modifier.width(8.dp));CompletionDot("${thread.label()}：任务已完成，未查看")}
                val time=threadTime(thread,completedAt)
                if(time.isNotBlank()){Spacer(Modifier.width(10.dp));Text(time,style=MaterialTheme.typography.bodySmall,color=PocketPalette.muted)}
            }
        }
        DropdownMenu(expanded=menu,onDismissRequest={menu=false}){
            if(source.path!=null || source.project!=null)DropdownMenuItem(text={Text("查看来源")},onClick={menu=false;details=true})
            DropdownMenuItem(text={Text("重命名对话")},enabled=model.connected&&!model.busy&&model.pendingOperation==null,onClick={menu=false;rename=true})
            DropdownMenuItem(text={Text(if(thread.optBoolean("archived"))"恢复对话"else"归档对话")},enabled=deleteBlock==null,onClick={menu=false;model.manageThread(thread,if(thread.optBoolean("archived"))"unarchive"else"archive")})
            DropdownMenuItem(text={Text("删除对话",color=MaterialTheme.colorScheme.error)},enabled=deleteBlock==null,onClick={menu=false;deleting=true})
        }
        }
    }
    if(details)AlertDialog(onDismissRequest={details=false},title={Text(if(source.project!=null)"所属项目"else"工作目录")},text={
        androidx.compose.foundation.text.selection.SelectionContainer{
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(source.project!=null)Text(source.label,fontWeight=FontWeight.SemiBold)
                source.path?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}
                if(source.project==null)Text("这是对话使用的目录，不代表项目归属。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    },confirmButton={TextButton(onClick={details=false}){Text("完成")}})
    if(rename)RenameThreadDialog(model,thread){rename=false}
    if(deleting)DeleteThreadDialog(model,thread,deleteBlock){deleting=false}
}
