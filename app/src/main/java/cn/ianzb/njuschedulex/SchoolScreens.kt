// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.ui.platform.LocalResources
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.Alignment
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONTokener
import kotlin.coroutines.resume
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glass
import top.yukonga.miuix.kmp.glass.glassShadow
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.theme.MiuixTheme

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SchoolLogin(source: SchoolSource, onRead: (IncomingSchedule) -> Unit, onSignIn: (() -> Unit)? = null) {
    val strings = LocalResources.current
    val context = LocalContext.current
    val script = remember { context.assets.open("school/extract.js").bufferedReader().use { it.readText() } }
    var web by remember { mutableStateOf<WebView?>(null) }
    var webScrollOffset by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(!source.supportsNativeSync) }
    var attemptedAfterLogin by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val reader = when (source) {
        SchoolSource.MobileApp -> ""
        SchoolSource.UndergraduateOffice -> "undergraduateOffice"
        SchoolSource.UndergraduateSelection -> "undergraduateSelection"
        SchoolSource.GraduateOffice -> "graduateOffice"
        SchoolSource.GraduateSelection -> "graduateSelection"
    }

    fun updateLocation(view: WebView, url: String?) {
        loaded = view.url == url && source.canConnect(url)
    }

    fun read() {
        val view = web
        if (busy || (!source.supportsNativeSync && (!loaded || !source.canRead(view?.url)))) return
        busy = true
        failure = ""
        scope.launch {
            try {
                if (onSignIn != null && source == SchoolSource.MobileApp) {
                    NativeScheduleClient.validateMobileSession(context, signedInOnSchoolPage = showLogin && loaded)
                    onSignIn()
                    return@launch
                }
                if (source.supportsNativeSync) {
                    onRead(NativeScheduleClient.fetch(source, context, signedInOnSchoolPage = showLogin && loaded))
                    return@launch
                }
                checkNotNull(view)
                if (source == SchoolSource.UndergraduateSelection) {
                    view.evaluate("""
                        (() => {
                            document.querySelector('.yxkc-window-btn')?.click();
                            return true;
                        })()
                    """.trimIndent())
                    delay(450)
                    if (!source.canRead(view.url)) throw SchoolReadFailure(R.string.school_page_left, "Left timetable page")
                    view.evaluate("document.querySelector('.jqx-tabs-titleContentWrapper')?.click(); true")
                    delay(650)
                }
                if (!source.canRead(view.url)) throw SchoolReadFailure(R.string.school_page_left, "Left timetable page")
                view.evaluate("$script\nwindow.__njuscheduleRead('$reader'); true")
                val payload = withTimeoutOrNull(25_000L) {
                    var ready: String? = null
                    while (ready == null) {
                        delay(350)
                        if (!source.canRead(view.url)) throw SchoolReadFailure(R.string.school_open_page_again, "Timetable page is no longer open")
                        val value = view.evaluate("window.__njuscheduleResult")
                        if (value == "null" || value == "undefined") continue
                        val decoded = JSONTokener(value).nextValue()
                        if (decoded is String && decoded.contains("\"waiting\":true")) {
                            view.evaluate("window.__njuscheduleRead('$reader'); true")
                        } else {
                            ready = value
                        }
                    }
                    ready
                } ?: throw SchoolReadFailure(R.string.school_table_not_visible, "Course table not visible")
                val result = SchoolImport.decode(payload)
                onRead(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SchoolSessionExpired) {
                if (showLogin) failure = strings.getString(R.string.school_session_expired)
                showLogin = true
            } catch (_: SchoolScheduleUnavailable) {
                failure = strings.getString(R.string.school_data_unavailable)
            } catch (problem: SchoolReadFailure) {
                failure = problem.display(strings)
            } catch (problem: java.net.SocketTimeoutException) {
                failure = strings.getString(R.string.school_connection_timeout)
            } catch (_: Exception) {
                failure = strings.getString(R.string.school_read_failed)
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(source, showLogin, loaded) {
        if (!source.supportsNativeSync) return@LaunchedEffect
        if (!showLogin || loaded && !attemptedAfterLogin) {
            if (showLogin) attemptedAfterLogin = true
            read()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Description(when {
            busy -> strings.getString(R.string.school_sync_running)
            !showLogin || loaded && source.supportsNativeSync -> strings.getString(R.string.school_read_after_login)
            loaded -> strings.getString(R.string.school_ready_to_read)
            source.supportsNativeSync -> strings.getString(R.string.school_nju_signin)
            else -> strings.getString(R.string.school_web_signin)
        })
        if (failure.isNotBlank()) {
            Box(Modifier.padding(horizontal = 16.dp)) { FieldError(failure) }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(if (source.supportsNativeSync) strings.getString(R.string.open_signin) else strings.getString(R.string.reopen), onClick = {
                failure = ""
                loaded = false
                attemptedAfterLogin = false
                showLogin = true
                web?.loadUrl(source.entry)
            }, enabled = !busy)
            TextButton(strings.getString(if (onSignIn == null) R.string.read_timetable else R.string.campus_check_session),
                ::read, Modifier.weight(1f), enabled = (loaded || !showLogin) && !busy,
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
        if (showLogin) ScrollEdgeViewport(Modifier.fillMaxWidth().weight(1f),
            scrollOffset = { webScrollOffset.toFloat() }, captureContent = false) { capture ->
            AndroidView(
                modifier = capture.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setOnScrollChangeListener { _, _, y, _, _ -> webScrollOffset = y }
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                val allowed = source.allows(request.url.toString())
                                if (!allowed) failure = strings.getString(R.string.school_untrusted_signin)
                                return !allowed
                            }

                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                loaded = false
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                if (view.url == url) updateLocation(view, url)
                            }

                            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                if (source.canConnect(url) && (source.supportsNativeSync || view.progress == 100)) updateLocation(view, url)
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) {
                                    loaded = false
                                    failure = strings.getString(R.string.school_load_failed)
                                }
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                if (request.isForMainFrame) failure = strings.getString(R.string.school_service_unavailable)
                            }
                        }
                        web = this
                        loadUrl(source.entry)
                    }
                },
                onRelease = { view ->
                    view.stopLoading()
                    view.webViewClient = WebViewClient()
                    view.setOnScrollChangeListener(null)
                    view.destroy()
                    web = null
                    webScrollOffset = 0
            },
            )
        }
    }
}

private suspend fun WebView.evaluate(script: String): String = suspendCancellableCoroutine { waiting ->
    evaluateJavascript(script) { result -> if (waiting.isActive) waiting.resume(result ?: "null") }
}

@Composable
internal fun ImportPreview(
    sourceKey: String, sourceLabel: String, imported: IncomingSchedule, repository: ScheduleRepository,
    onComplete: (Long, Boolean) -> Unit,
) {
    val strings = LocalResources.current
    val isCalendar = sourceKey == CourseFileSource.Ics.name
    var term by rememberSaveable { mutableStateOf(imported.term) }
    var monday by rememberSaveable { mutableStateOf(imported.firstMonday.orEmpty()) }
    var chosenMonday by rememberSaveable { mutableStateOf(false) }
    val importedWeeks = imported.courses.flatMap(PlannedCourse::meetings).lastScheduledWeek()
    var totalWeeks by rememberSaveable { mutableIntStateOf(maxOf(imported.totalWeeks ?: DefaultTermWeeks, importedWeeks)) }
    var chosenWeeks by rememberSaveable { mutableStateOf(false) }
    var reviewedTerm by remember { mutableStateOf<String?>(null) }
    var existing by remember { mutableStateOf<Timetable?>(null) }
    var beforeSync by remember { mutableStateOf<RuleSnapshot?>(null) }
    var changes by remember { mutableStateOf<List<ImportChange>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var decisions by remember { mutableStateOf<Map<Int, Set<CourseSyncField>>>(emptyMap()) }
    var inspecting by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val padding = LocalSchedulePagePadding.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val surface = MiuixTheme.colorScheme.surface
    val actionBackdrop = rememberScrollEdgeBackdrop(surface)
    var actionHeight by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    suspend fun review() {
        if (term.isBlank()) {
            error = strings.getString(R.string.enter_import_term)
            return
        }
        val normalized = term.trim()
        val (table, review) = repository.preview(sourceKey, normalized, imported.courses)
        if (isCalendar && table != null && (table.firstMonday != imported.firstMonday ||
                imported.periods?.let { it != table.periodTimes() } == true)) {
            error = strings.getString(R.string.calendar_import_existing)
            return
        }
        existing = table
        beforeSync = table?.let { repository.reminderSnapshot(it.id) }
        changes = review
        decisions = emptyMap()
        inspecting = null
        selected = review.indices.filter { review[it].type in setOf(Change.New, Change.Changed) }.toSet()
        reviewedTerm = normalized
        if (!chosenMonday) monday = imported.firstMonday ?: table?.firstMonday.orEmpty()
        if (!chosenWeeks) totalWeeks = maxOf(table?.totalWeeks ?: (imported.totalWeeks ?: DefaultTermWeeks), imported.totalWeeks ?: 1, importedWeeks)
    }

    LaunchedEffect(Unit) {
        if (term.isNotBlank()) {
            try {
                review()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = strings.getString(R.string.import_preview_failed)
            }
        }
    }
    val reviewed = reviewedTerm == term.trim()
    val missing = changes.count { it.type == Change.Missing }
    val added = changes.count { it.type == Change.New }
    val changed = changes.count { it.type == Change.Changed }
    val unchanged = changes.count { it.type == Change.Same }
    val app = LocalContext.current.applicationContext as ScheduleApplication
    val submitted = app.reminders.submittedAlarmTimes.collectAsStateWithLifecycle().value
    val skipped = app.reminders.skippedRuns.collectAsStateWithLifecycle().value
    val proposedMonday = parseMonday(monday)
    val impact by produceState<SyncImpact?>(null, beforeSync, proposedMonday, totalWeeks, changes, selected, decisions, skipped) {
        value = null
        val original = beforeSync ?: return@produceState
        val day = proposedMonday ?: return@produceState
        val target = original.timetable.copy(firstMonday = day.toString(), totalWeeks = maxOf(totalWeeks, original.timetable.totalWeeks),
            firstDayOffset = original.timetable.firstDayOffset.takeIf { day.toString() == original.timetable.firstMonday } ?: 0,
            periods = imported.periods?.joinToString("\n") ?: original.timetable.periods)
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            syncImpact(original.copy(skippedRuns = skipped), target, changes, selected, decisions,
                java.time.Instant.now(), java.time.ZoneId.systemDefault(), strings)
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize()
                .then(if (actionBackdrop != null) Modifier.layerBackdrop(actionBackdrop) else Modifier)
                .background(surface),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 8.dp,
                bottom = maxOf(padding.calculateBottomPadding() + 72.dp, with(density) { actionHeight.toDp() }) + 8.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Group(sourceLabel) {
                    FormFields {
                        Input(strings.getString(R.string.term), term) { term = it; reviewedTerm = null; error = "" }
                    }
                    NumberPreference(strings.getString(R.string.term_week_count), totalWeeks, maxOf(importedWeeks, existing?.totalWeeks ?: 1)..teachingWeeks.last,
                        enabled = !busy, label = { strings.getQuantityString(R.plurals.week_count, it, it) }) {
                        totalWeeks = it
                        chosenWeeks = true
                    }
                    if (isCalendar) Description(strings.getString(R.string.calendar_import_time_summary))
                    else FirstWeekPreferences(parseMonday(monday), enabled = !busy, totalWeeks = totalWeeks) { date ->
                        monday = date.toString()
                        chosenMonday = true
                        error = ""
                        focusManager.clearFocus()
                    }
                    Description(strings.getString(R.string.import_preview_counts, imported.courses.size, imported.courses.sumOf { it.meetings.size }))
                }
            }
            if (imported.warnings > 0) item {
                Group(strings.getString(R.string.import_read_warnings)) {
                    Description(strings.getString(if (isCalendar) R.string.calendar_import_warning else R.string.import_review_records,
                        imported.warnings))
                }
            }
            if (reviewed) {
                item { Description(strings.getString(R.string.import_change_counts, added, changed, missing, unchanged)) }
                if (beforeSync != null && proposedMonday != null) item {
                    Group(strings.getString(R.string.sync_impact_title)) {
                        val preview = impact
                        if (preview == null) Description(strings.getString(R.string.processing))
                        else {
                            Description(strings.getString(R.string.sync_impact_counts,
                                preview.conflicts.size, preview.removedRuns.size, preview.addedRuns.size))
                            preview.conflicts.take(5).forEach { (a, b) ->
                                Description("${a.date} · ${a.lesson.slot.entry.course.name} / ${b.lesson.slot.entry.course.name}")
                            }
                            preview.removedRuns.take(3).forEach {
                                Description("− ${eventSummary(it)} · ${it.rule.title(strings)}")
                            }
                            preview.addedRuns.take(3).forEach {
                                Description("+ ${eventSummary(it)} · ${it.rule.title(strings)}")
                            }
                            val systemAlarms = preview.removedRuns.filter {
                                it.rule.action == RuleKind.Alarm && it.trigger.toEpochMilli() in submitted
                            }.distinctBy { it.trigger }
                            if (systemAlarms.isNotEmpty()) Description(strings.getString(R.string.sync_impact_submitted,
                                systemAlarms.size))
                        }
                    }
                }
                if (changes.any { row -> row.fieldChanges.any(CourseSyncChange::conflict) }) {
                    item { Description(strings.getString(R.string.import_conflict_help)) }
                }
                itemsIndexed(changes) { index, item ->
                    val name = item.incoming?.course?.name ?: item.local?.course?.name.orEmpty()
                    val status = when (item.type) {
                        Change.New -> strings.getString(R.string.change_new)
                        Change.Changed -> strings.getString(R.string.updated)
                        Change.Same -> strings.getString(R.string.unchanged)
                        Change.Missing -> strings.getString(R.string.school_course_removed)
                    }
                    val incomingSlots = item.incoming?.meetings.orEmpty()
                    val meetingText = incomingSlots.joinToString("\n") { meeting ->
                        if (meeting.day == 0) strings.getString(R.string.unscheduled)
                        else listOf(strings.weekday(meeting.day), strings.periodLabel(meeting), meeting.place,
                            formatWeekRanges(meeting.weeks).takeIf(String::isNotBlank)
                                ?.let { strings.getString(R.string.labeled_weeks, it) }.orEmpty())
                            .filter(String::isNotBlank).joinToString(" · ")
                    }
                    if (item.type == Change.Same) {
                        Box(Modifier.padding(horizontal = 12.dp)) { Description("$name · $status") }
                    } else Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = backgroundCardColors()) {
                        CheckboxPreference(
                            checked = index in selected,
                            onCheckedChange = { checked ->
                                selected = if (checked) selected + index else selected - index
                            },
                            title = name,
                            summary = listOf(status, meetingText).filter(String::isNotBlank).joinToString("\n"),
                            enabled = !busy,
                        )
                        if (item.fieldChanges.isNotEmpty()) {
                            val conflicts = item.fieldChanges.count(CourseSyncChange::conflict)
                            ArrowPreference(title = if (item.type == Change.New) strings.getString(R.string.view_course_fields) else strings.getString(R.string.review_changes),
                                summary = if (conflicts > 0) strings.getString(R.string.conflicts_to_review, conflicts)
                                    else item.fieldChanges.joinToString(strings.listSeparator()) { strings.getString(it.field.labelRes) },
                                enabled = !busy, onClick = { inspecting = index })
                        }
                    }
                }
            }
        }
        ImportPreviewActions(
            backdrop = actionBackdrop,
            bottomPadding = padding.calculateBottomPadding(),
            label = if (busy) strings.getString(R.string.saving_dots) else if (reviewed) strings.getString(R.string.confirm_import) else strings.getString(R.string.generate_preview),
            error = error,
            busy = busy,
            modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { actionHeight = it.height },
            onAction = {
                focusManager.clearFocus()
                error = ""
                if (reviewed && parseMonday(monday) == null) {
                    error = strings.getString(R.string.import_select_first_week)
                } else if (reviewed && selected.isEmpty() && unchanged == 0) {
                    error = strings.getString(R.string.select_one_course)
                } else {
                    busy = true
                    scope.launch {
                        try {
                            if (!reviewed) {
                                review()
                            } else {
                                val date = requireNotNull(parseMonday(monday))
                                val periodText = imported.periods?.joinToString("\n")
                                val target = existing?.let {
                                    it.copy(source = sourceKey, term = term.trim(), firstMonday = date.toString(),
                                        totalWeeks = totalWeeks, periods = periodText ?: it.periods)
                                }
                                    ?: Timetable(source = sourceKey, term = term.trim(), firstMonday = date.toString(),
                                        totalWeeks = totalWeeks, periods = periodText ?: njuPeriodText)
                                val id = repository.applyImport(target, changes, selected, decisions)
                                val allReviewed = changes.indices.all { index ->
                                    changes[index].type !in setOf(Change.Changed, Change.New) || index in selected
                                }
                                onComplete(id, allReviewed)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            reviewedTerm = null
                            error = strings.getString(R.string.import_failed)
                        } finally {
                            busy = false
                        }
                    }
                }
            },
        )
    }
    RetainedDialog(inspecting?.let { index -> changes.getOrNull(index)?.let { index to it } }) { (index, item), show, finish ->
        ImportFieldReview(item, decisions[index].orEmpty(), show, finish,
            choose = { decisions = decisions + (index to it) }, close = { inspecting = null })
    }
}


@Composable
private fun ImportFieldReview(
    item: ImportChange, overwrite: Set<CourseSyncField>, show: Boolean, finish: () -> Unit, choose: (Set<CourseSyncField>) -> Unit,
    close: () -> Unit,
) {
    val strings = LocalResources.current
    GlassDialog(
        show = show, onDismissFinished = finish, title = item.incoming?.course?.name ?: strings.getString(R.string.review_changes),
        backdrop = LocalScheduleBackdrop.current, onDismissRequest = close,
    ) {
        DialogScrollList(Modifier.heightIn(max = 260.dp), spacing = ControlSpacing) {
            itemsIndexed(item.fieldChanges) { _, change ->
                GlassCard(Modifier.fillMaxWidth()) {
                    FormFields {
                        Text(strings.getString(change.field.labelRes), style = MiuixTheme.textStyles.body1)
                        if (item.type == Change.New) Text(change.school, style = MiuixTheme.textStyles.body2)
                        else {
                            change.previous?.let {
                                Text(strings.getString(R.string.previous_school_value, change.field.displayValue(it, strings).ifBlank { strings.getString(R.string.none) }), style = MiuixTheme.textStyles.body2)
                            }
                            Text(strings.getString(R.string.new_school_value, change.field.displayValue(change.school, strings).ifBlank { strings.getString(R.string.none) }), style = MiuixTheme.textStyles.body2)
                            Text(strings.getString(R.string.local_value, change.field.displayValue(change.local, strings).ifBlank { strings.getString(R.string.none) }), style = MiuixTheme.textStyles.body2)
                            if (change.conflict) CheckboxPreference(title = strings.getString(R.string.use_school_value),
                                checked = change.field in overwrite, onCheckedChange = {
                                    choose(if (it) overwrite + change.field else overwrite - change.field)
                                })
                        }
                    }
                }
            }
        }
        DialogAction(strings.getString(R.string.done), close, Modifier.fillMaxWidth().padding(top = 8.dp), GlassDialogButtonRole.Primary)
    }
}

@Composable
private fun ImportPreviewActions(
    backdrop: Backdrop?,
    bottomPadding: Dp,
    label: String,
    error: String,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onAction: () -> Unit,
) {
    val surface = MiuixTheme.colorScheme.surface
    val material = GlassNavigationBarDefaults.material()
    val stroke = GlassTopAppBarDefaults.buttonStroke()
    val shape = remember { GlassShape(28.dp) }
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        ScrollEdgeBand(backdrop, top = false, modifier = Modifier.matchParentSize(), color = surface, solidEnd = true)
        Column(
            Modifier.padding(horizontal = 12.dp)
                .padding(bottom = maxOf(12.dp, bottomPadding), top = 8.dp)
                .widthIn(max = 360.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (error.isNotBlank()) {
                Card(Modifier.fillMaxWidth().padding(bottom = 8.dp), colors = backgroundCardColors()) {
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { FieldError(error) }
                }
            }
            val pill = if (backdrop != null) {
                Modifier.glassShadow(shape, GlassShadows.Float)
                    .glass(backdrop, shape, material = material, stroke = stroke, shading = false)
            } else {
                Modifier.background(MiuixTheme.colorScheme.surfaceContainer, shape)
            }
            Box(Modifier.fillMaxWidth().then(pill).padding(4.dp)) {
                GlassDialogButton(
                    onClick = onAction, enabled = !busy, role = GlassDialogButtonRole.Primary,
                    cornerRadius = 24.dp, minHeight = 48.dp, modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(label, style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}
