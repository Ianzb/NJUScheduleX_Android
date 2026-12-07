// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalDateTime
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun TimetablePage(
    table: Timetable?, entries: List<CourseEntry>, changes: List<ScheduleChange>,
    weekPager: PagerState, fontScale: Float, now: LocalDateTime, display: WeekDisplay,
    onWeek: (Int) -> Unit, onWeekPicker: () -> Unit, onCourseList: () -> Unit,
    onImport: () -> Unit, onAdd: () -> Unit, onDetail: (Long) -> Unit,
) {
    val strings = LocalResources.current
    if (table == null) {
        PageList {
            Group(strings.getString(R.string.no_timetable)) {
                ArrowPreference(title = strings.getString(R.string.import_nju_timetable), onClick = onImport)
                ArrowPreference(title = strings.getString(R.string.add_course_manually), onClick = onAdd)
            }
        }
        return
    }
    val week = weekPager.currentPage + 1
    val targetWeek = weekPager.targetPage + 1
    val currentSlots = remember(entries, table, changes, week) {
        visibleSlots(table, entries, changes, week).filter { it.meeting.day != 0 }
    }
    val imageBackdrop = LocalBackgroundImageBackdrop.current
    val textured = imageBackdrop != null && currentSlots.isNotEmpty() && fontScale < 1.5f
    val dockPadding = LocalSchedulePagePadding.current.calculateBottomPadding()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WeekToolbarIcon(ScheduleIcons.ChevronBackward, strings.getString(R.string.previous_week), enabled = targetWeek > 1) { onWeek(targetWeek - 1) }
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(WeekHeaderShape)
                    .weekHeaderSurface(imageBackdrop.takeIf { textured }, translucent = true)
                    .clickable(role = Role.Button, onClick = onWeekPicker)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(strings.getString(R.string.week_number, week),
                    style = MiuixTheme.textStyles.body1.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold))
            }
            WeekToolbarIcon(ScheduleIcons.ChevronForward, strings.getString(R.string.next_week), enabled = targetWeek < table.totalWeeks) { onWeek(targetWeek + 1) }
            WeekToolbarIcon(ScheduleIcons.ListView, strings.getString(R.string.course_list), action = onCourseList)
        }
        val periods = remember(table.periods) { table.periodTimes() }
        HorizontalPager(
            state = weekPager,
            modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
            beyondViewportPageCount = 1,
            userScrollEnabled = false,
        ) { page ->
            val pageWeek = page + 1
            val monday = weekMonday(table, pageWeek)
            val slots = if (pageWeek == week) currentSlots else remember(entries, table, changes, pageWeek) {
                visibleSlots(table, entries, changes, pageWeek).filter { it.meeting.day != 0 }
            }
            val active = remember(slots, monday, periods, now) { activeWeekSlots(slots, monday, periods, now) }
            Box(Modifier.fillMaxSize()) {
                if (fontScale >= 1.5f) {
                    val state = rememberLazyListState()
                    ScrollEdgeViewport(Modifier.fillMaxSize(), scrollOffset = {
                        if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat()
                    }, blurOnly = slots.isNotEmpty() && LocalBackgroundImageBackdrop.current != null) { capture ->
                        SlotList(slots, emptyList(), monday, active, onDetail,
                            contentPadding = PaddingValues(bottom = dockPadding + 12.dp), modifier = capture, state = state)
                    }
                } else {
                    WeekGrid(slots, periods, monday, now.toLocalDate(), active, display, dockPadding,
                        textureEnabled = page == weekPager.currentPage || page == weekPager.targetPage, open = onDetail)
                }
            }
        }
    }
}

@Composable
private fun WeekToolbarIcon(icon: ImageVector, label: String, enabled: Boolean = true, action: () -> Unit) {
    IconButton(onClick = action, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(icon, label, Modifier.size(24.dp),
            tint = MiuixTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f))
    }
}

@Composable
internal fun CourseListPage(
    table: Timetable?, entries: List<CourseEntry>, changes: List<ScheduleChange>,
    week: Int, now: LocalDateTime, open: (Long) -> Unit,
) {
    val strings = LocalResources.current
    if (table == null) {
        PageList { Description(strings.getString(R.string.no_timetable)) }
        return
    }
    val monday = remember(table, week) { weekMonday(table, week) }
    val slots = remember(table, entries, changes, week) { visibleSlots(table, entries, changes, week) }
    val unscheduled = remember(entries) { entries.filter { it.meetings.isEmpty() } }
    val periods = remember(table.periods) { table.periodTimes() }
    val active = remember(slots, monday, periods, now) { activeWeekSlots(slots, monday, periods, now) }
    val otherCourses = remember(entries, slots) {
        val listedIds = slots.mapTo(mutableSetOf()) { it.entry.course.id }
        entries.filter { it.meetings.isNotEmpty() && it.course.id !in listedIds }
    }
    val insets = LocalSchedulePagePadding.current
    SlotList(slots, unscheduled, monday, active, open,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = insets.calculateTopPadding() + 8.dp,
            bottom = insets.calculateBottomPadding() + 12.dp), week = week, otherCourses = otherCourses)
}

@Composable
private fun SlotList(
    slots: List<CourseSlot>, unscheduled: List<CourseEntry>, monday: LocalDate, active: Set<CourseSlot>, open: (Long) -> Unit,
    contentPadding: PaddingValues = PaddingValues(bottom = 12.dp), week: Int? = null,
    modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(),
    otherCourses: List<CourseEntry> = emptyList(),
) {
    val strings = LocalResources.current
    LazyColumn(modifier = modifier.fillMaxSize(), state = state, contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (week != null) item { SmallTitle(strings.getString(R.string.week_number, week)) }
        if (slots.isEmpty() && unscheduled.isEmpty()) item { Description(strings.getString(R.string.no_classes_this_week)) }
        for (day in 1..7) {
            val daily = slots.filter { it.meeting.day == day }
            if (daily.isNotEmpty()) item {
                val date = monday.plusDays(day - 1L)
                SlotListGroup("${strings.weekday(day)} · ${displayDate(date)}") {
                    daily.forEach { slot -> SlotRow(slot, open, slot in active) }
                }
            }
        }
        val free = slots.filter { it.meeting.day == 0 }
        if (free.isNotEmpty() || unscheduled.isNotEmpty()) item {
            SlotListGroup(strings.getString(R.string.unscheduled)) {
                free.forEach { SlotRow(it, open) }
                unscheduled.forEach { entry ->
                    ArrowPreference(title = entry.course.name, startAction = { CourseColorDot(entry.courseAccent()) }, onClick = { open(entry.course.id) })
                }
            }
        }
        if (otherCourses.isNotEmpty()) item {
            SlotListGroup(strings.getString(R.string.courses_outside_week)) {
                otherCourses.forEach { entry ->
                    ArrowPreference(title = entry.course.name, summary = entry.course.teacher.takeIf(String::isNotBlank),
                        startAction = { CourseColorDot(entry.courseAccent()) }, onClick = { open(entry.course.id) })
                }
            }
        }
    }
}

@Composable
private fun SlotListGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    SmallTitle(title)
    Card(Modifier.fillMaxWidth(), colors = backgroundCardColors(), content = content)
}

@Composable
private fun SlotRow(slot: CourseSlot, open: (Long) -> Unit, active: Boolean = false) {
    val strings = LocalResources.current
    ArrowPreference(
        title = slot.entry.course.name,
        startAction = { CourseColorDot(if (active) MiuixTheme.colorScheme.primary else slot.entry.courseAccent()) },
        summary = listOfNotNull(stringResource(R.string.week_course_in_progress).takeIf { active },
            strings.periodLabel(slot.meeting), slot.meeting.place.takeIf(String::isNotBlank)).joinToString(" · "),
        onClick = { open(slot.entry.course.id) },
    )
}

private fun overlappingGroups(items: List<CourseSlot>): List<List<CourseSlot>> {
    val groups = mutableListOf<MutableList<CourseSlot>>()
    for (slot in items) {
        val last = groups.lastOrNull()
        if (last != null && slot.meeting.start <= last.maxOf { it.meeting.end }) last.add(slot)
        else groups.add(mutableListOf(slot))
    }
    return groups
}

@Composable
private fun WeekGrid(
    slots: List<CourseSlot>, periods: List<String>, monday: LocalDate, today: LocalDate,
    active: Set<CourseSlot>, display: WeekDisplay, dockPadding: Dp,
    textureEnabled: Boolean,
    open: (Long) -> Unit,
) {
    val strings = LocalResources.current
    val colors = MiuixTheme.colorScheme
    val labelWidth = maxOf(44.dp, (display.fontSize * 3.5f).dp)
    val rowHeight = display.gridRowHeight
    val labelStyle = MiuixTheme.textStyles.footnote1.copy(fontSize = display.fontSize.sp)
    val headerHeight = maxOf(36.dp, (display.fontSize * 2.7f).dp)
    val count = maxOf(periods.size, slots.maxOfOrNull { it.meeting.end } ?: 0)
    var group by remember { mutableStateOf<List<CourseSlot>>(emptyList()) }
    val gap = 4.dp
    val shape = WeekHeaderShape
    val imageBackdrop = LocalBackgroundImageBackdrop.current
    val textured = imageBackdrop != null && slots.isNotEmpty()
    val cellBackdrop = imageBackdrop.takeIf { textured && textureEnabled }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(labelWidth).height(headerHeight)
                .weekTexture(cellBackdrop, shape, 12f)
                .then(if (textured) Modifier.background(
                    colors.surfaceContainer.copy(alpha = LocalBackgroundPanelAlpha.current * 0.54f), shape,
                ) else Modifier), contentAlignment = Alignment.Center) {
                Text(strings.getString(R.string.periods), style = labelStyle)
            }
            (1..7).forEachIndexed { index, day ->
                val date = monday.plusDays(index.toLong())
                val highlight = date == today
                Column(
                    Modifier.weight(1f).height(headerHeight).weekHeaderSurface(cellBackdrop, textured, highlight),
                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val foreground = if (highlight) colors.onPrimaryContainer else colors.onSurface
                    Text(strings.weekday(day, java.time.format.TextStyle.SHORT), color = foreground, style = labelStyle, maxLines = 1)
                    Text("${date.monthValue}/${date.dayOfMonth}", color = foreground,
                        style = labelStyle)
                }
            }
        }
        val scroll = rememberScrollState()
        val rowPixels = with(LocalDensity.current) { rowHeight.toPx() }
        val visibleRows by remember(scroll, rowPixels) {
            derivedStateOf { (scroll.value / rowPixels).toInt()..((scroll.value + scroll.viewportSize) / rowPixels).toInt() + 2 }
        }
        ScrollEdgeViewport(Modifier.fillMaxWidth().weight(1f).weekTexture(cellBackdrop, shape, 16f),
            scrollOffset = { scroll.value.toFloat() }, blurOnly = textured) { capture ->
            Row(capture.fillMaxWidth().verticalScroll(scroll).padding(bottom = dockPadding + 12.dp),
                horizontalArrangement = Arrangement.spacedBy(gap)) {
                Column(Modifier.width(labelWidth)) {
                    for (period in 1..count) {
                        Column(
                            Modifier.height(rowHeight).fillMaxWidth().padding(vertical = WeekCellVerticalInset)
                                .weekHeaderSurface(cellBackdrop.takeIf { period - 1 in visibleRows }, translucent = true),
                            Arrangement.Center, Alignment.CenterHorizontally,
                        ) {
                            Text(period.toString(), style = labelStyle)
                            periods.getOrNull(period - 1)?.let { time ->
                                Text(time.substringBefore('-'), style = labelStyle, maxLines = 1)
                                if (display.showPeriodEnd) Text(time.substringAfter('-'), style = labelStyle, maxLines = 1)
                            }
                        }
                    }
                }
                for (day in 1..7) {
                    Box(Modifier.weight(1f).height(rowHeight * count).clip(shape)) {
                        Column(Modifier.fillMaxSize()) {
                            repeat(count) {
                                Box(Modifier.fillMaxWidth().height(rowHeight)
                                    .border(0.5.dp, colors.outline.copy(alpha = 0.35f)))
                            }
                        }
                        overlappingGroups(slots.filter { it.meeting.day == day }.sortedBy { it.meeting.start }).forEach { events ->
                            val ongoing = events.firstOrNull { it in active }
                            val slot = ongoing ?: events.first()
                            val first = events.first().meeting.start
                            val last = events.maxOf { it.meeting.end }
                            val height = rowHeight * (last - first + 1)
                            val label = if (events.size == 1 || ongoing != null) slot.entry.course.name
                                else strings.getString(R.string.course_count, events.size)
                            val details = when {
                                events.size == 1 -> display.cardDetails(slot.withPeriodTimes(periods), strings)
                                ongoing != null -> listOf(stringResource(R.string.week_other_courses, events.size - 1))
                                else -> listOf(slot.entry.course.name)
                            }
                            val accent = if (events.size == 1 || ongoing != null) slot.entry.courseAccent() else colors.primary
                            WeekCourseTile(
                                label, details, accent, ongoing != null, display,
                                Modifier.offset(y = rowHeight * (first - 1)).fillMaxWidth().height(height),
                                backdrop = cellBackdrop.takeIf { first - 1 <= visibleRows.last && last >= visibleRows.first },
                            ) {
                                if (events.size == 1) open(slot.entry.course.id) else group = events
                            }
                        }
                    }
                }
            }
        }
    }
    RetainedDialog(group.takeIf(List<CourseSlot>::isNotEmpty)) { slots, show, finish ->
        ChoiceDialog(strings.getString(R.string.class_sessions), slots.map { slot ->
            listOf(slot.entry.course.name, slot.meeting.place).filter(String::isNotBlank).joinToString(" · ")
        }, { group = emptyList() }, show, finish) { index ->
            open(slots[index].entry.course.id)
        }
    }
}

private val WeekHeaderShape = RoundedCornerShape(9.dp)
private val WeekCellVerticalInset = 2.dp

@Composable
private fun Modifier.weekHeaderSurface(backdrop: Backdrop?, translucent: Boolean, highlight: Boolean = false): Modifier {
    val colors = MiuixTheme.colorScheme
    val color = backgroundPanelColor(when {
        highlight -> colors.primaryContainer
        translucent -> colors.surfaceContainer
        else -> colors.surface
    })
    val opacity = when {
        !translucent -> 1f
        highlight -> 0.78f
        else -> 0.54f
    }
    return weekTexture(backdrop, WeekHeaderShape, 12f)
        .background(color.copy(alpha = color.alpha * opacity), WeekHeaderShape)
}

private fun Modifier.weekTexture(backdrop: Backdrop?, shape: Shape, radius: Float): Modifier =
    if (backdrop == null) this else textureBlur(backdrop, shape, blurRadius = radius, noiseCoefficient = 0f)

@Composable
internal fun WeekCourseTile(
    title: String, details: List<String>, accent: Color, active: Boolean, display: WeekDisplay,
    modifier: Modifier = Modifier, backdrop: Backdrop? = LocalBackgroundImageBackdrop.current, onClick: (() -> Unit)? = null,
) {
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(9.dp)
    val background = if (active) colors.primaryContainer else courseTileBackground(accent)
    val fillAlpha = display.fillOpacity / 100f
    val backgroundAlpha = LocalBackgroundPanelAlpha.current * fillAlpha * if (backdrop == null) 1f else 0.73f
    val decoration = when (display.cardStyle) {
        WeekCardStyle.Stripe -> Modifier.drawCourseStripe(accent.copy(alpha = display.stripeOpacity / 100f), display.stripeWidth.dp)
        WeekCardStyle.Outline -> Modifier.border(display.outlineWidth.dp, accent.copy(alpha = display.outlineOpacity / 100f), shape)
        WeekCardStyle.Fill -> Modifier
    }
    val startPadding = when (display.cardStyle) {
        WeekCardStyle.Stripe -> (display.stripeWidth + 2).dp
        WeekCardStyle.Outline -> (display.outlineWidth + 2).dp
        WeekCardStyle.Fill -> 4.dp
    }
    val edgePadding = if (display.cardStyle == WeekCardStyle.Outline) (display.outlineWidth + 2).dp else 4.dp
    val foreground = when {
        active && backgroundAlpha == 1f -> colors.onPrimaryContainer
        backgroundAlpha < 1f -> colors.onSurface
        else -> courseTileForeground(background)
    }
    val lineHeight = display.fontSize * 1.12f
    val text = remember(title, details, active) {
        buildAnnotatedString {
            if (active) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(title) }
            else append(title)
            details.forEach { detail ->
                append('\n')
                append(detail)
            }
        }
    }
    val style = MiuixTheme.textStyles.footnote1.copy(fontSize = display.fontSize.sp, lineHeight = lineHeight.sp)
    val inProgress = if (active) stringResource(R.string.week_course_in_progress) else ""
    Box(
        modifier.padding(vertical = WeekCellVerticalInset).clip(shape)
            .weekTexture(backdrop, shape, 14f)
            .background(background.copy(alpha = backgroundAlpha))
            .then(if (active) Modifier.semantics { stateDescription = inProgress } else Modifier)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .then(decoration)
            .padding(start = startPadding, end = edgePadding, top = edgePadding, bottom = edgePadding),
    ) {
        Text(text, modifier = Modifier.fillMaxWidth(), color = foreground, style = style,
            softWrap = true, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun CourseSearchResults(
    query: String,
    entries: List<CourseEntry>,
    listState: LazyListState,
    modifier: Modifier,
    searchBarSpace: () -> Dp,
    bottomInset: Dp,
    open: (Long) -> Unit,
) {
    val strings = LocalResources.current
    val search = query.trim()
    val results = remember(entries, search) {
        if (search.isEmpty()) emptyList() else entries.filter { item ->
            val fields = listOf(item.course.name, item.course.teacher) + item.meetings.map { it.place }
            fields.any { it.contains(search, ignoreCase = true) }
        }
    }
    LaunchedEffect(search) {
        if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
            listState.scrollToItem(0)
        }
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = object : PaddingValues by PaddingValues(
            start = SchedulePageMargin, end = SchedulePageMargin, bottom = bottomInset + ControlSpacing,
        ) {
            override fun calculateTopPadding() = searchBarSpace() + ControlSpacing
        },
        verticalArrangement = Arrangement.spacedBy(ControlSpacing),
        state = listState,
    ) {
        items(results, key = { it.course.id }) { item ->
            Card(Modifier.fillMaxWidth(), colors = backgroundCardColors()) {
                ArrowPreference(title = item.course.name, summary = item.course.teacher.takeIf(String::isNotBlank),
                    startAction = { CourseColorDot(item.courseAccent()) },
                    onClick = { open(item.course.id) })
            }
        }
        if (search.isNotEmpty() && results.isEmpty()) item { Description(strings.getString(R.string.no_course_matches)) }
    }
}

@Composable
internal fun CourseDetail(
    entry: CourseEntry,
    table: Timetable?,
    changes: List<ScheduleChange>,
    study: StudySnapshot,
    now: java.time.LocalDateTime,
    automation: RuleSnapshot?,
    onRule: (CourseRule) -> Unit,
    onWeek: (Int) -> Unit,
    openTask: (Long) -> Unit,
    openExam: (Long) -> Unit,
    onColorChange: (Int?) -> Unit,
    openChange: (Meeting) -> Unit,
    deleting: Boolean,
    delete: () -> Unit,
) = PageList {
    val strings = LocalResources.current
    val course = entry.course
    var confirming by remember { mutableStateOf(false) }
    Group(course.name) {
        CourseColorPreference(entry.personal?.colorArgb, entry.automaticAccentArgb(), onChange = onColorChange)
        val details = listOf(
            R.string.instructor to course.teacher,
            R.string.course_code to course.code,
            R.string.term to table?.term.orEmpty(),
        ).filter { (_, value) -> value.isNotBlank() }
        if (details.isNotEmpty()) Description(details.joinToString("\n") { (label, value) ->
            strings.getString(R.string.course_field_summary_line, strings.getString(label), value)
        })
    }
    if (table != null) SemesterProgress(table, listOf(entry), changes,
        study.exams.filter { it.courseId == course.id }, now, onWeek)
    Group(strings.getString(R.string.class_sessions)) {
        if (entry.meetings.isEmpty()) Description(strings.getString(R.string.no_class_sessions))
        entry.meetings.forEach { meeting ->
            val day = if (meeting.day in 1..7) strings.weekday(meeting.day) else strings.getString(R.string.unscheduled)
            val weeks = formatWeekRanges(meeting.weeks).takeIf(String::isNotBlank)
                ?.let { strings.getString(R.string.labeled_weeks, it) }.orEmpty()
            Description(listOf(day, strings.periodLabel(meeting), meeting.place, weeks)
                .filter(String::isNotBlank).joinToString(" · "))
            if (meeting.day != 0 && table != null) {
                val patches = changes.count { it.meetingId == meeting.id }
                ArrowPreference(title = strings.getString(R.string.edit_class_session), summary = if (patches > 0) strings.getString(R.string.class_session_changes, patches) else null,
                    onClick = { openChange(meeting) })
            }
        }
    }
    if (automation != null) {
        CourseAutomation(course.id, automation, now, onRule)
    }
    val supplies = entry.itemsToBring()
    if (supplies.isNotEmpty()) Group(strings.getString(R.string.items)) {
        Description(supplies.joinToString(strings.listSeparator()))
    }
    val sourceNotes = course.sourceNotes.trim()
    val fields = courseFields(table, entry)
    fields.forEach { item ->
        val values = item.values.map(String::trim).filter(String::isNotBlank)
        val schoolNotes = item.field.id == SchoolNotesField
        if (values.isNotEmpty() || schoolNotes && sourceNotes.isNotBlank()) {
            Group(item.field.displayName(strings)) {
                val display = values.joinToString("\n")
                if (schoolNotes && sourceNotes.isNotBlank()) {
                    if (!item.fromSchool && display.isNotBlank() && display != sourceNotes) {
                        Description(display)
                        Description("${strings.getString(R.string.original_school_notes)}\n$sourceNotes")
                    } else Description(sourceNotes)
                } else Description(display)
            }
        }
    }
    if (fields.none { it.field.id == SchoolNotesField } && sourceNotes.isNotBlank()) Group(
        strings.getString(if (table?.source == CourseFileSource.Ics.name) R.string.notes else R.string.school_notes),
    ) {
        Description(sourceNotes)
    }
    val imported = entry.effectiveExamInfo()
    val courseExams = study.exams.filter { it.courseId == course.id }
    Group(strings.getString(R.string.linked_tasks)) {
        study.tasks.filter { it.courseId == course.id }.byDeadline().forEach { task ->
            val details = listOf(task.caption(strings), task.notes).filter(String::isNotBlank)
            ArrowPreference(title = task.title, summary = details.joinToString("\n"), onClick = { openTask(task.id) })
        }
        ArrowPreference(title = strings.getString(R.string.add_task), onClick = { openTask(0) })
    }
    Group(strings.getString(R.string.rules_exams)) {
        if (courseExams.none { it.type == ExamType.Final.name }) {
            val details = listOf(R.string.final_exam_time to imported.examTime, R.string.exam_location to imported.examPlace)
                .filter { (_, value) -> value.isNotBlank() }
            if (details.isNotEmpty()) Description(details.joinToString("\n") { (label, value) ->
                strings.getString(R.string.course_field_summary_line, strings.getString(label), value)
            })
        }
        courseExams.sortedBy(Exam::date).forEach { exam ->
            val details = listOf(exam.caption(), exam.notes).filter(String::isNotBlank)
            ArrowPreference(title = exam.localizedTitle(strings), summary = details.joinToString("\n"),
                onClick = { openExam(exam.id) })
        }
        ArrowPreference(title = strings.getString(R.string.add_exam), onClick = { openExam(0) })
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = SchedulePageMargin).padding(bottom = SchedulePageMargin),
        colors = backgroundCardColors()) {
        BasicComponent(title = strings.getString(R.string.delete_course),
            titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
            startAction = {
                Icon(ScheduleIcons.Delete, contentDescription = null, modifier = Modifier.size(24.dp),
                    tint = MiuixTheme.colorScheme.error)
            }, enabled = !deleting, onClick = { confirming = true })
    }
    ConfirmDialog(confirming, strings.getString(R.string.delete_course_title, course.name),
        strings.getString(R.string.delete_course_summary), close = { confirming = false },
        confirmLabel = strings.getString(R.string.delete_course),
        confirmRole = top.yukonga.miuix.kmp.glass.GlassDialogButtonRole.Destructive,
        confirm = delete)
}
