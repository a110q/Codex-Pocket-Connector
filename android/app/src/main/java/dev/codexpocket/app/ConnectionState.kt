package dev.codexpocket.app

enum class ConnectionState(val label: String, val ready: Boolean = false, val retry: Boolean = false) {
    CONNECTING("正在连接"),
    RELAY_CONNECTED("已连接中继"),
    CONNECTING_DESKTOP("正在确认电脑连接"),
    COMPUTER_OFFLINE("电脑离线，等待自动恢复"),
    READY("电脑已连接", ready=true),
    DESKTOP_UNAVAILABLE("电脑在线，正在连接 Codex"),
    DESKTOP_DISCONNECTED("Codex 连接中断，正在自动恢复"),
    DESKTOP_RELOCATING("电脑在线，正在重新连接 Codex"),
    DESKTOP_MISSING("电脑在线，未找到更新后的 Codex"),
    INCOMPATIBLE("电脑接口已变化，请更新连接服务"),
    RECONNECTING("连接中断，正在重连", retry=true),
    CLOSED("连接已断开，正在重连", retry=true),
    HANDSHAKE_TIMEOUT("连接确认超时，正在重连", retry=true),
    HEARTBEAT_TIMEOUT("电脑连接心跳超时，正在重连", retry=true),
    CLOCK_SKEW("手机与电脑时间不一致，请开启自动校时"),
    INVALID_DATA("连接数据验证失败，正在重连", retry=true),
    AUTH_FAILED("设备授权已失效"),
    ACCESS_DENIED("账号或设备权限已失效，请检查登录状态"),
    REPLACED("连接已由另一处接管，可手动重新连接"),
    REVOKED("设备已被撤销，请重新配对")
}

internal val ConnectionState.waitingForCodex:Boolean get()=when(this){
    ConnectionState.DESKTOP_UNAVAILABLE,ConnectionState.DESKTOP_DISCONNECTED,
    ConnectionState.DESKTOP_RELOCATING,ConnectionState.DESKTOP_MISSING -> true
    else -> false
}

// Installation hints explain an unavailable desktop. They cannot grant
// readiness or cause the phone to open another relay connection.
internal fun desktopWaitingState(issue:String,error:String,disconnected:Boolean=false):ConnectionState {
    val fallback=if(disconnected) ConnectionState.DESKTOP_DISCONNECTED else ConnectionState.DESKTOP_UNAVAILABLE
    return when(issue){
        "installation-changed" -> ConnectionState.DESKTOP_RELOCATING
        "installation-missing" -> ConnectionState.DESKTOP_MISSING
        "" -> when(error.removePrefix("Codex: ").trim()){
            "Codex 安装位置已变化，正在重新连接。请勿重复发送。" -> ConnectionState.DESKTOP_RELOCATING
            "未找到更新后的 Codex，请在电脑连接器中检查安装位置。" -> ConnectionState.DESKTOP_MISSING
            else -> fallback
        }
        else -> fallback
    }
}

internal enum class ConnectionRecoveryAction { RETRY, PAIR, ACCOUNT, CLOCK, DESKTOP }
internal data class ConnectionRecoveryGuide(val title:String,val explanation:String,val action:ConnectionRecoveryAction,val actionLabel:String)

internal fun connectionRecoveryGuide(state:ConnectionState?,publicAccount:Boolean):ConnectionRecoveryGuide=when(state){
    ConnectionState.AUTH_FAILED,ConnectionState.REVOKED -> ConnectionRecoveryGuide(
        "设备授权已失效","在电脑连接器打开配对页面，再用手机扫描新的配对码，并在电脑上允许连接。重新配对前请保存草稿；如有上次操作待确认，请先在电脑核对结果。",ConnectionRecoveryAction.PAIR,"重新配对")
    ConnectionState.ACCESS_DENIED -> if(publicAccount)ConnectionRecoveryGuide(
        "账号或设备权限已失效","先检查账号是否仍可使用。登录过期时重新登录；账号被停用或到期时联系管理员。如果账号正常，再重新配对这台电脑。",ConnectionRecoveryAction.ACCOUNT,"检查登录")
        else ConnectionRecoveryGuide("设备连接未获授权","局域网和自建中继无需公网账号。请在电脑连接器重新生成配对码，扫描后在电脑上允许连接。",ConnectionRecoveryAction.PAIR,"重新配对")
    ConnectionState.CLOCK_SKEW -> ConnectionRecoveryGuide(
        "手机与电脑时间不一致","在手机的日期和时间设置中开启自动校时，也检查电脑时间。返回后重新连接；不会替你修改系统时间。",ConnectionRecoveryAction.CLOCK,"设置时间")
    ConnectionState.INCOMPATIBLE -> ConnectionRecoveryGuide(
        "需要更新电脑连接器","在电脑安装适合当前系统的新版 Codex Pocket 连接器，保持 Codex 和连接器运行，再重新连接。如果仍失败，可复制诊断提供给管理员。",ConnectionRecoveryAction.DESKTOP,"更新说明")
    ConnectionState.COMPUTER_OFFLINE -> ConnectionRecoveryGuide(
        "电脑离线，等待恢复","检查电脑是否开机、联网，以及 Codex Pocket 连接器是否运行。电脑恢复后会自动同步，手机草稿可以继续编辑。",ConnectionRecoveryAction.DESKTOP,"检查电脑")
    ConnectionState.DESKTOP_RELOCATING -> ConnectionRecoveryGuide(
        state.label,"连接器正在查找更新后的 Codex。恢复后会自动刷新原对话，草稿会保留。上次发送的结果还未确认时，请勿重复发送。",ConnectionRecoveryAction.DESKTOP,"查看进度")
    ConnectionState.DESKTOP_MISSING -> ConnectionRecoveryGuide(
        state.label,"若一直没有恢复，请在电脑连接器的「连接 Codex」中展开「更改 Codex 安装位置」，选择当前安装目录，点「保存并重新连接」。手机会保留草稿，无需重新配对。",ConnectionRecoveryAction.DESKTOP,"查看办法")
    ConnectionState.DESKTOP_UNAVAILABLE,ConnectionState.DESKTOP_DISCONNECTED -> ConnectionRecoveryGuide(
        state.label,"手机已连到电脑，连接器正在尝试恢复 Codex。恢复后会自动刷新原对话，不会重发消息。若一直没有恢复，请检查电脑连接器的提示。",ConnectionRecoveryAction.DESKTOP,"检查电脑")
    ConnectionState.REPLACED -> ConnectionRecoveryGuide(
        "连接已由另一处接管","确认要在这部手机继续使用后，可以手动重新连接。不会自动抢回另一处连接，也不会重发上次消息。",ConnectionRecoveryAction.RETRY,"重新连接")
    else -> ConnectionRecoveryGuide(state?.label?:"连接尚未就绪",
        "检查手机网络以及电脑上的连接器。恢复连接后会重新读取对话，草稿会保留；结果未确认的操作不会自动重发。",ConnectionRecoveryAction.RETRY,"重连")
}
