package com.example.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val LocalLanguageRevision = staticCompositionLocalOf { 0 }

/** Redraws [content] when the app's language changes. Activities are recreated; the floating window isn't. */
@Composable
fun InAppLanguage(content: @Composable () -> Unit) {
    val revision by UiLocale.revision.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalLanguageRevision provides revision, content = content)
}
