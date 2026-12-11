package com.kyuri.vault.app.ui

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

/**
 * Asks the keyboard not to learn from what is typed in [content] (`IME_FLAG_NO_PERSONALIZED_LEARNING`). Compose never
 * sets that flag, and a secret or a note must not end up in the keyboard's dictionary or suggestions.
 *
 * Compose 1.12 has no `Modifier.interceptPlatformTextInput`; the interception is the composable
 * [InterceptPlatformTextInput], which applies to every text field below it. It wraps the request of the field, lets
 * the default `createInputConnection` fill the `EditorInfo` and then adds the flag. The keyboard still receives the
 * field's own options (type, autocorrect, capitalization); only learning is switched off. The flag is a request the
 * keyboard may ignore: the secret fields are also `Password` fields, which asks for no suggestions.
 */
@Composable
internal fun NoPersonalizedLearning(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(interceptor = NoLearningInterceptor, content = content)
}

private val NoLearningInterceptor = PlatformTextInputInterceptor { request, nextHandler ->
    nextHandler.startInputMethod(NoLearningRequest(request))
}

/** The [delegate] connection, with the no-learning flag added to the `EditorInfo` it filled. */
private class NoLearningRequest(private val delegate: PlatformTextInputMethodRequest) :
    PlatformTextInputMethodRequest {
    override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
        val connection = delegate.createInputConnection(outAttributes)
        outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return connection
    }
}
