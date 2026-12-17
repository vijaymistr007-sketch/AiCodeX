package com.aicode.feature.agent.presentation.run

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SessionModelStoreTest {
    private fun store() = SessionModelStore(RuntimeEnvironment.getApplication())

    @Test fun separateChatsSurviveStoreRecreation() {
        val first = SessionModel("custom", "model-a", "high")
        val second = SessionModel(null, "", "")
        store().save("a", first)
        store().save("b", second)
        val reopened = store()
        assertEquals(first, reopened.read("a"))
        assertEquals(second, reopened.read("b"))
        assertEquals(true to "custom", reopened.read("a").providerOverride)
        assertEquals(true to null, reopened.read("b").providerOverride)
        assertEquals(false to null, reopened.read("c").providerOverride)
    }

    @Test fun resetRestoresOnlyOneChatToGlobal() {
        val other = SessionModel("other", "m", "low")
        val sessions = store()
        sessions.save("a", SessionModel(null, "m", "medium"))
        sessions.save("b", other)
        sessions.save("a", null)
        assertNull(store().read("a"))
        assertEquals(false to null, store().read("a").providerOverride)
        assertEquals(other, store().read("b"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankSessionCannotBecomeSharedStorage() {
        store().save(" ", SessionModel(null, "m", ""))
    }
}
