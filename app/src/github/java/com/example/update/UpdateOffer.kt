package com.example.update

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.BuildConfig
import com.example.R
import com.example.i18n.uiText

/** Looks for a newer release each time the app opens, and offers it. The Play version has none of this. */
@Composable
fun UpdateOffer(onError: (String) -> Unit, viewModel: UpdateViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.check() }

    fun openBrowser(version: String) {
        viewModel.ignore()
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdate.downloadUrl(version))))
        } catch (e: ActivityNotFoundException) {
            onError(uiText(R.string.update_no_browser))
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val version = (viewModel.state.value as? UpdateState.Offer)?.version
        if (context.packageManager.canRequestPackageInstalls()) viewModel.install() else version?.let { openBrowser(it) }
    }

    (state as? UpdateState.Confirming)?.question?.let { question ->
        LaunchedEffect(question) {
            viewModel.questionShown()
            context.startActivity(question)
        }
    }
    state?.takeIf { it !is UpdateState.Confirming }?.let { shown ->
        UpdateDialog(
            state = shown,
            onUpdate = {
                if (context.packageManager.canRequestPackageInstalls()) viewModel.install()
                else try {
                    permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                } catch (e: ActivityNotFoundException) {
                    (shown as? UpdateState.Offer)?.let { openBrowser(it.version) }
                }
            },
            onBrowser = { openBrowser(it) },
            onIgnore = { viewModel.ignore() }
        )
    }
}

@Composable
internal fun UpdateDialog(state: UpdateState, onUpdate: () -> Unit, onBrowser: (version: String) -> Unit, onIgnore: () -> Unit) {
    val offer = state as? UpdateState.Offer
    AlertDialog(
        onDismissRequest = { if (offer != null) onIgnore() },
        title = { Text(uiText(R.string.update_title)) },
        text = { if (offer != null) OfferText(offer, onUpdate, onBrowser) else ProgressText(state) },
        confirmButton = {
            TextButton(onClick = onIgnore, modifier = Modifier.testTag("update_ignore")) {
                Text(uiText(if (offer != null) R.string.update_ignore else R.string.cancel))
            }
        },
        modifier = Modifier.testTag("update_dialog")
    )
}

@Composable
private fun OfferText(offer: UpdateState.Offer, onUpdate: () -> Unit, onBrowser: (version: String) -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
        Text(uiText(R.string.update_text, offer.version, BuildConfig.VERSION_NAME))
        if (offer.changes.isNotEmpty()) WhatIsNew(offer.changes)
        val problem = when (offer.problem) {
            UpdateProblem.SUBTITLES_RUNNING -> R.string.update_stop_first
            UpdateProblem.NO_STORAGE -> R.string.update_no_storage
            UpdateProblem.NO_CONNECTION -> R.string.update_no_connection
            UpdateProblem.FAILED -> R.string.update_failed
            null -> null
        }
        if (problem != null) Text(uiText(problem), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("update_problem"))
        Text(uiText(R.string.update_keeps_everything), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        // After a failed small update only the full app is left
        offer.patch?.takeIf { offer.problem != UpdateProblem.FAILED }?.let { patch ->
            Button(onClick = onUpdate, modifier = Modifier.fillMaxWidth().testTag("update_in_app")) {
                Text(uiText(R.string.update_now_size, Formatter.formatShortFileSize(context, patch.size)))
            }
            Note(R.string.update_now_note)
        }
        OutlinedButton(onClick = { onBrowser(offer.version) }, modifier = Modifier.fillMaxWidth().testTag("update_from_github")) {
            Text(
                offer.fullSize?.let { uiText(R.string.update_github_size, Formatter.formatShortFileSize(context, it)) } ?: uiText(R.string.update_github),
                textAlign = TextAlign.Center
            )
        }
        Note(R.string.update_github_note)
    }
}

@Composable
private fun WhatIsNew(changes: List<ReleaseChange>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("update_changes")) {
        Text(uiText(R.string.update_whats_new), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        val (major, others) = changes.partition { it.isMajor }
        major.forEach {
            Text(it.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSurface)
        }
        others.forEach { Text("• ${it.text}", style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun Note(@StringRes text: Int) =
    Text(uiText(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ProgressText(state: UpdateState) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state is UpdateState.Downloading) {
            Text(uiText(R.string.downloading_percent, state.percent))
            LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
        } else {
            Text(uiText(R.string.update_preparing))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}
