package com.aicode

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatFileRouteTest {
    private fun route(link: String) = chatFileRoute(splitPathAndLine(requireNotNull(asChatFilePath(link))).first)

    @Test fun sensitiveLinksAreBlockedBeforeOpening() {
        for (type in listOf("JKS", "Keystore", "p12", "pfx", "jceks", "bks", "pem", "key", "sqlite", "bin")) {
            assertEquals(type, ChatFileRoute.BLOCK, route("~/workspace/demo.$type:32?download#x"))
        }
    }

    @Test fun dispatchUsesOnlyTheLastPathComponent() {
        assertEquals(ChatFileRoute.HTML, route("demo.HTML#section"))
        assertEquals(ChatFileRoute.HTML, route("./a b/page.htm:8"))
        assertEquals(ChatFileRoute.TEXT, route("./page.XHTML#section"))
        assertEquals(ChatFileRoute.TREE, route("/tmp/test.PNG"))
        assertEquals(ChatFileRoute.TREE, route("app.apk"))
        assertEquals(ChatFileRoute.VIEW, route("slides.pdf"))
        assertEquals(ChatFileRoute.VIEW, route("music.mp3"))
        assertEquals(ChatFileRoute.TEXT, route("src.html/Main.kt:42"))
        assertEquals(ChatFileRoute.TEXT, route("/etc/hosts"))
        assertEquals("src/Main.kt" to 42, splitPathAndLine("src/Main.kt:42#L42"))
        assertNull(asChatFilePath("https://example.com/demo.html"))
    }
}
