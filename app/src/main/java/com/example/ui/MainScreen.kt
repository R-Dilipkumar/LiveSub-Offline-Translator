package com.example.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AppError
import com.example.ErrorKind
import com.example.asr.ModelDownloadState
import com.example.asr.SpeechValidator
import com.example.data.TranscriptEntity
import com.example.ui.components.AudioVisualizer
import com.example.ui.components.HistoryBottomSheet
import com.example.ui.components.LanguagePair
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

    Scaffold(
        // Lets UI tests find elements by their test tag
        modifier = modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("LiveSub", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            text = when (selectedTab) {
                                TAB_TRANSLATE -> "Live subtitles for any app"
                                TAB_MODELS -> "Speech models and language packs"
                                else -> "How subtitles look and behave"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (selectedTab == TAB_TRANSLATE) {
                        IconButton(onClick = { showHistorySheet = true }, modifier = Modifier.testTag("history_button")) {
                            Icon(Icons.Default.History, contentDescription = "History")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        bottomBar = {
            NavigationBar(modifier = Modifier.testTag("main_navigation_bar")) {
                NavTab(selectedTab == TAB_TRANSLATE, Icons.Default.Translate, "Translate", "tab_translate") { selectedTab = TAB_TRANSLATE }
                NavTab(selectedTab == TAB_MODELS, Icons.Default.Download, "Models", "tab_manage_models") { selectedTab = TAB_MODELS }
                NavTab(selectedTab == TAB_SETTINGS, Icons.Outlined.Settings, "Settings", "tab_settings") { selectedTab = TAB_SETTINGS }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            ErrorBanner(error = error, onDismiss = { viewModel.dismissError() }, onOpenAppSettings = onOpenAppSettings)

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
                if (shown?.kind == ErrorKind.PERMISSION) TextButton(onClick = onOpenAppSettings) { Text("Settings") }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.onErrorContainer)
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
private val WIDE_WIDTH = 520.dp
private const val LARGE_TEXT = 1.4f

/** Languages, speech model and audio source, with a notice for whatever needs attention. */
@Composable
private fun Choices(viewModel: AudioTranslatorViewModel, onOpenModels: () -> Unit) {
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val source by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val target by viewModel.targetLanguage.collectAsStateWithLifecycle()
    val spokenLanguages by viewModel.spokenLanguages.collectAsStateWithLifecycle()
    val isMicMode by viewModel.isMicMode.collectAsStateWithLifecycle()
    val detectedCode by viewModel.lastDetectedLanguage.collectAsStateWithLifecycle()
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    val model by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val modelName by viewModel.selectedSpeechModelName.collectAsStateWithLifecycle()
    val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    val latency by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val installed by viewModel.readyModelIds.collectAsStateWithLifecycle()
    val isTooSlow by viewModel.isSpeechModelTooSlow.collectAsStateWithLifecycle()
    val languageWaits by viewModel.languageWaitsForStart.collectAsStateWithLifecycle()

    setupStep?.let { SetupNotice(it, source.isAutoDetect) }
    if (isCapturing && isTooSlow) SlowModelNotice(modelName, onOpenModels)

    LanguagePair(
        source = source,
        target = target,
        spokenLanguages = spokenLanguages,
        subtitleLanguages = viewModel.subtitleLanguages,
        detectedCode = detectedCode.takeIf { isCapturing },
        spokenNote = { language ->
            if (voskId != null || language.isAutoDetect || model.understands(language.code)) null
            else suggestModelFor(language.code, viewModel.modelManager.availableModels, installed, latency)?.let { "with ${it.name}" }
        },
        onSourceSelected = { viewModel.setSourceLanguage(it) },
        onTargetSelected = { viewModel.setTargetLanguage(it) },
        onSwap = { viewModel.swapLanguages() }
    )
    Spacer(modifier = Modifier.height(8.dp))
    SpeechModelLine(
        modelName = modelName,
        latency = if (voskId != null) "Vosk" else latencyLabel(latency),
        isInstalled = voskId != null || model.id in installed,
        help = if (voskId != null) "Your own model. It hears only the language it was made for." else languageHelp(source, model, languageWaits),
        onChange = onOpenModels
    )
    Spacer(modifier = Modifier.height(10.dp))
    AudioSourceSelector(isMicMode = isMicMode, enabled = !isCapturing, onSelect = { viewModel.chooseMicrophone(it) })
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
                null -> StartButton("Start subtitles", Icons.Default.PlayArrow, "start_capture_button") { onRequestCapturePermission(isMicMode) }
                is SetupStep.GetPacks -> {
                    val codes = step.languages.map { it.code }
                    if (codes.any { it in downloadingPacks }) StartButton("Downloading…", Icons.Default.Download, "setup_button", enabled = false) {}
                    else StartButton(if (codes.size == 1) "Download pack" else "Download ${codes.size} packs", Icons.Default.Download, "setup_button") {
                        viewModel.downloadPacks(codes)
                    }
                }
                is SetupStep.ChangeModel, is SetupStep.GetModel -> {
                    val model = if (step is SetupStep.ChangeModel) step.fix else (step as SetupStep.GetModel).model
                    val isInstalled = step is SetupStep.ChangeModel && step.isInstalled
                    when {
                        activeDownloadId != null -> StartButton(downloadLabel(downloadState), Icons.Default.Download, "setup_button") { onOpenModels() }
                        isInstalled -> StartButton("Use ${model.name}", Icons.Default.GraphicEq, "setup_button") { viewModel.selectAsrModel(model) }
                        step is SetupStep.ChangeModel || (step is SetupStep.GetModel && step.isRightChoice) -> StartButton(
                            partialDownloads[model.id]?.let { "Continue (${formatMb(it / BYTES_PER_MB)} of ${formatMb(model.totalSizeBytes / BYTES_PER_MB)})" }
                                ?: "Get ${model.name} (${formatMb(model.totalSizeBytes / BYTES_PER_MB)})",
                            Icons.Default.Download, "setup_button"
                        ) {
                            viewModel.selectAsrModel(model)
                            viewModel.downloadAsrModel(model)
                        }
                        else -> StartButton("Choose a speech model", Icons.Default.Download, "setup_button") { onOpenModels() }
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
    is ModelDownloadState.Downloading -> "Downloading, ${(state.progress * 100).toInt()}%"
    is ModelDownloadState.Extracting -> "Unpacking, ${(state.progress * 100).toInt()}%"
    else -> "Downloading…"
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
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onChange)
            .testTag("speech_model_line")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Speech model · $latency",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = modelName + if (isInstalled) "" else " (not downloaded)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        color = if (isInstalled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    text = "Change",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = help,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, start = 28.dp)
            )
        }
    }
}

/** Says what is missing; the big button below fixes it. */
@Composable
private fun SetupNotice(step: SetupStep, isAutoDetect: Boolean) {
    val (title, text) = when (step) {
        is SetupStep.GetModel -> if (step.isRightChoice) {
            "${step.model.name} isn't downloaded yet" to "It turns speech into text on your phone."
        } else {
            "Download a speech model first" to "It turns speech into text on your phone. Pick one for the language you'll listen to."
        }
        is SetupStep.ChangeModel -> "${step.current} can't understand ${step.language.displayName}" to
            if (step.isInstalled) "${step.fix.name} does, and it's already on your phone." else "${step.fix.name} does."
        is SetupStep.GetPacks -> {
            val names = step.languages.joinToString(" and ") { it.displayName }
            val packs = if (step.languages.size == 1) "The $names translation pack is" else "The $names translation packs are"
            "$packs missing" to "About ${step.languages.size * PACK_MB} MB." +
                if (isAutoDetect) " You also need the pack of the language you'll listen to." else ""
        }
    }
    Notice(title, text, Icons.Default.Download, isProblem = false, tag = "setup_notice")
}

private const val PACK_MB = 30

/** The speech model takes longer than the speech itself, so subtitles lag and speech is skipped. */
@Composable
private fun SlowModelNotice(modelName: String, onOpenModels: () -> Unit) {
    Notice(
        title = "$modelName is too slow for this phone",
        text = "Subtitles fall behind and some speech is skipped. Pick a smaller model, or Instant in Settings.",
        icon = Icons.Default.GraphicEq,
        isProblem = true,
        tag = "speech_model_too_slow_card",
        action = { TextButton(onClick = onOpenModels) { Text("Models") } }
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
    Column {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !isMicMode,
                onClick = { onSelect(false) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                icon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text("Phone audio") },
                modifier = Modifier.testTag("chip_internal_audio")
            )
            SegmentedButton(
                selected = isMicMode,
                onClick = { onSelect(true) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                icon = { Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text("Microphone") },
                modifier = Modifier.testTag("chip_microphone")
            )
        }
        Text(
            text = if (isMicMode) "Listens to people talking around you" else "Listens to videos, games and other apps on this phone",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
        )
    }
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
    // History is stored newest first; the feed reads top to bottom like a chat
    val feed = remember(history) { history.take(100).asReversed() }
    val showLiveCard = status != FeedStatus.OFF && SpeechValidator.isGenuineSpeech(partialSpeech)

    // Keep the newest line in view. By its id: the size stops changing at 100 lines.
    LaunchedEffect(feed.lastOrNull()?.id, partialSpeech, translatedSpeech, showLiveCard) {
        val lastIndex = feed.size - 1 + (if (showLiveCard) 1 else 0)
        if (lastIndex >= 0) listState.animateScrollToItem(lastIndex)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_transcript_history_container"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)) {
                Text("Subtitles", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (status != FeedStatus.OFF) ListeningPill(isPreparing = status == FeedStatus.PREPARING)
            }

            if (status == FeedStatus.PHONE_SILENT || status == FeedStatus.MIC_SILENT) {
                Text(
                    text = if (status == FeedStatus.PHONE_SILENT) "No sound is coming through. Check that something is playing. Some apps, such as Netflix, don't let other apps hear them."
                    else "The microphone hears only silence. Another app may be using it, or it is switched off.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp).testTag("silence_hint")
                )
            }

            if (feed.isEmpty() && !showLiveCard) {
                EmptyFeed(status)
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag("live_history_feed"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = feed, key = { it.id }) { item ->
                        FeedItem(
                            original = item.originalText,
                            translation = item.translatedText,
                            meta = remember(item.timestamp, item.sourceLanguage, item.targetLanguage) {
                                val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                                    .format(java.util.Date(item.timestamp))
                                "$time · ${languagePairLabel(item.sourceLanguage, item.targetLanguage)}"
                            },
                            isLive = false,
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                clipboard?.setPrimaryClip(
                                    android.content.ClipData.newPlainText("Translation", "${item.originalText}\n${item.translatedText}")
                                )
                                android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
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
                                meta = "Now",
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

@Composable
private fun FeedItem(
    original: String,
    translation: String,
    meta: String,
    isLive: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isLive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick) else Modifier)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            if (translation.isNotBlank()) {
                Text(
                    text = translation,
                    style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                    fontWeight = FontWeight.SemiBold,
                    color = if (isLive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (original.isNotBlank()) {
                Text(
                    text = original,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                )
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = if (isLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun EmptyFeed(status: FeedStatus) {
    val isCapturing = status != FeedStatus.OFF
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .testTag("empty_state_container"),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isCapturing) Icons.Default.GraphicEq else Icons.Default.Subtitles,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = when (status) {
                    FeedStatus.OFF -> "No subtitles yet"
                    FeedStatus.PREPARING -> "Getting ready…"
                    else -> "Listening…"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (isCapturing) "Play a video or start talking. Subtitles appear here and over your other apps."
                else "Press Start, then open any video or game. Tap a line later to copy it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ListeningPill(isPreparing: Boolean) {
    val transition = rememberInfiniteTransition(label = "listening")
    val dotAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "listening_dot"
    )
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(dotAlpha)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(if (isPreparing) "Getting ready" else "Listening", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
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
                    text = if (isMicMode) "Microphone" else "Phone audio",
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
                    Text("Stop", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                    contentDescription = if (isOverlayActive) "Hide floating subtitles" else "Show floating subtitles"
                )
            }
        }

        if (!isCapturing) {
            Text(
                text = if (opensOverlayOnStart) "Subtitles float over your other apps once you start"
                else "Use the subtitles button to float them over other apps",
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
