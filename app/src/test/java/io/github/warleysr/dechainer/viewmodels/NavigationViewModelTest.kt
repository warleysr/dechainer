package io.github.warleysr.dechainer.viewmodels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationViewModelTest {

    @Test
    fun `a settings screen opened from Config leaves Config open below it`() {
        val nav = NavigationViewModel()
        nav.navigateTo("config")
        nav.navigateTo("visual_blocking")
        assertEquals(listOf("config", "visual_blocking"), nav.openScreens())
    }

    @Test
    fun `no open screen, the one on display included, is ever closed`() {
        val nav = NavigationViewModel()
        val seen = setOf("restrictions", "config", "visual_blocking", "apps")
        for (step in listOf<NavigationViewModel.() -> Unit>(
            { navigateTo("config") }, { navigateTo("visual_blocking") }, { goBack() }, { navigateTo("apps") }
        )) {
            nav.step()
            val closed = NavigationViewModel.closedScreens(seen, nav.openScreens())
            assertTrue(nav.openScreens().none { it in closed })
            assertTrue(nav.selectedTab() !in closed)
        }
    }
}
