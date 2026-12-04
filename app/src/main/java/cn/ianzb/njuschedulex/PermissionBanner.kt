// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.annotation.DrawableRes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PermissionBanner(
    title: String, summary: String? = null, enabled: Boolean = true,
    @DrawableRes icon: Int? = null, onClick: () -> Unit,
) {
    val light = MiuixTheme.colorScheme.surface.luminance() > 0.5f
    val blue = if (light) Color(0xFFE8F2FF) else Color(0xFF162E4D)
    val ink = if (light) Color(0xFF15477F) else Color(0xFFC4DEFF)
    ArrowPreference(title = title, summary = summary, enabled = enabled, onClick = onClick,
        titleColor = BasicComponentDefaults.titleColor(color = ink),
        summaryColor = BasicComponentDefaults.summaryColor(color = ink),
        startAction = if (icon == null) null else {
            { Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = ink) }
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = SchedulePageMargin, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp)).background(blue))
}
