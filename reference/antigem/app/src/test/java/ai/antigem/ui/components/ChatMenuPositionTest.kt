package ai.antigem.ui.components

import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMenuPositionTest {
    @Test fun historyMenusLeaveTheSessionUncovered() {
        val safe = Rect(0f, 24f, 400f, 720f)
        val last = chatMenuPanel(Rect(12f, 610f, 300f, 656f), safe, IntSize(280, 480),
            8f, Alignment.End, LayoutDirection.Ltr, besideRow = true)
        assertEquals(Rect(20f, 122f, 300f, 602f), last)
        val first = chatMenuPanel(Rect(100f, 88f, 388f, 134f), safe, IntSize(280, 480),
            8f, Alignment.End, LayoutDirection.Rtl, besideRow = true)
        assertEquals(Rect(100f, 142f, 380f, 622f), first)
    }

    @Test fun fullModelMenuFitsTheVisibleWindowAndTheAnchor() {
        assertEquals(DpSize(360.dp, 600.dp), pickerMenuSize(400.dp, 800.dp, 740.dp))
        assertEquals(DpSize(360.dp, 270.dp), pickerMenuSize(400.dp, 360.dp, 324.dp))
        assertEquals(DpSize(480.dp, 225.dp), pickerMenuSize(900.dp, 300.dp, 260.dp))
        assertEquals(DpSize(480.dp, 164.dp), pickerMenuSize(900.dp, 300.dp, 180.dp))
    }

    @Test fun moreOpensDownAndPermissionsOpenUpBesideALandscapeCutout() {
        val safe = Rect(56f, 24f, 892f, 394f)
        val more = chatMenuPanel(Rect(820f, 32f, 864f, 76f), safe, IntSize(248, 320),
            8f, Alignment.End, LayoutDirection.Ltr)
        assertEquals(Rect(616f, 32f, 864f, 352f), more)
        val permissions = chatMenuPanel(Rect(90f, 328f, 130f, 368f), safe, IntSize(320, 320),
            8f, Alignment.End, LayoutDirection.Ltr)
        assertEquals(Rect(64f, 48f, 384f, 368f), permissions)
    }

    @Test fun centeredAgentMenuFollowsThePillAboveTheKeyboard() {
        val panel = chatMenuPanel(Rect(160f, 360f, 260f, 398f), Rect(0f, 32f, 420f, 548f),
            IntSize(280, 300), 8f, Alignment.CenterHorizontally, LayoutDirection.Ltr)
        assertEquals(Rect(70f, 98f, 350f, 398f), panel)
    }

    @Test fun shortWindowKeepsHeaderMenuAtTheTopInRtl() {
        val panel = chatMenuPanel(Rect(18f, 26f, 62f, 70f), Rect(0f, 24f, 700f, 155f),
            IntSize(176, 60), 8f, Alignment.End, LayoutDirection.Rtl)
        assertEquals(Rect(18f, 26f, 194f, 86f), panel)
    }
}
