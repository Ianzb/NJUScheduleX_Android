package cn.ianzb.njuschedulex

import android.app.Notification
import android.app.NotificationManager
import android.content.res.Configuration
import android.os.SystemClock
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupAndNotificationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun restoreRemapsRulesAndChangesWithoutOverwritingOrDuplicatingTimetables() = runBlocking {
        val source = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        val target = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        try {
            val before = ScheduleRepository(source)
            val after = ScheduleRepository(target)
            val table = Timetable(source = "", term = "2026秋", firstMonday = "2026-09-07", periods = "08:00-08:45")
            val tableId = before.dao.insertTable(table)
            val courseId = before.dao.insertCourse(Course(tableId = tableId, name = "备份课程"))
            before.dao.insertMeetings(listOf(Meeting(courseId = courseId, day = 1, start = 1, end = 1, weeks = "1,2", place = "A")))
            val meetingId = before.dao.courseMeetings(courseId).single().id
            before.dao.savePersonal(Personal(courseId, notes = "备份笔记"))
            before.dao.saveRule(CourseRule(tableId = tableId, courseId = courseId, kind = RuleKind.Alarm.name))
            before.dao.saveChange(ScheduleChange(meetingId, 1, "2026-09-08", 1, 1, "B"))

            val conflict = after.dao.insertTable(table)
            after.dao.insertCourse(Course(tableId = conflict, name = "本地课程"))
            val options = AppOptions(startup = 1, blur = false, appearance = Appearance.Dark)
            val exported = before.exportBackup(options, tableId)
            val file = BackupCodec.decode(BackupCodec.encode(exported))
            assertEquals(exported, file)

            val first = after.restoreBackup(file)
            assertEquals(1, first.added)
            assertEquals("本地课程", after.dao.snapshot(conflict).single().course.name)
            val restored = requireNotNull(after.reminderSnapshot(requireNotNull(first.activeId)))
            assertEquals("2026秋（备份）", restored.timetable.term)
            assertEquals(restored.entries.single().course.id, restored.rules.single().courseId)
            assertEquals(restored.entries.single().meetings.single().id, restored.changes.single().meetingId)
            assertEquals("备份笔记", restored.entries.single().personal?.notes)
            val again = after.restoreBackup(file)
            assertEquals(1, again.matched)
            assertEquals(first.activeId, again.activeId)
            assertEquals(2, after.dao.allTables().size)
        } finally {
            source.close()
            target.close()
        }
    }

    @Test fun hyperIslandUsesIndependentSlotsAndPreservesLegacyTemplates() {
        val strings = context.scheduleResources()
        val now = Instant.parse("2026-11-30T08:00:00Z")
        val english = context.createConfigurationContext(Configuration(strings.configuration).apply {
            setLocale(Locale.ENGLISH)
        }).resources
        val defaults = LiveText()
        assertEquals("{课名}", LivePhase.Before.title)
        assertEquals("Starts at {开始}", defaults.islandTemplate(IslandField.Right, LivePhase.Before, english))
        assertEquals("{教室} · Ends at {结束}", english.getString(LivePhase.InClass.detailRes))
        assertEquals("{倒计时}", defaults.nativeChipTemplate(LivePhase.InClass))
        assertEquals("{正计时}", defaults.nativeChipTemplate(LivePhase.After))
        val template = LiveText(title = "Android title", publicText = "On lock screen",
            island = mapOf(IslandField.Left to "Left", IslandField.Right to "{countdown}",
                IslandField.ExpandedTitle to "Expanded", IslandField.SecondaryExtra to "Extra",
                IslandField.StatusValue to "{elapsed}"), islandIcon = false,
            highlightLeft = true, highlightRight = false, moreSecondary = listOf("{periods}", "More details"),
            moreDetails = listOf(IslandDetail("Periods", "{periods}"), IslandDetail("Location", "{location}")),
            expandedIcon = ExpandedIslandIcon.App, expandedGlow = true, expandedGlowArgb = 0xFF2A72DC.toInt())
        val options = AutomationOptions(liveTexts = mapOf(LivePhase.InClass to template))
        assertEquals(template, AutomationOptions.decode(options.encode()).liveTexts[LivePhase.InClass])
        val legacy = LiveText.decode(org.json.JSONObject("""{"title":"Old title","chip":"Old chip","public":"Old lock"}"""))
        assertEquals("Old chip", legacy.islandTemplate(IslandField.Left, LivePhase.Before, strings))
        assertTrue(legacy.island.isEmpty())
        assertTrue(legacy.expandedQuietToggle)
        assertFalse(LiveText.decode(template.copy(expandedQuietToggle = false).encode()).expandedQuietToggle)
        val event = liveTestEvent(LivePhase.InClass, now, strings, options)
        val open = android.app.PendingIntent.getActivity(context, 1,
            android.content.Intent(context, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        val toggle = Notification.Action.Builder(null, "上课静音", open).build()
        val notice = event.liveNotification(context, now, java.time.ZoneOffset.UTC, open, toggle,
            LiveNotificationStyle.XiaomiIsland, canPromote = false, isTest = true)
        val params = org.json.JSONObject(notice.extras.getString("miui.focus.param").orEmpty()).getJSONObject("param_v2")
        assertEquals("Android title", notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(3, params.getInt("protocol"))
        assertTrue(params.getBoolean("islandFirstFloat"))
        assertEquals("On lock screen", params.getString("aodTitle"))
        val lockScreen = requireNotNull(notice.publicVersion)
        val lockParams = org.json.JSONObject(lockScreen.extras.getString("miui.focus.param").orEmpty())
            .getJSONObject("param_v2")
        assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
        assertEquals("On lock screen", lockParams.getString("aodTitle"))
        assertEquals("On lock screen", lockParams.getJSONObject("baseInfo").getString("content"))
        assertEquals(params.getJSONObject("param_island").getInt("islandTimeout"),
            lockParams.getJSONObject("param_island").getInt("islandTimeout"))
        assertTrue(lockScreen.extras.getBundle("miui.focus.pics")?.containsKey(lockParams.getString("aodPic")) == true)
        assertFalse(lockScreen.extras.containsKey("miui.focus.actions"))
        assertFalse(lockParams.has("hintInfo"))
        assertNull(lockScreen.contentIntent)
        val native = event.liveNotification(context, now, java.time.ZoneOffset.UTC, open, toggle,
            LiveNotificationStyle.Native, canPromote = false)
        assertFalse(requireNotNull(native.publicVersion).extras.containsKey("miui.focus.param"))
        assertEquals("Expanded", params.getJSONObject("baseInfo").getString("title"))
        assertEquals("Extra · 1–2 · More details\nPeriods 1–2\nLocation " + strings.getString(R.string.week_example_location),
            params.getJSONObject("baseInfo").getString("subContent"))
        assertEquals(1, params.getJSONObject("picInfo").getInt("type"))
        assertFalse(params.getJSONObject("picInfo").has("pic"))
        assertFalse(params.getJSONObject("baseInfo").has("picFunction"))
        assertEquals("outer_glow", params.getString("outEffectSrc"))
        assertEquals("#2A72DC", params.getString("outEffectColor"))
        val hint = params.getJSONObject("hintInfo")
        assertEquals(strings.getString(R.string.island_until_end), hint.getString("content"))
        assertEquals(strings.getString(R.string.location), hint.getString("subContent"))
        assertEquals(strings.getString(R.string.week_example_location), hint.getString("subTitle"))
        assertFalse(hint.has("title"))
        assertEquals(1, hint.getJSONObject("timerInfo").getInt("timerType"))
        val actionInfo = hint.getJSONObject("actionInfo")
        assertEquals(toggle.title, actionInfo.getString("actionTitle"))
        val actionKey = actionInfo.getString("action")
        val islandActions = requireNotNull(notice.extras.getBundle("miui.focus.actions"))
        assertEquals(toggle.title, islandActions.getParcelable(actionKey, Notification.Action::class.java)?.title)
        assertFalse(params.has("actions"))
        val big = params.getJSONObject("param_island").getJSONObject("bigIslandArea")
        val left = big.getJSONObject("imageTextInfoLeft")
        assertFalse(left.has("picInfo"))
        assertEquals("Left", left.getJSONObject("textInfo").getString("title"))
        val right = big.getJSONObject("sameWidthDigitInfo")
        assertFalse(right.getBoolean("showHighlightColor"))
        assertEquals(-1, right.getJSONObject("timerInfo").getInt("timerType"))

        val removedFields = listOf(IslandField.Secondary, IslandField.SecondaryExtra, IslandField.StatusLabel,
            IslandField.StatusValue, IslandField.LocationLabel, IslandField.LocationValue)
        val removed = template.copy(island = template.island + removedFields.associateWith { "" }, expandedQuietToggle = false)
        val removedOptions = options.copy(liveTexts = mapOf(LivePhase.InClass to removed))
        val restored = AutomationOptions.decode(removedOptions.encode())
        assertEquals(removed, restored.liveTexts[LivePhase.InClass])
        val withoutDetails = liveTestEvent(LivePhase.InClass, now, strings, restored).liveNotification(
            context, now, java.time.ZoneOffset.UTC, open, toggle, LiveNotificationStyle.XiaomiIsland,
            canPromote = false, isTest = true,
        )
        val withoutParams = org.json.JSONObject(withoutDetails.extras.getString("miui.focus.param").orEmpty())
            .getJSONObject("param_v2")
        assertFalse(withoutParams.has("hintInfo"))
        assertFalse(withoutDetails.extras.containsKey("miui.focus.actions"))
        assertFalse(withoutParams.getJSONObject("baseInfo").has("content"))

        val color = 0xFF7B26B4.toInt()
        val coloredSlot = event.slot.copy(entry = event.slot.entry.copy(
            personal = Personal(courseId = event.slot.entry.course.id, colorArgb = color)))
        val courseOptions = options.copy(liveTexts = mapOf(LivePhase.InClass to template.copy(expandedIcon = ExpandedIslandIcon.Course)))
        val colorNotice = event.copy(courseSlot = coloredSlot, rule = event.rule.copy(automation = courseOptions.encode()))
            .liveNotification(context, now, java.time.ZoneOffset.UTC, open, null, LiveNotificationStyle.XiaomiIsland, canPromote = false)
        val pic = org.json.JSONObject(colorNotice.extras.getString("miui.focus.param").orEmpty()).getJSONObject("param_v2").getJSONObject("picInfo")
        assertEquals(2, pic.getInt("type"))
        val pictures = requireNotNull(colorNotice.extras.getBundle("miui.focus.pics"))
        val icon = requireNotNull(pictures.getParcelable(pic.getString("pic"), android.graphics.drawable.Icon::class.java))
        assertEquals(android.graphics.drawable.Icon.TYPE_BITMAP, icon.type)
        val bitmap = android.graphics.Bitmap.createBitmap(88, 88, android.graphics.Bitmap.Config.ARGB_8888)
        val drawable = requireNotNull(icon.loadDrawable(context))
        drawable.setBounds(0, 0, 88, 88)
        drawable.draw(android.graphics.Canvas(bitmap))
        assertEquals(color, bitmap.getPixel(54, 34))
        assertEquals(color, bitmap.getPixel(54, 19))
        assertEquals(color, bitmap.getPixel(68, 34))
        assertEquals(color, bitmap.getPixel(44, 44))
        assertEquals(android.graphics.Color.TRANSPARENT, bitmap.getPixel(0, 0))
        assertEquals(android.graphics.Color.TRANSPARENT, bitmap.getPixel(54, 17))
        assertEquals(android.graphics.Color.TRANSPARENT, bitmap.getPixel(71, 34))
        var minX = 88
        var maxX = -1
        var minY = 88
        var maxY = -1
        for (y in 0 until 88) for (x in 0 until 88) {
            if (android.graphics.Color.alpha(bitmap.getPixel(x, y)) == 0) continue
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        assertTrue(minX >= 37 && maxX <= 70 && minY >= 17 && maxY <= 50)
    }

    @Test fun islandHintKeepsStatusAndLocationOnHintRow() {
        val strings = context.scheduleResources()
        val now = Instant.parse("2026-11-30T08:00:00Z")
        val open = android.app.PendingIntent.getActivity(context, 1,
            android.content.Intent(context, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        fun paramsOf(phase: LivePhase, place: String, options: AutomationOptions = AutomationOptions()): org.json.JSONObject {
            val event = liveTestEvent(phase, now, strings, options)
            val located = event.copy(courseSlot = event.slot.copy(meeting = event.slot.meeting.copy(place = place)))
            val notice = located.liveNotification(context, now, java.time.ZoneOffset.UTC, open, null,
                LiveNotificationStyle.XiaomiIsland, canPromote = false, isTest = true)
            return org.json.JSONObject(notice.extras.getString("miui.focus.param").orEmpty())
                .getJSONObject("param_v2")
        }
        val status = mapOf(
            LivePhase.Before to strings.getString(R.string.island_until_start),
            LivePhase.InClass to strings.getString(R.string.island_until_end),
            LivePhase.After to strings.getString(R.string.class_has_ended),
        )
        val countdown = mapOf(LivePhase.Before to true, LivePhase.InClass to true, LivePhase.After to false)
        val locations = listOf("逸夫楼", "南京大学仙林校区计算机楼报告厅", "南京大学仙林校区计算机科学与技术楼一楼报告厅")
        for (phase in LivePhase.entries) for (place in locations) {
            val params = paramsOf(phase, place)
            val hint = params.getJSONObject("hintInfo")
            assertEquals(status.getValue(phase), hint.getString("content"))
            assertEquals(strings.getString(R.string.location), hint.getString("subContent"))
            assertEquals(place, hint.getString("subTitle"))
            assertFalse(hint.has("title"))
            assertEquals(if (countdown.getValue(phase)) -1 else 1, hint.getJSONObject("timerInfo").getInt("timerType"))
            assertEquals("", params.getJSONObject("baseInfo").getString("subContent"))
        }
        val english = context.createConfigurationContext(Configuration(strings.configuration).apply {
            setLocale(Locale.ENGLISH)
        }).resources
        for (place in listOf("Room 101", "Xianlin Campus Computing Building", "Nanjing University Xianlin Campus Computing Building Room 101")) {
            val sample = liveTestEvent(LivePhase.Before, now, english)
            val event = sample.copy(courseSlot = sample.slot.copy(meeting = sample.slot.meeting.copy(place = place)))
            val appearance = event.liveAppearance(now, java.time.ZoneOffset.UTC, english)
            assertEquals(english.getString(R.string.location), appearance[IslandField.LocationLabel])
            assertEquals(place, appearance[IslandField.LocationValue])
        }
        val customTemplate = LiveText(island = mapOf(
            IslandField.StatusLabel to "Starts",
            IslandField.LocationLabel to "上课地点",
            IslandField.LocationValue to "{location}",
            IslandField.StatusValue to "in 5 min",
        ))
        val customOptions = AutomationOptions(liveTexts = mapOf(LivePhase.Before to customTemplate))
        val restoredTemplate = AutomationOptions.decode(customOptions.encode()).liveTexts.getValue(LivePhase.Before)
        assertEquals(customTemplate, restoredTemplate)
        assertEquals("上课地点", restoredTemplate.island[IslandField.LocationLabel])
        val customParams = paramsOf(LivePhase.Before, "Room 101", customOptions)
        val customHint = customParams.getJSONObject("hintInfo")
        assertEquals("Starts", customHint.getString("content"))
        assertEquals("in 5 min", customHint.getString("title"))
        assertEquals("上课地点", customHint.getString("subContent"))
        assertEquals("Room 101", customHint.getString("subTitle"))
        assertFalse(customHint.has("timerInfo"))
        assertEquals("", customParams.getJSONObject("baseInfo").getString("subContent"))
        val legacyTemplate = LiveText(island = mapOf(
            IslandField.LocationLabel to "上课地点",
            IslandField.LocationValue to "{location}",
        ))
        val legacyRestored = AutomationOptions.decode(
            AutomationOptions(liveTexts = mapOf(LivePhase.Before to legacyTemplate)).encode())
        assertEquals("上课地点", legacyRestored.liveTexts.getValue(LivePhase.Before).island[IslandField.LocationLabel])
        val longPlace = "南京大学仙林校区计算机科学与技术楼一楼报告厅"
        val legacyParams = paramsOf(LivePhase.Before, longPlace, legacyRestored)
        val legacyHint = legacyParams.getJSONObject("hintInfo")
        assertEquals(strings.getString(R.string.island_until_start), legacyHint.getString("content"))
        assertEquals("上课地点", legacyHint.getString("subContent"))
        assertEquals(longPlace, legacyHint.getString("subTitle"))
        assertFalse(legacyHint.has("title"))
        assertEquals(-1, legacyHint.getJSONObject("timerInfo").getInt("timerType"))
        assertEquals("", legacyParams.getJSONObject("baseInfo").getString("subContent"))
        val blankLabel = LiveText(island = mapOf(
            IslandField.StatusLabel to "Starts",
            IslandField.LocationLabel to "",
            IslandField.LocationValue to "{location}",
        ))
        val blankParams = paramsOf(LivePhase.Before, "Room 101",
            AutomationOptions(liveTexts = mapOf(LivePhase.Before to blankLabel)))
        val blankHint = blankParams.getJSONObject("hintInfo")
        assertEquals("Starts", blankHint.getString("content"))
        assertTrue(blankHint.getString("subContent").isBlank())
        assertEquals("Room 101", blankHint.getString("subTitle"))
        assertEquals("", blankParams.getJSONObject("baseInfo").getString("subContent"))
        val blankValue = LiveText(island = mapOf(
            IslandField.LocationLabel to "上课地点",
            IslandField.LocationValue to "",
        ))
        val blankValueParams = paramsOf(LivePhase.Before, "Room 101",
            AutomationOptions(liveTexts = mapOf(LivePhase.Before to blankValue)))
        assertEquals("上课地点", blankValueParams.getJSONObject("hintInfo").getString("subContent"))
        assertFalse(blankValueParams.getJSONObject("hintInfo").has("subTitle"))
        assertEquals("", blankValueParams.getJSONObject("baseInfo").getString("subContent"))
        assertEquals(strings.getString(R.string.island_until_start),
            blankValueParams.getJSONObject("hintInfo").getString("content"))
    }

    @Test fun islandQuietTestAppliesAndReleasesSystemMode() = runBlocking {
        val manager = context.getSystemService(NotificationManager::class.java)
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val style = LiveNotificationStyle.XiaomiIsland
        org.junit.Assume.assumeTrue(style.availableOn(context) == style && manager.isNotificationPolicyAccessGranted)
        val originalRinger = audio.ringerMode
        val originalFilter = manager.currentInterruptionFilter
        org.junit.Assume.assumeTrue(originalRinger != android.media.AudioManager.RINGER_MODE_SILENT &&
            originalFilter == NotificationManager.INTERRUPTION_FILTER_ALL)
        val control = ClassQuietControl.read(context.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE))
        val reminders = (context.applicationContext as ScheduleApplication).reminders
        suspend fun waitFor(timeout: Long, condition: () -> Boolean) {
            kotlinx.coroutines.withTimeout(timeout) {
                while (!condition()) kotlinx.coroutines.delay(100)
            }
        }
        val strings = context.scheduleResources()
        fun action(title: String) = manager.activeNotifications.firstOrNull { it.tag == CLASS_LIVE && it.id == -1 }
            ?.notification?.actions?.singleOrNull { it.title.toString() == title }
        try {
            assertEquals(style, reminders.testLive(LivePhase.Before, style))
            val start = strings.getString(control.actionLabel(false))
            waitFor(5_000) { action(start) != null }
            requireNotNull(action(start)).actionIntent.send()
            waitFor(6_000) {
                (control == ClassQuietControl.DoNotDisturb || audio.ringerMode == android.media.AudioManager.RINGER_MODE_SILENT) &&
                    (control == ClassQuietControl.Silent || manager.currentInterruptionFilter != originalFilter)
            }
            val stop = strings.getString(control.actionLabel(true))
            waitFor(5_000) { action(stop) != null }
            requireNotNull(action(stop)).actionIntent.send()
            waitFor(6_000) { audio.ringerMode == originalRinger && manager.currentInterruptionFilter == originalFilter }
            waitFor(5_000) { action(start) != null }

            // A system mode active before the notification must survive a full toggle cycle.
            val condition = android.net.Uri.parse("condition://${context.packageName}/quiet-test-existing-mode")
            val externalRule = manager.addAutomaticZenRule(android.app.AutomaticZenRule(
                "Existing mode in quiet test", null, android.content.ComponentName(context, MainActivity::class.java),
                condition, null, NotificationManager.INTERRUPTION_FILTER_ALARMS, true,
            ))
            try {
                manager.setAutomaticZenRuleState(externalRule, android.service.notification.Condition(
                    condition, "Existing mode", android.service.notification.Condition.STATE_TRUE,
                ))
                waitFor(5_000) { manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALARMS }
                val ringerWithDnd = audio.ringerMode
                requireNotNull(action(start)).actionIntent.send()
                waitFor(6_000) { action(stop) != null }
                requireNotNull(action(stop)).actionIntent.send()
                waitFor(6_000) {
                    action(start) != null && audio.ringerMode == ringerWithDnd &&
                        manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALARMS
                }
            } finally {
                reminders.clearLiveTest()
                manager.removeAutomaticZenRule(externalRule)
            }
        } finally {
            reminders.clearLiveTest()
        }
    }

    @Test fun publishesTestLiveNotificationForEveryPhase() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        val manager = context.getSystemService(NotificationManager::class.java)
        val reminders = RuleNotifications(context, ScheduleRepository(db))
        val now = Instant.now()
        val course = CourseEntry(Course(tableId = 1, name = "通知测试课程"), emptyList(), null)
        val meeting = Meeting(day = 1, start = 1, end = 2, weeks = "", place = "测试教室")
        val options = AutomationOptions(liveTexts = LivePhase.entries.associateWith {
            LiveText(title = "{课名} · {阶段}", detail = "{教室} · {节次} {未知变量}")
        })
        val rule = CourseRule(tableId = 1, courseId = null, kind = RuleKind.Live.name, automation = options.encode())
        val event = RuleEvent(rule, CourseSlot(course, meeting), now, now.plusSeconds(3000), now)
        try {
            for (phase in LivePhase.entries) {
                val title = "通知测试课程 · " + context.scheduleResources().getString(phase.labelRes)
                assertEquals(LiveNotificationStyle.Native,
                    reminders.testLive(phase, LiveNotificationStyle.Native, event))
                var posted = manager.activeNotifications.firstOrNull { it.tag == CLASS_LIVE && it.id == -1 }?.notification
                val deadline = SystemClock.elapsedRealtime() + 2500L
                while (posted?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() != title &&
                    SystemClock.elapsedRealtime() < deadline) {
                    SystemClock.sleep(50)
                    posted = manager.activeNotifications.firstOrNull { it.tag == CLASS_LIVE && it.id == -1 }?.notification
                }
                assertEquals(title, posted?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString())
                assertFalse(posted?.extras?.containsKey("miui.focus.param") == true)
                assertEquals("测试教室 · 1–2 {未知变量}", posted?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString())
            }
        } finally {
            manager.cancel(CLASS_LIVE, -1)
            db.close()
        }
    }

    @Test fun publishesStandardNotificationForAnEligibleRule() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, ScheduleDatabase::class.java).build()
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            val repository = ScheduleRepository(db)
            val classTime = ZonedDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(3)
            val classDate = classTime.toLocalDate()
            val start = classTime.toLocalTime().toString()
            val end = classTime.toLocalTime().plusMinutes(1).toString()
            val tableId = repository.dao.insertTable(Timetable(
                source = "", term = "通知测试", firstMonday = currentMonday(classDate).toString(),
                periods = "$start-$end",
            ))
            val name = "通知验证课程"
            val courseId = repository.dao.insertCourse(Course(tableId = tableId, name = name))
            repository.dao.insertMeetings(listOf(Meeting(courseId = courseId, day = classDate.dayOfWeek.value,
                start = 1, end = 1, weeks = "1", place = "测试地点")))
            repository.dao.saveRule(CourseRule(tableId = tableId, courseId = courseId, kind = RuleKind.Reminder.name,
                leadMinutes = 3, message = "带教材"))
            RuleNotifications(context, repository).deliver(DeliveryLane.Notice, classTime.minusMinutes(3).toInstant())
            val notification = manager.activeNotifications.first {
                it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.contains(name) == true
            }
            assertTrue(notification.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.contains("带教材") == true)
            manager.cancel(notification.id)
        } finally {
            db.close()
        }
    }
}
