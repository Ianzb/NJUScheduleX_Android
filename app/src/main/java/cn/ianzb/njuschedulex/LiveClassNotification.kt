// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONObject

internal const val CLASS_LIVE = "class_live"
private const val ISLAND_ICON = "miui.focus.pic_course"
private const val EXPANDED_ICON = "miui.focus.pic_expanded"
private const val ISLAND_ACTION = "miui.focus.action_course_quiet"
private const val FOCUS_PARAM = "miui.focus.param"
private const val FOCUS_PICS = "miui.focus.pics"
private val livePlaceholder = Regex("""\{([^{}]+)\}""")
internal enum class LivePlaceholder(val key: String, val chinese: String) {
    Course("course", "课名"), Start("start", "开始"), End("end", "结束"), Location("location", "教室"),
    Periods("periods", "节次"), Instructor("instructor", "教师"), Phase("phase", "阶段"),
    Countdown("countdown", "倒计时"), Elapsed("elapsed", "正计时");

    val chineseToken: String get() = "{$chinese}"

    fun token(strings: Resources): String =
        if (strings.configuration.locales[0].language == "zh") chineseToken else "{$key}"
}

private val legacyLiveTokens = LivePlaceholder.entries.associate { it.chinese to it.key }

internal fun RuleEvent.renderLiveText(template: String, now: Instant, zone: ZoneId, strings: android.content.res.Resources? = null): String {
    val meeting = slot.meeting
    val course = slot.entry.course
    val phase = phaseAt(now)
    val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
    fun elapsed(a: Instant, b: Instant): String {
        val seconds = Duration.between(a, b).seconds.coerceAtLeast(0)
        return if (seconds < 60) strings?.getString(R.string.seconds_count, seconds) ?: "${seconds}s"
        else strings?.getString(R.string.minute_count, seconds / 60) ?: "${seconds / 60}m"
    }
    val tokens = mapOf(
        "course" to course.name, "instructor" to course.teacher, "location" to meeting.place,
        "periods" to (if (meeting.start == meeting.end) "${meeting.start}" else "${meeting.start}–${meeting.end}"),
        "start" to clock.format(starts), "end" to clock.format(ends), "phase" to (strings?.getString(phase.labelRes) ?: phase.name),
        "countdown" to when (phase) {
            LivePhase.Before -> elapsed(now, starts)
            LivePhase.InClass -> elapsed(now, ends)
            LivePhase.After -> ""
        },
        "elapsed" to when (phase) {
            LivePhase.Before -> ""
            LivePhase.InClass -> elapsed(starts, now)
            LivePhase.After -> elapsed(ends, now)
        },
    )
    return livePlaceholder.replace(template) {
        val token = it.groupValues[1]
        tokens[legacyLiveTokens[token] ?: token] ?: it.value
    }
        .renderSummaryTokens(summaryValues)
        .trim(' ', '·', '|')
}

internal fun LiveText.islandTemplate(field: IslandField, phase: LivePhase, strings: Resources): String =
    island[field] ?: when (field) {
        IslandField.Left -> chip.ifBlank {
            (if (phase == LivePhase.Before) LivePlaceholder.Location else LivePlaceholder.Course).chineseToken
        }
        IslandField.Right -> strings.getString(when (phase) {
            LivePhase.Before -> R.string.island_starts_at
            LivePhase.InClass -> R.string.island_ends_at
            LivePhase.After -> R.string.class_has_ended
        })
        IslandField.ExpandedTitle -> title.ifBlank { phase.title }
        IslandField.Secondary -> detail.ifBlank { "${LivePlaceholder.Start.chineseToken} – ${LivePlaceholder.End.chineseToken}" }
        IslandField.SecondaryExtra -> ""
        IslandField.StatusLabel -> strings.getString(when (phase) {
            LivePhase.Before -> R.string.island_until_start
            LivePhase.InClass -> R.string.island_until_end
            LivePhase.After -> R.string.class_has_ended
        })
        IslandField.StatusValue -> (if (phase == LivePhase.After) LivePlaceholder.Elapsed else LivePlaceholder.Countdown).chineseToken
        IslandField.LocationLabel -> strings.getString(R.string.location)
        IslandField.LocationValue -> LivePlaceholder.Location.chineseToken
    }

internal fun LiveText.islandDetailTemplates(phase: LivePhase, strings: Resources): List<IslandDetail> =
    listOf(
        IslandDetail(islandTemplate(IslandField.StatusLabel, phase, strings), islandTemplate(IslandField.StatusValue, phase, strings)),
        IslandDetail(islandTemplate(IslandField.LocationLabel, phase, strings), islandTemplate(IslandField.LocationValue, phase, strings)),
    )

internal fun LiveText.nativeChipTemplate(phase: LivePhase): String = chip.ifBlank {
    (if (phase == LivePhase.After) LivePlaceholder.Elapsed else LivePlaceholder.Countdown).chineseToken
}

internal fun liveTestEvent(
    phase: LivePhase, now: Instant, strings: Resources,
    options: AutomationOptions = AutomationOptions(), example: RuleEvent? = null,
): RuleEvent {
    val event = example ?: RuleEvent(
        CourseRule(tableId = 0, courseId = null, kind = RuleKind.Live.name),
        CourseSlot(
            CourseEntry(Course(tableId = 0, name = strings.getString(R.string.week_example_course),
                teacher = strings.getString(R.string.week_example_teacher)), emptyList(), null),
            Meeting(day = 1, start = 1, end = 2, weeks = "", place = strings.getString(R.string.week_example_location)),
        ), now, now, now,
    )
    val sample = when (phase) {
        LivePhase.Before -> event.copy(trigger = now, starts = now.plusSeconds(300), ends = now.plusSeconds(3300))
        LivePhase.InClass -> event.copy(trigger = now.minusSeconds(900), starts = now.minusSeconds(300), ends = now.plusSeconds(2700))
        LivePhase.After -> event.copy(trigger = now.minusSeconds(3960), starts = now.minusSeconds(3360), ends = now.minusSeconds(60))
    }
    val testOptions = (example?.rule?.options ?: options).copy(liveUntil = LivePhase.After, liveAfterMinutes = 2,
        liveChipUntil = LivePhase.After, liveChipMinutes = 2)
    return sample.copy(rule = sample.rule.copy(automation = testOptions.encode()))
}

internal data class LiveTimer(val target: Instant, val countdown: Boolean) {
    fun encode(now: Instant): JSONObject = JSONObject().put("timerType", if (countdown) -1 else 1)
        .put("timerWhen", target.toEpochMilli()).put("timerSystemCurrent", now.toEpochMilli())
}

internal data class LiveAppearance(
    val title: String,
    val detail: String,
    val chip: String,
    val publicText: String,
    val island: Map<IslandField, String>,
    val timer: LiveTimer,
    val rightTimer: LiveTimer?,
    val expandedTimer: LiveTimer?,
    val icon: Boolean,
    val highlightLeft: Boolean,
    val highlightRight: Boolean,
    val extraSecondary: List<String>,
    val extraDetails: List<IslandDetail>,
    val expandedIcon: ExpandedIslandIcon,
    val courseAccentArgb: Int,
    val expandedGlow: Boolean,
    val expandedGlowArgb: Int?,
    val expandedQuietToggle: Boolean,
) {
    operator fun get(field: IslandField): String = island.getValue(field)
}

internal fun RuleEvent.liveAppearance(now: Instant, zone: ZoneId, strings: Resources): LiveAppearance {
    val phase = phaseAt(now)
    val text = rule.options.liveTexts[phase] ?: LiveText()
    val islandTemplates = IslandField.entries.associateWith { text.islandTemplate(it, phase, strings) }
    fun render(template: String) = renderLiveText(template, now, zone, strings)
    fun timer(token: String): LiveTimer? = when (token) {
        "countdown" -> when (phase) {
            LivePhase.Before -> LiveTimer(starts, true)
            LivePhase.InClass -> LiveTimer(ends, true)
            LivePhase.After -> null
        }
        "elapsed" -> when (phase) {
            LivePhase.Before -> null
            LivePhase.InClass -> LiveTimer(starts, false)
            LivePhase.After -> LiveTimer(ends, false)
        }
        else -> null
    }
    fun pureTimer(field: IslandField): LiveTimer? {
        val token = livePlaceholder.matchEntire(islandTemplates.getValue(field).trim())?.groupValues?.get(1) ?: return null
        return timer(legacyLiveTokens[token] ?: token)
    }
    val defaultTimer = checkNotNull(timer(if (phase == LivePhase.After) "elapsed" else "countdown"))
    val wantsElapsed = listOf(text.detail, text.chip).any { "{elapsed}" in it || "{正计时}" in it }
    val island = islandTemplates.mapValues { render(it.value) }
    val publicText = render(text.publicText).ifBlank {
        listOf(island.getValue(IslandField.Left), island.getValue(IslandField.Right))
            .filter(String::isNotBlank).joinToString(" · ")
    }
    return LiveAppearance(render(text.title.ifBlank { phase.title }),
        render(text.detail.ifBlank { strings.getString(phase.detailRes) }), render(text.nativeChipTemplate(phase)), publicText, island,
        if (wantsElapsed) timer("elapsed") ?: defaultTimer else defaultTimer,
        pureTimer(IslandField.Right), pureTimer(IslandField.StatusValue),
        text.islandIcon, text.highlightLeft, text.highlightRight,
        (listOf(island.getValue(IslandField.SecondaryExtra)) + text.moreSecondary.map(::render)).filter(String::isNotBlank),
        text.moreDetails.map { IslandDetail(render(it.caption), render(it.value)) }
            .filter { it.caption.isNotBlank() || it.value.isNotBlank() },
        text.expandedIcon, slot.entry.personal?.colorArgb ?: slot.entry.automaticAccentArgb(),
        text.expandedGlow, text.expandedGlowArgb, text.expandedQuietToggle)
}

internal fun RuleEvent.liveNotification(
    context: Context,
    now: Instant,
    zone: ZoneId,
    open: PendingIntent,
    toggle: Notification.Action?,
    style: LiveNotificationStyle,
    canPromote: Boolean,
    isTest: Boolean = false,
): Notification {
    val phase = phaseAt(now)
    val strings = context.scheduleResources()
    val phaseLabel = strings.getString(phase.labelRes)
    val options = rule.options
    val appearance = liveAppearance(now, zone, strings)
    val (title, detail, chip, publicText) = appearance
    val expiry = liveEnd(options.liveUntil, options.liveAfterMinutes)
    val chipEnd = liveEnd(options.liveChipUntil, options.liveChipMinutes)
    val showIsland = style == LiveNotificationStyle.XiaomiIsland && now < chipEnd
    val promote = style == LiveNotificationStyle.Native && canPromote && now < chipEnd
    val chronometer = appearance.timer
    val publicTitle = strings.getString(R.string.live_notification)
    val publicBuilder = Notification.Builder(context, CLASS_LIVE)
        .setSmallIcon(R.drawable.ic_class_notification).setContentTitle(publicTitle).setContentText(publicText)
    if (showIsland) {
        // SystemUI can render the public version on a secure lock screen. Give it
        // its own focus payload with only the text intended for the lock screen.
        val image = JSONObject().put("type", 1).put("pic", ISLAND_ICON)
        val left = JSONObject().put("type", 1).put("picInfo", image)
            .put("textInfo", JSONObject().put("title", publicText))
        val island = JSONObject().put("islandProperty", 1)
            .put("islandTimeout", Duration.between(now, chipEnd).seconds.coerceIn(1, 86400))
            .put("bigIslandArea", JSONObject().put("imageTextInfoLeft", left))
            .put("smallIslandArea", JSONObject().put("picInfo", image))
        val params = focusParams(publicText).put("islandFirstFloat", false).put("enableFloat", false)
            .put("baseInfo", JSONObject().put("type", 2).put("title", publicTitle).put("content", publicText))
            .put("param_island", island)
        publicBuilder.setOngoing(true).addExtras(Bundle().apply {
            putString(FOCUS_PARAM, JSONObject().put("param_v2", params).toString())
            putBundle(FOCUS_PICS, islandPictures(context))
        })
    }
    val builder = Notification.Builder(context, CLASS_LIVE)
        .setSmallIcon(R.drawable.ic_class_notification)
        .setContentTitle(title).setContentText(detail).setSubText(phaseLabel)
        .setStyle(Notification.BigTextStyle().bigText(detail))
        .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicBuilder.build())
        .setOnlyAlertOnce(true).setAutoCancel(false).setOngoing(showIsland || promote)
        .setWhen(chronometer.target.toEpochMilli()).setShowWhen(true).setUsesChronometer(true)
        .setChronometerCountDown(chronometer.countdown)
        .setTimeoutAfter(Duration.between(now, expiry).toMillis().coerceAtLeast(1))
    val quietAction = toggle.takeIf { !showIsland || appearance.expandedQuietToggle }
    quietAction?.let(builder::addAction)
    if (Build.VERSION.SDK_INT >= 36 && promote) {
        builder.addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        if (chip.isNotBlank()) builder.setShortCriticalText(chip.take(7))
    }
    if (showIsland) {
        builder.addExtras(focusExtras(context, appearance, now, chipEnd, quietAction, isTest))
    }
    return builder.build()
}

internal fun LiveNotificationStyle.availableOn(context: Context): LiveNotificationStyle =
    if (this == LiveNotificationStyle.XiaomiIsland && (!isXiaomiDevice() || !miuiFocusAllowed(context)))
        LiveNotificationStyle.Native else this

internal fun isXiaomiDevice(manufacturer: String = Build.MANUFACTURER, brand: String = Build.BRAND): Boolean =
    listOf(manufacturer, brand).any { name ->
        name.equals("xiaomi", true) || name.equals("redmi", true) || name.equals("poco", true)
    }

internal fun miuiFocusAllowed(context: Context): Boolean = runCatching {
    Settings.System.getInt(context.contentResolver, "notification_focus_protocol", 0) >= 3 &&
        context.contentResolver.call(
            "content://miui.statusbar.notification.public".toUri(), "canShowFocus", null,
            Bundle().apply { putString("package", context.packageName) },
        )?.getBoolean("canShowFocus", false) == true
}.getOrDefault(false)

private fun focusParams(publicText: String) = JSONObject().put("protocol", 3).put("business", "course_schedule")
    .put("updatable", true).put("ticker", publicText).put("tickerPic", ISLAND_ICON)
    .put("aodTitle", publicText).put("aodPic", ISLAND_ICON)

private fun islandPictures(context: Context) = Bundle().apply {
    putParcelable(ISLAND_ICON, Icon.createWithResource(context, R.drawable.ic_class_notification))
}

private fun focusExtras(
    context: Context,
    appearance: LiveAppearance,
    now: Instant,
    chipEnd: Instant,
    action: Notification.Action?,
    isTest: Boolean,
): Bundle {
    fun image(key: String = ISLAND_ICON) = JSONObject().put("type", 1).put("pic", key)
    fun label(text: String, highlighted: Boolean) = JSONObject().put("title", text)
        .put("showHighlightColor", highlighted)
    val extraDetails = appearance.extraDetails.map { detail ->
        listOf(detail.caption, detail.value).filter(String::isNotBlank).joinToString(" ")
    }
    val secondary = listOf(appearance.extraSecondary.joinToString(" · ")) + extraDetails
    val base = JSONObject().put("type", 2)
        .put("subContent", secondary.filter(String::isNotBlank).joinToString("\n"))
        .put("showDivider", true)
    appearance[IslandField.ExpandedTitle].takeIf(String::isNotBlank)?.let { base.put("title", it) }
    appearance[IslandField.Secondary].takeIf(String::isNotBlank)?.let { base.put("content", it) }
    val hint = JSONObject().put("type", 2)
    appearance[IslandField.StatusLabel].takeIf(String::isNotBlank)?.let { hint.put("content", it) }
    appearance[IslandField.LocationLabel].takeIf(String::isNotBlank)?.let { hint.put("subContent", it) }
    appearance[IslandField.LocationValue].takeIf(String::isNotBlank)?.let { hint.put("subTitle", it) }
    val expandedTimer = appearance.expandedTimer
    if (expandedTimer == null) appearance[IslandField.StatusValue].takeIf(String::isNotBlank)?.let { hint.put("title", it) }
    else hint.put("timerInfo", expandedTimer.encode(now))
    val left = JSONObject().put("type", 1)
        .put("textInfo", label(appearance[IslandField.Left], appearance.highlightLeft))
    if (appearance.icon) left.put("picInfo", image())
    val bigIsland = JSONObject().put("imageTextInfoLeft", left)
    val rightTimer = appearance.rightTimer
    if (rightTimer == null) bigIsland.put("textInfo", label(appearance[IslandField.Right], appearance.highlightRight))
    else bigIsland.put("sameWidthDigitInfo", JSONObject().put("timerInfo", rightTimer.encode(now))
        .put("turnAnim", true).put("showHighlightColor", appearance.highlightRight))
    val island = JSONObject().put("islandProperty", 1)
        .put("islandTimeout", Duration.between(now, chipEnd).seconds.coerceIn(1, 86400))
        .put("bigIslandArea", bigIsland).put("smallIslandArea", JSONObject().put("picInfo", image()))
    val params = focusParams(appearance.publicText).put("islandFirstFloat", isTest).put("enableFloat", isTest)
        .put("baseInfo", base).put("param_island", island)
    if (action != null) hint.put("actionInfo", JSONObject().put("action", ISLAND_ACTION).put("actionTitle", action.title.toString()))
    if (hint.length() > 1) params.put("hintInfo", hint)
    when (appearance.expandedIcon) {
        ExpandedIslandIcon.None -> Unit
        ExpandedIslandIcon.App -> params.put("picInfo", JSONObject().put("type", 1))
        ExpandedIslandIcon.Course -> params.put("picInfo", JSONObject().put("type", 2).put("pic", EXPANDED_ICON))
    }
    if (appearance.expandedGlow) {
        params.put("outEffectSrc", "outer_glow")
        appearance.expandedGlowArgb?.let { argb ->
            params.put("outEffectColor", "#%06X".format(java.util.Locale.ROOT, argb and 0xFFFFFF))
        }
    }
    return Bundle().apply {
        putString(FOCUS_PARAM, JSONObject().put("param_v2", params).toString())
        putBundle(FOCUS_PICS, islandPictures(context).apply {
            if (appearance.expandedIcon == ExpandedIslandIcon.Course) {
                val dot = Bitmap.createBitmap(88, 88, Bitmap.Config.ARGB_8888)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = appearance.courseAccentArgb }
                Canvas(dot).drawCircle(50f, 38f, 16f, paint)
                putParcelable(EXPANDED_ICON, Icon.createWithBitmap(dot))
            }
        })
        if (action != null) putBundle("miui.focus.actions", Bundle().apply { putParcelable(ISLAND_ACTION, action) })
    }
}
