package dev.codexpocket.app

import org.junit.Assert.*
import org.junit.Test

class WorkspaceDirectoryTest {
    @Test fun windowsAndUnixPathsShowShortHintsWithoutHomeOrServerNames() {
        assertEquals("移动端", workspaceDirectory("/Users/tester/移动端/")?.hint)
        assertEquals("店铺 / 客户端", workspaceDirectory("/home/tester/项目/店铺/客户端")?.hint)
        assertEquals("网站", workspaceDirectory("C:\\Users\\tester\\Documents\\网站\\")?.hint)
        assertEquals("产品 / 资料", workspaceDirectory("\\\\build-host\\产品\\资料")?.hint)
        assertEquals("移动端", workspaceDirectory("/Users/tester/.codex/worktrees/1234/移动端")?.hint)
        assertEquals("Web", workspaceDirectory("\\\\?\\D:\\Projects\\Web")?.hint)
    }

    @Test fun directoriesAreNotMergedByLeafOrByUnixCase() {
        assertEquals(workspaceDirectory("D:\\Apps\\Store\\")?.key, workspaceDirectory("d:/apps/store")?.key)
        assertNotEquals(workspaceDirectory("/apps/Store")?.key, workspaceDirectory("/apps/store")?.key)
        assertNotEquals(workspaceDirectory("/apps/web")?.key, workspaceDirectory("/sites/web")?.key)
    }

    @Test fun generatedChatFoldersAndUnavailablePathsGiveNoHint() {
        val uuid = "cb18f1d0-8fae-437d-aa4f-34fa83e644b1"
        for (invalid in listOf(null, "", "null", "/", "C:\\", "..", "~/Downloads", "file:///site", "https://example.test/a",
            "/Users/tester", "C:\\Users\\tester", "/home/tester/", "/work/../app", "/work/\napp", "/work/$uuid",
            "/work/pocket-$uuid", "/Users/tester/Documents/Codex/2026-12-12/new-chat", "/home/tester/.codex/worktrees/1234")) {
            assertNull(invalid, workspaceDirectory(invalid))
        }
    }
}
