// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun CurrentChangelogDialog(version: String, notes: String, show: Boolean, close: () -> Unit, finish: () -> Unit) {
    GlassDialog(
        show = show,
        title = stringResource(R.string.current_changelog),
        summary = stringResource(R.string.check_update_summary, version),
        onDismissRequest = close,
        onDismissFinished = finish,
        backdrop = LocalScheduleBackdrop.current,
        renderInRootScaffold = true,
    ) {
        if (notes.isBlank()) {
            BasicText(
                text = stringResource(R.string.current_changelog_unavailable),
                style = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary),
            )
        } else {
            UpdateMarkdown(notes)
        }
        DialogActions {
            DialogAction(stringResource(R.string.changelog_confirm), close, Modifier.weight(1f), GlassDialogButtonRole.Primary, enabled = show)
        }
    }
}

internal fun currentChangelog(markdown: String, version: String): String {
    val headings = Regex("""^##[ 	]+v?(\S+)[ 	]*$""", RegexOption.MULTILINE)
    val current = headings.findAll(markdown).firstOrNull { it.groupValues[1] == version } ?: return ""
    val start = current.range.last + 1
    val end = headings.find(markdown, start)?.range?.first ?: markdown.length
    return markdown.substring(start, end).trim()
}

private val markdownParser = Parser.builder().build()
private val markdownRenderer = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build()

@Composable
internal fun UpdateMarkdown(markdown: String) {
    val linkColor = MiuixTheme.colorScheme.primary
    val text = remember(markdown, linkColor) {
        val html = markdownRenderer.render(markdownParser.parse(markdown))
            .replace("<code>", "<tt>")
            .replace("</code>", "</tt>")
        AnnotatedString.fromHtml(
            html,
            linkStyles = TextLinkStyles(
                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
            ),
        )
    }
    BasicText(
        text = text,
        style = MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 240.dp)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 12.dp),
    )
}
