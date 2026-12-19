package com.nivela.app

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.nivela.app.ble.BleSyncState
import com.nivela.app.ble.Gd50AutoSyncService
import com.nivela.app.ble.Gd50SyncCoordinator
import com.nivela.app.data.GlucoseReadingRepository
import com.nivela.app.data.NivelaDatabase
import com.nivela.app.domain.MomentSuggester
import com.nivela.app.domain.MomentSuggestion
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var notificationReadingId by mutableStateOf<String?>(null)
    private var notificationsAvailable by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationReadingId = if (savedInstanceState == null) {
            ReadingNotifications.readingId(intent)
        } else {
            savedInstanceState.getString(STATE_NOTIFICATION_READING)
        }
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        setContent {
            MaterialTheme(colorScheme = NivelaColors) {
                NivelaApp(
                    notificationReadingId = notificationReadingId,
                    onNotificationOpened = { id ->
                        if (notificationReadingId == id) notificationReadingId = null
                    },
                    notificationsAvailable = notificationsAvailable,
                    onNotificationPermissionResult = ::refreshNotificationPermission,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ReadingNotifications.readingId(intent)?.let { notificationReadingId = it }
    }

    override fun onPostResume() {
        super.onPostResume()
        refreshNotificationPermission()
        Gd50AutoSyncService.resumeIfEnabled(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_NOTIFICATION_READING, notificationReadingId)
    }

    private fun refreshNotificationPermission() {
        notificationsAvailable = ReadingNotifications.canPostReading(this)
    }

    private companion object {
        const val STATE_NOTIFICATION_READING = "notification_reading"
    }
}

private val NivelaColors = lightColorScheme(
    primary = Color(0xFF713B60),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF2E4ED),
    onPrimaryContainer = Color(0xFF542744),
    background = Color(0xFFFFF9FC),
    onBackground = Color(0xFF2E2030),
    surface = Color(0xFFFFF9FC),
    onSurface = Color(0xFF2E2030),
    onSurfaceVariant = Color(0xFF61505F),
    outline = Color(0xFF8D7787),
    outlineVariant = Color(0xFFEADFE6),
)

internal enum class Moment(
    val slot: Int,
    val title: String,
    val foodThreshold: Int? = null,
    val foodQuestion: String? = null,
) {
    FASTING(0, "Ayunas", 91, "¿Qué comiste anoche?"),
    AFTER_BREAKFAST(1, "2 horas después del desayuno", 140, "¿Qué desayunaste?"),
    BEFORE_LUNCH(2, "Antes del almuerzo"),
    AFTER_LUNCH(3, "2 horas después del almuerzo", 140, "¿Qué almorzaste?"),
    BEFORE_DINNER(4, "Antes de cenar"),
    AFTER_DINNER(5, "2 horas después de cenar", 140, "¿Qué cenaste?"),
    BEDTIME(5, "Antes de dormir");

    fun questionFor(value: Int): String? =
        foodThreshold?.takeIf { value > it }?.let { foodQuestion }
}

private val ClockFormat = DateTimeFormatter.ofPattern("h:mm", Locale.US)

private data class Reading(val value: Int, val clock: LocalTime) {
    val time: String
        get() {
            val suffix = if (clock.hour < 12) "a. m." else "p. m."
            return "${clock.format(ClockFormat)} $suffix"
        }
}

private val DailySlots = listOf(
    Moment.FASTING,
    Moment.AFTER_BREAKFAST,
    Moment.BEFORE_LUNCH,
    Moment.AFTER_LUNCH,
    Moment.BEFORE_DINNER,
    Moment.AFTER_DINNER,
)

private val ConfirmedExamples = mapOf(
    Moment.FASTING to Reading(86, LocalTime.of(7, 4)),
    Moment.AFTER_BREAKFAST to Reading(118, LocalTime.of(9, 17)),
    Moment.BEFORE_LUNCH to Reading(89, LocalTime.of(12, 11)),
)

private val PreviousExamples = listOf(
    Moment.BEFORE_DINNER to Reading(103, LocalTime.of(18, 44)),
    Moment.AFTER_BREAKFAST to Reading(140, LocalTime.of(9, 15)),
)

private val SpanishColombia = Locale.forLanguageTag("es-CO")
private val TodayDateFormat = DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", SpanishColombia)

private val ExampleDate = LocalDate.of(2026, 12, 11)
private val PreviousDate = ExampleDate.minusDays(1)

private val PendingExample = Reading(146, LocalTime.of(14, 42))

private fun activeDate(): LocalDate = if (BuildConfig.IS_DEMO) ExampleDate else LocalDate.now()

private fun LocalDate.todayLabel(): String =
    format(TodayDateFormat).replaceFirstChar { it.titlecase(SpanishColombia) }

private fun Moment.confirmationQuestion(): String =
    if (this == Moment.FASTING) {
        "¿Fue en ayunas?"
    } else {
        "¿Fue ${title.replaceFirstChar { it.lowercase(SpanishColombia) }}?"
    }

private enum class MainTab(val label: String) {
    TODAY("Hoy"),
    HISTORY("Historial"),
    GUIDE("Guía"),
}

private enum class Panel {
    CONFIRM, CHOOSE_MOMENT, FOOD_NOTE, LINK_MEAL, MANUAL, DETAIL, EDIT_TIME, DATES, SYNC,
}

private const val MAIN_SAMPLE_ID = "example-146"

private fun sampleReadings(saved: DemoReadingDetails): List<PreviewReading> {
    val today = ConfirmedExamples.map { (moment, reading) ->
        PreviewReading(
            id = "today-${moment.name}",
            value = reading.value,
            originalAt = ExampleDate.atTime(reading.clock),
            moment = moment,
        )
    }
    val previous = PreviousExamples.map { (moment, reading) ->
        PreviewReading(
            id = "previous-${moment.name}",
            value = reading.value,
            originalAt = PreviousDate.atTime(reading.clock),
            moment = moment,
        )
    }
    return today + PreviewReading(
        id = MAIN_SAMPLE_ID,
        value = PendingExample.value,
        originalAt = ExampleDate.atTime(PendingExample.clock),
        moment = saved.moment,
        origin = PreviewOrigin.GD50,
        note = saved.note,
        mealId = saved.linkedMeal?.id,
        mealTitle = saved.linkedMeal?.title,
    ) + previous
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NivelaApp(
    notificationReadingId: String?,
    onNotificationOpened: (String) -> Unit,
    notificationsAvailable: Boolean,
    onNotificationPermissionResult: () -> Unit,
) {
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.TODAY) }
    var showReport by rememberSaveable { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var returnPanel by rememberSaveable { mutableStateOf<Panel?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var session by rememberSaveable { mutableStateOf(arrayListOf<PreviewReading>()) }
    var historyRange by rememberSaveable { mutableStateOf<PreviewDateRange?>(null) }
    var noteDraft by rememberSaveable { mutableStateOf("") }
    var mealDraftId by rememberSaveable { mutableStateOf<String?>(null) }
    var mealDraftTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val store = remember(context) { if (BuildConfig.IS_DEMO) DemoReadingStore(context) else null }
    val repository = remember(context) {
        GlucoseReadingRepository(NivelaDatabase.getInstance(context).glucoseReadingDao())
    }
    val syncCoordinator = remember(context) {
        Gd50SyncCoordinator.getInstance(context)
    }
    val bleSyncState by syncCoordinator.state.collectAsState()
    val autoSyncStatus by Gd50AutoSyncService.status.collectAsState()
    var autoSyncMessage by remember { mutableStateOf<String?>(null) }
    fun enableAutoSync() {
        if (!Gd50AutoSyncService.enable(context)) {
            autoSyncMessage = "No se pudo activar la sincronización automática. Revisa los permisos de Bluetooth."
        }
    }

    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        syncCoordinator.startSync()
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onNotificationPermissionResult()
        enableAutoSync()
    }
    val loadedReadings: List<PreviewReading>? by remember(repository) {
        repository.observeValidReadings()
    }.collectAsState(initial = null)
    val persistedReadings = loadedReadings.orEmpty()
    val persistedIds = remember(persistedReadings) {
        persistedReadings.mapTo(hashSetOf()) { it.id }
    }
    val tabState = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    var savedReading by remember { mutableStateOf<DemoReadingDetails?>(null) }
    var pendingReading by remember { mutableStateOf<PreviewReading?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var lastHandledSyncReadingId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(store) {
        if (BuildConfig.IS_DEMO && store != null) {
            savedReading = withContext(Dispatchers.IO) { store.load() }
        }
    }
    val saved = savedReading
    if (BuildConfig.IS_DEMO && saved == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val demoEntries = if (BuildConfig.IS_DEMO && saved != null) sampleReadings(saved) else emptyList()
    val entries = (demoEntries + listOfNotNull(pendingReading) + session + persistedReadings)
        .associateBy { it.id }
        .values
        .toList()
    val selected = entries.firstOrNull { it.id == selectedId }

    fun upsert(entry: PreviewReading) {
        session = ArrayList(session.filterNot { it.id == entry.id } + entry)
    }

    fun finishPanel() {
        panel = returnPanel
        saveFailed = false
        returnPanel = null
    }

    fun closePanel() {
        if (!isSaving) {
            if (panel == Panel.SYNC) {
                syncCoordinator.cancelSync()
            }
            panel = null
            returnPanel = null
            saveFailed = false
        }
    }

    fun commit(entry: PreviewReading, nextPanel: Panel?) {
        if (isSaving) return
        if (entry.id in persistedIds || entry.id == pendingReading?.id) {
            isSaving = true
            saveFailed = false
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        repository.updateUserFields(
                            id = entry.id,
                            effectiveAt = entry.effectiveAt,
                            moment = entry.moment,
                            note = entry.note,
                            mealId = entry.mealId,
                            mealTitle = entry.mealTitle,
                        )
                    }
                    if (pendingReading?.id == entry.id) {
                        pendingReading = entry
                    }
                    if (entry.moment != null) ReadingNotifications.clearReading(context, entry.id)
                    panel = nextPanel
                } catch (_: Exception) {
                    saveFailed = true
                } finally {
                    isSaving = false
                }
            }
            return
        }
        if (!BuildConfig.IS_DEMO || store == null || entry.id != MAIN_SAMPLE_ID || entry.details == saved) {
            upsert(entry)
            panel = nextPanel
            return
        }
        isSaving = true
        saveFailed = false
        scope.launch {
            try {
                val details = entry.details
                withContext(Dispatchers.IO) { store.save(details) }
                savedReading = details
                upsert(entry)
                panel = nextPanel
            } catch (_: IOException) {
                saveFailed = true
            } finally {
                isSaving = false
            }
        }
    }

    fun openDetail(entry: PreviewReading) {
        selectedId = entry.id
        returnPanel = null
        panel = Panel.DETAIL
    }

    fun openConfirm(readingId: String?) {
        if (readingId == null) {
            closePanel()
            return
        }
        selectedId = readingId
        returnPanel = null
        panel = Panel.CONFIRM
    }

    fun openMoment(entry: PreviewReading, fromDetail: Boolean = false) {
        if (!fromDetail && entry.moment == null) {
            openConfirm(entry.id)
        } else {
            selectedId = entry.id
            returnPanel = if (fromDetail) Panel.DETAIL else null
            panel = Panel.CHOOSE_MOMENT
        }
    }

    LaunchedEffect(bleSyncState, entries, panel, notificationReadingId) {
        if (panel != Panel.SYNC || notificationReadingId != null) return@LaunchedEffect
        val completed = bleSyncState as? BleSyncState.Completed ?: return@LaunchedEffect
        val latestId = completed.latestReadingId ?: return@LaunchedEffect
        if (completed.newCount > 0 && latestId != lastHandledSyncReadingId) {
            val target = entries.firstOrNull { it.id == latestId }
            if (target != null && target.moment == null) {
                autoSyncMessage = null
                lastHandledSyncReadingId = latestId
                openConfirm(latestId)
            }
        }
    }

    LaunchedEffect(notificationReadingId, isSaving) {
        val id = notificationReadingId ?: return@LaunchedEffect
        if (isSaving) return@LaunchedEffect
        val target = repository.findValidReading(id)
        if (target != null) {
            pendingReading = target
            showReport = false
            selectedTab = MainTab.TODAY
            saveFailed = false
            if (target.moment == null) {
                openConfirm(target.id)
            } else {
                openDetail(target)
            }
        }
        onNotificationOpened(id)
    }

    fun loadNoteDraft(entry: PreviewReading) {
        noteDraft = entry.note
        mealDraftId = entry.mealId
        mealDraftTitle = entry.mealTitle
    }

    fun openFood(entry: PreviewReading, fromDetail: Boolean = false) {
        selectedId = entry.id
        returnPanel = if (fromDetail) Panel.DETAIL else null
        loadNoteDraft(entry)
        panel = Panel.FOOD_NOTE
    }

    fun confirmMoment(entry: PreviewReading, moment: Moment) {
        val updated = entry.copy(moment = moment)
        val askForFood = moment != entry.moment && moment.questionFor(entry.value) != null
        if (askForFood) {
            loadNoteDraft(updated)
        }
        commit(updated, if (askForFood) Panel.FOOD_NOTE else returnPanel)
    }

    fun openManual() {
        selectedId = null
        returnPanel = null
        panel = Panel.MANUAL
    }

    fun startBleSync() {
        if (syncCoordinator.hasBlePermissions()) {
            syncCoordinator.startSync()
        } else {
            blePermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                ),
            )
        }
    }

    BackHandler(enabled = selectedTab != MainTab.TODAY && panel == null && !showReport) {
        selectedTab = MainTab.TODAY
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (!showReport) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    MainTab.entries.forEach { tab ->
                        val isSelected = tab == selectedTab
                        NavigationBarItem(
                            selected = isSelected,
                            onClick = { selectedTab = tab },
                            icon = { TabIcon(tab, isSelected) },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        )
                    }
                }
            }
        },
    ) { insets ->
        val content = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)
        if (showReport) {
            ReportFlow(
                entries.map { entry ->
                    DatedReading(
                        date = entry.effectiveAt.toLocalDate(),
                        moment = entry.moment,
                        reading = Reading(entry.value, entry.effectiveAt.toLocalTime()),
                        note = entry.foodDescription,
                    )
                },
                onExit = { showReport = false },
                modifier = content,
            )
        } else {
            when (selectedTab) {
                MainTab.TODAY -> tabState.SaveableStateProvider("today") {
                    TodayScreen(
                        entries = entries,
                        onSync = {
                            autoSyncMessage = null
                            syncCoordinator.reset()
                            panel = Panel.SYNC
                        },
                        autoSyncStatus = autoSyncStatus,
                        autoSyncMessage = autoSyncMessage,
                        onToggleAutoSync = {
                            autoSyncMessage = null
                            when {
                                autoSyncStatus != Gd50AutoSyncService.Status.OFF -> {
                                    Gd50AutoSyncService.disable(context)
                                }
                                syncCoordinator.syncedDeviceAddress() == null || !syncCoordinator.hasBlePermissions() -> {
                                    autoSyncMessage = "Sincroniza tu GD50 una vez para activar la detección automática."
                                    syncCoordinator.reset()
                                    panel = Panel.SYNC
                                }
                                ReadingNotifications.needsPermission(context) -> {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                else -> enableAutoSync()
                            }
                        },
                        onEnableNotifications = if (!notificationsAvailable) {
                            {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                                )
                            }
                        } else {
                            null
                        },
                        onManual = { openManual() },
                        onConfirm = { openMoment(it) },
                        onOpen = { openDetail(it) },
                        onFood = { openFood(it) },
                        modifier = content,
                    )
                }
                MainTab.HISTORY -> tabState.SaveableStateProvider("history") {
                    HistoryScreen(
                        entries = entries,
                        range = historyRange,
                        onDateFilter = { panel = Panel.DATES },
                        onConfirm = { openConfirm(it.id) },
                        onOpen = { openDetail(it) },
                        onFood = { openFood(it) },
                        onOpenReport = { showReport = true },
                        modifier = content,
                    )
                }
                MainTab.GUIDE -> tabState.SaveableStateProvider("guide") {
                    GuideScreen(modifier = content)
                }
            }
        }
    }

    val activePanel = panel
    if (activePanel != null) {
        ModalBottomSheet(
            onDismissRequest = { closePanel() },
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            key(activePanel, selected?.id) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (saveFailed) {
                        Text("No se pudo guardar. Intenta de nuevo.", color = MaterialTheme.colorScheme.error)
                    }
                    when (activePanel) {
                        Panel.MANUAL -> ReadingEditor(
                            initial = activeDate().atTime(LocalTime.now().withSecond(0).withNano(0)),
                            existing = null,
                            onSave = { value, time ->
                                if (isSaving) return@ReadingEditor
                                isSaving = true
                                saveFailed = false
                                scope.launch {
                                    try {
                                        val entry = withContext(Dispatchers.IO) {
                                            repository.insertManual(
                                                valueMgDl = value,
                                                recordedAt = time,
                                            )
                                        }
                                        pendingReading = entry
                                        openMoment(entry)
                                    } catch (_: Exception) {
                                        saveFailed = true
                                    } finally {
                                        isSaving = false
                                    }
                                }
                            },
                            onBack = { closePanel() },
                        )
                        Panel.SYNC -> {
                            if (bleSyncState == BleSyncState.Idle) {
                                autoSyncMessage?.let { Text(it) }
                            }
                            SyncDemoPanel(
                                state = bleSyncState,
                                onStart = { startBleSync() },
                                onViewReading = { latestId ->
                                    val target = latestId?.let { id -> entries.firstOrNull { it.id == id } }
                                        ?: persistedReadings
                                            .filter { it.origin == PreviewOrigin.GD50 }
                                            .maxByOrNull { it.effectiveAt }
                                    when {
                                        target == null -> closePanel()
                                        target.moment == null -> openConfirm(target.id)
                                        else -> openDetail(target)
                                    }
                                },
                                onRegisterManually = {
                                    syncCoordinator.cancelSync()
                                    openManual()
                                },
                                onBack = { closePanel() },
                            )
                        }
                        Panel.DATES -> {
                            val today = activeDate()
                            HistoryDateFilter(
                                initial = historyRange ?: PreviewDateRange(today.minusDays(1), today),
                                hasFilter = historyRange != null,
                                onApply = {
                                    historyRange = it
                                    closePanel()
                                },
                                onClear = {
                                    historyRange = null
                                    closePanel()
                                },
                                onBack = { closePanel() },
                            )
                        }
                        Panel.DETAIL -> if (selected != null) {
                            ReadingDetail(
                                reading = selected,
                                onEditMoment = { openMoment(selected, fromDetail = true) },
                                onEditTime = {
                                    returnPanel = Panel.DETAIL
                                    panel = Panel.EDIT_TIME
                                },
                                onOpenFood = { openFood(selected, fromDetail = true) },
                                onBack = { closePanel() },
                            )
                        }
                        Panel.EDIT_TIME -> if (selected != null) {
                            ReadingEditor(
                                initial = selected.effectiveAt,
                                existing = selected,
                                onSave = { _, updated -> commit(selected.copy(effectiveAt = updated), Panel.DETAIL) },
                                onBack = { finishPanel() },
                            )
                        }
                        Panel.CONFIRM -> {
                            if (selected == null) {
                                if (loadedReadings != null) {
                                    LaunchedEffect(selectedId) { closePanel() }
                                }
                            } else {
                                val effectiveTime = selected.effectiveAt.toLocalTime()
                                Text("Lectura por confirmar", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${selected.value} mg/dL · ${effectiveTime.previewClock()}",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                when (val suggestion = MomentSuggester.suggest(effectiveTime)) {
                                    is MomentSuggestion.Suggested -> {
                                        Text(
                                            suggestion.moment.confirmationQuestion(),
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Button(
                                            onClick = { confirmMoment(selected, suggestion.moment) },
                                            enabled = !isSaving,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("Sí") }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                        ) {
                                            TextButton(
                                                onClick = { panel = Panel.CHOOSE_MOMENT },
                                                enabled = !isSaving,
                                            ) { Text("Cambiar") }
                                            TextButton(
                                                onClick = { closePanel() },
                                                enabled = !isSaving,
                                            ) { Text("Luego") }
                                        }
                                    }
                                    is MomentSuggestion.Ambiguous -> {
                                        Text(
                                            "¿A qué momento corresponde?",
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        suggestion.candidates.forEach { candidate ->
                                            Button(
                                                onClick = { confirmMoment(selected, candidate) },
                                                enabled = !isSaving,
                                                modifier = Modifier.fillMaxWidth(),
                                            ) { Text(candidate.title) }
                                        }
                                        val others = Moment.entries.filterNot { it in suggestion.candidates }
                                        if (others.isNotEmpty()) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                            others.forEach { moment ->
                                                TextButton(
                                                    onClick = { confirmMoment(selected, moment) },
                                                    enabled = !isSaving,
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    Text(moment.title, modifier = Modifier.fillMaxWidth())
                                                }
                                            }
                                        }
                                        TextButton(
                                            onClick = { closePanel() },
                                            enabled = !isSaving,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("Luego") }
                                    }
                                }
                            }
                        }
                        Panel.CHOOSE_MOMENT -> if (selected != null) {
                            Text("Elige el momento", style = MaterialTheme.typography.headlineSmall)
                            Text(
                                "${selected.value} mg/dL · ${selected.effectiveAt.toLocalTime().previewClock()}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Moment.entries.forEach { moment ->
                                TextButton(
                                    onClick = { confirmMoment(selected, moment) },
                                    enabled = !isSaving,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(moment.title, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            TextButton(onClick = { finishPanel() }, enabled = !isSaving) {
                                Text(if (returnPanel == null) "Luego" else "Volver al detalle")
                            }
                        }
                        Panel.FOOD_NOTE -> if (selected != null) {
                            val question = selected.moment?.questionFor(selected.value)
                            if (question != null) {
                                Text(question, style = MaterialTheme.typography.headlineSmall)
                                OutlinedTextField(
                                    value = noteDraft,
                                    onValueChange = { noteDraft = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Nota de comida") },
                                    minLines = 2,
                                )
                                val title = mealDraftTitle
                                if (title != null) {
                                    Text("Comida asociada: $title", style = MaterialTheme.typography.titleSmall)
                                }
                                TextButton(onClick = { panel = Panel.LINK_MEAL }, enabled = !isSaving) {
                                    Text(if (title == null) "Elegir comida registrada" else "Cambiar comida")
                                }
                                if (title != null) {
                                    TextButton(
                                        onClick = {
                                            mealDraftId = null
                                            mealDraftTitle = null
                                        },
                                        enabled = !isSaving,
                                    ) { Text("Quitar comida") }
                                }
                                val updated = selected.copy(
                                    note = noteDraft.trim(),
                                    mealId = mealDraftId,
                                    mealTitle = title,
                                )
                                Button(
                                    onClick = { commit(updated, returnPanel) },
                                    enabled = !isSaving && updated != selected,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Guardar nota") }
                                TextButton(onClick = { finishPanel() }, enabled = !isSaving) { Text("Luego") }
                            }
                        }
                        Panel.LINK_MEAL -> if (selected != null) {
                            val moment = when (selected.moment) {
                                Moment.FASTING, Moment.AFTER_DINNER -> MealMoment.DINNER
                                Moment.AFTER_BREAKFAST -> MealMoment.BREAKFAST
                                Moment.AFTER_LUNCH -> MealMoment.LUNCH
                                else -> null
                            }
                            Text("Comidas registradas", style = MaterialTheme.typography.headlineSmall)
                            if (moment != null) {
                                val date = selected.effectiveAt.toLocalDate()
                                MealLinkPicker(
                                    moment = moment,
                                    mealDate = if (selected.moment == Moment.FASTING) date.minusDays(1) else date,
                                    readingTime = selected.effectiveAt,
                                    onChoose = { meal ->
                                        mealDraftId = meal.id
                                        mealDraftTitle = meal.title
                                        panel = Panel.FOOD_NOTE
                                    },
                                )
                            }
                            TextButton(onClick = { panel = Panel.FOOD_NOTE }) { Text("Volver a la nota") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TodayScreen(
    entries: List<PreviewReading>,
    onSync: () -> Unit,
    autoSyncStatus: Gd50AutoSyncService.Status,
    autoSyncMessage: String?,
    onToggleAutoSync: () -> Unit,
    onEnableNotifications: (() -> Unit)?,
    onManual: () -> Unit,
    onConfirm: (PreviewReading) -> Unit,
    onOpen: (PreviewReading) -> Unit,
    onFood: (PreviewReading) -> Unit,
    modifier: Modifier = Modifier,
) {
    val today = activeDate()
    val readings = entries.filter { it.effectiveAt.toLocalDate() == today }.sortedByDescending { it.effectiveAt }
    val confirmed = readings.filter { it.moment != null }
    val pending = readings.firstOrNull { it.moment == null }
    val highlighted = pending ?: readings.firstOrNull()
    val slotCount = confirmed.mapNotNull { it.moment?.slot }.distinct().size

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 21.dp, vertical = 12.dp),
    ) {
        ScreenTitle("Hoy")
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                today.todayLabel(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onSync) { Text("Sincronizar") }
        }
        val autoSyncLabel = when (autoSyncStatus) {
            Gd50AutoSyncService.Status.OFF -> null
            Gd50AutoSyncService.Status.LISTENING -> "Buscando nuevas tomas del GD50"
            Gd50AutoSyncService.Status.BLUETOOTH_OFF -> "Enciende Bluetooth para reanudar"
            Gd50AutoSyncService.Status.RETRYING -> "Reintentando la detección del GD50"
        }
        TextButton(onClick = onToggleAutoSync) {
            Text(if (autoSyncLabel == null) "Activar sincronización automática" else "Pausar sincronización automática")
        }
        (autoSyncMessage ?: autoSyncLabel)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        if (autoSyncLabel != null && onEnableNotifications != null) {
            TextButton(onClick = onEnableNotifications) { Text("Permitir avisos de nuevas tomas") }
        }
        if (highlighted != null) {
            val question = highlighted.moment?.questionFor(highlighted.value)
            val action = when {
                highlighted.moment == null -> "Confirmar"
                question == null -> "Ver detalle"
                highlighted.foodDescription.isBlank() -> "Agregar nota"
                else -> "Ver nota"
            }
            ReadingCard(
                reading = highlighted,
                action = action,
                onAction = {
                    when {
                        highlighted.moment == null -> onConfirm(highlighted)
                        question != null -> onFood(highlighted)
                        else -> onOpen(highlighted)
                    }
                },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Tomas del día",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "$slotCount de ${DailySlots.size} confirmadas",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DailySlots.forEachIndexed { index, slot ->
            if (index != 0) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            val entry = confirmed.firstOrNull { it.moment?.slot == slot.slot }
            val emptyTitle = if (slot == Moment.AFTER_DINNER) "${slot.title}\no antes de dormir" else slot.title
            val title = entry?.moment?.title ?: emptyTitle
            if (entry != null) {
                Surface(
                    onClick = { onOpen(entry) },
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SlotRow(title, listOf(Reading(entry.value, entry.effectiveAt.toLocalTime())))
                }
            } else {
                SlotRow(title, emptyList())
            }
        }
        TextButton(onClick = onManual, modifier = Modifier.padding(top = 3.dp)) {
            Text("+  Registro manual")
        }
    }
}

@Composable
private fun HistoryScreen(
    entries: List<PreviewReading>,
    range: PreviewDateRange?,
    onDateFilter: () -> Unit,
    onConfirm: (PreviewReading) -> Unit,
    onOpen: (PreviewReading) -> Unit,
    onFood: (PreviewReading) -> Unit,
    onOpenReport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var onlyPending by rememberSaveable { mutableStateOf(false) }
    val filtered = entries.filter { entry ->
        val day = entry.effectiveAt.toLocalDate()
        (!onlyPending || entry.moment == null) && (range == null || day in range.start..range.end)
    }.sortedByDescending { it.effectiveAt }
    val groups = filtered.groupBy { it.effectiveAt.toLocalDate() }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 21.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item("header") {
            ScreenTitle("Historial")
            Button(
                onClick = onOpenReport,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                shape = MaterialTheme.shapes.medium,
            ) { Text("Generar informe") }
            Row(
                modifier = Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                FilterChip(
                    selected = !onlyPending,
                    onClick = { onlyPending = false },
                    label = { Text("Todas") },
                )
                FilterChip(
                    selected = onlyPending,
                    onClick = { onlyPending = true },
                    label = { Text("Pendientes") },
                )
                FilterChip(
                    selected = range != null,
                    onClick = onDateFilter,
                    label = { Text("Fechas") },
                )
            }
            if (range != null) {
                Text(
                    "${range.start.format(ReportShortDateFormat)} al ${range.end.format(ReportShortDateFormat)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (groups.isEmpty()) {
            item("empty") {
                Text(
                    when {
                        range != null -> "No hay lecturas con esos filtros."
                        onlyPending -> "No hay lecturas pendientes de clasificar."
                        else -> "Aún no hay lecturas registradas."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        groups.forEach { (date, dayEntries) ->
            item("date-$date") { HistoryDate(date.format(ReportDateFormat)) }
            items(dayEntries, key = { it.id }) { entry ->
                HistoryRow(
                    entry = entry,
                    onOpen = { if (entry.moment == null) onConfirm(entry) else onOpen(entry) },
                    onFood = { onFood(entry) },
                )
            }
        }
    }
}

@Composable
private fun ScreenTitle(title: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NivelaMark()
            Text("Nivela", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        if (BuildConfig.IS_DEMO) {
            Text(
                "Datos de ejemplo",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Text(
        title,
        modifier = Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.displaySmall,
        fontFamily = FontFamily.Serif,
    )
}

@Composable
internal fun NivelaMark() {
    val ink = MaterialTheme.colorScheme.primary
    val highlight = MaterialTheme.colorScheme.onPrimary
    Canvas(Modifier.size(19.dp)) {
        val side = size.width
        val drop = Path().apply {
            moveTo(side * .50f, side * .04f)
            cubicTo(side * .62f, side * .25f, side * .88f, side * .51f, side * .88f, side * .67f)
            cubicTo(side * .88f, side * .87f, side * .73f, side * .98f, side * .50f, side * .98f)
            cubicTo(side * .27f, side * .98f, side * .12f, side * .87f, side * .12f, side * .67f)
            cubicTo(side * .12f, side * .51f, side * .38f, side * .25f, side * .50f, side * .04f)
            close()
        }
        drawPath(drop, ink)
        val pulse = Path().apply {
            moveTo(side * .27f, side * .69f)
            lineTo(side * .40f, side * .69f)
            lineTo(side * .46f, side * .54f)
            lineTo(side * .54f, side * .78f)
            lineTo(side * .62f, side * .66f)
            lineTo(side * .74f, side * .66f)
        }
        drawPath(pulse, highlight, style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun HistoryDate(label: String) {
    Text(
        label,
        modifier = Modifier.padding(top = 7.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun HistoryRow(
    entry: PreviewReading,
    onOpen: () -> Unit,
    onFood: () -> Unit,
) {
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = Color.White,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 2.dp)) {
            SlotRow(
                entry.moment?.title ?: "Sin clasificar",
                listOf(Reading(entry.value, entry.effectiveAt.toLocalTime())),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    entry.origin.label,
                    modifier = Modifier.weight(1f).padding(bottom = 7.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (entry.moment?.questionFor(entry.value) != null) {
                    TextButton(onClick = onFood) {
                        Text(if (entry.foodDescription.isBlank()) "Agregar nota" else "Ver nota")
                    }
                }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: MainTab, selected: Boolean) {
    val tint = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Canvas(modifier = Modifier.size(22.dp)) {
        val side = size.width
        val stroke = 1.7.dp.toPx()
        if (tab == MainTab.TODAY) {
            val home = Path().apply {
                moveTo(side * .12f, side * .46f)
                lineTo(side * .50f, side * .12f)
                lineTo(side * .88f, side * .46f)
                lineTo(side * .78f, side * .46f)
                lineTo(side * .78f, side * .85f)
                lineTo(side * .59f, side * .85f)
                lineTo(side * .59f, side * .62f)
                lineTo(side * .41f, side * .62f)
                lineTo(side * .41f, side * .85f)
                lineTo(side * .22f, side * .85f)
                lineTo(side * .22f, side * .46f)
                close()
            }
            drawPath(home, tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
        } else if (tab == MainTab.GUIDE) {
            val book = Path().apply {
                moveTo(side * .50f, side * .80f)
                lineTo(side * .34f, side * .69f)
                lineTo(side * .13f, side * .69f)
                lineTo(side * .13f, side * .21f)
                lineTo(side * .34f, side * .21f)
                lineTo(side * .50f, side * .31f)
                lineTo(side * .66f, side * .21f)
                lineTo(side * .87f, side * .21f)
                lineTo(side * .87f, side * .69f)
                lineTo(side * .66f, side * .69f)
                close()
            }
            drawPath(book, tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
            drawLine(tint, Offset(side * .50f, side * .31f), Offset(side * .50f, side * .80f), stroke)
        } else {
            for (ratio in listOf(.25f, .50f, .75f)) {
                val y = side * ratio
                drawCircle(tint, radius = stroke * .62f, center = Offset(side * .18f, y))
                drawLine(tint, Offset(side * .35f, y), Offset(side * .85f, y), stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun ReadingCard(reading: PreviewReading, action: String, onAction: () -> Unit) {
    val pending = reading.moment == null
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text(
                if (pending) "Lectura por confirmar" else "Última lectura confirmada",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackAction = maxWidth < 235.dp || LocalDensity.current.fontScale >= 1.25f
                if (stackAction) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ReadingCardValue(reading)
                        Button(onClick = onAction, modifier = Modifier.align(Alignment.End)) { Text(action) }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ReadingCardValue(reading, Modifier.weight(1f))
                        Button(onClick = onAction) { Text(action) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingCardValue(reading: PreviewReading, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            "${reading.value} mg/dL",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(reading.effectiveAt.toLocalTime().previewClock(), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SlotRow(title: String, readings: List<Reading>) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val hasReading = readings.isNotEmpty()
        Box(
            modifier = Modifier.size(8.dp).background(
                color = if (hasReading) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            ),
        )
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (hasReading) {
                readings.forEach { reading ->
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            "${reading.value} mg/dL",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.End,
                        )
                        Text(
                            reading.time,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Text(
                    "Sin registro",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private enum class ReportKind(val title: String, val description: String, val fileLabel: String) {
    ENDOCRINOLOGY("Endocrinología", "Glucometrías y momento de la toma", "Endocrinologia"),
    NUTRITION("Nutrición", "Glucometrías y notas de comida asociadas", "Nutricion"),
}

private enum class ReportDateField { START, END }

private val ReportDateFormat = DateTimeFormatter.ofPattern("d MMM uuuu", Locale.forLanguageTag("es-CO"))
private val ReportShortDateFormat = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("es-CO"))

private data class DatedReading(
    val date: LocalDate,
    val moment: Moment?,
    val reading: Reading,
    val note: String = "",
)

private fun reportInRange(
    readings: List<DatedReading>,
    start: LocalDate,
    end: LocalDate,
): List<DatedReading> = readings
    .filter { it.date in start..end }
    .sortedWith(compareBy({ it.date }, { it.reading.clock }))

private fun DatedReading.foodCell(): String =
    if (moment?.questionFor(reading.value) != null) {
        note.ifBlank { "Sin nota registrada" }
    } else {
        ""
    }

@Composable
private fun ReportFlow(
    readings: List<DatedReading>,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaultEnd = activeDate()
    val defaultStart = defaultEnd.minusDays(1)
    var kind by rememberSaveable { mutableStateOf<ReportKind?>(null) }
    var startDay by rememberSaveable { mutableLongStateOf((readings.minOfOrNull { it.date } ?: defaultStart).toEpochDay()) }
    var endDay by rememberSaveable { mutableLongStateOf((readings.maxOfOrNull { it.date } ?: defaultEnd).toEpochDay()) }
    var selectingDate by rememberSaveable { mutableStateOf<ReportDateField?>(null) }
    var preview by rememberSaveable { mutableStateOf(false) }
    var attempted by rememberSaveable { mutableStateOf(false) }

    val start = LocalDate.ofEpochDay(startDay)
    val end = LocalDate.ofEpochDay(endDay)
    val rows = reportInRange(readings, start, end)
    val validation = when {
        kind == null -> "Elige una especialidad."
        start.isAfter(end) -> "La fecha final debe ser igual o posterior a la inicial."
        rows.isEmpty() -> "No hay lecturas en esas fechas. Cambia el rango."
        else -> null
    }
    val reportKind = kind
    val onBack = { if (preview) preview = false else onExit() }
    BackHandler(onBack = onBack)

    Column(modifier = modifier.padding(horizontal = 22.dp)) {
        TextButton(onClick = onBack) {
            Text(if (preview) "‹  Generar informe" else "‹  Historial")
        }
        if (preview && reportKind != null) {
            ReportPreview(
                kind = reportKind,
                start = start,
                end = end,
                rows = rows,
                modifier = Modifier.weight(1f),
            )
            val includesFood = reportKind == ReportKind.NUTRITION
            ReportExportActions(
                NivelaPdfReport(
                    filename = "Nivela_${reportKind.fileLabel}_${start}_a_${end}.pdf",
                    title = "Informe de ${reportKind.title}",
                    period = "${start.format(ReportDateFormat)} al ${end.format(ReportDateFormat)}",
                    includesFood = includesFood,
                    rows = rows.map { row ->
                        val glucose = listOf(
                            row.date.format(ReportDateFormat),
                            row.reading.time,
                            row.reading.value.toString(),
                            row.moment?.title ?: "Sin clasificar",
                        )
                        if (includesFood) glucose + row.foodCell() else glucose
                    },
                ),
            )
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Generar informe",
                    style = MaterialTheme.typography.displaySmall,
                    fontFamily = FontFamily.Serif,
                )
                Text("Especialidad", style = MaterialTheme.typography.titleMedium)
                ReportKind.entries.forEach { option ->
                    ReportKindOption(
                        option = option,
                        selected = kind == option,
                        onSelect = { kind = option },
                    )
                }
                Text(
                    "Rango de fechas",
                    modifier = Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ReportDateButton("Desde", start, Modifier.weight(1f)) {
                        selectingDate = ReportDateField.START
                    }
                    ReportDateButton("Hasta", end, Modifier.weight(1f)) {
                        selectingDate = ReportDateField.END
                    }
                }
                Text(
                    "Se incluyen ambas fechas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (attempted && validation != null) {
                    Text(
                        validation,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Button(
                onClick = {
                    attempted = true
                    if (validation == null) preview = true
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            ) { Text("Revisar informe") }
        }
    }

    val dateField = selectingDate
    if (dateField != null) {
        val date = if (dateField == ReportDateField.START) start else end
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { selectingDate = null },
            confirmButton = {
                TextButton(
                    enabled = picker.selectedDateMillis != null,
                    onClick = {
                        val selection = picker.selectedDateMillis
                        if (selection != null) {
                            val day = Instant.ofEpochMilli(selection).atOffset(ZoneOffset.UTC).toLocalDate().toEpochDay()
                            if (dateField == ReportDateField.START) startDay = day else endDay = day
                            selectingDate = null
                        }
                    },
                ) { Text("Aceptar") }
            },
            dismissButton = {
                TextButton(onClick = { selectingDate = null }) { Text("Cancelar") }
            },
        ) {
            DatePicker(state = picker)
        }
    }
}

@Composable
private fun ReportKindOption(option: ReportKind, selected: Boolean, onSelect: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.White,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(option.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    option.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReportDateButton(
    label: String,
    date: LocalDate,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(date.format(ReportDateFormat), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ReportPreview(
    kind: ReportKind,
    start: LocalDate,
    end: LocalDate,
    rows: List<DatedReading>,
    modifier: Modifier = Modifier,
) {
    val includesFood = kind == ReportKind.NUTRITION
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val wideLayout = maxWidth >= 620.dp && LocalDensity.current.fontScale <= 1.15f
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            item("preview-title") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Vista previa", style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Serif)
                    Text(kind.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "${start.format(ReportDateFormat)} al ${end.format(ReportDateFormat)}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (BuildConfig.IS_DEMO) {
                        Text(
                            "Datos de ejemplo",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (wideLayout) {
                item("table-header") {
                    ReportTableLine("Fecha", "Hora", "mg/dL", "Momento", if (includesFood) "Qué comí" else null, true)
                }
                items(rows) { row ->
                    ReportTableLine(
                        date = row.date.format(ReportShortDateFormat),
                        time = row.reading.time,
                        value = row.reading.value.toString(),
                        moment = row.moment?.title ?: "Sin clasificar",
                        food = if (includesFood) row.foodCell() else null,
                    )
                }
            } else {
                rows.groupBy { it.date }.forEach { (date, readings) ->
                    item("readings-$date") { HistoryDate(date.format(ReportDateFormat)) }
                    items(readings) { row ->
                        ReportReadingCard(row, food = if (includesFood) row.foodCell() else "")
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportReadingCard(row: DatedReading, food: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = Color.White,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "${row.reading.value} mg/dL",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                row.reading.time,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                row.moment?.title ?: "Sin clasificar",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (food.isNotBlank()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    "Qué comí",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(food, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ReportTableLine(
    date: String,
    time: String,
    value: String,
    moment: String,
    food: String?,
    header: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (header) MaterialTheme.colorScheme.primaryContainer else Color.White)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        val style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall
        Text(date, modifier = Modifier.weight(.82f), style = style)
        Text(time, modifier = Modifier.weight(.96f), style = style)
        Text(value, modifier = Modifier.weight(.72f), style = style)
        Text(moment, modifier = Modifier.weight(1.75f), style = style)
        if (food != null) {
            Text(food, modifier = Modifier.weight(1.65f), style = style)
        }
    }
}
