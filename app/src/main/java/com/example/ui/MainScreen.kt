package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppError
import com.example.ErrorKind
import com.example.R
import com.example.data.TranscriptEntity
import com.example.i18n.uiText
import com.example.ui.components.HistoryBottomSheet
import com.example.update.UpdateOffer

private const val TAB_TRANSLATE = 0
private const val TAB_MODELS = 1
private const val TAB_SETTINGS = 2

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MainScreen(
    viewModel: AudioTranslatorViewModel,
    onRequestCapturePermission: (isMic: Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val error by viewModel.error.collectAsStateWithLifecycle()
    val history by viewModel.transcriptHistory.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(TAB_TRANSLATE) }
    var showHistorySheet by rememberSaveable { mutableStateOf(false) }

    // On cold launch, load the selected speech model if it is installed. Nothing is downloaded
    // automatically; if no model is installed, the Translate tab points to Models.
    LaunchedEffect(Unit) {
        viewModel.initializeSpeechRecognizer(isAppLaunch = true)
    }
    BackHandler(enabled = selectedTab != TAB_TRANSLATE) { selectedTab = TAB_TRANSLATE }

    UpdateOffer(onError = { viewModel.showError(it) })

    Scaffold(
        // Lets UI tests find elements by their test tag
        modifier = modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
        topBar = { TopBar(selectedTab, onOpenHistory = { showHistorySheet = true }) },
        bottomBar = { BottomBar(selectedTab, onSelect = { selectedTab = it }) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // The Models tab shows a failed download at its model
            val bannerError = error?.takeUnless { it.kind == ErrorKind.DOWNLOAD && selectedTab == TAB_MODELS }
            ErrorBanner(error = bannerError, onDismiss = { viewModel.dismissError() }, onOpenAppSettings = onOpenAppSettings)

            when (selectedTab) {
                TAB_TRANSLATE -> TranslateTab(
                    viewModel = viewModel,
                    history = history,
                    onRequestCapturePermission = onRequestCapturePermission,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    onOpenModels = { selectedTab = TAB_MODELS }
                )
                TAB_MODELS -> ModelManagementScreen(viewModel = viewModel)
                else -> SettingsScreen(viewModel = viewModel, onOpenModels = { selectedTab = TAB_MODELS })
            }
        }
    }

    if (showHistorySheet) {
        HistoryBottomSheet(
            transcripts = history,
            onDismiss = { showHistorySheet = false },
            onClearAll = { viewModel.clearHistory() },
            onDeleteItem = { item -> viewModel.deleteHistoryItem(item.id) },
            onRestoreItem = { item -> viewModel.restoreHistoryItem(item) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(selectedTab: Int, onOpenHistory: () -> Unit) {
    val title = when (selectedTab) {
        TAB_TRANSLATE -> "LiveSub"
        TAB_MODELS -> uiText(R.string.tab_models)
        else -> uiText(R.string.tab_settings)
    }
    TopAppBar(
        title = { Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
        actions = {
            if (selectedTab == TAB_TRANSLATE) {
                IconButton(onClick = onOpenHistory, modifier = Modifier.testTag("history_button")) {
                    Icon(Icons.Default.History, contentDescription = uiText(R.string.history))
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
    )
}

@Composable
private fun BottomBar(selectedTab: Int, onSelect: (Int) -> Unit) {
    NavigationBar(modifier = Modifier.testTag("main_navigation_bar")) {
        NavTab(selectedTab == TAB_TRANSLATE, Icons.Default.Translate, uiText(R.string.tab_translate), "tab_translate") { onSelect(TAB_TRANSLATE) }
        NavTab(selectedTab == TAB_MODELS, Icons.Default.Download, uiText(R.string.tab_models), "tab_manage_models") { onSelect(TAB_MODELS) }
        NavTab(selectedTab == TAB_SETTINGS, Icons.Outlined.Settings, uiText(R.string.tab_settings), "tab_settings") { onSelect(TAB_SETTINGS) }
    }
}

@Composable
private fun RowScope.NavTab(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = { Icon(icon, contentDescription = null) },
        label = { Text(label, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
        modifier = Modifier.testTag(tag)
    )
}

@Composable
private fun ErrorBanner(error: AppError?, onDismiss: () -> Unit, onOpenAppSettings: () -> Unit) {
    // The last message stays readable while the banner slides away
    var shown by remember { mutableStateOf(error) }
    if (error != null) shown = error
    AnimatedVisibility(visible = error != null) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .testTag("error_banner")
        ) {
            Row(modifier = Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = shown?.message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }
                )
                if (shown?.kind == ErrorKind.PERMISSION) TextButton(onClick = onOpenAppSettings) { Text(uiText(R.string.tab_settings)) }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = uiText(R.string.dismiss), tint = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
    }
}

@Composable
private fun TranslateTab(
    viewModel: AudioTranslatorViewModel,
    history: List<TranscriptEntity>,
    onRequestCapturePermission: (isMic: Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenModels: () -> Unit
) {
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val feed: @Composable (Modifier) -> Unit = { LiveFeed(viewModel, history, it) }
        val controls: @Composable () -> Unit = { Controls(viewModel, onRequestCapturePermission, onRequestOverlayPermission, onOpenModels) }
        when {
            // Landscape: choices on the left, subtitles and Start on the right
            maxHeight < COMPACT_HEIGHT && maxWidth > WIDE_WIDTH -> Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    Choices(viewModel, onOpenModels)
                    Spacer(modifier = Modifier.height(12.dp))
                }
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    feed(Modifier.weight(1f))
                    controls()
                }
            }
            // Small screen while listening: the subtitles get the room of the choices that are
            // fixed until Stop anyway
            isCapturing && maxHeight > TINY_HEIGHT && (maxHeight < COMPACT_HEIGHT || LocalDensity.current.fontScale > LARGE_TEXT) -> Column {
                Choices(viewModel, onOpenModels, onlyLanguages = true)
                Spacer(modifier = Modifier.height(10.dp))
                feed(Modifier.weight(1f))
                controls()
            }
            // Split screen or very large text: everything scrolls, Start stays in reach
            maxHeight < COMPACT_HEIGHT || LocalDensity.current.fontScale > LARGE_TEXT -> Column {
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Choices(viewModel, onOpenModels)
                    Spacer(modifier = Modifier.height(10.dp))
                    feed(Modifier.height(260.dp))
                }
                controls()
            }
            else -> Column {
                Choices(viewModel, onOpenModels)
                Spacer(modifier = Modifier.height(10.dp))
                feed(Modifier.weight(1f))
                controls()
            }
        }
    }
}

private val COMPACT_HEIGHT = 480.dp
private val TINY_HEIGHT = 280.dp
private val WIDE_WIDTH = 520.dp
private const val LARGE_TEXT = 1.4f
