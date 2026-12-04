// SPDX-License-Identifier: Apache-2.0

package cn.ianzb.njuschedulex

import androidx.compose.ui.platform.LocalResources
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.squircle.squircleClip
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class LicenseText(private val nameText: String, val file: String, private val titleRes: Int? = null) {
    Project("Apache License 2.0", "Apache-2.0.txt"),
    Apache("Apache License 2.0", "Apache-2.0.txt"),
    CommonMark("commonmark-java · BSD-2-Clause", "CommonMark.txt"),
    MaterialKolor("MaterialKolor · MIT", "MaterialKolor.txt"),
    Shizuku("Shizuku API · MIT", "Shizuku.txt"),
    Notices("", "NOTICES.txt", R.string.third_party_notices);

    fun title(strings: android.content.res.Resources): String = titleRes?.let(strings::getString) ?: nameText
}

private data class Library(val name: String, val details: String, val website: String,
    val license: LicenseText = LicenseText.Apache)

private fun runtimeLibraries(strings: android.content.res.Resources) = listOf(
    Library("Miuix", "0.9.5-rc02 · Apache-2.0", "https://github.com/compose-miuix-ui/miuix"),
    Library(strings.getString(R.string.jetpack_compose_androidx), "Compose 1.13.0-rc01 · Apache-2.0", "https://github.com/androidx/androidx"),
    Library("Room", "2.8.5 · Apache-2.0", "https://developer.android.com/jetpack/androidx/releases/room"),
    Library("commonmark-java", "0.30.0 · BSD-2-Clause", "https://github.com/commonmark/commonmark-java", LicenseText.CommonMark),
    Library("Shizuku API", "13.1.5 · MIT", "https://github.com/RikkaApps/Shizuku-API", LicenseText.Shizuku),
    Library(strings.getString(R.string.compose_multiplatform_androidx), "Apache-2.0", "https://github.com/JetBrains/compose-multiplatform"),
    Library(strings.getString(R.string.kotlin_and_annotations), "Kotlin 2.4.21 · Apache-2.0", "https://github.com/JetBrains/kotlin"),
    Library(strings.getString(R.string.kotlin_coroutines_serialization), "1.9.0 / 1.7.3 · Apache-2.0", "https://github.com/Kotlin"),
    Library("MaterialKolor", "6.0.0 · MIT", "https://github.com/jordond/MaterialKolor", LicenseText.MaterialKolor),
    Library("Material Color Utilities", "Apache-2.0", "https://github.com/material-foundation/material-color-utilities"),
    Library("Poko Annotations", "0.23.2 · Apache-2.0", "https://github.com/drewhamilton/Poko"),
    Library("Guava ListenableFuture", "1.0 · Apache-2.0", "https://github.com/google/guava"),
    Library("JSpecify", "1.0.0 · Apache-2.0", "https://github.com/jspecify/jspecify"),
)

@Composable
internal fun AboutPage(
    openProjectLicense: () -> Unit,
    openThirdParty: () -> Unit,
    onScroll: (Float) -> Unit,
) {
    val strings = LocalResources.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    val padding = LocalSchedulePagePadding.current
    val state = rememberLazyListState()
    val progress by remember {
        derivedStateOf {
            if (state.firstVisibleItemIndex > 0) 1f else {
                val spacer = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "logoSpacer" }?.size ?: 0
                if (spacer == 0) 0f else (state.firstVisibleItemScrollOffset.toFloat() / spacer).coerceIn(0f, 1f)
            }
        }
    }
    val currentScroll by rememberUpdatedState(onScroll)
    LaunchedEffect(state) {
        snapshotFlow { progress }.collect { currentScroll(it) }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.collect { moving ->
            if (!moving && state.firstVisibleItemIndex == 0) {
                val spacer = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "logoSpacer" }?.size ?: 0
                val offset = state.firstVisibleItemScrollOffset
                if (offset > 1 && offset < spacer - 1) {
                    state.animateScrollBy((if (offset >= spacer / 2) spacer - offset else -offset).toFloat())
                }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().padding(top = padding.calculateTopPadding() + 92.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppIcon(
                modifier = Modifier.graphicsLayer {
                    alpha = 1 - ((progress - 0.35f) / 0.15f).coerceIn(0f, 1f)
                }.size(100.dp).squircleClip(cornerRadius = 28.dp))
            Text("NJUScheduleX", modifier = Modifier.graphicsLayer {
                alpha = 1 - ((progress - 0.20f) / 0.15f).coerceIn(0f, 1f)
            }.padding(top = 12.dp, bottom = 5.dp), fontWeight = FontWeight.Bold, fontSize = 35.sp)
            Column(Modifier.graphicsLayer { alpha = 1 - ((progress - 0.05f) / 0.15f).coerceIn(0f, 1f) },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(strings.getString(R.string.app_version, version), color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewport = maxHeight
            LazyColumn(state = state, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = padding.calculateTopPadding())) {
                item(key = "logoSpacer") { Spacer(Modifier.height(326.dp)) }
                item {
                    Column(Modifier.heightIn(min = (viewport - padding.calculateTopPadding()).coerceAtLeast(0.dp))
                        .padding(start = 12.dp, end = 12.dp, bottom = padding.calculateBottomPadding()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Description(strings.getString(R.string.about_tagline))
                        }
                        GlassCard(Modifier.fillMaxWidth()) {
                            val sourceCodeUrl = strings.getString(R.string.about_source_code_url)
                            ArrowPreference(title = strings.getString(R.string.about_author), summary = "Ianzb",
                                startAction = {
                                    Image(painterResource(R.drawable.developer_avatar), contentDescription = null,
                                        modifier = Modifier.size(40.dp).squircleClip(cornerRadius = 12.dp))
                                },
                                onClick = { runCatching { uriHandler.openUri("https://github.com/Ianzb") } })
                            ArrowPreference(title = strings.getString(R.string.about_contributors),
                                onClick = { runCatching { uriHandler.openUri("$sourceCodeUrl/graphs/contributors") } })
                            ArrowPreference(title = strings.getString(R.string.about_source_code),
                                summary = sourceCodeUrl, onClick = { runCatching { uriHandler.openUri(sourceCodeUrl) } })
                        }
                        GlassCard(Modifier.fillMaxWidth()) {
                            ArrowPreference(title = strings.getString(R.string.project_license), summary = "Apache-2.0", onClick = openProjectLicense)
                            ArrowPreference(title = strings.getString(R.string.third_party_acknowledgments), onClick = openThirdParty)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppIcon(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val size = with(LocalDensity.current) { 100.dp.roundToPx() }
    val bitmap = remember(context, size) {
        context.packageManager.getApplicationIcon(context.applicationInfo).toBitmap(size, size).asImageBitmap()
    }
    Image(bitmap, contentDescription = null, modifier = modifier)
}

@Composable
internal fun ThirdPartyPage(openText: (LicenseText, String?) -> Unit) = PageList {
    val strings = LocalResources.current
    Group(strings.getString(R.string.open_source_dependencies)) {
        runtimeLibraries(strings).forEach { library ->
            ArrowPreference(
                title = library.name,
                summary = library.details,
                onClick = { openText(library.license, library.website) },
            )
        }
    }
    Group(strings.getString(R.string.reference_projects)) {
        ArrowPreference(title = "MiuixGuiTemplate", summary = strings.getString(R.string.template_credit),
            onClick = { openText(LicenseText.Notices, "https://github.com/Ianzb/MiuixGuiTemplate") })
        ArrowPreference(title = strings.getString(R.string.ref_nanna_timetable), summary = strings.getString(R.string.nanna_credit),
            onClick = { openText(LicenseText.Notices, "https://github.com/WheretoSleepinNJU/NJU-Class-Shedule-Flutter") })
    }
    Group(strings.getString(R.string.notices)) {
        ArrowPreference(title = strings.getString(R.string.full_third_party_notices), onClick = { openText(LicenseText.Notices, null) })
    }
}

@Composable
internal fun LicensePage(license: LicenseText, website: String?) {
    val strings = LocalResources.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val text by produceState<String?>(initialValue = null, license, strings) {
        value = withContext(Dispatchers.IO) {
            val file = if (license == LicenseText.Notices && strings.configuration.locales[0].language == "en")
                "NOTICES.en.txt" else license.file
            runCatching { context.assets.open("licenses/$file").bufferedReader().use { it.readText() } }
                .getOrDefault(strings.getString(R.string.license_read_error))
        }
    }
    PageList {
        if (website != null) {
            Group(strings.getString(R.string.source)) {
                ArrowPreference(title = strings.getString(R.string.view_upstream), summary = website, onClick = {
                    runCatching { uriHandler.openUri(website) }
                })
            }
        }
        Group(license.title(strings)) {
            val licenseBody = text
            if (licenseBody == null) Description(strings.getString(R.string.reading))
            else SelectionContainer { Description(licenseBody) }
        }
    }
}
