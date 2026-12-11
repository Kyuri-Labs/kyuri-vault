package com.kyuri.vault.app.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onFirst

private const val MIN_TOUCH_TARGET_DP = 48f

/** Label announced for a node: its content description, else its text. Null when it has none. */
internal fun SemanticsNode.accessibleLabel(): String? =
    config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
        ?: config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        // A text field that already holds text is announced by that text (its placeholder is not part of Text then).
        ?: config.getOrNull(SemanticsProperties.EditableText)?.text

/** Human readable identity of a node for failure messages: label, test tag and bounds. */
private fun SemanticsNode.describe(): String {
    val tag = config.getOrNull(SemanticsProperties.TestTag)
    return "node(label='${accessibleLabel()}', testTag=$tag, id=$id, bounds=$boundsInRoot)"
}

/**
 * Every interactive node (clickable or text field) has a label and a touch target of at least 48 dp.
 *
 * The target is the node's own layout size ([SemanticsNode.size]). `boundsInRoot` is NOT used: it is clipped by
 * scrolling parents, so a key partly scrolled out of a short window (a 320x640 dp phone) would look 32 dp tall.
 * `touchBoundsInRoot` is NOT used either:
 * Compose hit testing already pads every pointer-input node to the platform minimum touch target (48 dp), so it reports
 * 48 dp even for a 40 dp custom clickable and could never fail. `minimumInteractiveComponentSize` is a layout
 * modifier that really grows the node, so Material components pass on their layout bounds, while a custom 40 dp
 * clickable without that modifier fails.
 *
 * @param requireClickables fails when no interactive node exists. Pass false for screens that have none (splash).
 */
internal fun ComposeContentTestRule.assertClickablesAreAccessible(requireClickables: Boolean = true) {
    val nodes = onAllNodes(hasClickAction() or hasSetTextAction()).fetchSemanticsNodes()
    val failures = mutableListOf<String>()
    if (requireClickables && nodes.isEmpty()) failures += "Expected at least one interactive node"
    // A dialog adds a second root; every root of a test shares the same density.
    val density = onAllNodes(isRoot()).onFirst().fetchSemanticsNode().layoutInfo.density.density
    nodes.forEach { node ->
        if (node.accessibleLabel().isNullOrBlank()) {
            failures += "Interactive ${node.describe()} has no content description or text"
        }
        val widthDp = node.size.width / density
        val heightDp = node.size.height / density
        if (widthDp < MIN_TOUCH_TARGET_DP || heightDp < MIN_TOUCH_TARGET_DP) {
            failures += "Touch target of ${node.describe()} is ${widthDp}x$heightDp dp, expected at least " +
                "${MIN_TOUCH_TARGET_DP}x$MIN_TOUCH_TARGET_DP dp"
        }
    }
    if (failures.isNotEmpty()) throw AssertionError(failures.joinToString(separator = "\n"))
}
