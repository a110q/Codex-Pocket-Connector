package dev.codexpocket.app

import java.io.File

// Only fixed stage names, timings, status codes and exception class names are
// recorded. No pairing keys, authorization headers, prompts or chat data.
class ConnectionLog(private val file:File) {
    fun rejectedSend(errorCode:String, reason:String, platform:String):String {
        if(errorCode!="DESKTOP_OWNER_UNAVAILABLE")return "chat.send.rejected"
        val stage=when(reason){
            "desktop-not-verified", "thread-changed", "queue-unsupported", "queue-unavailable" -> reason
            else -> "owner-unavailable"
        }
        val desktop=when(platform){"darwin","win32"->" platform=$platform";else->""}
        return "chat.send.rejected reason=$stage$desktop"
    }
    @Synchronized fun record(line:String){
        try{
            if(file.length()>65536){val previous=File(file.path+".previous");previous.delete();file.renameTo(previous)}
            file.appendText(line+"\n")
        }catch(_:Exception){}
    }
    @Synchronized fun recent():String=try{file.readLines().takeLast(50).joinToString("\n")}catch(_:Exception){"暂无连接诊断记录"}
}
