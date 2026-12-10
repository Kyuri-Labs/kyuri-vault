package com.kyuri.vault.app.navigation

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Checks, with the same decorators [AppNavigation] uses, that every entry gets its own ViewModel and
 * that a popped or replaced entry's ViewModel is cleared (design risk "Navigation 3 + Hilt ViewModel
 * scoping"). `hiltViewModel()` resolves its store from the same `LocalViewModelStoreOwner` that
 * `viewModel()` uses here, so the scoping is identical; the Hilt factory is not under test.
 */
class NavEntryViewModelScopeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private data object First : NavKey

    private data object Second : NavKey

    private data object Third : NavKey

    private class ProbeViewModel : ViewModel() {
        var cleared = false
            private set

        override fun onCleared() {
            cleared = true
        }
    }

    private val backStack = mutableStateListOf<NavKey>(First)
    private val probes = mutableMapOf<NavKey, ProbeViewModel>()

    private fun showNavDisplay() {
        composeRule.setContent {
            NavDisplay(
                backStack = backStack,
                onBack = { backStack.removeLastOrNull() },
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                entryProvider = entryProvider<NavKey> {
                    entry<First> { probes[First] = viewModel<ProbeViewModel> { ProbeViewModel() } }
                    entry<Second> { probes[Second] = viewModel<ProbeViewModel> { ProbeViewModel() } }
                    entry<Third> { probes[Third] = viewModel<ProbeViewModel> { ProbeViewModel() } }
                },
            )
        }
    }

    @Test
    fun entriesGetDistinctViewModels() {
        showNavDisplay()
        composeRule.runOnIdle { backStack.add(Second) }
        composeRule.waitForIdle()

        assertNotSame(probes.getValue(First), probes.getValue(Second))
        assertFalse(probes.getValue(First).cleared)
        assertFalse(probes.getValue(Second).cleared)
    }

    @Test
    fun poppedEntryViewModelIsClearedAndTheEntryBelowKeepsItsOwn() {
        showNavDisplay()
        composeRule.runOnIdle { backStack.add(Second) }
        composeRule.waitForIdle()
        val first = probes.getValue(First)
        val second = probes.getValue(Second)

        composeRule.runOnIdle { backStack.removeLastOrNull() }
        composeRule.waitForIdle()

        assertTrue(second.cleared)
        assertFalse(first.cleared)
        assertSame(first, probes.getValue(First))
    }

    @Test
    fun replacingTheWholeStackClearsEveryEntryViewModel() {
        showNavDisplay()
        composeRule.runOnIdle { backStack.add(Second) }
        composeRule.waitForIdle()
        val first = probes.getValue(First)
        val second = probes.getValue(Second)

        composeRule.runOnIdle {
            backStack.clear()
            backStack.add(Third)
        }
        composeRule.waitForIdle()

        assertTrue(first.cleared)
        assertTrue(second.cleared)
        assertFalse(probes.getValue(Third).cleared)
    }

    @Test
    fun pushingTheSameKeyAfterAPopCreatesAFreshViewModel() {
        showNavDisplay()
        composeRule.runOnIdle { backStack.add(Second) }
        composeRule.waitForIdle()
        val old = probes.getValue(Second)
        composeRule.runOnIdle { backStack.removeLastOrNull() }
        composeRule.waitForIdle()

        composeRule.runOnIdle { backStack.add(Second) }
        composeRule.waitForIdle()

        assertNotSame(old, probes.getValue(Second))
        assertEquals(false, probes.getValue(Second).cleared)
    }
}
