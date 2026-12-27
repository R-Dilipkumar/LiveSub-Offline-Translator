package com.example.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.AlertDialog
import com.example.BuildConfig
import com.example.update.AppUpdate
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppError
import com.example.ErrorKind
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.ModelDownloadState
import com.example.asr.betterModelFor
import com.example.asr.SpeechValidator
import com.example.data.TranscriptEntity
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.ui.components.AudioVisualizer
import com.example.ui.components.HistoryBottomSheet
import com.example.ui.components.LanguagePair
import com.example.ui.theme.CaptionLive
import com.example.ui.theme.CaptionMuted
import com.example.ui.theme.CaptionScreen
import com.example.ui.theme.CaptionText
import kotlinx.coroutines.flow.StateFlow

private const val TAB_TRANSLATE = 0
private const val TAB_MODELS = 1
private const val TAB_SETTINGS = 2

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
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

    val newVersion by viewModel.newVersion.collectAsStateWithLifecycle()
    val context = LocalContext.current
    newVersion?.let { version ->
        UpdateDialog(
            version = version,
            onDownload = {
                viewModel.ignoreUpdate()
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdate.downloadUrl(version))))
                } catch (e: ActivityNotFoundException) {
                    viewModel.showError(uiText(R.string.update_no_browser))
                }
            },
            onIgnore = { viewModel.ignoreUpdate() }
        )
    }

    Scaffold(
        // Lets UI tests find elements by their test tag
        modifier = modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (selectedTab) {
                            TAB_TRANSLATE -> "LiveSub"
                            TAB_MODELS -> uiText(R.string.tab_models)
                            else -> uiText(R.string.tab_settings)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    if (selectedTab == TAB_TRANSLATE) {
                        IconButton(onClick = { showHistorySheet = true }, modifier = Modifier.testTag("history_button")) {
                            Icon(Icons.Default.History, contentDescription = uiText(R.string.history))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            NavigationBar(modifier = Modifier.testTag("main_navigation_bar")) {
                NavTab(selectedTab == TAB_TRANSLATE, Icons.Default.Translate, uiText(R.string.tab_translate), "tab_translate") { selectedTab = TAB_TRANSLATE }
                NavTab(selectedTab == TAB_MODELS, Icons.Default.Download, uiText(R.string.tab_models), "tab_manage_models") { selectedTab = TAB_MODELS }
                NavTab(selectedTab == TAB_SETTINGS, Icons.Outlined.Settings, uiText(R.string.tab_settings), "tab_settings") { selectedTab = TAB_SETTINGS }
            }
        }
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

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavTab(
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

/** Offers a newer release. Ignoring it hides it until the app is opened again. */
@Composable
internal fun UpdateDialog(version: String, onDownload: () -> Unit, onIgnore: () -> Unit) {
    AlertDialog(
        onDismissRequest = onIgnore,
        title = { Text(uiText(R.string.update_title)) },
        text = { Text(uiText(R.string.update_text, version, BuildConfig.VERSION_NAME)) },
        confirmButton = { TextButton(onClick = onDownload, modifier = Modifier.testTag("update_download")) { Text(uiText(R.string.download)) } },
        dismissButton = { TextButton(onClick = onIgnore, modifier = Modifier.testTag("update_ignore")) { Text(uiText(R.string.update_ignore)) } },
        modifier = Modifier.testTag("update_dialog")
    )
}

private val COMPACT_HEIGHT = 480.dp
private val TINY_HEIGHT = 280.dp
private val WIDE_WIDTH = 520.dp
private const val LARGE_TEXT = 1.4f

/** Languages, speech model and audio source, with a notice for whatever needs attention. */
@Composable
private fun Choices(viewModel: AudioTranslatorViewModel, onOpenModels: () -> Unit, onlyLanguages: Boolean = false) {
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val source by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val target by viewModel.targetLanguage.collectAsStateWithLifecycle()
    val spokenLanguages by viewModel.spokenLanguages.collectAsStateWithLifecycle()
    val isMicMode by viewModel.isMicMode.collectAsStateWithLifecycle()
    val detectedCode by viewModel.lastDetectedLanguage.collectAsStateWithLifecycle()
    val heardCode by viewModel.heardLanguage.collectAsStateWithLifecycle()
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    val model by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val modelName by viewModel.selectedSpeechModelName.collectAsStateWithLifecycle()
    val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    val latency by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val installed by viewModel.readyModelIds.collectAsStateWithLifecycle()
    val isTooSlow by viewModel.isSpeechModelTooSlow.collectAsStateWithLifecycle()
    val languageWaits by viewModel.languageWaitsForStart.collectAsStateWithLifecycle()

    val packErrors by viewModel.packErrors.collectAsStateWithLifecycle()
    setupStep?.let { step ->
        val packError = (step as? SetupStep.GetPacks)?.languages?.firstNotNullOfOrNull { packErrors[it.code] }
        SetupNotice(step, source.isAutoDetect, packError)
    }
    if (isCapturing && isTooSlow) {
        val hasOtherModel = source.isAutoDetect || viewModel.modelManager.suggestibleModels.any { it.id != model.id && !it.isRetired && it.understands(source.code) }
        SlowModelNotice(modelName, if (hasOtherModel) null else source.uiName, onOpenModels)
    }

    LanguagePair(
        source = source,
        target = target,
        spokenLanguages = spokenLanguages,
        subtitleLanguages = viewModel.subtitleLanguages,
        detectedCode = detectedCode.takeIf { isCapturing },
        spokenNote = { language ->
            val ownLanguage = if (voskId != null) voskLanguageOf(modelName) else null
            val isHeard = if (voskId != null) ownLanguage == null || ownLanguage.code == language.code else model.understands(language.code)
            if (language.isAutoDetect || (isHeard && voskId != null)) null
            else if (isHeard) betterModelFor(language.code, model, viewModel.modelManager.suggestibleModels, installed)?.let { uiText(R.string.language_better_model, it.name) }
            else suggestModelFor(language.code, viewModel.modelManager.suggestibleModels, installed, latency)?.let { if (it.id in installed) uiText(R.string.language_uses_model, it.name) else uiText(R.string.language_needs_model, it.name) }
        },
        onSourceSelected = { viewModel.setSourceLanguage(it) },
        onTargetSelected = { viewModel.setTargetLanguage(it) },
        onSwap = { viewModel.swapLanguages() }
    )
    if (onlyLanguages) return
    // Auto-Detect settled on a language: offer to listen for that one only
    spokenLanguages.firstOrNull { it.code == heardCode }?.takeIf { source.isAutoDetect && voskId == null && (!isCapturing || detectedCode == heardCode) }?.let { heard ->
        OfferLine(
            text = uiText(if (isCapturing) R.string.hearing_language else R.string.last_heard_language, heard.uiName),
            button = uiText(R.string.pick_language, heard.uiName),
            tag = "heard_language"
        ) { viewModel.setSourceLanguage(heard) }
    }
    Spacer(modifier = Modifier.height(8.dp))
    SpeechModelLine(
        modelName = modelName,
        latency = if (voskId != null) "Vosk" else latencyLabel(latency),
        isInstalled = voskId != null || model.id in installed,
        help = if (voskId != null) voskHelp(modelName) else languageHelp(source, model, languageWaits),
        onChange = onOpenModels
    )
    if (!isCapturing && !source.isAutoDetect && voskId == null) {
        betterModelFor(source.code, model, viewModel.modelManager.suggestibleModels, installed)?.let { better ->
            BetterModelLine(viewModel, better, source.uiName, isInstalled = better.id in installed, isCurrentInstalled = model.id in installed)
        }
    }
    Spacer(modifier = Modifier.height(10.dp))
    AudioSourceSelector(isMicMode = isMicMode, enabled = !isCapturing, onSelect = { viewModel.chooseMicrophone(it) })
}

private fun voskHelp(modelName: String): String {
    val language = voskLanguageOf(modelName) ?: return uiText(R.string.vosk_help_unknown)
    return uiText(R.string.vosk_help, language.uiName)
}

@Composable
private fun LiveFeed(viewModel: AudioTranslatorViewModel, history: List<TranscriptEntity>, modifier: Modifier) {
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val isPreparing by viewModel.isPreparing.collectAsStateWithLifecycle()
    val hearsNothing by viewModel.hearsNothing.collectAsStateWithLifecycle()
    val isMicMode by viewModel.isMicMode.collectAsStateWithLifecycle()
    val partialSpeech by viewModel.livePartialSpeech.collectAsStateWithLifecycle()
    val translatedSpeech by viewModel.liveDraftTranslation.collectAsStateWithLifecycle()
    LiveFeedCard(
        history = history,
        status = when {
            !isCapturing -> FeedStatus.OFF
            isPreparing -> FeedStatus.PREPARING
            hearsNothing -> if (isMicMode) FeedStatus.MIC_SILENT else FeedStatus.PHONE_SILENT
            else -> FeedStatus.LISTENING
        },
        partialSpeech = partialSpeech,
        translatedSpeech = translatedSpeech,
        modifier = modifier
    )
}

private const val PAST_THE_END = 100_000

private enum class FeedStatus { OFF, PREPARING, LISTENING, PHONE_SILENT, MIC_SILENT }

/** Start or Stop. While something is missing, the same button does the next thing needed. */
@Composable
private fun Controls(
    viewModel: AudioTranslatorViewModel,
    onRequestCapturePermission: (isMic: Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenModels: () -> Unit
) {
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val isMicMode by viewModel.isMicMode.collectAsStateWithLifecycle()
    val isOverlayActive by viewModel.isFloatingOverlayActive.collectAsStateWithLifecycle()
    val settings by viewModel.appSettings.collectAsStateWithLifecycle()
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val downloadingPacks by viewModel.downloadingPacks.collectAsStateWithLifecycle()
    val partialDownloads by viewModel.partialDownloads.collectAsStateWithLifecycle()

    Spacer(modifier = Modifier.height(10.dp))
    CaptureControls(
        isCapturing = isCapturing,
        isMicMode = isMicMode,
        isOverlayActive = isOverlayActive,
        opensOverlayOnStart = settings.isAutoOverlayEnabled,
        audioLevel = viewModel.audioLevelDb,
        startButton = {
            when (val step = setupStep) {
                null -> StartButton(uiText(R.string.start_subtitles), Icons.Default.PlayArrow, "start_capture_button") { onRequestCapturePermission(isMicMode) }
                is SetupStep.GetPacks -> {
                    val codes = step.languages.map { it.code }
                    if (codes.any { it in downloadingPacks }) StartButton(uiText(R.string.downloading_dots), Icons.Default.Download, "setup_button", enabled = false) {}
                    else StartButton(if (codes.size == 1) uiText(R.string.download_pack) else uiText(R.string.download_packs, codes.size), Icons.Default.Download, "setup_button") {
                        viewModel.downloadPacks(codes)
                    }
                }
                is SetupStep.ChangeModel, is SetupStep.GetModel -> {
                    val model = if (step is SetupStep.ChangeModel) step.fix else (step as SetupStep.GetModel).model
                    val isInstalled = step is SetupStep.ChangeModel && step.isInstalled
                    when {
                        activeDownloadId != null -> StartButton(downloadLabel(downloadState), Icons.Default.Download, "setup_button") { onOpenModels() }
                        isInstalled -> StartButton(uiText(R.string.use_model, model.name), Icons.Default.GraphicEq, "setup_button") { viewModel.selectAsrModel(model) }
                        step is SetupStep.ChangeModel || (step is SetupStep.GetModel && step.isRightChoice) -> StartButton(
                            partialDownloads[model.id]?.let { uiText(R.string.continue_download, formatMb(it / BYTES_PER_MB), formatMb(model.totalSizeBytes / BYTES_PER_MB)) }
                                ?: uiText(R.string.get_model, model.name, formatMb(model.totalSizeBytes / BYTES_PER_MB)),
                            Icons.Default.Download, "setup_button"
                        ) {
                            viewModel.selectAsrModel(model)
                            viewModel.downloadAsrModel(model)
                        }
                        else -> StartButton(uiText(R.string.choose_speech_model), Icons.Default.Download, "setup_button") { onOpenModels() }
                    }
                }
            }
        },
        onStop = { viewModel.stopCapture() },
        onToggleOverlay = { if (isOverlayActive) viewModel.stopFloatingOverlay() else onRequestOverlayPermission() }
    )
    Spacer(modifier = Modifier.height(12.dp))
}

private const val BYTES_PER_MB = 1024L * 1024L

private fun downloadLabel(state: ModelDownloadState): String = when (state) {
    is ModelDownloadState.Downloading -> if (state.isWaiting) uiText(R.string.waiting_for_internet) else uiText(R.string.downloading_percent, (state.progress * 100).toInt())
    is ModelDownloadState.Extracting -> uiText(R.string.unpacking_percent, (state.progress * 100).toInt())
    is ModelDownloadState.Testing -> uiText(R.string.testing_model)
    else -> uiText(R.string.downloading_dots)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.StartButton(
    text: String,
    icon: ImageVector,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag(tag)
    ) {
        Icon(icon, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

/**
 * Which speech model is transcribing, at which latency, and what the spoken-language choice
 * does with it. Tap to change the model.
 */
@Composable
private fun SpeechModelLine(
    modelName: String,
    latency: String,
    isInstalled: Boolean,
    help: String,
    onChange: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = uiText(R.string.change_speech_model), onClick = onChange)
            .testTag("speech_model_line")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = uiText(R.string.speech_model_line, latency),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (isInstalled) modelName else uiText(R.string.name_not_downloaded, modelName),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isInstalled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = uiText(R.string.change),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = help,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** Another model hears the chosen language clearly better. Only an offer: Start works without it. */
@Composable
private fun BetterModelLine(
    viewModel: AudioTranslatorViewModel,
    better: AsrModelConfig,
    language: String,
    isInstalled: Boolean,
    isCurrentInstalled: Boolean
) {
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    OfferLine(
        text = uiText(R.string.better_model, better.name, language),
        button = when {
            isInstalled -> uiText(R.string.use)
            activeDownloadId == better.id -> downloadLabel(downloadState)
            else -> uiText(R.string.get_size, formatMb(better.totalSizeBytes / BYTES_PER_MB))
        },
        tag = "better_model",
        enabled = isInstalled || activeDownloadId == null
    ) {
        // While the current model works, a download leaves it in use; the button then says Use
        if (isInstalled || !isCurrentInstalled) viewModel.selectAsrModel(better)
        if (!isInstalled) viewModel.downloadAsrModel(better)
    }
}

/** A quiet line with one button, for something helpful that isn't needed. */
@Composable
private fun OfferLine(text: String, button: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp).testTag("${tag}_line")
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag("${tag}_button")) { Text(button) }
    }
}

/** Says what is missing; the big button below fixes it. */
@Composable
private fun SetupNotice(step: SetupStep, isAutoDetect: Boolean, packError: String?) {
    val (title, text) = when (step) {
        is SetupStep.GetModel -> if (step.isRightChoice) {
            uiText(R.string.setup_model_missing, step.model.name) to uiText(R.string.setup_model_missing_text)
        } else {
            uiText(R.string.setup_no_model) to uiText(R.string.setup_no_model_text)
        }
        is SetupStep.ChangeModel -> uiText(R.string.setup_wrong_model, step.current, step.language.uiName) to
            if (step.isInstalled) uiText(R.string.setup_fix_installed, step.fix.name) else uiText(R.string.setup_fix, step.fix.name)
        is SetupStep.GetPacks -> {
            val names = step.languages.joinToString(uiText(R.string.list_and)) { it.uiName }
            val missing = if (step.languages.size == 1) uiText(R.string.setup_pack_missing, names) else uiText(R.string.setup_packs_missing, names)
            missing to if (isAutoDetect) uiText(R.string.setup_pack_size_auto, step.languages.size * PACK_MB) else uiText(R.string.setup_pack_size, step.languages.size * PACK_MB)
        }
    }
    Notice(title, packError ?: text, if (packError != null) Icons.Default.ErrorOutline else Icons.Default.Download, isProblem = packError != null, tag = "setup_notice")
}

private const val PACK_MB = 30

/** The speech model takes longer than the speech itself, so subtitles lag and speech is skipped. */
@Composable
private fun SlowModelNotice(modelName: String, onlyModelFor: String?, onOpenModels: () -> Unit) {
    Notice(
        title = uiText(R.string.model_too_slow, modelName),
        text = if (onlyModelFor == null) uiText(R.string.model_too_slow_text)
            else uiText(R.string.model_too_slow_only, onlyModelFor),
        icon = Icons.Default.GraphicEq,
        isProblem = true,
        tag = "speech_model_too_slow_card",
        action = if (onlyModelFor == null) ({ TextButton(onClick = onOpenModels) { Text(uiText(R.string.tab_models)) } }) else null
    )
}

@Composable
private fun Notice(
    title: String,
    text: String,
    icon: ImageVector,
    isProblem: Boolean,
    tag: String,
    action: (@Composable () -> Unit)? = null
) {
    val container = if (isProblem) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val content = if (isProblem) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = content,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).testTag(tag)
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
            action?.invoke()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioSourceSelector(isMicMode: Boolean, enabled: Boolean, onSelect: (isMic: Boolean) -> Unit) {
    // While listening the choice is fixed: the source in use stays clear, the other one is faint
    val colors = SegmentedButtonDefaults.colors(
        disabledActiveContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        disabledActiveContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        disabledInactiveContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    )
    Column {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !isMicMode,
                onClick = { onSelect(false) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                colors = colors,
                icon = { SourceIcon(Icons.AutoMirrored.Filled.VolumeUp, isChosen = !isMicMode) },
                label = { Text(uiText(R.string.phone_audio)) },
                modifier = Modifier.testTag("chip_internal_audio")
            )
            SegmentedButton(
                selected = isMicMode,
                onClick = { onSelect(true) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                colors = colors,
                icon = { SourceIcon(Icons.Default.Mic, isChosen = isMicMode) },
                label = { Text(uiText(R.string.microphone)) },
                modifier = Modifier.testTag("chip_microphone")
            )
        }
        Text(
            text = if (isMicMode) uiText(R.string.hears_people) else uiText(R.string.hears_phone),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
        )
    }
}

/** A tick marks the chosen source, so it doesn't depend on seeing the tint. */
@Composable
private fun SourceIcon(icon: ImageVector, isChosen: Boolean) {
    Icon(if (isChosen) Icons.Default.Check else icon, contentDescription = null, modifier = Modifier.size(18.dp))
}

@Composable
private fun LiveFeedCard(
    history: List<TranscriptEntity>,
    status: FeedStatus,
    partialSpeech: String,
    translatedSpeech: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val timeFormat = remember { android.text.format.DateFormat.getTimeFormat(context) }
    // History is stored newest first; the feed reads top to bottom like a chat
    val feed = remember(history) { history.take(100).asReversed() }
    val showLiveCard = status != FeedStatus.OFF && SpeechValidator.isGenuineSpeech(partialSpeech)

    // Keep the newest line in view. By its id: the size stops changing at 100 lines.
    LaunchedEffect(feed.lastOrNull()?.id, partialSpeech, translatedSpeech, showLiveCard, status) {
        val lastIndex = feed.size - 1 + (if (showLiveCard) 1 else 0)
        // To the end of the last line, not its start: a long one can be taller than the feed
        if (lastIndex >= 0) listState.animateScrollToItem(lastIndex, scrollOffset = PAST_THE_END)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_transcript_history_container"),
        shape = RoundedCornerShape(16.dp),
        color = CaptionScreen,
        contentColor = CaptionText
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp)) {
            if (status != FeedStatus.OFF) ListeningStatus(isPreparing = status == FeedStatus.PREPARING)

            if (status == FeedStatus.PHONE_SILENT || status == FeedStatus.MIC_SILENT) {
                Text(
                    text = if (status == FeedStatus.PHONE_SILENT) uiText(R.string.phone_silent)
                    else uiText(R.string.mic_silent),
                    style = MaterialTheme.typography.bodySmall,
                    color = CaptionText,
                    modifier = Modifier
                        .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag("silence_hint")
                )
            }

            if (feed.isEmpty() && !showLiveCard) {
                EmptyFeed(status)
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag("live_history_feed")
                ) {
                    itemsIndexed(items = feed, key = { _, item -> item.id }) { index, item ->
                        val heading = feedHeading(item, timeFormat)
                        FeedItem(
                            original = item.originalText,
                            translation = item.translatedText,
                            // Lines of the same minute and languages share one heading
                            heading = heading.takeIf { index == 0 || it != feedHeading(feed[index - 1], timeFormat) },
                            isLive = false,
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                clipboard?.setPrimaryClip(
                                    android.content.ClipData.newPlainText("Translation", "${item.originalText}\n${item.translatedText}")
                                )
                                android.widget.Toast.makeText(context, uiText(R.string.copied), android.widget.Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.testTag("transcript_history_item_${item.id}")
                        )
                    }
                    if (showLiveCard) {
                        item {
                            FeedItem(
                                // showLiveCard already requires partialSpeech to be real speech
                                original = partialSpeech,
                                translation = translatedSpeech.takeIf { SpeechValidator.isGenuineSpeech(it) }.orEmpty(),
                                heading = null,
                                isLive = true,
                                onClick = null,
                                modifier = Modifier.testTag("live_streaming_transcript_card")
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun feedHeading(item: TranscriptEntity, timeFormat: java.text.DateFormat): String =
    "${timeFormat.format(java.util.Date(item.timestamp))}, ${languagePairLabel(item.sourceLanguage, item.targetLanguage)}"

/** One subtitle, set like a subtitle: the translation large, what was said small below it. */
@Composable
private fun FeedItem(
    original: String,
    translation: String,
    heading: String?,
    isLive: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    // Until a translation arrives, or without one, what was said is the subtitle
    val main = translation.ifBlank { original }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable(onClickLabel = uiText(R.string.copy), onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 7.dp)
    ) {
        if (heading != null) {
            Text(
                text = heading,
                style = MaterialTheme.typography.labelSmall,
                color = CaptionMuted,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        Text(
            text = main,
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
            fontWeight = FontWeight.SemiBold,
            color = if (isLive) CaptionLive else CaptionText,
            modifier = Modifier.fillMaxWidth()
        )
        if (original.isNotBlank() && original != main) {
            Text(
                text = original,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                color = CaptionMuted,
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp)
            )
        }
    }
}

@Composable
private fun EmptyFeed(status: FeedStatus) {
    Column(
        // Low on the screen, where subtitles are
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .testTag("empty_state_container")
    ) {
        Text(
            text = when (status) {
                FeedStatus.OFF -> uiText(R.string.feed_empty)
                FeedStatus.PREPARING -> uiText(R.string.feed_loading)
                else -> uiText(R.string.feed_waiting)
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (status == FeedStatus.OFF) CaptionText else CaptionLive,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = when (status) {
                FeedStatus.OFF -> uiText(R.string.feed_empty_text)
                FeedStatus.PREPARING -> uiText(R.string.feed_loading_text)
                else -> uiText(R.string.feed_waiting_text)
            },
            style = MaterialTheme.typography.bodySmall,
            color = CaptionMuted,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ListeningStatus(isPreparing: Boolean) {
    val transition = rememberInfiniteTransition(label = "listening")
    val dotAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "listening_dot"
    )
    Row(modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .alpha(dotAlpha)
                .clip(CircleShape)
                .background(CaptionLive)
        )
        Spacer(modifier = Modifier.width(7.dp))
        Text(if (isPreparing) uiText(R.string.getting_ready) else uiText(R.string.listening), style = MaterialTheme.typography.labelMedium, color = CaptionText)
    }
}

@Composable
private fun CaptureControls(
    isCapturing: Boolean,
    isMicMode: Boolean,
    isOverlayActive: Boolean,
    opensOverlayOnStart: Boolean,
    audioLevel: StateFlow<Float>,
    startButton: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
    onStop: () -> Unit,
    onToggleOverlay: () -> Unit
) {
    Column {
        if (isCapturing) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                Text(
                    text = if (isMicMode) uiText(R.string.microphone) else uiText(R.string.phone_audio),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(92.dp)
                )
                AudioVisualizer(isCapturing = true, audioDbFlow = audioLevel, modifier = Modifier.weight(1f))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isCapturing) {
                Button(
                    onClick = onStop,
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .testTag("stop_capture_button")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(uiText(R.string.stop), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            } else {
                startButton()
            }
            Spacer(modifier = Modifier.width(10.dp))
            // Floating subtitles on/off
            FilledTonalIconToggleButton(
                checked = isOverlayActive,
                onCheckedChange = { onToggleOverlay() },
                modifier = Modifier
                    .size(56.dp)
                    .testTag("toggle_floating_overlay_button")
            ) {
                Icon(
                    Icons.Default.Subtitles,
                    contentDescription = if (isOverlayActive) uiText(R.string.hide_floating) else uiText(R.string.show_floating)
                )
            }
        }

        if (!isCapturing) {
            Text(
                text = if (opensOverlayOnStart) uiText(R.string.floats_on_start)
                else uiText(R.string.floats_by_button),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            )
        }
    }
}
