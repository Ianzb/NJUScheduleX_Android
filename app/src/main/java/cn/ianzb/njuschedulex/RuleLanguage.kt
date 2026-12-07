// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.res.Resources
import java.text.Normalizer
import java.time.LocalTime

internal const val MaxRuleSentence = 600

private const val digits = "[0-9零〇一二两三四五六七八九十百千]+"
private const val duration = "(?:半\\s*(?:个\\s*)?(?:小时|钟头)|half an hour|$digits\\s*(?:分钟|分|个?小时|钟头|hours?|hrs?|minutes?|mins?|[hm]\\b)(?:\\s*(?:又|and)?\\s*$digits\\s*(?:分钟|分|minutes?|mins?|m\\b))?)"
private const val chineseClass = "(?:上课|开课|开讲|课|课程|开始)"
private const val englishClass = "(?:(?:my|the|each|every|first|last|morning|afternoon|[0-9]+(?:st|nd|rd|th))\\s+)*class(?: starts?)?"
private val clockPattern = regex("""(?:(凌晨|早上|早晨|上午|中午|下午|傍晚|晚上|夜里)\s*)?($digits)\s*(?::\s*(\d{1,2})|(?:点|时)\s*(半|一刻|三刻|$digits\s*分?)?|(?=\s*[ap]\.?(?:m)\.?\b))\s*([ap]\.?m\.?)?""")
private val numberUnits = regex("""($digits)\s*(个?小时|钟头|hours?|hrs?|h\b|分钟|分|minutes?|mins?|m\b)""")
private val chineseDay = regex("""(?:星期|礼拜|周)\s*([一二三四五六日天1-7])(?:\s*(?:至|到|[-–~])\s*(?:星期|礼拜|周)?\s*([一二三四五六日天1-7])|(\s*(?:[、,和及与/]\s*(?:星期|礼拜|周)?\s*[一二三四五六日天1-7])+))?""")
private val englishDays = listOf("mon(?:day)?", "tue(?:sday)?", "wed(?:nesday)?", "thu(?:rsday)?", "fri(?:day)?", "sat(?:urday)?", "sun(?:day)?")
private val dayPattern = englishDays.joinToString("|")
private val englishDay = regex("""\b($dayPattern)s?(?:\s*(?:to|through|[-–~])\s*($dayPattern)s?)?\b""")

private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
private fun String.normalizeRuleText() = Normalizer.normalize(trim(), Normalizer.Form.NFKC)

private fun String.ruleNumber(): Int? {
    toIntOrNull()?.let { return it }
    val values = "零一二三四五六七八九"
    var total = 0
    var digit = 0
    for (character in this) {
        val unit = when (character) { '十' -> 10; '百' -> 100; '千' -> 1000; else -> 0 }
        if (unit > 0) {
            total += maxOf(1, digit) * unit
            digit = 0
        } else {
            digit = when (character) { '〇' -> 0; '两' -> 2; else -> values.indexOf(character) }
            if (digit < 0) return null
        }
    }
    return total + digit
}

private fun String.ruleMinutes(): Int? {
    if (startsWith("半") || equals("half an hour", true)) return 30
    val parts = numberUnits.findAll(this).toList()
    if (parts.isEmpty()) return null
    return parts.sumOf {
        val number = it.groupValues[1].ruleNumber()?.takeIf { value -> value in 0..1440 } ?: return null
        val unit = it.groupValues[2].lowercase()
        if (unit.contains("小时") || unit == "钟头" || unit.startsWith("h")) number * 60 else number
    }.takeIf { it in 0..1440 }
}

private fun MatchResult.ruleClock(): LocalTime? {
    val (dayPart, rawHour, colonMinute, wordMinute, meridiem) = destructured
    var hour = rawHour.ruleNumber() ?: return null
    val minute = when (wordMinute) {
        "半" -> 30
        "一刻" -> 15
        "三刻" -> 45
        "" -> colonMinute.toIntOrNull() ?: 0
        else -> wordMinute.trimEnd('分').trim().ruleNumber() ?: return null
    }
    when {
        meridiem.isNotEmpty() -> {
            if (hour !in 1..12) return null
            hour = hour % 12 + if (meridiem.startsWith("p", true)) 12 else 0
        }
        dayPart in listOf("下午", "傍晚", "晚上") && hour in 1..11 -> hour += 12
        dayPart == "中午" && hour in 1..6 -> hour += 12
        dayPart == "凌晨" && hour == 12 -> hour = 0
    }
    return if (hour in 0..23 && minute in 0..59) LocalTime.of(hour, minute) else null
}

private fun String.ruleDays(): Set<Int> = buildSet {
    if (regex("""工作日|周一到周五|\bweekdays?\b""").containsMatchIn(this@ruleDays)) addAll(1..5)
    if (regex("""周末|\bweekends?\b""").containsMatchIn(this@ruleDays)) addAll(6..7)
    fun day(value: String) = if (value in listOf("日", "天")) 7 else value.ruleNumber() ?: 0
    fun en(value: String) = englishDays.indexOfFirst { regex(it).matches(value) } + 1
    fun addRange(start: Int, end: Int) {
        if (start in 1..7 && end in 1..7) addAll(if (end >= start) start..end else (start..7) + (1..end))
    }
    for (match in chineseDay.findAll(this@ruleDays)) {
        val (start, end, extra) = match.destructured
        if (end.isBlank()) add(day(start)) else addRange(day(start), day(end))
        regex("[一二三四五六日天1-7]").findAll(extra).forEach { add(day(it.value)) }
    }
    for (match in englishDay.findAll(this@ruleDays)) {
        val (start, end) = match.destructured
        if (end.isBlank()) add(en(start)) else addRange(en(start), en(end))
    }
}

private data class RelativeRuleTiming(val timing: ClassTiming, val minutes: Int)
private data class RelativePhrase(val pattern: Regex, val timing: ClassTiming)

private val relativePhrases = listOf(
    RelativePhrase(regex("""(?:下课|课程结束|课结束)\s*(?:后|之后)\s*($duration)|($duration)\s*(?:after\s+(?:$englishClass|the lesson)(?: ends?)?|(?:后|之后)(?:下课|课程结束))"""), ClassTiming.AfterEnd),
    RelativePhrase(regex("""(?:下课|课程结束|课结束)\s*前\s*($duration)|($duration)\s*before\s+(?:the\s+)?class\s+ends?"""), ClassTiming.BeforeEnd),
    RelativePhrase(regex("""(?:提前|课前|上课前|开课前|开始前)\s*($duration)|($duration)\s*(?:early\b|before\s+(?:$englishClass|the lesson)|前(?:$chineseClass)?)"""), ClassTiming.BeforeStart),
)

private fun relativeTiming(text: String): RelativeRuleTiming? {
    for ((pattern, timing) in relativePhrases) {
        val match = pattern.find(text) ?: continue
        val minutes = match.groupValues.drop(1).firstOrNull(String::isNotBlank)?.ruleMinutes() ?: return null
        return RelativeRuleTiming(timing, minutes)
    }
    return when {
        regex("""下课后|课结束后|\bafter\s+$englishClass\b""").containsMatchIn(text) -> RelativeRuleTiming(ClassTiming.AfterEnd, 0)
        regex("""下课时|下课就|到下课|\bwhen\s+class\s+ends\b|\bat\s+(?:the\s+)?end\s+of\s+class\b""").containsMatchIn(text) -> RelativeRuleTiming(ClassTiming.AtEnd, 0)
        regex("""一上课|上课时|上课就|开课时|开课就|\bwhen\s+class\s+starts\b|\bat\s+(?:the\s+)?start\s+of\s+class\b""").containsMatchIn(text) -> RelativeRuleTiming(ClassTiming.AtStart, 0)
        else -> null
    }
}

private fun String.namedTrigger(): Pair<RuleTrigger, Int?>? {
    val first = regex("""首节|首堂|第\s*[1一]\s*(?:节\s*课|门\s*课)|当天第一节|\bfirst\s+(?:morning\s+|afternoon\s+)?class\b""").containsMatchIn(this)
    val last = regex("""最后\s*(?:一|1)?\s*(?:节|堂|门)?\s*课|\blast\s+(?:morning\s+|afternoon\s+)?class\b""").containsMatchIn(this)
    val morning = regex("""上午|早上|\bmorning\b""").containsMatchIn(this)
    val afternoon = regex("""下午|\bafternoon\b""").containsMatchIn(this)
    if (first || last) return (when {
        first && morning -> RuleTrigger.FirstMorning
        first && afternoon -> RuleTrigger.FirstAfternoon
        first -> RuleTrigger.FirstClass
        morning -> RuleTrigger.LastMorning
        afternoon -> RuleTrigger.LastAfternoon
        else -> RuleTrigger.LastClass
    }) to null
    val index = regex("""第\s*($digits)\s*(?:节\s*课|堂\s*课|门\s*课)|\b(\d{1,2})(?:st|nd|rd|th)\s+class\b|\b(second|third|fourth|fifth)\s+class\b""").find(this)
    if (index != null) {
        val value = index.groupValues.drop(1).first(String::isNotBlank).lowercase()
        return RuleTrigger.NthClass to (value.ruleNumber() ?: listOf("second", "third", "fourth", "fifth").indexOf(value) + 2)
    }
    return if (regex("""每节|每堂|每次上课|每门课|\b(?:every|each)\s+class\b""").containsMatchIn(this)) RuleTrigger.AllClasses to null else null
}

private fun String.ruleWeeks(total: Int): Set<Int>? {
    val range = regex("""第?\s*($digits)\s*(?:周\s*)?(?:到|至|[-–~])\s*第?\s*($digits)\s*周|\bweeks?\s+(\d+)\s*(?:to|through|[-–~])\s*(\d+)\b""").find(this)
    val explicit = range?.groupValues?.drop(1)?.filter(String::isNotBlank)?.map { it.ruleNumber() ?: return null }
    if (explicit != null && (explicit.first() !in 1..total || explicit.last() !in explicit.first()..total)) return null
    val single = regex("""第\s*($digits)\s*周|\bweek\s+(\d+)\b""").findAll(this)
        .mapNotNull { it.groupValues.drop(1).first(String::isNotBlank).ruleNumber() }.toSet()
    if (explicit == null && single.any { it !in 1..total }) return null
    val weeks = explicit?.let { (it.first()..it.last()).toSet() } ?: single
    val odd = regex("""单周|奇数周|\bodd\s+weeks?\b""").containsMatchIn(this)
    val even = regex("""双周|偶数周|\beven\s+weeks?\b""").containsMatchIn(this)
    if (odd == even) return weeks
    return weeks.ifEmpty { (1..total).toSet() }.filter { (it % 2 == 1) == odd }.toSet().takeIf(Set<Int>::isNotEmpty)
}

private data class RuleSummary(val range: SummaryRange, val days: Int = 3, val hours: Int = 6)
private fun String.summaryScope(clock: Boolean): RuleSummary? {
    val window = regex("""(?:接下来|未来|随后)\s*($digits)\s*(?:个?小时)|(\d+)\s*hours?\s*(?:after|ahead)|\bnext\s+(\d+)\s*hours?\b""").find(this)
    if (window != null) {
        val hours = window.groupValues.drop(1).first(String::isNotBlank).ruleNumber()?.takeIf { it in 1..24 } ?: return null
        return RuleSummary(SummaryRange.AfterNotification, hours = hours)
    }
    val comingDays = regex("""(?:接下来|未来)\s*($digits)\s*天|\bnext\s+(\d+)\s*days?\b""").find(this)
    if (comingDays != null) {
        val days = comingDays.groupValues.drop(1).first(String::isNotBlank).ruleNumber()?.takeIf { it in 1..14 } ?: return null
        return RuleSummary(SummaryRange.NextDays, days = days)
    }
    return RuleSummary(when {
        regex("""明天|次日|\btomorrow\b""").containsMatchIn(this) -> SummaryRange.Tomorrow
        regex("""本周|这周|\bthis\s+week\b""").containsMatchIn(this) -> SummaryRange.ThisWeek
        clock || regex("""今天|当天|当日|\btoday\b""").containsMatchIn(this) -> SummaryRange.Today
        else -> SummaryRange.TriggerClass
    })
}

internal fun draftFromLanguage(
    text: String, base: CourseRule, courseNames: List<CourseEntry>, strings: Resources? = null,
    totalWeeks: Int = DefaultTermWeeks, fields: List<SummaryField> = emptyList(), periodCount: Int = 30,
): CourseRule? {
    if (text.isBlank() || text.length > MaxRuleSentence) return null
    val sentence = text.normalizeRuleText()
    val quoted = regex("""[「『“"]([^」』”"]+)[」』”"]""").find(sentence)
    val syntax = quoted?.let { sentence.removeRange(it.range) } ?: sentence
    fun has(pattern: String) = regex(pattern).containsMatchIn(syntax)
    val quiet = has("""静音|静默|勿扰|\b(?:quiet mode|silent mode|do not disturb|mute|silence)\b""")
    val alarm = has("""闹钟|叫醒|起床|响铃|\b(?:alarm|wake me)\b""")
    val live = has("""倒计时|课程实况|实时通知|超级岛|\b(?:countdown|live (?:notification|update))\b""")
    val supplies = has("""携带清单|物品清单|打包|携带物品|要带的物品|\b(?:checklist|packing list|what to bring)\b""")
    val summary = supplies || has("""汇总|总结|\bsummari[sz]e\b""")
    val notification = summary || has("""提醒|通知|\b(?:remind|reminder|notify|notification)\b""")
    val kind = when {
        quiet -> RuleKind.Quiet
        alarm -> RuleKind.Alarm
        live -> RuleKind.Live
        notification -> RuleKind.Reminder
        else -> return null
    }
    if (listOf(quiet, alarm, live).count { it } > 1) return null
    val window = regex("""(${clockPattern.pattern})\s*(?:至|到|[-–~]|to)\s*(${clockPattern.pattern})\s*(?:之间)?\s*(?:开课|开始上课|上课的课)|\bclasses starting between\s*(${clockPattern.pattern})\s*and\s*(${clockPattern.pattern})""").find(syntax)
    val limits = window?.let {
        clockPattern.findAll(it.value).toList().map { match -> match.ruleClock() ?: return null }
            .also { values -> if (values.size != 2 || values[0] >= values[1]) return null }
    }
    val timingText = window?.let { syntax.removeRange(it.range) } ?: syntax
    val quietBoundary = if (quiet) regex("""(?:直到|到(?=下课|课程结束|${clockPattern.pattern})|持续|保持\s*$duration|并?在?(?:下课|课程结束)(?:后|时|前)?.*?(?:恢复|解除)|\b(?:until|for\s+$duration|restore)\b)""").find(timingText)
        ?.takeIf { it.range.first > 0 } else null
    val activation = quietBoundary?.let { timingText.substring(0, it.range.first) } ?: timingText
    val release = quietBoundary?.let { timingText.substring(it.range.first) }
    val releaseClock = release?.let(clockPattern::find)
    val clockMatch = clockPattern.find(activation)
    val hour = regex("""\bat\s+(\d{1,2})(?![\d:.])\b""").find(activation)?.groupValues?.get(1)?.toInt()
    if (hour != null && hour !in 0..23 && clockMatch == null) return null
    val clock = if (clockMatch == null) hour?.let { LocalTime.of(it, 0) } else clockMatch.ruleClock() ?: return null
    val relative = relativeTiming(activation)
    if (relative == null && relativePhrases.any { it.pattern.containsMatchIn(activation) }) return null
    val selected = activation.namedTrigger()
    val clockTrigger = when {
        has("""没课|无课|休息日|\b(?:free days?|days? without class(?:es)?)\b""") -> RuleTrigger.AtTimeOnFreeDay
        has("""有课|上课日|\b(?:class days?|days? with class(?:es)?)\b""") -> RuleTrigger.AtTimeOnClassDay
        else -> RuleTrigger.AtTime
    }
    val fixedAlarm = clock != null && kind == RuleKind.Alarm && selected?.first?.selectsOneClass == true && relative == null
    val previous = base.options
    val trigger = when {
        fixedAlarm -> requireNotNull(selected).first
        clock != null && relative == null -> clockTrigger
        else -> selected?.first ?: previous.trigger.takeUnless { it.usesClock } ?: RuleTrigger.AllClasses
    }
    val weeks = syntax.ruleWeeks(totalWeeks) ?: return null
    val period = regex("""(?:起始节次|从第|\bstarts? in period\s+)\s*($digits)\s*(?:节)?""")
        .find(syntax)?.groupValues?.get(1)?.ruleNumber()
    if (period != null && period !in 1..periodCount) return null
    val releaseRelative = release?.let(::relativeTiming)
    val releaseDurationText = release?.let { regex(duration).find(it)?.value }
    val releaseDuration = releaseDurationText?.ruleMinutes()
    if (releaseDurationText != null && (releaseDuration == null || releaseDuration == 0)) return null
    val quietEnd = when {
        releaseClock != null -> QuietEnd.AtTime
        releaseRelative?.timing == ClassTiming.BeforeEnd -> QuietEnd.BeforeEnd
        releaseRelative?.timing == ClassTiming.AfterEnd && releaseRelative.minutes > 0 -> QuietEnd.AfterEnd
        releaseDuration != null -> QuietEnd.AfterActivation
        trigger.usesClock && quiet -> QuietEnd.AfterActivation
        else -> QuietEnd.AtEnd
    }
    if (releaseClock != null && releaseClock.ruleClock() == null) return null
    val course = courseNames.filter { it.course.name.isNotBlank() && sentence.contains(it.course.name.normalizeRuleText(), true) }
        .groupBy { it.course.name.length }.maxByOrNull { it.key }?.value
    if (course != null && course.size != 1) return null
    val courseId = if (has("""所有课程|全部课程|\ball courses\b""")) null else course?.singleOrNull()?.course?.id ?: base.courseId
    val scope = if (summary && kind == RuleKind.Reminder) sentence.summaryScope(trigger.usesClock) ?: return null else null
    val tokens = if (scope != null) fields.filter {
        it.name.isNotBlank() && sentence.contains(it.name.normalizeRuleText(), ignoreCase = true)
    }.map { it.notificationToken(strings?.getString(R.string.summary_token_prefix) ?: "汇总") } else emptyList()
    val body = if (kind == RuleKind.Reminder && scope == null) quoted?.groupValues?.get(1) ?: regex("""(?:提醒(?:我)?|通知(?:我)?|\bremind me to\s+|\bnotify me to\s+|\bnotification\s*[:：])\s*(.+)""")
        .find(activation)?.groupValues?.get(1)?.trim(' ', ':', '：', '。', '.')?.let { value ->
            relativePhrases.fold(value) { remaining, phrase -> phrase.pattern.replace(remaining, "") }.trim()
        }.orEmpty() else ""
    val message = listOf(body, suppliesToken(strings).takeIf { supplies && scope != null }.orEmpty())
        .plus(tokens).filter(String::isNotBlank).distinct().joinToString("\n")
    if (scope != null && message.isBlank()) return null
    val timing = relative?.timing ?: if (quiet && !has("""课前|上课前|\bbefore\b""")) ClassTiming.AtStart else ClassTiming.BeforeStart
    val preparation = if (kind != RuleKind.Alarm) emptyList() else
        regex("""(?:准备|步行|走路|通勤|预留|缓冲|\bprep(?:aration)?|travel|commute|walk|buffer)\s*:?\s*($duration)""")
            .findAll(activation).toList().map { it.groupValues[1].ruleMinutes() ?: return null }
    val shorthand = regex("""(?:提前|课前)\s*(\d{1,4})(?![\d.:])""").find(activation)?.groupValues?.get(1)?.toInt()
    val minutes = when {
        preparation.isNotEmpty() -> preparation.sum()
        relative != null -> relative.minutes
        shorthand != null -> shorthand
        base.action == kind -> base.minutesBefore()
        kind == RuleKind.Alarm -> base.prepMinutes
        else -> base.leadMinutes
    }
    return base.copy(
        courseId = courseId, kind = kind.name,
        leadMinutes = if (kind == RuleKind.Alarm) base.leadMinutes else minutes,
        prepMinutes = if (kind == RuleKind.Alarm) minutes else base.prepMinutes,
        walkMinutes = 0, bufferMinutes = 0,
        message = message.ifBlank { base.message.takeIf { base.action == kind }.orEmpty() },
        automation = previous.copy(
            trigger = trigger, timing = timing, clock = clock,
            useFixedAlarmTime = fixedAlarm,
            days = syntax.ruleDays().ifEmpty { if (has("""每天|\bdaily\b|\bevery day\b""")) emptySet() else previous.days },
            weeks = weeks.ifEmpty { if (has("""每周|\bevery week\b""")) emptySet() else previous.weeks }, classNumber = selected?.second ?: previous.classNumber,
            ignoreHolidays = if (has("""不考虑节假日|忽略假期|ignore holidays""")) true else previous.ignoreHolidays,
            periods = period?.let(::setOf) ?: previous.periods,
            classStartFrom = limits?.first() ?: previous.classStartFrom,
            classStartUntil = limits?.last() ?: previous.classStartUntil,
            summaryRange = scope?.range ?: previous.summaryRange.takeUnless { trigger.usesClock && it == SummaryRange.TriggerClass } ?: SummaryRange.Today,
            summaryDays = scope?.days ?: previous.summaryDays, summaryHours = scope?.hours ?: previous.summaryHours,
            quietEnd = quietEnd, quietEndMinutes = releaseRelative?.minutes?.takeIf { it > 0 } ?: releaseDuration ?: previous.quietEndMinutes,
            quietEndClock = releaseClock?.ruleClock(),
        ).encode(),
    ).takeIf(CourseRule::isValid)
}
