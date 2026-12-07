// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun modelErrorMessage(error: Exception): Int = when (error) {
    is RuleModelUnsupported -> R.string.rule_model_unsupported
    is RuleModelResponseError -> R.string.rule_model_bad_response
    is RuleModelHttpError -> when (error.status) {
        401, 403 -> R.string.rule_model_auth_failed
        404 -> R.string.rule_model_not_found
        429 -> R.string.rule_model_rate_limit
        else -> R.string.rule_model_failed
    }
    else -> R.string.rule_model_failed
}

@Composable
internal fun rememberRuleModelConfig(): RuleModelConfig {
    val context = LocalContext.current
    val prefs = remember(context) { context.ruleModelPreferences() }
    var config by remember(prefs) { mutableStateOf(context.ruleModelConfig()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> config = context.ruleModelConfig() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        config = context.ruleModelConfig()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return config
}

@Composable
internal fun RuleModelPreference(open: () -> Unit) {
    val strings = LocalResources.current
    val config = rememberRuleModelConfig()
    ArrowPreference(
        title = strings.getString(R.string.rule_model_title),
        summary = config.model.takeIf { config.enabled && it.isNotBlank() }
            ?: strings.getString(R.string.rule_model_disabled),
        onClick = open,
    )
}

@Composable
internal fun RuleModelSettingsPage(onSaved: () -> Unit) = PageList {
    val context = LocalContext.current
    val strings = LocalResources.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val saved = remember(context) { context.ruleModelConfig() }
    val address = rememberTextFieldState(saved.address)
    val model = rememberTextFieldState(saved.model)
    // Keep the draft secret in memory rather than Android's saved instance state.
    val apiKey = remember { TextFieldState() }
    var enabled by rememberSaveable { mutableStateOf(saved.enabled) }
    var savedKey by remember { mutableStateOf("") }
    var loadingKey by remember { mutableStateOf(true) }
    var keyLoadFailed by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    val config = RuleModelConfig(address.text.toString().trim(), model.text.toString().trim(), enabled)
    val key = apiKey.text.toString().trim()
    val dirty = config != saved || key != savedKey

    LaunchedEffect(context, saved) {
        try {
            savedKey = withContext(Dispatchers.IO) { saved.loadKey(context) }
            apiKey.setTextAndPlaceCursorAtEnd(savedKey)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            keyLoadFailed = true
        } finally {
            loadingKey = false
        }
    }
    LaunchedEffect(config, key) { status = 0 }

    fun submit(test: Boolean) {
        if (working || loadingKey) return
        focus.clearFocus()
        val valid = runCatching {
            ruleModelEndpoint(config.address)
            if (test || enabled) config.target()
        }.isSuccess
        if (!valid) {
            status = R.string.rule_model_invalid_settings
            return
        }
        status = 0
        testing = test
        working = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (test) {
                        val response = RuleModelClient().generate(config, key, "Set an alarm every weekday at 7:30 a.m.")
                        modelRuleDraft(response, RulePreset.Custom.newRule(0), emptyList(), emptyList(), 18, 12)
                    } else config.save(context, key)
                }
                if (test) status = R.string.rule_model_test_ok else onSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                status = if (test) modelErrorMessage(error) else R.string.save_failed
            } finally {
                working = false
                testing = false
            }
        }
    }

    Group(strings.getString(R.string.rule_model_connection)) {
        SwitchPreference(title = strings.getString(R.string.rule_model_enable),
            summary = strings.getString(R.string.rule_model_enable_summary), checked = enabled,
            onCheckedChange = { enabled = it }, enabled = !working)
        FormFields {
            TextField(state = address, label = strings.getString(R.string.rule_model_address),
                modifier = Modifier.fillMaxWidth(), enabled = !working, lineLimits = TextFieldLineLimits.SingleLine,
                inputTransformation = InputTransformation.maxLengthTrim(500),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            TextField(state = model, label = strings.getString(R.string.rule_model_name),
                modifier = Modifier.fillMaxWidth(), enabled = !working, lineLimits = TextFieldLineLimits.SingleLine,
                inputTransformation = InputTransformation.maxLengthTrim(160))
        }
    }
    Group(strings.getString(R.string.rule_model_credentials)) {
        FormFields {
            TextField(state = apiKey, label = strings.getString(R.string.rule_model_key),
                modifier = Modifier.fillMaxWidth().semantics { password() },
                enabled = !working && !loadingKey, lineLimits = TextFieldLineLimits.SingleLine,
                inputTransformation = InputTransformation.maxLengthTrim(4096),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                outputTransformation = { replace(0, length, "•".repeat(length)) })
            Text(strings.getString(when {
                loadingKey -> R.string.processing
                keyLoadFailed && key.isEmpty() -> R.string.rule_model_key_unavailable
                else -> R.string.rule_model_key_help
            }),
                modifier = Modifier.padding(horizontal = 4.dp), style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
    PageAction(strings.getString(if (testing) R.string.processing else R.string.rule_model_test), ScheduleIcons.Refresh,
        enabled = !working && !loadingKey && model.text.isNotBlank()) { submit(test = true) }

    if (status == R.string.rule_model_test_ok) {
        Text(strings.getString(status),
            Modifier.padding(horizontal = SchedulePageMargin + 4.dp, vertical = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            color = MiuixTheme.colorScheme.primary, style = MiuixTheme.textStyles.body2)
    } else if (status != 0) {
        FieldError(strings.getString(status), Modifier.padding(horizontal = SchedulePageMargin + 4.dp))
    }
    RegisterEditorActions(dirty = dirty, busy = working, canSave = dirty && !loadingKey) { submit(test = false) }
}
