// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import java.time.Instant
import java.time.ZoneId

internal data class SyncImpact(
    val conflicts: List<Pair<DatedClass, DatedClass>>,
    val removedRuns: List<RuleEvent>,
    val addedRuns: List<RuleEvent>,
)

internal fun syncImpact(before: RuleSnapshot, target: Timetable, changes: List<ImportChange>,
    selected: Set<Int>, overwrite: Map<Int, Set<CourseSyncField>>, now: Instant, zone: ZoneId,
    strings: android.content.res.Resources,
): SyncImpact {
    val locked = before.changes.mapTo(mutableSetOf(), ScheduleChange::meetingId)
    val entries = before.entries.associateByTo(mutableMapOf()) { it.course.id }
    var syntheticId = -1L
    for (index in selected) {
        val change = changes[index]
        if (change.type == Change.Missing) {
            change.local?.course?.id?.let(entries::remove)
        } else {
            val incoming = change.incoming ?: continue
            val (course, meetings, personal) = CourseSourceSync(incoming, change.local, locked).apply(overwrite[index].orEmpty())
            val id = change.local?.course?.id ?: syntheticId--
            val updated = meetings.map { meeting ->
                change.local?.meetings?.firstOrNull { it.withoutIds() == meeting.withoutIds() }
                    ?: meeting.copy(id = syntheticId--, courseId = id)
            }
            entries[id] = CourseEntry(course.copy(id = id, tableId = target.id), updated, personal)
        }
    }
    val after = before.copy(timetable = target, entries = entries.values.toList())
    val today = now.atZone(zone).toLocalDate()
    fun conflicts(state: RuleSnapshot): Map<List<Any>, Pair<DatedClass, DatedClass>> =
        semesterClasses(state.timetable, state.entries, state.changes).filter { it.date >= today }.groupBy { it.date }
            .values.flatMap { day ->
                day.flatMapIndexed { index, a ->
                    day.drop(index + 1).filter { b ->
                        val first = a.lesson
                        val second = b.lesson
                        val firstStart = first.start
                        val secondStart = second.start
                        val firstEnd = first.end
                        val secondEnd = second.end
                        first.slot.entry.course.id != second.slot.entry.course.id &&
                            if (firstStart != null && secondStart != null && firstEnd != null && secondEnd != null)
                                firstStart < secondEnd && secondStart < firstEnd
                            else first.slot.meeting.start <= second.slot.meeting.end &&
                                second.slot.meeting.start <= first.slot.meeting.end
                    }.map { a to it }
                }
            }.associateBy { (a, b) ->
                listOf(a.date) + listOf(a, b).sortedBy { it.lesson.slot.entry.course.id }.flatMap {
                    listOf(it.lesson.slot.entry.course.id, it.lesson.slot.meeting.start, it.lesson.slot.meeting.end,
                        it.lesson.start.toString(), it.lesson.end.toString())
                }
            }
    val end = maxOf(weekMonday(target, target.totalWeeks + 1),
        weekMonday(before.timetable, before.timetable.totalWeeks + 1)).plusDays(2).atStartOfDay(zone).toInstant()
    fun runs(state: RuleSnapshot) = buildEvents(state, now, end, zone, strings).groupBy {
        listOf(it.rule.id, it.trigger, it.starts, it.ends, it.courseSlot?.entry?.course?.id,
            it.courseName, it.courseSlot?.meeting?.place, it.summary)
    }
    val old = runs(before)
    val revised = runs(after)
    fun difference(left: Map<*, List<RuleEvent>>, right: Map<*, List<RuleEvent>>) =
        left.flatMap { (key, rows) -> rows.drop(right[key]?.size ?: 0) }.sortedBy(RuleEvent::trigger)
    return SyncImpact((conflicts(after) - conflicts(before).keys).values.toList(),
        difference(old, revised), difference(revised, old))
}
