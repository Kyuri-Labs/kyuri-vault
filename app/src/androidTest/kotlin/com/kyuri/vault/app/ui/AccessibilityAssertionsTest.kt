package com.kyuri.vault.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

class AccessibilityAssertionsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun failsOnAClickableWithoutLabel() {
        composeRule.setContent { Box(Modifier.size(48.dp).clickable {}) }

        assertThrows(AssertionError::class.java) { composeRule.assertClickablesAreAccessible() }
    }

    @Test
    fun failsOnAFortyDpClickableWithoutMinimumInteractiveSize() {
        composeRule.setContent {
            Box(Modifier.size(40.dp).semantics { contentDescription = "small" }.clickable {})
        }

        assertThrows(AssertionError::class.java) { composeRule.assertClickablesAreAccessible() }
    }

    @Test
    fun failsOnATextFieldWithoutLabel() {
        composeRule.setContent { BasicTextField(value = "", onValueChange = {}, modifier = Modifier.size(56.dp)) }

        assertThrows(AssertionError::class.java) { composeRule.assertClickablesAreAccessible() }
    }

    @Test
    fun passesOnALabelledFortyEightDpTarget() {
        composeRule.setContent {
            Box(Modifier.size(48.dp).semantics { contentDescription = "ok" }.clickable {})
        }

        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun passesOnALabelledTextTarget() {
        composeRule.setContent { Box(Modifier.size(48.dp).clickable {}) { Text("Lock") } }

        composeRule.assertClickablesAreAccessible()
    }

    @Test
    fun failsWhenThereIsNoClickableByDefault() {
        composeRule.setContent { Text("static") }

        assertThrows(AssertionError::class.java) { composeRule.assertClickablesAreAccessible() }
    }

    @Test
    fun passesWithoutClickablesWhenNotRequired() {
        composeRule.setContent { Text("static") }

        composeRule.assertClickablesAreAccessible(requireClickables = false)
    }
}
