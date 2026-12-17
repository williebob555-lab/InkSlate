package com.inkslate.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.inkslate.core.DesignConfig

@Composable
fun WorkspaceTabs(labels: List<String>, active: String, choose: (String) -> Unit) {
    val state = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    val config = DesignConfig.current.carousel
    val height = config.tabHeightDp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    LaunchedEffect(active, labels) {
        val index = labels.indexOf(active)
        if (index >= 0 && state.layoutInfo.visibleItemsInfo.none {
                it.index == index && it.offset >= 0 && it.offset + it.size <= state.layoutInfo.viewportEndOffset
            }) state.scrollToItem(index)
    }
    LazyRow(Modifier.fillMaxWidth(), state, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        items(labels.size) { i ->
            val name = labels[i]
            val current = name == active
            Box(Modifier.height(height.dp).widthIn(min = config.tabWidthDp.dp)
                .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                .background(if (current) colors.primaryContainer else colors.surfaceContainer)
                .semantics { selected = current }
                .clickable(role = Role.Tab) { choose(name) }.padding(horizontal = 13.dp),
                contentAlignment = Alignment.Center) {
                Text(name, style = MaterialTheme.typography.labelLarge,
                    color = if (current) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
        }
    }
}
