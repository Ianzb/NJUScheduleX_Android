// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
internal fun CourseFilePicker(onRead: (CourseFileSource, IncomingSchedule) -> Unit) {
    val strings = LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by rememberSaveable { mutableStateOf(CourseFileSource.WakeUp) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val selected = source
        busy = true
        feedback = ""
        scope.launch {
            try {
                val schedule = withContext(Dispatchers.IO) {
                    val data = checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readNBytes(4_000_001) }
                    require(data.size <= 4_000_000)
                    val calendarName = if (selected == CourseFileSource.Ics) {
                        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }
                            ?.replace(Regex("\\.ics$", RegexOption.IGNORE_CASE), "").orEmpty()
                            .ifBlank { strings.getString(R.string.calendar_import_default_name) }
                    } else ""
                    readCourseFile(selected, data.toString(Charsets.UTF_8), calendarName)
                }
                onRead(selected, schedule)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                feedback = if (failure is CalendarTooManyPeriods) strings.getString(R.string.calendar_import_too_many_periods)
                    else strings.getString(R.string.course_file_read_failed, strings.getString(selected.labelRes))
            } finally {
                busy = false
            }
        }
    }
    Group(strings.getString(R.string.import_from_file)) {
        CourseFileSource.entries.forEach { item ->
            ArrowPreference(title = strings.getString(item.labelRes), summary = strings.getString(item.descriptionRes), enabled = !busy, onClick = {
                source = item
                picker.launch(arrayOf("*/*"))
            })
        }
        if (busy) Description(strings.getString(R.string.reading_course_file))
        if (feedback.isNotBlank()) Description(feedback)
    }
}
