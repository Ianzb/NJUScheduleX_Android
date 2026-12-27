// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import cn.ianzb.njuschedulex.effect.BgEffectBackground
import cn.ianzb.njuschedulex.liquid.rememberCombinedBackdrop

import android.os.Bundle
import android.content.Intent
import android.content.res.Configuration
import java.util.Locale
import kotlin.math.abs
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.Job
import top.yukonga.miuix.kmp.utils.PagerGestureNestedScrollConnection
import top.yukonga.miuix.kmp.utils.springAnimateToPage
import top.yukonga.miuix.kmp.nav.transition.NavMotion
import top.yukonga.miuix.kmp.nav.transition.NavSettleSpec
import top.yukonga.miuix.kmp.nav.transition.navGraphicsTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class MainActivity : ComponentActivity() {
    private val scheduleApp get() = application as ScheduleApplication

    private var studyLink by mutableStateOf<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        studyLink = intent
    }

    override fun onResume() {
        super.onResume()
        AutomationRecovery.updateJob(this)
        AutomationService.startIfEnabled(this)
        scheduleApp.background.launch {
            val migration = getSharedPreferences("data_migrations", MODE_PRIVATE)
            if (!migration.getBoolean("import_final_exam_places", false)) {
                scheduleApp.repository.importExistingFinalExams(includeMissing = !migration.getBoolean("import_final_exams", false))
                migration.edit().putBoolean("import_final_exams", true).putBoolean("import_final_exam_places", true).apply()
            }
            scheduleApp.reminders.refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) studyLink = intent
        enableEdgeToEdge()
        val settings = getSharedPreferences("appearance", MODE_PRIVATE)
        val repository = scheduleApp.repository
        val importSession = ViewModelProvider(this)[ImportSession::class.java]
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                scheduleApp.database.invalidationTracker.createFlow(
                    "Timetable", "Course", "Meeting", "Personal", "CourseRule", "ScheduleChange", "Exam", "StudyTask",
                ).collect {
                    withContext(Dispatchers.Default) {
                        scheduleApp.reminders.refresh()
                        StudyWidgets.refresh(scheduleApp)
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                scheduleApp.reminders.clockHandoffRequests.onStart { emit(Unit) }.collect {
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        scheduleApp.reminders.transferNextAlarm(automatic = true) { intent ->
                            check(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                            startActivity(intent)
                        }
                    }
                }
            }
        }
        setContent {
            var options by remember { mutableStateOf(AppOptions.read(settings)) }
            val base = LocalContext.current
            val configuration = LocalConfiguration.current
            val localizedResources = remember(base, configuration, options.language) {
                if (options.language.isBlank()) base.resources else base.createConfigurationContext(
                    Configuration(configuration).apply { setLocale(Locale.forLanguageTag(options.language)) },
                ).resources
            }
            val controller = rememberScheduleTheme(options.appearance, options.monetColor)
            MiuixTheme(controller = controller) {
                val light = MiuixTheme.colorScheme.surface.luminance() > 0.5f
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                CompositionLocalProvider(LocalResources provides localizedResources) {
                    // Keep Scaffold-hosted dialogs above both navigation bars.
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = Color.Transparent,
                        contentWindowInsets = WindowInsets(0),
                    ) {
                        ScheduleApp(
                            repository = repository,
                            reminders = scheduleApp.reminders,
                            studyLink = studyLink,
                            onStudyLinkUsed = { studyLink = null },
                            options = options,
                            importSession = importSession,
                            initialTable = settings.getLong("table", 0),
                            onRememberTable = { id ->
                                settings.edit { putLong("table", id) }
                                scheduleApp.background.launch { StudyWidgets.refresh(scheduleApp) }
                            },
                            onOptions = { changed ->
                                val languageChanged = changed.language != options.language
                                val remindersChanged = languageChanged || changed.liveNotificationStyle != options.liveNotificationStyle ||
                                    changed.islandPresets != options.islandPresets || changed.classQuietControl != options.classQuietControl ||
                                    changed.classAlarmMode != options.classAlarmMode
                                val widgetChanged = languageChanged || changed.widgetFontSize != options.widgetFontSize
                                changed.save(settings)
                                options = changed
                                if (widgetChanged) scheduleApp.background.launch { StudyWidgets.refresh(scheduleApp) }
                                if (remindersChanged) scheduleApp.background.launch { scheduleApp.reminders.refresh() }
                            },
                        )
                    }
                }
            }
        }
    }
}

private enum class Page { Root, Search, CourseList, Detail, Edit, Sources, Login, Preview, TermSettings, WeekDisplay, LiveTest, IslandPresets, LiveTemplate, CourseFieldPresets, Task, ExamEdit, Review, RulesEdit, AutomationCalendar, ScheduleChange, Advanced, RuleModelSettings, CampusAccount, About, ThirdParty, License }
private data class ScheduleRoute(val page: Page) : NavKey
private val editorPages = setOf(
    Page.Edit, Page.TermSettings, Page.WeekDisplay, Page.Task, Page.ExamEdit,
    Page.Review, Page.RulesEdit, Page.ScheduleChange, Page.LiveTemplate, Page.RuleModelSettings,
)

private enum class HomeTab { Today, Timetable, Rules, Settings }

internal class ImportSession : ViewModel() {
    var incoming by mutableStateOf<IncomingSchedule?>(null)
    var reviewingSync = false
    var fileSource by mutableStateOf<CourseFileSource?>(null)
}


@Composable
private fun ScheduleApp(
    repository: ScheduleRepository,
    reminders: RuleNotifications,
    studyLink: Intent?,
    onStudyLinkUsed: () -> Unit,
    options: AppOptions,
    importSession: ImportSession,
    initialTable: Long,
    onRememberTable: (Long) -> Unit,
    onOptions: (AppOptions) -> Unit,
) {
    val strings = LocalResources.current
    val titles = listOf(
        stringResource(R.string.startup_today), stringResource(R.string.tab_schedule),
        stringResource(R.string.tab_rules), stringResource(R.string.tab_settings),
    )
    val context = LocalContext.current
    val hostBackDispatcherOwner = LocalNavigationEventDispatcherOwner.current
    val updateScope = rememberCoroutineScope()
    var updateChecking by remember { mutableStateOf(false) }
    var newRelease by remember { mutableStateOf<ReleaseCheck.Release?>(null) }
    fun showUpdateToast(message: Int) =
        android.widget.Toast.makeText(context, strings.getString(message), android.widget.Toast.LENGTH_SHORT).show()
    fun checkUpdate(manual: Boolean) {
        if (updateChecking || newRelease != null) return
        if (!ReleaseCheck.configured) {
            if (manual) showUpdateToast(R.string.update_unconfigured)
            return
        }
        updateChecking = true
        updateScope.launch {
            try {
                newRelease = ReleaseCheck.latest()
                if (newRelease == null && manual) showUpdateToast(R.string.update_latest)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (manual) showUpdateToast(R.string.update_failure)
            } finally {
                updateChecking = false
            }
        }
    }
    LaunchedEffect(Unit) { if (options.autoUpdate) checkUpdate(false) }
    val rulesPager = rememberPagerState { 3 }
    val settingsPager = rememberPagerState { SettingsSection.entries.size }
    var studyId by rememberSaveable { mutableLongStateOf(0) }
    var examDraftVersion by rememberSaveable { mutableIntStateOf(0) }
    var linkedCourse by rememberSaveable { mutableStateOf<Long?>(null) }
    var studyOrigin by rememberSaveable { mutableStateOf(Page.Root) }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) { now = LocalDateTime.now(); delay(15_000) }
    }
    var activeId by rememberSaveable { mutableLongStateOf(initialTable) }
    var activePage by rememberSaveable { mutableStateOf(if (options.startup == 1) Page.CourseList else Page.Root) }
    var loginOrigin by rememberSaveable { mutableStateOf(Page.Sources) }
    val campusProfile = rememberCampusProfile()
    val campusAvatar = rememberCampusAvatar(campusProfile.avatar)
    val editors = remember { editorPages.associateWith { EditorActions() } }
    var templateOrigin by rememberSaveable { mutableStateOf(Page.LiveTest) }
    var templatePhase by rememberSaveable { mutableStateOf(LivePhase.Before) }
    var templateInput by rememberSaveable { mutableStateOf("") }
    var templateResult by rememberSaveable { mutableStateOf<String?>(null) }

    fun openTemplate(phase: LivePhase, value: LiveText) {
        templateOrigin = activePage
        templatePhase = phase
        templateInput = value.encode().toString()
        templateResult = null
        activePage = Page.LiveTemplate
    }

    fun takeTemplateResult(page: Page): Pair<LivePhase, LiveText>? {
        if (activePage != page || templateOrigin != page) return null
        val encoded = templateResult ?: return null
        templateResult = null
        return templatePhase to LiveText.decode(org.json.JSONObject(encoded))
    }
    val timetableState = rememberSaveableStateHolder()
    var detailOrigin by rememberSaveable { mutableStateOf(Page.Root) }
    var editingId by rememberSaveable { mutableLongStateOf(0) }
    var addCourseOrigin by rememberSaveable { mutableStateOf(Page.Root) }
    var deletingCourse by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf<SchoolSource?>(null) }
    LaunchedEffect(activePage) {
        if (activePage == Page.Preview && importSession.incoming == null) activePage = Page.Sources
    }
    var retry by remember { mutableIntStateOf(0) }
    var backupWorking by remember { mutableStateOf(false) }
    var editingRule by rememberSaveable { mutableLongStateOf(0) }
    var ruleOrigin by rememberSaveable { mutableStateOf(Page.Root) }
    var rulePreset by rememberSaveable { mutableStateOf(RulePreset.Custom) }
    var changingMeeting by rememberSaveable { mutableLongStateOf(0) }
    var licenseText by rememberSaveable { mutableStateOf(LicenseText.Project) }
    var licenseWebsite by rememberSaveable { mutableStateOf<String?>(null) }
    var licenseFrom by rememberSaveable { mutableStateOf(Page.About) }
    val scope = rememberCoroutineScope()
    var alarmsToDismiss by remember { mutableStateOf<List<ManagedClockAlarm>>(emptyList()) }
    var tableToDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingTable by remember { mutableStateOf(false) }

    fun selectRuleSection(section: Int, animate: Boolean = true) {
        if (animate) scope.launch { rulesPager.animateScrollToPage(section) }
        else rulesPager.requestScrollToPage(section)
    }

    val initialTab = when (options.startup) {
        2 -> HomeTab.Rules
        3 -> HomeTab.Today
        4 -> HomeTab.Settings
        else -> HomeTab.Timetable
    }
    val pager = rememberPagerState(initialPage = initialTab.ordinal) { titles.size }
    val rootTab = pager.currentPage
    var destinationTab by remember { mutableStateOf<Int?>(null) }
    var navJob by remember { mutableStateOf<Job?>(null) }
    val dockTab = destinationTab ?: pager.settledPage

    fun selectTab(target: Int, animate: Boolean = true) {
        if (animate && destinationTab == target) return
        navJob?.cancel()
        if (target == pager.settledPage && !pager.isScrollInProgress) {
            destinationTab = null
            return
        }
        destinationTab = target
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val ownJob = coroutineContext.job
            try {
                if (animate) pager.springAnimateToPage(target) else pager.scrollToPage(target)
            } finally {
                if (navJob == ownJob) {
                    navJob = null
                    destinationTab = null
                }
            }
        }
        navJob = job
        job.start()
    }
    val tables by repository.dao.tables().collectAsStateWithLifecycle(initialValue = null)
    val table = tables?.firstOrNull { it.id == activeId } ?: tables?.firstOrNull()
    val courses by key(table?.id) {
        remember(table?.id) {
            table?.let { repository.dao.courses(it.id) } ?: flowOf(emptyList())
        }.collectAsStateWithLifecycle(emptyList())
    }
    val rules by key(table?.id) {
        remember(table?.id) {
            table?.let { repository.dao.observeRules(it.id) } ?: flowOf(emptyList())
        }.collectAsStateWithLifecycle(emptyList())
    }
    val changes by key(table?.id) {
        remember(table?.id) {
            table?.let { repository.dao.observeChanges(it.id) } ?: flowOf(emptyList())
        }.collectAsStateWithLifecycle(emptyList())
    }
    LaunchedEffect(table?.id) { withContext(Dispatchers.Default) { reminders.refresh() } }
    val study by key(table?.id) {
        val tasks by remember(table?.id) {
            table?.let { repository.dao.observeTasks(it.id) } ?: flowOf(emptyList())
        }.collectAsStateWithLifecycle(emptyList())
        val exams by remember(table?.id) {
            table?.let { repository.dao.observeExams(it.id) } ?: flowOf(emptyList())
        }.collectAsStateWithLifecycle(emptyList())
        rememberUpdatedState(StudySnapshot(tasks, exams))
    }
    val entry = courses.firstOrNull { it.course.id == editingId }
    val weekPager = key(table?.id, table?.firstMonday, table?.totalWeeks) {
        rememberPagerState(initialPage = (table?.currentWeek() ?: 1) - 1) { table?.totalWeeks ?: DefaultTermWeeks }
    }
    val week = weekPager.currentPage + 1

    fun selectWeek(selected: Int) {
        val page = (selected - 1).coerceIn(0, weekPager.pageCount - 1)
        scope.launch { weekPager.animateScrollToPage(page) }
    }

    fun activate(id: Long) {
        activeId = id
        onRememberTable(id)
    }
    fun addCourse() {
        addCourseOrigin = if (activePage == Page.CourseList) Page.CourseList else Page.Root
        editingId = 0
        activePage = Page.Edit
    }

    fun detail(id: Long, origin: Page = activePage) {
        editingId = id
        detailOrigin = origin.takeIf { it in listOf(Page.Search, Page.CourseList) } ?: Page.Root
        activePage = Page.Detail
    }
    fun openStudy(isExam: Boolean, id: Long, courseId: Long? = null) {
        studyId = id
        linkedCourse = courseId
        studyOrigin = activePage
        activePage = if (isExam) Page.ExamEdit else Page.Task
    }
    fun requestExit(exit: () -> Unit) {
        val editor = editors[activePage]
        if (editor == null) exit() else editor.requestExit(exit)
    }

    LaunchedEffect(studyLink, tables, table?.id) {
        val link = studyLink ?: return@LaunchedEffect
        if (tables == null) return@LaunchedEffect
        val id = link.getLongExtra("studyId", 0)
        when (link.action) {
            OPEN_QUIET_ACCESS -> context.openClassQuietAccess()
            "schedule.course" -> {
                val courseId = link.getLongExtra("courseId", 0)
                if (table != null && repository.dao.snapshot(table.id).any { it.course.id == courseId }) {
                    requestExit {
                        selectTab(HomeTab.Timetable.ordinal, animate = false)
                        detail(courseId, Page.Root)
                    }
                }
            }
            "study.today" -> requestExit { selectTab(HomeTab.Today.ordinal, animate = false); activePage = Page.Root }
            StudyWidgets.TIMETABLE_ACTION -> requestExit {
                val date = LocalDate.now()
                val widgetDate = link.getLongExtra(StudyWidgets.TIMETABLE_DATE, date.toEpochDay())
                val target = if (widgetDate in date.minusDays(7).toEpochDay()..date.plusDays(7).toEpochDay())
                    LocalDate.ofEpochDay(widgetDate) else date
                table?.let { selectWeek(it.currentWeek(target)) }
                selectTab(HomeTab.Timetable.ordinal, animate = false)
                activePage = Page.Root
            }
            StudyWidgets.COURSE_LIST_ACTION -> requestExit {
                selectTab(HomeTab.Timetable.ordinal, animate = false)
                activePage = Page.CourseList
            }
            "study.task", "study.tasks", "study.exam", "study.exams" -> {
                val learningExams = link.action in listOf("study.exam", "study.exams")
                val snapshot = if (id != 0L && table != null) repository.learning(table.id) else StudySnapshot()
                val exists = if (learningExams) snapshot.exams.any { it.id == id } else snapshot.tasks.any { it.id == id }
                requestExit {
                    selectTab(HomeTab.Rules.ordinal, animate = false)
                    selectRuleSection(if (learningExams) 2 else 1, animate = false)
                    activePage = Page.Root
                    if (exists) openStudy(learningExams, id)
                }
            }
        }
        onStudyLinkUsed()
    }
    fun login(channel: SchoolSource, origin: Page = Page.Sources) {
        importSession.reviewingSync = false
        importSession.incoming = null
        importSession.fileSource = null
        source = channel
        loginOrigin = origin
        retry++
        activePage = Page.Login
    }
    fun openLicense(document: LicenseText, website: String? = null) {
        licenseText = document
        licenseWebsite = website
        licenseFrom = activePage
        activePage = Page.License
    }

    fun back() {
        if (backupWorking) return
        activePage = when (activePage) {
            Page.Preview -> Page.Sources
            Page.Login -> loginOrigin
            Page.Edit -> if (editingId != 0L) Page.Detail else addCourseOrigin
            Page.Detail -> detailOrigin
            Page.ScheduleChange -> Page.Detail
            Page.RulesEdit -> ruleOrigin
            Page.Task, Page.ExamEdit -> studyOrigin
            Page.Review -> Page.ExamEdit
            Page.LiveTemplate -> templateOrigin
            Page.ThirdParty -> Page.About
            Page.License -> licenseFrom
            Page.Root -> Page.Root
            else -> Page.Root
        }
    }

    fun requestBack() = requestExit(::back)

    fun hierarchy(destination: Page): List<Page> {
        val parent = when (destination) {
            Page.Search, Page.Root -> return listOf(Page.Root)
            Page.Detail -> detailOrigin
            Page.Edit -> if (editingId == 0L) addCourseOrigin else Page.Detail
            Page.ScheduleChange -> Page.Detail
            Page.RulesEdit -> ruleOrigin
            Page.Task, Page.ExamEdit -> studyOrigin
            Page.Review -> Page.ExamEdit
            Page.LiveTemplate -> templateOrigin
            Page.Login -> loginOrigin
            Page.Preview -> Page.Sources
            Page.ThirdParty -> Page.About
            Page.License -> licenseFrom
            else -> Page.Root
        }
        return hierarchy(parent) + destination
    }

    val hierarchyPages = hierarchy(activePage)
    val routes = hierarchyPages.map(::ScheduleRoute)
    val keepSearchUnder = activePage == Page.Search ||
        (detailOrigin == Page.Search && Page.Detail in hierarchyPages)
    val stack = remember { mutableStateListOf<NavKey>().apply { addAll(routes) } }
    SideEffect {
        val common = stack.zip(routes).takeWhile { it.first == it.second }.size
        if (common != stack.size || common != routes.size) {
            Snapshot.withMutableSnapshot {
                while (stack.size > common) stack.removeAt(stack.lastIndex)
                stack.addAll(routes.drop(common))
            }
        }
    }
    val window = LocalWindowInfo.current.containerSize
    val wide = with(LocalDensity.current) {
        val width = window.width.toDp()
        val height = window.height.toDp()
        width >= 840.dp || (width >= 600.dp && height / width < 1.2f)
    }
    val rail = wide && options.wideRail
    val railState = rememberGlassNavigationRailState(initialExpanded = !options.railTop)
    LaunchedEffect(options.railTop) { railState.expanded = !options.railTop }
    val surface = MiuixTheme.colorScheme.surface
    val blurActive = options.blur && isRuntimeShaderSupported()
    val pageBackdrop = if (blurActive) rememberLayerBackdrop(backgroundColor = surface) else null
    var hasImageBackground by remember { mutableStateOf(false) }
    val dockBlurOnly = if (hasImageBackground && dockTab == HomeTab.Timetable.ordinal && blurActive) {
        remember(table, courses, changes, week) {
            table?.let { visibleSlots(it, courses, changes, week).any { slot -> slot.meeting.day in 1..7 } } == true
        }
    } else hasImageBackground
    val icons = listOf(ScheduleIcons.HomeOutline, ScheduleIcons.ListView, ScheduleIcons.ClockOutline, ScheduleIcons.SettingsOutline)
    val navigationItems = titles.zip(icons) { title, icon -> GlassNavigationItem(icon, label = title) }
    val subpage = activePage !in listOf(Page.Root, Page.Search)
    var skipRouteTransition by remember { mutableStateOf(false) }
    LaunchedEffect(skipRouteTransition) {
        if (skipRouteTransition) {
            delay(100)
            skipRouteTransition = false
        }
    }
    val onItemSelected: (Int) -> Unit = { target ->
        if (!backupWorking) {
            requestExit {
                if (rail && subpage) skipRouteTransition = true
                activePage = Page.Root
                selectTab(target)
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()
                .then(if (pageBackdrop != null) Modifier.layerBackdrop(pageBackdrop) else Modifier)
                .background(surface),
            ) {
                val imageBackdrop = if (blurActive) rememberLayerBackdrop() else null
                AppBackground(imageBackdrop) { hasBackground, panelAlpha, cardAlpha ->
                SideEffect { hasImageBackground = hasBackground }
                NavDisplay(
                    backStack = stack, onBack = ::requestBack,
                    transition = if (skipRouteTransition) ScheduleInstantNavTransition else NavTransitions.MiuixDefault,
                    effects = if (rail) NavDisplayEffects(cornerClipRadius = 0.dp) else NavDisplayEffects(),
                ) {
            entry<ScheduleRoute> { route ->
                val isActive = routes.last() == route
                val page = if (route.page == Page.Root && keepSearchUnder) Page.Search else route.page
                val editor = editors[page]
                val topInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
                val horizontalInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                val searchExpanded = page == Page.Search
                val searchAlpha = rememberGlassSearchBarAlpha(searchExpanded)
                val resultsState = rememberLazyListState()
                val rootRoute = route.page == Page.Root
                val barContentBackdrop = if (rootRoute && !rail && blurActive) {
                    rememberLayerBackdrop(backgroundColor = if (hasBackground) Color.Unspecified else surface)
                } else null
                val barBackdrop: Backdrop? = if (barContentBackdrop != null && hasBackground && imageBackdrop != null) {
                    rememberCombinedBackdrop(imageBackdrop, barContentBackdrop)
                } else barContentBackdrop
                val entryContent: @Composable (Dp) -> Unit = { dockHeight ->
                CompositionLocalProvider(LocalScheduleBackdrop provides pageBackdrop) {
                    RetainedDialog(newRelease.takeIf { isActive }) { release, show, finish ->
                        key(release.tag) { ReleaseUpdateDialog(release, show, finish) { newRelease = null } }
                    }
                    val pageContent: @Composable (Int) -> Unit = { tab ->
                    // Each composed page records its own surface, including when two pages are visible.
                    val root = page == Page.Root || searchExpanded
                    val pageHasBackground = root && hasBackground
                    val transparentPage = page == Page.About || pageHasBackground
                    val topBarBackdrop = if (blurActive) {
                        rememberLayerBackdrop(backgroundColor = if (transparentPage) Color.Unspecified else surface)
                    } else null
                    val railProgress = remember(rail, railState, pager, tab, root) {
                        val outsideViewport = computedStateOf {
                            abs(tab - pager.currentPage - pager.currentPageOffsetFraction) >= 1f
                        }
                        var lastVisibleProgress: Float? = null
                        val progress: () -> Float = {
                            if (rail) {
                                val frozen = if (root && outsideViewport.value) lastVisibleProgress else null
                                frozen ?: railState.progress.also { lastVisibleProgress = it }
                            } else {
                                1f
                            }
                        }
                        progress
                    }
                    val aboutBackdrop = if (page == Page.About && blurActive) rememberLayerBackdrop() else null
                    val underlayBackdrop = if (pageHasBackground) imageBackdrop else aboutBackdrop
                    val headerBackdrop = if (underlayBackdrop != null && topBarBackdrop != null)
                        rememberCombinedBackdrop(underlayBackdrop, topBarBackdrop)
                    else topBarBackdrop
                    var aboutScroll by remember { mutableFloatStateOf(0f) }
                    Box(Modifier.fillMaxSize()) {
                        if (page == Page.About) BgEffectBackground(
                            dynamicBackground = true, isFullSize = true,
                            modifier = Modifier.matchParentSize(), alpha = { 1f - aboutScroll },
                            bgModifier = if (aboutBackdrop != null) Modifier.layerBackdrop(aboutBackdrop) else Modifier,
                        ) {}
                        Box(
                            Modifier.fillMaxSize().then(if (transparentPage) Modifier else Modifier.background(surface))
                                .windowInsetsPadding(horizontalInsets),
                        ) {
                            val fontScale = LocalDensity.current.fontScale
                            val focusManager = LocalFocusManager.current
                            val tabPage = HomeTab.entries[tab]
                            val showGrid = root && tabPage == HomeTab.Timetable && table != null
                            val showRules = root && tabPage == HomeTab.Rules
                            val showSettings = root && tabPage == HomeTab.Settings
                            val sectionPager = when {
                                showRules -> rulesPager
                                showSettings -> settingsPager
                                else -> null
                            }
                            val scrollBehindBars = !showGrid && page != Page.Login
                            val expandable = !wide && !(root && tabPage == HomeTab.Timetable) &&
                                page !in listOf(Page.Login, Page.Edit, Page.Preview, Page.About, Page.LiveTemplate)
                            val scrollBehavior = key(page, tab) { MiuixScrollBehavior() }
                            if (sectionPager != null) LaunchedEffect(sectionPager.settledPage) {
                                scrollBehavior.state.contentOffset = 0f
                            }
                            val title = when (page) {
                                Page.Root -> titles[tab]
                                Page.Search -> titles[HomeTab.Timetable.ordinal]
                                Page.CourseList -> strings.getString(R.string.course_list)
                                Page.Detail -> strings.getString(R.string.course_details)
                                Page.Edit -> if (editingId == 0L) strings.getString(R.string.add_course) else strings.getString(R.string.edit_course)
                                Page.Sources -> strings.getString(R.string.import_table)
                                Page.Login -> source?.let { strings.getString(it.labelRes) }.orEmpty()
                                Page.Preview -> strings.getString(R.string.import_preview)
                                Page.TermSettings -> strings.getString(R.string.term_periods)
                                Page.WeekDisplay -> stringResource(R.string.week_grid_settings)
                                Page.LiveTest -> stringResource(R.string.live_test_title)
                                Page.IslandPresets -> stringResource(R.string.island_preset_appearance)
                                Page.LiveTemplate -> stringResource(R.string.phase_template, strings.getString(templatePhase.labelRes))
                                Page.CourseFieldPresets -> strings.getString(R.string.course_field_settings)
                                Page.Task -> strings.getString(R.string.study_tasks)
                                Page.ExamEdit -> strings.getString(R.string.exam_details)
                                Page.Review -> strings.getString(R.string.review_plan)
                                Page.RulesEdit -> if (editingRule == 0L) strings.getString(rulePreset.titleRes) else strings.getString(R.string.edit_rule)
                                Page.AutomationCalendar -> stringResource(R.string.holidays_and_makeup)
                                Page.ScheduleChange -> strings.getString(R.string.edit_class_session)
                                Page.Advanced -> stringResource(R.string.advanced_settings)
                                Page.RuleModelSettings -> stringResource(R.string.rule_model_title)
                                Page.CampusAccount -> stringResource(R.string.campus_account)
                                Page.About -> stringResource(R.string.settings_about)
                                Page.ThirdParty -> strings.getString(R.string.third_party_licenses)
                                Page.License -> licenseText.title(strings)
                            }

                            // Record the page for the dock, rail, and dialogs. The chrome itself stays outside this layer.
                            Box(
                                Modifier.fillMaxSize()
                                    .graphicsLayer { alpha = searchAlpha.value }
                                    .then(if (transparentPage) Modifier else Modifier.background(surface))
                                    .then(if (searchExpanded) Modifier.clearAndSetSemantics { } else Modifier),
                            ) {
                                Scaffold(
                                    modifier = Modifier.fillMaxSize()
                                        .layout { measurable, constraints ->
                                            val inset = if (rail) {
                                                ((GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth) *
                                                    railProgress()).roundToPx().coerceIn(0, constraints.maxWidth)
                                            } else {
                                                0
                                            }
                                            val child = measurable.measure(constraints.offset(horizontal = -inset))
                                            layout(child.width + inset, child.height) { child.placeRelative(inset, 0) }
                                        },
                                    contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
                                    containerColor = if (transparentPage) Color.Transparent else surface,
                                    topBar = {
                                        val wallpaperBlur = pageHasBackground && headerBackdrop != null
                                        Box {
                                            if (wallpaperBlur) {
                                                val scrolled by remember(scrollBehavior) {
                                                    derivedStateOf {
                                                        scrollBehavior.state.contentOffset < -1f ||
                                                            scrollBehavior.state.overscrollOffset < -1f
                                                    }
                                                }
                                                val floatProgress = animateFloatAsState(
                                                    targetValue = if (scrolled) 1f else 0f,
                                                    animationSpec = tween(durationMillis = 100, easing = LinearEasing),
                                                    label = "wallpaper header blur",
                                                )
                                                // Miuix's progressive top band always includes a surface-color scrim.
                                                ScrollEdgeBand(headerBackdrop, top = true, modifier = Modifier.matchParentSize(),
                                                    blurOnly = true, visibility = {
                                                        if (expandable) scrollBehavior.state.collapsedFraction else floatProgress.value
                                                    })
                                            }
                                            GlassTopAppBar(
                                                title = title,
                                                subtitle = campusProfile.name.takeIf { root && tabPage == HomeTab.Today &&
                                                    campusProfile.signedIn && it.isNotBlank() }.orEmpty(),
                                                contentModifier = Modifier.glassSearchBarTransition(searchExpanded, blurActive) { 1f }
                                                    .windowInsetsPadding(topInsets),
                                                defaultWindowInsetsPadding = false,
                                                centerObstructionStart = if (rail && !railState.expanded && railState.collapsedWidth > 0.dp)
                                                    railState.collapsedStart else Dp.Unspecified,
                                                expandable = expandable,
                                                titleAlpha = {
                                                    when {
                                                        page == Page.About -> ((aboutScroll - 0.35f) / 0.65f).coerceIn(0f, 1f)
                                                        root && rail -> railProgress()
                                                        else -> 1f
                                                    }
                                                },
                                                scrollBehavior = scrollBehavior,
                                                backdrop = headerBackdrop,
                                                progressiveBlur = blurActive,
                                                bandBrush = GlassTopAppBarDefaults.bandBrush(surface),
                                                backgroundAlpha = { if (wallpaperBlur) 0f else 1f },
                                                navigationIcon = {
                                                    if (root && !rail) {
                                                        CampusAccountButton(campusProfile, campusAvatar) { activePage = Page.CampusAccount }
                                                    } else if (!root) {
                                                        val icon = when {
                                                            editor != null -> ScheduleIcons.Close
                                                            isRuntimeShaderSupported() -> ScheduleIcons.ChevronBackward
                                                            else -> ScheduleIcons.Back
                                                        }
                                                        HeaderIcon(icon, if (editor != null) strings.getString(R.string.cancel) else strings.getString(R.string.back),
                                                            enabled = editor?.controls?.busy != true, action = ::requestBack)
                                                    }
                                                },
                                                actions = {
                                                    if (root && rail) {
                                                        CampusAccountButton(campusProfile, campusAvatar) { activePage = Page.CampusAccount }
                                                    }
                                                    when {
                                                        root && tabPage == HomeTab.Timetable -> {
                                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                                                if (table != null && week != table.currentWeek(now.toLocalDate())) {
                                                                    HeaderIcon(ScheduleIcons.TimeLapse, stringResource(R.string.return_to_week)) {
                                                                        selectWeek(table.currentWeek(now.toLocalDate()))
                                                                    }
                                                                }
                                                                if (rail || options.liquidDock) HeaderIcon(ScheduleIcons.Search, strings.getString(R.string.search_courses)) { activePage = Page.Search }
                                                                HeaderIcon(ScheduleIcons.Import, strings.getString(R.string.import_table)) { activePage = Page.Sources }
                                                                HeaderIcon(ScheduleIcons.Add, strings.getString(R.string.add_course_manually), action = ::addCourse)
                                                            }
                                                        }
                                                        page == Page.CourseList ->
                                                            HeaderIcon(ScheduleIcons.Add, strings.getString(R.string.add_course), action = ::addCourse)
                                                        page == Page.Detail && entry != null ->
                                                            HeaderIcon(ScheduleIcons.Edit, strings.getString(R.string.edit_course), enabled = !deletingCourse) {
                                                                activePage = Page.Edit
                                                            }
                                                        editor != null -> {
                                                            val controls = editor.controls
                                                            HeaderIcon(ScheduleIcons.Ok, if (controls?.busy == true) strings.getString(R.string.saving) else strings.getString(R.string.save),
                                                                enabled = controls?.canSave == true && !controls.busy) {
                                                                focusManager.clearFocus(force = true)
                                                                controls?.save?.invoke()
                                                            }
                                                        }
                                                    }
                                                },
                                                bottomContent = {
                                                    if (sectionPager != null) {
                                                        val tabs = if (showRules) listOf(R.string.rules_reminders, R.string.rules_tasks, R.string.rules_exams)
                                                            else SettingsSection.entries.map { it.label }
                                                        GlassTabRow(
                                                            tabs = tabs.map { stringResource(it) },
                                                            selectedIndex = sectionPager.currentPage,
                                                            onSelect = { index ->
                                                                scope.launch { sectionPager.springAnimateToPage(index) }
                                                            },
                                                            backdrop = headerBackdrop,
                                                            surfaceAlpha = if (scrollBehavior.state.contentOffset < -1f ||
                                                                scrollBehavior.state.overscrollOffset < -1f) 1f else 0f,
                                                            modifier = Modifier.fillMaxWidth().padding(horizontal = SchedulePageMargin)
                                                                .padding(top = 6.dp, bottom = 12.dp),
                                                        )
                                                    }
                                                },
                                            )
                                        }
                                    },
                                ) { padding ->
                                    val bottom = maxOf(padding.calculateBottomPadding(), if (root && !rail) dockHeight else 0.dp)
                                    val pagePadding = PaddingValues(top = padding.calculateTopPadding(), bottom = bottom)
                                    Box(
                                        Modifier.fillMaxSize()
                                            .then(if (topBarBackdrop != null) Modifier.layerBackdrop(topBarBackdrop) else Modifier)
                                            .then(if (transparentPage) Modifier else Modifier.background(surface))
                                            .then(if (expandable || page == Page.About) Modifier
                                                .overScrollVertical(onOffsetChanged = { scrollBehavior.state.overscrollOffset = it }) else Modifier)
                                            .then(if (scrollBehindBars)
                                                Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier)
                                            .then(if (scrollBehindBars) Modifier else Modifier.padding(
                                                top = pagePadding.calculateTopPadding(),
                                                bottom = if (showGrid) 0.dp else pagePadding.calculateBottomPadding(),
                                            ))
                                            .consumeWindowInsets(padding).imePadding()
                                            .then(if (editor?.controls?.busy == true) Modifier.pointerInput(Unit) {
                                                awaitEachGesture {
                                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).consume()
                                                    do {
                                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                                        event.changes.forEach { it.consume() }
                                                    } while (event.changes.any { it.pressed })
                                                }
                                            } else Modifier),
                                    ) {
                                        CompositionLocalProvider(
                                            LocalSchedulePagePadding provides when {
                                                scrollBehindBars -> pagePadding
                                                showGrid -> PaddingValues(bottom = bottom)
                                                else -> PaddingValues()
                                            },
                                            LocalEditorActions provides editor,
                                            LocalBackgroundPanelAlpha provides if (pageHasBackground) panelAlpha else 1f,
                                            LocalBackgroundCardAlpha provides if (pageHasBackground) cardAlpha else 1f,
                                            LocalBackgroundImageBackdrop provides imageBackdrop.takeIf { pageHasBackground },
                                        ) {
                                            when (page) {
                                                Page.Root, Page.Search -> when (tabPage) {
                                                    HomeTab.Today -> TodayPage(
                                                        table, courses, changes, study, now,
                                                        { detail(it) }, { openStudy(false, it) }, { openStudy(true, it) },
                                                        onTimetable = {
                                                            table?.let { selectWeek(it.currentWeek(now.toLocalDate())) }
                                                            selectTab(HomeTab.Timetable.ordinal)
                                                        },
                                                        onImport = { activePage = Page.Sources },
                                                        onWeek = { selectWeek(it); selectTab(HomeTab.Timetable.ordinal) },
                                                    )
                                                    HomeTab.Timetable -> if (tables != null) {
                                                        timetableState.SaveableStateProvider(table?.id ?: 0L) {
                                                            TimetablePage(
                                                                table, courses, changes, weekPager, fontScale, now, options.weekDisplay,
                                                                onWeek = ::selectWeek,
                                                                onWeekPicker = { picker = "week" },
                                                                onCourseList = {
                                                                    if (weekPager.isScrollInProgress) weekPager.requestScrollToPage(weekPager.currentPage)
                                                                    activePage = Page.CourseList
                                                                },
                                                                onImport = { activePage = Page.Sources },
                                                                onAdd = ::addCourse,
                                                                onDetail = { detail(it) },
                                                            )
                                                        }
                                                    } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                        CircularProgressIndicator()
                                                    }
                                                    HomeTab.Rules -> {
                                                        HorizontalPager(
                                                            state = rulesPager,
                                                            modifier = Modifier.fillMaxSize().clipToBounds(),
                                                            userScrollEnabled = false,
                                                            beyondViewportPageCount = 1,
                                                        ) { section ->
                                                            when (section) {
                                                                0 -> RulesPage(
                                                                    table = table,
                                                                    entries = courses,
                                                                    rules = rules,
                                                                    changes = changes,
                                                                    study = study,
                                                                    alarmMode = options.classAlarmMode,
                                                                    onAdd = { preset ->
                                                                        rulePreset = preset
                                                                        editingRule = 0
                                                                        ruleOrigin = Page.Root
                                                                        activePage = Page.RulesEdit
                                                                    },
                                                                    onEdit = { rule ->
                                                                        editingRule = rule.id
                                                                        ruleOrigin = Page.Root
                                                                        activePage = Page.RulesEdit
                                                                    },
                                                                    onToggle = { rule, enabled ->
                                                                        scope.launch { repository.dao.setRuleEnabled(rule.tableId, rule.id, enabled) }
                                                                    },
                                                                    onReorder = { ids ->
                                                                        table?.let { current -> scope.launch { repository.reorderRules(current.id, ids) } }
                                                                    },
                                                                    onImport = { activePage = Page.Sources },
                                                                )
                                                                else -> LearningPage(section == 2, study, courses,
                                                                    { openStudy(false, it) },
                                                                    { task -> scope.launch { repository.dao.saveTask(task.copy(completed = !task.completed)) } },
                                                                    { openStudy(true, it) })
                                                            }
                                                        }
                                                    }
                                                    HomeTab.Settings -> HorizontalPager(
                                                        state = settingsPager,
                                                        modifier = Modifier.fillMaxSize().clipToBounds(),
                                                            userScrollEnabled = false,
                                                        beyondViewportPageCount = 1,
                                                    ) { section ->
                                                        SettingsPage(
                                                            section = SettingsSection.entries[section],
                                                            options = options,
                                                            table = table,
                                                            calendarExport = { table?.let { CalendarExport(it, courses, changes, study.exams) } },
                                                            updateChecking = updateChecking,
                                                            onCheckUpdate = { checkUpdate(true) },
                                                            onOptions = onOptions,
                                                            onTablePicker = { picker = "table" },
                                                            onRenameTable = { id, name -> check(repository.dao.renameTable(id, name) == 1) },
                                                            onDeleteTable = { if (!deletingTable) tableToDeleteId = it.id },
                                                            onTermSettings = { activePage = Page.TermSettings },
                                                            onWeekDisplay = { activePage = Page.WeekDisplay },
                                                            onCourseFields = { activePage = Page.CourseFieldPresets },
                                                            onCalendar = { activePage = Page.AutomationCalendar },
                                                            onImport = { activePage = Page.Sources },
                                                            repository = repository,
                                                            onBackupWorking = { backupWorking = it },
                                                            onBackupRestored = { result, restoredOptions ->
                                                                result?.activeId?.let(::activate)
                                                                restoredOptions?.let(onOptions)
                                                                scope.launch { reminders.refresh() }
                                                            },
                                                            onLiveTest = { activePage = Page.LiveTest },
                                                            onIslandPresets = { activePage = Page.IslandPresets },
                                                            onAdvanced = { activePage = Page.Advanced },
                                                            onRuleModel = { activePage = Page.RuleModelSettings },
                                                            onAbout = { activePage = Page.About },
                                                            onReviewSync = { channel, pending ->
                                                                importSession.reviewingSync = true
                                                                importSession.fileSource = null
                                                                source = channel
                                                                importSession.incoming = pending
                                                                activePage = Page.Preview
                                                            },
                                                            onReimport = { table?.source?.let { name ->
                                                                SchoolSource.entries.firstOrNull { it.name == name }?.let(::login)
                                                            } },
                                                        )
                                                    }
                                                }
                                                Page.CourseList -> CourseListPage(table, courses, changes, week, now) { detail(it) }
                                                Page.Detail -> entry?.let { current ->
                                                    CourseDetail(current, table, changes,
                                                        study = study,
                                                        now = now,
                                                        automation = table?.let { active ->
                                                            RuleSnapshot(active, courses, rules, changes, study,
                                                                options.islandPresets.takeIf {
                                                                    options.liveNotificationStyle == LiveNotificationStyle.XiaomiIsland
                                                                }.orEmpty())
                                                        },
                                                        onRule = { rule ->
                                                            editingRule = rule.id
                                                            rulePreset = RulePreset.Custom
                                                            ruleOrigin = Page.Detail
                                                            activePage = Page.RulesEdit
                                                        },
                                                        onWeek = { selectWeek(it); selectTab(HomeTab.Timetable.ordinal); activePage = Page.Root },
                                                        openTask = { openStudy(false, it, current.course.id) },
                                                        openExam = { openStudy(true, it, current.course.id) },
                                                        onColorChange = { color ->
                                                            scope.launch { repository.setCourseColor(current.course.id, color) }
                                                        },
                                                        openChange = { meeting ->
                                                        changingMeeting = meeting.id
                                                        activePage = Page.ScheduleChange
                                                        },
                                                        deleting = deletingCourse,
                                                    ) {
                                                        if (!deletingCourse) {
                                                            deletingCourse = true
                                                            scope.launch {
                                                                try {
                                                                    val ids = repository.removeCourse(current.course)
                                                                    if (activePage == Page.Detail && editingId == current.course.id) back()
                                                                    if (context.advancedBackend() != AdvancedBackend.None) {
                                                                        alarmsToDismiss = ids.flatMap { reminders.obsoleteManagedAlarms(it) }
                                                                    }
                                                                } catch (cancelled: CancellationException) {
                                                                    throw cancelled
                                                                } catch (_: Exception) {
                                                                    android.widget.Toast.makeText(context, R.string.delete_course_failed, android.widget.Toast.LENGTH_SHORT).show()
                                                                } finally {
                                                                    deletingCourse = false
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                                Page.Edit -> if (editingId == 0L || entry != null) key(editingId) {
                                                    CourseEditor(
                                                        entry = entry,
                                                        table = table,
                                                        totalWeeks = table?.totalWeeks ?: DefaultTermWeeks,
                                                        periodCount = table?.periodTimes()?.size ?: njuPeriods.size,
                                                        onAddExam = entry?.let { current ->
                                                            { requestExit { openStudy(true, 0, current.course.id) } }
                                                        },
                                                        onSave = { draft, personal ->
                                                            val id = repository.saveEdit(table, draft, personal)
                                                            activate(id)
                                                            back()
                                                        },
                                                    )
                                                }
                                                Page.Sources -> PageList {
                                                    Group(strings.getString(R.string.nanjing_university)) {
                                                        SchoolSource.entries.forEach { channel ->
                                                            ArrowPreference(title = strings.getString(channel.labelRes), summary = strings.getString(channel.descriptionRes),
                                                                onClick = { login(channel) })
                                                        }
                                                    }
                                                    CourseFilePicker { file, schedule ->
                                                        importSession.reviewingSync = false
                                                        importSession.fileSource = file
                                                        importSession.incoming = schedule
                                                        activePage = Page.Preview
                                                    }
                                                }
                                                Page.Login -> source?.let { channel ->
                                                    key(retry) {
                                                        SchoolLogin(channel, onRead = { importSession.incoming = it; activePage = Page.Preview },
                                                            onSignIn = if (loginOrigin == Page.CampusAccount) {
                                                                { activePage = Page.CampusAccount }
                                                            } else null)
                                                    }
                                                }
                                                Page.Preview -> {
                                                    val sourceKey = importSession.fileSource?.name ?: source?.name
                                                    val sourceLabel = (importSession.fileSource?.labelRes ?: source?.labelRes)?.let(strings::getString)
                                                    val schedule = importSession.incoming
                                                    if (sourceKey != null && sourceLabel != null && schedule != null) {
                                                        ImportPreview(sourceKey, sourceLabel, schedule, repository) { id, allReviewed ->
                                                            if (importSession.reviewingSync && allReviewed) {
                                                                val app = context.applicationContext as ScheduleApplication
                                                                app.background.launch { SchoolSync.clearPending(app, id, schedule) }
                                                            }
                                                            importSession.reviewingSync = false
                                                            activate(id)
                                                            selectTab(HomeTab.Timetable.ordinal, animate = false)
                                                            activePage = Page.Root
                                                        }
                                                    }
                                                }
                                                Page.Task -> {
                                                    val task = study.tasks.firstOrNull { it.id == studyId }
                                                        ?: if (studyId == 0L) StudyTask(tableId = table?.id ?: 0, courseId = linkedCourse, title = "") else null
                                                    if (task != null) key(studyId) {
                                                        StudyTaskEditor(task, courses, table, changes, { repository.saveLearningTask(it); back() },
                                                            { repository.dao.deleteTask(task); back() })
                                                    }
                                                }
                                                Page.ExamEdit -> {
                                                    val linked = courses.firstOrNull { it.course.id == linkedCourse }?.effectiveExamInfo()
                                                    val exam = study.exams.firstOrNull { it.id == studyId }
                                                        ?: if (studyId == 0L) Exam(tableId = table?.id ?: 0, courseId = linkedCourse,
                                                            title = "", date = "", place = linked?.examPlace.orEmpty())
                                                        else null
                                                    if (exam != null) key(studyId, examDraftVersion) {
                                                        ExamEditor(exam, courses, table, changes, study.tasks, {
                                                            requestExit {
                                                                examDraftVersion++
                                                                activePage = Page.Review
                                                            }
                                                        },
                                                            { changed, days -> repository.saveLearningExam(changed, days); back() },
                                                            { repository.dao.deleteExam(exam); back() })
                                                    }
                                                }
                                                Page.Review -> study.exams.firstOrNull { it.id == studyId }?.let { exam ->
                                                    ReviewPage(exam, study.tasks) { drafts -> repository.dao.insertReview(drafts); back() }
                                                }
                                                Page.RulesEdit -> table?.let { current ->
                                                    key(current.id, editingRule) {
                                                        val existing = rules.firstOrNull { it.id == editingRule }
                                                        if (editingRule == 0L || existing != null) RuleEditor(
                                                            current, courses, changes, study, existing, rulePreset,
                                                            options.islandPresets.takeIf { options.liveNotificationStyle == LiveNotificationStyle.XiaomiIsland }.orEmpty(),
                                                            onTemplate = ::openTemplate,
                                                            takeTemplateResult = { takeTemplateResult(Page.RulesEdit) },
                                                            templateResultAvailable = activePage == Page.RulesEdit && templateResult != null,
                                                            onSave = { rule ->
                                                                repository.saveEditedRule(rule)
                                                                if (existing != null && context.advancedBackend() != AdvancedBackend.None) {
                                                                    alarmsToDismiss = reminders.obsoleteManagedAlarms(existing.id)
                                                                }
                                                                back()
                                                            },
                                                            onDelete = { rule ->
                                                                repository.dao.deleteRule(rule)
                                                                if (context.advancedBackend() != AdvancedBackend.None) {
                                                                    alarmsToDismiss = reminders.obsoleteManagedAlarms(rule.id)
                                                                }
                                                                back()
                                                            },
                                                        )
                                                    }
                                                }
                                                Page.AutomationCalendar -> table?.let { current ->
                                                    AutomationCalendarPage(current) { days ->
                                                        repository.saveAutomationDays(current, days)
                                                    }
                                                }
                                                Page.ScheduleChange -> {
                                                    val session = entry?.meetings?.firstOrNull { it.id == changingMeeting }
                                                    if (table != null && session != null) ScheduleChangePage(
                                                        table, session, week, changes,
                                                        onSave = { change -> repository.dao.saveChange(change); back() },
                                                        onReset = { change -> repository.dao.deleteChange(change); back() },
                                                    )
                                                }
                                                Page.Advanced -> AdvancedSettingsPage()
                                                Page.RuleModelSettings -> RuleModelSettingsPage(onSaved = ::back)
                                                Page.CampusAccount -> CampusAccountPage(campusProfile, campusAvatar) {
                                                    login(SchoolSource.MobileApp, Page.CampusAccount)
                                                }
                                                Page.About -> AboutPage(
                                                    openProjectLicense = { openLicense(LicenseText.Project) },
                                                    openThirdParty = { activePage = Page.ThirdParty },
                                                    onScroll = { aboutScroll = it },
                                                )
                                                Page.ThirdParty -> ThirdPartyPage(::openLicense)
                                                Page.License -> LicensePage(licenseText, licenseWebsite)
                                                Page.CourseFieldPresets -> table?.let { current ->
                                                    CourseFieldPresetsPage(current) { fields, eraseId ->
                                                        repository.saveCourseFields(current, fields, eraseId)
                                                    }
                                                }
                                                Page.LiveTest -> LiveTestPage(options.liveNotificationStyle, rules, reminders, options.islandPresets, options.classQuietControl,
                                                    onTemplate = ::openTemplate,
                                                    takeTemplateResult = { takeTemplateResult(Page.LiveTest) },
                                                    templateResultAvailable = activePage == Page.LiveTest && templateResult != null,
                                                )
                                                Page.IslandPresets -> PageList {
                                                    Group(stringResource(R.string.template_phase)) {
                                                        Description(stringResource(R.string.island_preset_appearance_summary))
                                                        LivePhase.entries.forEach { phase ->
                                                            ArrowPreference(
                                                                title = stringResource(R.string.edit_phase_template, strings.getString(phase.labelRes)),
                                                                onClick = { openTemplate(phase, options.islandPresets[phase] ?: LiveText()) },
                                                            )
                                                        }
                                                    }
                                                }
                                                Page.LiveTemplate -> {
                                                    val original = remember(templateInput) {
                                                        templateInput.takeIf(String::isNotBlank)?.let { LiveText.decode(org.json.JSONObject(it)) } ?: LiveText()
                                                    }
                                                    val fields = remember(table, courses, strings) {
                                                        table?.let { summaryFieldChoices(it, courses, strings) }.orEmpty()
                                                    }
                                                    val islandOnly = templateOrigin == Page.IslandPresets
                                                    LiveTemplateEditor(templatePhase, original, fields, islandOnly) {
                                                        if (islandOnly) onOptions(options.copy(islandPresets = options.islandPresets + (templatePhase to it)))
                                                        else templateResult = it.encode().toString()
                                                        back()
                                                    }
                                                }
                                                Page.WeekDisplay -> WeekDisplaySettings(options.weekDisplay) { revised ->
                                                    onOptions(options.copy(weekDisplay = revised))
                                                    back()
                                                }
                                                Page.TermSettings -> table?.let { current ->
                                                    key(current.id) {
                                                        TermSettings(current) { original, revised, periods ->
                                                            repository.updateTerm(original, revised, periods)
                                                            back()
                                                        }
                                                    }
                                                }
                                        }
                                        }
                                    }
                                }

                            }

                        }
                    }
                    }
                    if (page == Page.Root || page == Page.Search) {
                        HorizontalPager(
                            state = pager,
                            beyondViewportPageCount = 1,
                            key = { it },
                            modifier = Modifier.fillMaxSize().clipToBounds()
                                .pagerSwipeOverride(
                                    pager, enabled = page == Page.Root && isActive && !backupWorking,
                                    innerPager = {
                                        when (HomeTab.entries[pager.currentPage]) {
                                            HomeTab.Rules -> rulesPager
                                            HomeTab.Settings -> settingsPager
                                            HomeTab.Timetable -> weekPager.takeIf { table != null }
                                            HomeTab.Today -> null
                                        }
                                    },
                                    onIntercepted = {
                                        navJob?.cancel()
                                        navJob = null
                                        destinationTab = null
                                    },
                                ),
                            userScrollEnabled = false,
                            pageNestedScrollConnection = PagerGestureNestedScrollConnection,
                        ) { tab ->
                            Box(Modifier.fillMaxSize().clipToBounds()) { pageContent(tab) }
                        }
                    } else {
                        pageContent(rootTab)
                    }
                    BackHandler(enabled = isActive && searchExpanded) { activePage = Page.Root }
                    if (editor != null) {
                        val controls = editor.controls
                        BackHandler(enabled = isActive && (controls?.dirty == true || controls?.busy == true)) {
                            requestBack()
                        }
                        if (isActive) UnsavedEditorDialog(editor)
                    }
                    if (isActive && page == Page.Root) {
                        RetainedDialog(tables?.firstOrNull { it.id == tableToDeleteId }) { pending, show, finish ->
                            ConfirmDialog(show, strings.getString(R.string.table_delete_current),
                                strings.getString(R.string.table_delete_warning, pending.displayName(strings)),
                                close = { tableToDeleteId = null }, finish = finish,
                                confirmLabel = strings.getString(R.string.table_delete),
                                confirmRole = GlassDialogButtonRole.Destructive,
                            ) {
                                deletingTable = true
                                scope.launch {
                                    try {
                                        val wasActive = table?.id == pending.id
                                        val ids = repository.removeTimetable(pending.id)
                                        if (wasActive) {
                                            val remaining = repository.dao.allTables()
                                            activate(options.timetableSort.order(remaining, strings).firstOrNull()?.id ?: 0L)
                                        }
                                        if (context.advancedBackend() != AdvancedBackend.None) {
                                            alarmsToDismiss = ids.flatMap { reminders.obsoleteManagedAlarms(it) }
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        android.widget.Toast.makeText(context, R.string.table_change_failed, android.widget.Toast.LENGTH_SHORT).show()
                                    } finally {
                                        deletingTable = false
                                    }
                                }
                            }
                        }
                        RetainedDialog(alarmsToDismiss.takeIf(List<ManagedClockAlarm>::isNotEmpty)) { pending, show, finish ->
                            ConfirmDialog(show = show, title = strings.getString(R.string.advanced_dismiss_alarms),
                                summary = strings.getString(R.string.advanced_dismiss_alarms_summary,
                                    pending.joinToString("\n") { "${formatAutomationTime(it.at)} · ${it.label}" }),
                                close = { alarmsToDismiss = emptyList() }, finish = finish,
                            ) {
                                scope.launch {
                                    val failed = pending.map { context.dismissManagedAlarm(it.label) }.any { !it }
                                    android.widget.Toast.makeText(context, strings.getString(
                                        if (failed) R.string.advanced_dismiss_failed else R.string.advanced_dismiss_requested),
                                        android.widget.Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    if (page == Page.Root || page == Page.Search) {
                        val searchTopPadding: () -> Dp = remember(rail, railState) {
                            {
                                if (rail) (GlassNavigationRailDefaults.CollapsedTop +
                                    GlassNavigationRailDefaults.CollapsedHeight + 4.dp) * (1f - railState.progress)
                                else 0.dp
                            }
                        }
                        val searchHorizontalInsets = Modifier
                            .windowInsetsPadding(horizontalInsets)
                            .layout { measurable, constraints ->
                                val inset = if (rail) ((GlassNavigationRailDefaults.Margin +
                                    GlassNavigationRailDefaults.ExpandedWidth) * railState.progress)
                                    .roundToPx().coerceIn(0, constraints.maxWidth) else 0
                                val child = measurable.measure(constraints.offset(horizontal = -inset))
                                layout(child.width + inset, child.height) { child.placeRelative(inset, 0) }
                            }
                        val searchFocusManager = LocalFocusManager.current
                        val keyboardController = LocalSoftwareKeyboardController.current
                        SearchBackScope(
                            parentOwner = hostBackDispatcherOwner,
                            enabled = isActive && searchExpanded,
                        ) {
                            GlassSearchOverlay(
                                expanded = searchExpanded,
                                onDismissRequest = { activePage = Page.Root },
                                label = strings.getString(R.string.course_search_hint),
                                topInsets = topInsets,
                                searchTopPadding = searchTopPadding,
                                horizontalInsetsModifier = searchHorizontalInsets,
                                blurEnabled = blurActive,
                                searchIcon = ScheduleIcons.Search,
                                closeIcon = ScheduleIcons.Close,
                                scrollOffset = {
                                    if (resultsState.firstVisibleItemIndex > 0) Float.MAX_VALUE
                                    else resultsState.firstVisibleItemScrollOffset.toFloat()
                                },
                            ) { query ->
                                val top = topInsets.asPaddingValues().calculateTopPadding() +
                                    GlassSearchOverlayDefaults.BarHeight + GlassSearchOverlayDefaults.VerticalPadding * 2
                                val bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
                                CourseSearchResults(query, courses, resultsState, searchHorizontalInsets, { top + searchTopPadding() }, bottom) {
                                    searchFocusManager.clearFocus()
                                    keyboardController?.hide()
                                    detail(it, Page.Search)
                                }
                            }
                        }
                    }
                    RetainedDialog(picker.takeIf { isActive }) { mode, show, finish ->
                        when (mode) {
                            "week" -> ChoiceDialog(strings.getString(R.string.choose_week),
                                (1..(table?.totalWeeks ?: DefaultTermWeeks)).map { strings.getString(R.string.week_number, it) },
                                { picker = null }, show, finish) { selectWeek(it + 1) }
                            "table" -> TimetablePicker(tables.orEmpty(), table?.id, options.timetableSort,
                                onSort = { onOptions(options.copy(timetableSort = it)) }, close = { picker = null }, show, finish,
                                pick = { chosen -> activate(chosen); picker = null },
                                create = repository::createTimetable,
                            )
                        }
                    }
                    }
                    }
                    if (rootRoute) {
                        Scaffold(
                            modifier = Modifier.fillMaxSize(),
                            contentWindowInsets = WindowInsets(0),
                            containerColor = Color.Transparent,
                            bottomBar = {
                                if (!rail) Box {
                                    ScrollEdgeBand(barBackdrop, top = false,
                                        modifier = Modifier.matchParentSize().graphicsLayer { alpha = searchAlpha.value },
                                        solidEnd = true,
                                        blurOnly = dockBlurOnly)
                                    ScheduleDock(
                                        liquid = options.liquidDock, items = titles, icons = icons, selectedIndex = dockTab,
                                        backdrop = barBackdrop, blurActive = blurActive, onItemSelected = onItemSelected,
                                        onSearchClick = if (dockTab == HomeTab.Timetable.ordinal && !options.liquidDock) ({
                                            navJob?.cancel()
                                            scope.launch {
                                                pager.scrollToPage(HomeTab.Timetable.ordinal)
                                                activePage = Page.Search
                                            }
                                        }) else null,
                                        modifier = Modifier.graphicsLayer { alpha = searchAlpha.value }
                                            .then(if (searchExpanded) Modifier.clearAndSetSemantics { } else Modifier),
                                    )
                                }
                            },
                        ) { globalPadding ->
                            val dockHeight = globalPadding.calculateBottomPadding()
                            Box(Modifier.fillMaxSize()
                                .then(if (barContentBackdrop != null) Modifier.layerBackdrop(barContentBackdrop) else Modifier)) {
                                entryContent(dockHeight)
                            }
                        }
                    } else {
                        entryContent(0.dp)
                    }
                }
                }
        }
            }
        if (rail) {
            GlassNavigationRail(
                items = navigationItems, selectedIndex = if (subpage) -1 else dockTab,
                onSelect = onItemSelected, backdrop = pageBackdrop, state = railState,
            )
        }
    }
}

/**
 * 搜索浮层的返回事件作用域：课程搜索展开且没有二级页面在栈时启用子分发器，避免搜索内部的返回
 * 回调在二级页面上方抢占 NavDisplay 的预测返回。二级页退场动画期间页面已出栈，返回事件交回
 * 搜索浮层，再次返回直接关闭搜索，而不是落到 Activity 默认返回退出应用。
 *
 * 父分发器使用 Activity 的宿主分发器（[parentOwner]），而不是路由条目的分发器：后者在二级页
 * 退场动画期间处于禁用状态，无法接管返回。
 */
@Composable
private fun SearchBackScope(
    parentOwner: NavigationEventDispatcherOwner?,
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    if (parentOwner == null) {
        content()
        return
    }
    val dispatcher = remember(parentOwner) {
        NavigationEventDispatcher(parent = parentOwner.navigationEventDispatcher).also { it.isEnabled = enabled }
    }
    SideEffect {
        try {
            dispatcher.isEnabled = enabled
        } catch (_: IllegalStateException) {
        }
    }
    DisposableEffect(dispatcher) {
        onDispose {
            try {
                dispatcher.dispose()
            } catch (_: IllegalStateException) {
            }
        }
    }
    val owner = remember(dispatcher) {
        object : NavigationEventDispatcherOwner {
            override val navigationEventDispatcher: NavigationEventDispatcher = dispatcher
        }
    }
    CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner, content = content)
}

private val ScheduleInstantNavTransition = navGraphicsTransition(
    motion = NavMotion(programmatic = NavSettleSpec.Tween(durationMillis = 0, easing = LinearEasing)),
) { }

@Composable
internal fun rememberScheduleTheme(appearance: Appearance, seed: Int?): ThemeController =
    remember(appearance, seed) { ThemeController(appearance.mode, keyColor = seed?.let { Color(it) }) }

internal val LocalScheduleBackdrop = staticCompositionLocalOf<Backdrop?> { null }
internal val LocalSchedulePagePadding = staticCompositionLocalOf { PaddingValues() }

@Composable
private fun HeaderIcon(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) {
    val glass = isRuntimeShaderSupported()
    val tint = if (glass) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onBackground
    val content: @Composable () -> Unit = {
        Icon(icon, label, Modifier.size(if (glass) 28.dp else 24.dp), tint = tint.copy(alpha = if (enabled) 1f else 0.38f))
    }
    if (glass && enabled) GlassIconButton(onClick = action, content = content)
    else IconButton(onClick = action, enabled = enabled,
        minHeight = GlassTopAppBarDefaults.ButtonSize, minWidth = GlassTopAppBarDefaults.ButtonSize, content = content)
}

@Composable
internal fun PageList(modifier: Modifier = Modifier, bottomOverlay: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) {
    val padding = LocalSchedulePagePadding.current
    androidx.compose.foundation.lazy.LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding() + 6.dp,
            bottom = maxOf(padding.calculateBottomPadding(), bottomOverlay) + 6.dp,
        ),
    ) {
        item { Column(content = content) }
    }
}

@Composable
internal fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SmallTitle(text = title)
        Card(Modifier.fillMaxWidth().padding(horizontal = SchedulePageMargin).padding(bottom = SchedulePageMargin),
            colors = backgroundCardColors(), content = content)
    }
}

@Composable
internal fun Description(value: String) {
    Text(value, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MiuixTheme.textStyles.body1)
}

@Composable
internal fun ChoiceDialog(title: String, choices: List<String>, close: () -> Unit, show: Boolean,
    finish: () -> Unit, choose: (Int) -> Unit,
) {
    val strings = LocalResources.current
    var selection by remember { mutableStateOf<Int?>(null) }
    GlassDialog(onDismissRequest = close, show = show, backdrop = LocalScheduleBackdrop.current, title = title,
        onDismissFinished = {
            val index = selection
            selection = null
            finish()
            if (index != null) choose(index)
        },
    ) {
        DialogScrollList(Modifier.heightIn(max = 360.dp), spacing = ControlSpacing) {
            items(choices.size) { index ->
                GlassCard(Modifier.fillMaxWidth()) {
                    ArrowPreference(title = choices[index], enabled = show, onClick = { selection = index; close() })
                }
            }
        }
        DialogAction(strings.getString(R.string.close), close, Modifier.fillMaxWidth().padding(top = 12.dp), enabled = show)
    }
}

@Composable
internal fun ConfirmDialog(show: Boolean, title: String, summary: String, close: () -> Unit,
    finish: () -> Unit = {}, confirmLabel: String? = null, confirmRole: GlassDialogButtonRole = GlassDialogButtonRole.Primary,
    confirm: () -> Unit,
) {
    val strings = LocalResources.current
    var confirmed by remember { mutableStateOf(false) }
    GlassDialog(onDismissRequest = close, show = show, backdrop = LocalScheduleBackdrop.current,
        title = title, summary = summary, onDismissFinished = {
            val accepted = confirmed
            confirmed = false
            finish()
            if (accepted) confirm()
        }) {
        DialogActions {
            DialogAction(strings.getString(R.string.cancel), close, Modifier.weight(1f), enabled = show)
            DialogAction(confirmLabel ?: strings.getString(R.string.confirm), { confirmed = true; close() },
                Modifier.weight(1f), confirmRole, enabled = show)
        }
    }
}

internal fun Timetable.baseName(strings: android.content.res.Resources): String = customName.ifBlank {
    if (source.isBlank() && term == DefaultManualTimetableName) strings.getString(R.string.my_timetable) else term
}

internal fun Timetable.displayName(strings: android.content.res.Resources): String {
    val label = SchoolSource.entries.firstOrNull { it.name == source }?.labelRes
        ?: CourseFileSource.entries.firstOrNull { it.name == source }?.labelRes
    val name = baseName(strings)
    return if (label == null) name else "$name · ${strings.getString(label)}"
}
