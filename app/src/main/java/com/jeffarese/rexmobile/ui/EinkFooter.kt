package com.jeffarese.rexmobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Folded bottom input bar, matching [CollapsedHeader] at the top of the terminal:
 * takes just one thin 28dp row and unfolds with a single tap anywhere on it.
 */
@Composable
internal fun CollapsedFooter(
    draft: String,
    working: Boolean,
    onExpand: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Rex.surface)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = Rex.divider)
        Row(
            Modifier
                .fillMaxWidth()
                .reachingTap(drawn = 28.dp, onClickLabel = "展開底部輸入欄", onClick = onExpand)
                .padding(start = 16.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label = when {
                draft.isNotBlank() -> "草稿：${draft.replace('\n', ' ').trim()}"
                working -> "執行中… · 點此展開輸入欄"
                else -> "點此展開輸入欄"
            }
            Text(
                label,
                color = if (draft.isNotBlank()) Rex.text else Rex.textDim,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Outlined.ExpandLess, "展開底部輸入欄", tint = Rex.textDim, modifier = Modifier.size(18.dp))
        }
    }
}

/** Slim top handle above the expanded InputPanel for one-tap folding. */
@Composable
internal fun FooterCollapseHandle(onCollapse: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "收起底部輸入欄", onClick = onCollapse)
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .padding(horizontal = 16.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(28.dp).height(3.dp).clip(RoundedCornerShape(999.dp)).background(Rex.divider))
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Outlined.ExpandMore, "收起底部輸入欄", tint = Rex.textDim, modifier = Modifier.size(16.dp))
        }
    }
}
