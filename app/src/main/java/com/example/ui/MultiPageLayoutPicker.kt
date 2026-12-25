package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.filled.ViewQuilt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.LayoutQualityTier
import com.example.data.MultiPageLayoutMode
import com.example.data.MultiPageLayoutSpec

@Composable
fun MultiPageLayoutPicker(
    selectedMode: MultiPageLayoutMode,
    pageCount: Int,
    onSelectMode: (MultiPageLayoutMode) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Page Arrangement ($pageCount pages)",
    enabled: Boolean = true,
    tagPrefix: String = "layout_chip"
) {
    val qualityHint = remember(selectedMode, pageCount) {
        MultiPageLayoutSpec.qualityHint(selectedMode, pageCount)
    }

    val tierColor = when (qualityHint.tier) {
        LayoutQualityTier.EXCELLENT -> Color(0xFF2E7D32)
        LayoutQualityTier.GOOD -> MaterialTheme.colorScheme.primary
        LayoutQualityTier.COMPACT -> Color(0xFFE65100)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = qualityHint.tier.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tierColor
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(MultiPageLayoutMode.values().toList()) { mode ->
                val isSelected = mode == selectedMode
                FilterChip(
                    selected = isSelected,
                    enabled = enabled,
                    onClick = { onSelectMode(mode) },
                    leadingIcon = {
                        Icon(
                            imageVector = layoutModeIcon(mode),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = mode.shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    border = if (isSelected) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                    } else {
                        FilterChipDefaults.filterChipBorder(enabled = enabled, selected = false)
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .heightIn(min = 48.dp)
                        .testTag("${tagPrefix}_${mode.name.lowercase()}")
                )
            }
        }

        Text(
            text = qualityHint.summary,
            style = MaterialTheme.typography.labelSmall,
            color = tierColor,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(tierColor.copy(alpha = 0.08f))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

private fun layoutModeIcon(mode: MultiPageLayoutMode): ImageVector = when (mode) {
    MultiPageLayoutMode.AUTO -> Icons.Default.AutoAwesome
    MultiPageLayoutMode.STACK_VERTICAL -> Icons.Default.ViewAgenda
    MultiPageLayoutMode.A4_ID_GRID -> Icons.Default.GridView
    MultiPageLayoutMode.A4_PAGE_GRID -> Icons.Default.ViewQuilt
    MultiPageLayoutMode.SIDE_BY_SIDE -> Icons.Default.ViewColumn
}
