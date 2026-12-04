// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalResources
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class SettingsSection(val label: Int) {
    General(R.string.settings_tab_general), Timetable(R.string.tab_schedule),
    Automation(R.string.rules_reminders), App(R.string.settings_tab_app),
}

private val languages = listOf("", "zh", "en")

@Composable
internal fun SettingsPage(
    section: SettingsSection,
    options: AppOptions,
    table: Timetable?,
    calendarExport: @Composable () -> Unit,
    updateChecking: Boolean,
    onCheckUpdate: () -> Unit,
    onOptions: (AppOptions) -> Unit,
    onTablePicker: () -> Unit,
    onRenameTable: suspend (Long, String) -> Unit,
    onDeleteTable: (Timetable) -> Unit,
    onTermSettings: () -> Unit,
    onWeekDisplay: () -> Unit,
    onCourseFields: () -> Unit,
    onCalendar: () -> Unit,
    onImport: () -> Unit,
    onReimport: () -> Unit,
    onReviewSync: (SchoolSource, IncomingSchedule) -> Unit,
    onBackup: () -> Unit,
    onLiveTest: () -> Unit,
    onIslandPresets: () -> Unit,
    onAdvanced: () -> Unit,
    onAbout: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as ScheduleApplication
    val scope = rememberCoroutineScope()
    val quietAccess = if (section == SettingsSection.Automation) rememberClassQuietAccess() else false
    val padding = LocalSchedulePagePadding.current
    var showChangelog by remember { mutableStateOf(false) }
    var renameTable by rememberSaveable { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val syncTable = table?.takeIf { current ->
        SchoolSource.entries.any { it.name == current.source && it.supportsNativeSync }
    }
    val syncId = syncTable?.id
    var syncEnabled by remember(syncId) { mutableStateOf(syncId?.let { SchoolSync.enabled(app, it) } ?: false) }
    var syncStatus by remember(syncId) { mutableStateOf(syncId?.let { SchoolSync.status(app, it) }) }
    var syncing by remember(syncId) { mutableStateOf(false) }
    DisposableEffect(syncId, section) {
        val stop = syncId?.takeIf { section == SettingsSection.Timetable }?.let { SchoolSync.observeStatus(app, it) { value -> syncStatus = value } }
        onDispose { stop?.invoke() }
    }

    fun fileOperation(success: Int, error: Int, action: suspend () -> Unit) {
        scope.launch {
            working = true
            val message = try {
                action()
                success
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                error
            } finally {
                working = false
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) fileOperation(R.string.file_export_ok, R.string.file_export_error) {
            withContext(Dispatchers.IO) {
                val output = checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                output.bufferedWriter().use { it.write(BackupCodec.encode(BackupFile(options, emptyList(), null))) }
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) fileOperation(R.string.file_import_ok, R.string.file_import_error) {
            val imported = withContext(Dispatchers.IO) {
                val input = checkNotNull(context.contentResolver.openInputStream(uri))
                input.use(BackupCodec::read)
            }
            onOptions(imported.options)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = padding.calculateTopPadding() + 6.dp, bottom = padding.calculateBottomPadding() + 6.dp),
    ) {
        if (section == SettingsSection.Automation && !quietAccess) item(key = "dnd_access_banner") {
            PermissionBanner(stringResource(R.string.allow_dnd), stringResource(R.string.allow_dnd_summary),
                icon = R.drawable.ic_permission_dnd) {
                context.openClassQuietAccess()
            }
        }
        if (section == SettingsSection.General) settingsGroup(R.string.settings_interface,
            SettingsRow(R.string.theme_mode) {
                SettingsDropdown(
                    R.string.theme_mode,
                    listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark, R.string.theme_monet_system,
                        R.string.theme_monet_light, R.string.theme_monet_dark),
                    options.appearance.ordinal,
                ) { onOptions(options.copy(appearance = Appearance.entries[it])) }
            },
            if (options.appearance in listOf(Appearance.Dynamic, Appearance.DynamicLight, Appearance.DynamicDark))
                SettingsRow(R.string.monet_custom_color) {
                    val automaticColor = rememberScheduleTheme(options.appearance, null).currentColors().primary
                    CourseColorPreference(options.monetColor, automaticColor.toArgb(), titleRes = R.string.monet_custom_color,
                        previewColor = { seed -> rememberScheduleTheme(options.appearance, seed).currentColors().primary }) {
                        onOptions(options.copy(monetColor = it))
                    }
                } else null,
            SettingsRow(R.string.custom_background) { BackgroundPreference() },
            SettingsRow(R.string.bottom_bar_style) {
                SettingsDropdown(R.string.bottom_bar_style, listOf(R.string.bottom_bar_style_hyperos, R.string.bottom_bar_style_ios),
                    if (options.liquidDock) 1 else 0, R.string.bottom_bar_style_summary,
                ) { onOptions(options.copy(liquidDock = it == 1)) }
            },
            SettingsRow(R.string.rail_style) {
                val selected = if (!options.wideRail) 0 else if (options.railTop) 1 else 2
                SettingsDropdown(R.string.rail_style, listOf(R.string.rail_style_none, R.string.rail_style_top, R.string.rail_style_left),
                    selected, R.string.rail_style_summary,
                ) { onOptions(options.copy(wideRail = it != 0, railTop = it == 1)) }
            },
            SettingsRow(R.string.blur_enabled) {
                SwitchPreference(
                    title = stringResource(R.string.blur_enabled), summary = stringResource(R.string.blur_enabled_summary),
                    checked = options.blur, onCheckedChange = { onOptions(options.copy(blur = it)) },
                )
            },
        )
        if (section == SettingsSection.General) settingsGroup(R.string.settings_language,
            SettingsRow(R.string.settings_language) {
                SettingsDropdown(R.string.settings_language,
                    listOf(R.string.language_default, R.string.language_zh_cn, R.string.language_en),
                    languages.indexOf(options.language).coerceAtLeast(0),
                ) { onOptions(options.copy(language = languages[it])) }
            },
        )
        if (section == SettingsSection.Timetable) settingsGroup(R.string.settings_timetable,
            SettingsRow(R.string.startup_label) {
                val pages = listOf(
                    3 to R.string.startup_today, 0 to R.string.tab_schedule, 2 to R.string.tab_rules,
                    4 to R.string.tab_settings, 1 to R.string.startup_list,
                )
                SettingsDropdown(R.string.startup_label, pages.map { it.second },
                    pages.indexOfFirst { it.first == options.startup }.coerceAtLeast(0),
                ) { onOptions(options.copy(startup = pages[it].first)) }
            },
            SettingsRow(R.string.pick_table) {
                ArrowPreference(title = stringResource(R.string.pick_table), summary = table?.displayName(androidx.compose.ui.platform.LocalResources.current),
                    onClick = onTablePicker)
            },
            SettingsRow(R.string.rename_timetable) {
                ArrowPreference(title = stringResource(R.string.rename_timetable),
                    enabled = table != null, onClick = { renameTable = true })
            },
            if (table != null) SettingsRow(R.string.table_delete_current) {
                BasicComponent(title = stringResource(R.string.table_delete_current),
                    titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
                    onClick = { onDeleteTable(table) })
            } else null,
            SettingsRow(R.string.term_periods) {
                ArrowPreference(title = stringResource(R.string.term_periods), enabled = table != null, onClick = onTermSettings)
            },
            SettingsRow(R.string.week_grid_settings) {
                ArrowPreference(title = stringResource(R.string.week_grid_settings),
                    summary = stringResource(R.string.week_grid_settings_summary),
                    onClick = onWeekDisplay)
            },
            SettingsRow(R.string.course_field_settings) {
                ArrowPreference(title = stringResource(R.string.course_field_settings),
                    summary = stringResource(R.string.course_field_settings_summary),
                    enabled = table != null, onClick = onCourseFields)
            },
            SettingsRow(R.string.holidays_and_makeup) {
                ArrowPreference(title = stringResource(R.string.holidays_and_makeup),
                    summary = stringResource(R.string.holidays_and_makeup_summary),
                    enabled = table != null, onClick = onCalendar)
            },
            SettingsRow(R.string.import_table) {
                ArrowPreference(title = stringResource(R.string.import_table), onClick = onImport)
            },
        )
        if (section == SettingsSection.Timetable && table != null) settingsGroup(R.string.calendar_export_group,
            SettingsRow(R.string.calendar_export) { calendarExport() },
        )
        if (section == SettingsSection.Timetable && table?.source?.isNotBlank() == true) {
            settingsGroup(R.string.school_sync_group,
                if (syncTable != null) SettingsRow(R.string.school_sync_title) {
                    SwitchPreference(
                        title = stringResource(R.string.school_sync_title), summary = stringResource(R.string.school_sync_summary),
                        checked = syncEnabled, onCheckedChange = {
                            SchoolSync.setEnabled(app, syncTable.id, it)
                            syncEnabled = it
                        },
                    )
                } else null,
                if (syncTable != null) SettingsRow(R.string.school_sync_now) {
                    ArrowPreference(
                        title = stringResource(R.string.school_sync_now),
                        summary = if (syncing) stringResource(R.string.school_sync_running)
                            else syncStatus?.display(androidx.compose.ui.platform.LocalResources.current) ?: stringResource(R.string.school_sync_pending),
                        enabled = !syncing, onClick = {
                            syncing = true
                            scope.launch {
                                try {
                                    app.background.async { SchoolSync.run(app, syncTable) }.await()
                                } finally {
                                    syncing = false
                                }
                            }
                        },
                    )
                } else null,
                if (syncTable != null && (SchoolSync.hasPending(app, syncTable.id) ||
                        syncStatus?.state == SyncState.Review)) SettingsRow(R.string.review_sync_changes) {
                    ArrowPreference(title = stringResource(R.string.review_sync_changes), enabled = !syncing,
                        onClick = {
                            scope.launch {
                                val pending = SchoolSync.pending(app, syncTable.id)
                                if (pending == null) onReimport()
                                else onReviewSync(SchoolSource.valueOf(syncTable.source), pending)
                            }
                        },
                    )
                } else null,
                SettingsRow(R.string.reopen_source) {
                    ArrowPreference(title = stringResource(R.string.reopen_source),
                        summary = if (syncTable == null) stringResource(R.string.school_sync_unavailable) else table.displayName(androidx.compose.ui.platform.LocalResources.current),
                        onClick = onReimport)
                },
            )
        }
        if (section == SettingsSection.Timetable) settingsGroup(R.string.widget_settings,
            SettingsRow(R.string.widget_font_size) {
                NumberPreference(stringResource(R.string.widget_font_size), options.widgetFontSize, widgetFontSizes,
                    label = { "$it sp" }, preview = { WidgetFontPreview(it) }) { onOptions(options.copy(widgetFontSize = it)) }
            },
        )
        if (section == SettingsSection.Automation) settingsGroup(R.string.class_alarm_settings,
            SettingsRow(R.string.class_alarm_mode) {
                SettingsDropdown(R.string.class_alarm_mode,
                    listOf(R.string.class_alarm_in_app, R.string.class_alarm_system_clock),
                    options.classAlarmMode.ordinal, R.string.class_alarm_mode_summary,
                ) { onOptions(options.copy(classAlarmMode = ClassAlarmMode.entries[it])) }
            },
            if (options.classAlarmMode == ClassAlarmMode.SystemClock) SettingsRow(R.string.add_next_system_alarm) {
                SystemAlarmTransferPreference()
            } else null,
        )
        if (section == SettingsSection.Automation) settingsGroup(R.string.class_quiet_rules,
            SettingsRow(R.string.class_quiet_control) {
                SettingsDropdown(R.string.class_quiet_control, ClassQuietControl.entries.map { it.labelRes },
                    options.classQuietControl.ordinal, R.string.class_quiet_control_summary,
                ) { onOptions(options.copy(classQuietControl = ClassQuietControl.entries[it])) }
            },
        )
        if (section == SettingsSection.Automation) settingsGroup(R.string.live_notification_settings,
            SettingsRow(R.string.live_notification_style) {
                SettingsDropdown(R.string.live_notification_style,
                    if (isXiaomiDevice()) listOf(R.string.live_notification_native, R.string.live_notification_xiaomi)
                    else listOf(R.string.live_notification_native),
                    if (isXiaomiDevice()) options.liveNotificationStyle.ordinal else 0,
                    if (isXiaomiDevice()) R.string.live_notification_style_summary else R.string.live_island_device_only,
                ) { onOptions(options.copy(liveNotificationStyle = LiveNotificationStyle.entries[it])) }
            },
            SettingsRow(R.string.island_preset_appearance) {
                ArrowPreference(title = stringResource(R.string.island_preset_appearance),
                    summary = stringResource(if (isXiaomiDevice()) R.string.island_preset_appearance_summary else R.string.live_island_device_only),
                    enabled = isXiaomiDevice(), onClick = onIslandPresets)
            },
            SettingsRow(R.string.live_notification_test) {
                ArrowPreference(title = stringResource(R.string.live_test_title), onClick = onLiveTest)
            },
        )
        if (section == SettingsSection.Automation) settingsGroup(R.string.advanced_settings,
            SettingsRow(R.string.advanced_access) {
                ArrowPreference(title = stringResource(R.string.advanced_settings),
                    summary = stringResource(R.string.advanced_summary), onClick = onAdvanced)
            },
        )
        if (section == SettingsSection.App) settingsGroup(R.string.settings_data,
            SettingsRow(R.string.export_settings) {
                ArrowPreference(
                    title = stringResource(R.string.export_settings), summary = stringResource(R.string.export_settings_summary),
                    enabled = !working, onClick = { export.launch("NJUScheduleX_settings.json") },
                )
            },
            SettingsRow(R.string.import_settings) {
                ArrowPreference(
                    title = stringResource(R.string.import_settings), summary = stringResource(R.string.import_settings_summary),
                    enabled = !working, onClick = { import.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                )
            },
            SettingsRow(R.string.backup_title) {
                ArrowPreference(title = stringResource(R.string.backup_title), summary = stringResource(R.string.backup_summary),
                    onClick = onBackup)
            },
            SettingsRow(R.string.webdav_settings_backup) { WebDavSettingsBackup(options, onOptions) },
        )
        if (section == SettingsSection.App) settingsGroup(R.string.settings_update,
            SettingsRow(R.string.check_update_on_launch) {
                SwitchPreference(
                    title = stringResource(R.string.check_update_on_launch),
                    summary = stringResource(R.string.check_update_on_launch_summary),
                    checked = options.autoUpdate, onCheckedChange = { onOptions(options.copy(autoUpdate = it)) },
                )
            },
            SettingsRow(R.string.check_update) {
                ArrowPreference(
                    title = stringResource(R.string.check_update),
                    summary = if (updateChecking) stringResource(R.string.check_update_checking)
                        else stringResource(R.string.check_update_summary, BuildConfig.VERSION_NAME),
                    enabled = !updateChecking, onClick = onCheckUpdate,
                )
            },
            SettingsRow(R.string.current_changelog) {
                ArrowPreference(title = stringResource(R.string.current_changelog), onClick = { showChangelog = true })
            },
        )
        if (section == SettingsSection.App) settingsGroup(R.string.settings_about,
            SettingsRow(R.string.about_app) { ArrowPreference(title = stringResource(R.string.about_app), onClick = onAbout) },
        )
    }

    RetainedDialog(table.takeIf { renameTable && section == SettingsSection.Timetable }) { current, show, finish ->
        val strings = LocalResources.current
        var name by rememberSaveable(current.id) { mutableStateOf(current.baseName(strings)) }
        var saving by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        val close = { if (!saving) renameTable = false }
        GlassDialog(show = show, onDismissFinished = finish, title = stringResource(R.string.rename_timetable),
            onDismissRequest = close, backdrop = LocalScheduleBackdrop.current, renderInRootScaffold = true) {
            Input(stringResource(R.string.timetable_name), name, glass = true) {
                name = it.take(60)
                failed = false
            }
            if (failed) EditorError(stringResource(R.string.save_failed))
            DialogActions {
                DialogAction(stringResource(R.string.cancel), close, Modifier.weight(1f), enabled = show && !saving)
                DialogAction(stringResource(R.string.save), {
                    saving = true
                    scope.launch {
                        try {
                            onRenameTable(current.id, name.trim())
                            renameTable = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            saving = false
                        }
                    }
                }, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show && !saving && name.isNotBlank())
            }
        }
    }
    RetainedDialog(Unit.takeIf { showChangelog }) { _, show, finish ->
        val notes = remember(context) {
            runCatching {
                val markdown = context.assets.open("changelog.md").bufferedReader().use { it.readText() }
                currentChangelog(markdown, BuildConfig.VERSION_NAME)
            }.getOrDefault("")
        }
        CurrentChangelogDialog(BuildConfig.VERSION_NAME, notes, show, { showChangelog = false }, finish)
    }
}

@Composable
private fun SettingsDropdown(title: Int, choices: List<Int>, selected: Int, summary: Int? = null, onChange: (Int) -> Unit) {
    GlassDropdownPreference(
        title = stringResource(title), summary = summary?.let { stringResource(it) },
        items = choices.map { stringResource(it) }, selectedIndex = selected, onSelectedIndexChange = onChange,
        backdrop = LocalScheduleBackdrop.current, renderInRootScaffold = true,
    )
}
