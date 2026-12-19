package com.example.ui.screens

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.AnnotatedString
import com.example.data.local.BuiltInReferenceCard
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.GuideCategory
import com.example.data.model.GuidePriority
import com.example.data.model.ReadyReferenceCard
import com.example.data.model.SurvivalGuideEntity
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.guideBannerResId
import com.example.ui.components.guideCategoryIcon
import com.example.ui.theme.HeroOnImagePrimary
import com.example.ui.theme.LocalFieldsteadStatusColors

const val GUIDE_FILTER_ALL = "ALL"
const val GUIDE_FILTER_SAVED = "SAVED"

@Composable
fun GuidesSearchField(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    placeholderText: String = stringResource(R.string.guides_search_placeholder),
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchQueryChange,
        modifier = modifier
            .fillMaxWidth()
            .testTag("guides_search_input"),
        placeholder = {
            Text(
                text = placeholderText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        },
        trailingIcon = {
            if (searchQuery.isNotEmpty()) {
                IconButton(
                    onClick = { onSearchQueryChange("") },
                    modifier = Modifier.testTag("guides_clear_search_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.cd_clear_search),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        )
    )
}

@Composable
fun GuidesCategoryFilterRow(
    guides: List<SurvivalGuideEntity>,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            FilterChip(
                selected = selectedFilter == GUIDE_FILTER_ALL,
                onClick = { onSelectFilter(GUIDE_FILTER_ALL) },
                label = { Text("All (${guides.size})") },
                modifier = Modifier.testTag("guide_filter_all"),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
        item {
            val savedCount = guides.count { it.isBookmarked }
            FilterChip(
                selected = selectedFilter == GUIDE_FILTER_SAVED,
                onClick = { onSelectFilter(GUIDE_FILTER_SAVED) },
                label = { Text("Saved ($savedCount)") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Bookmark,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.testTag("guide_filter_saved"),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
        items(GuideCategory.entries) { category ->
            FilterChip(
                selected = selectedFilter == category.name,
                onClick = { onSelectFilter(category.name) },
                label = { Text(category.label) },
                modifier = Modifier.testTag("guide_filter_${category.name.lowercase()}"),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    }
}

@Composable
fun GuidesManualsList(
    guides: List<SurvivalGuideEntity>,
    listState: LazyListState = rememberLazyListState(),
    onOpenGuide: (String) -> Unit,
    onToggleBookmark: (SurvivalGuideEntity) -> Unit,
    onResetFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (guides.isEmpty()) {
            Box(modifier = Modifier.widthIn(max = 840.dp).padding(16.dp)) {
                FieldEmptyState(
                    icon = Icons.Filled.MenuBook,
                    title = stringResource(R.string.guides_empty_title),
                    subtitle = stringResource(R.string.guides_empty_subtitle),
                    actionLabel = "Reset Filters",
                    onAction = onResetFilters
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(guides, key = { it.id }) { guide ->
                    SurvivalGuideListCard(
                        guide = guide,
                        onClick = { onOpenGuide(guide.id) },
                        onToggleBookmark = { onToggleBookmark(guide) }
                    )
                }
            }
        }
    }
}

@Composable
fun ReferenceCardsList(
    cards: List<ReadyReferenceCard>,
    listState: LazyListState = rememberLazyListState(),
    onEdit: (ReadyReferenceCard) -> Unit,
    onDelete: (Long) -> Unit,
    onAddCard: () -> Unit,
    builtInCards: List<BuiltInReferenceCard> = emptyList(),
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (cards.isEmpty() && builtInCards.isEmpty()) {
            Box(modifier = Modifier.widthIn(max = 840.dp).padding(16.dp)) {
                FieldEmptyState(
                    icon = Icons.Filled.MenuBook,
                    title = "No household reference cards",
                    subtitle = "Add shutoff instructions, well pump resets, or local procedures. Syncs with your Ready server.",
                    actionLabel = "Add Reference Card",
                    onAction = onAddCard
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Built-in cards first (read-only, same as the web Field tools → Reference), then the household's own.
                items(builtInCards, key = { "builtin_${it.key}" }) { card ->
                    BuiltInReferenceCardItem(card)
                }
                if (cards.isEmpty()) {
                    item(key = "own_cards_empty") {
                        OutlinedButton(onClick = onAddCard, modifier = Modifier.fillMaxWidth()) {
                            Text("Add your own card (gas shut-off, well pump reset…)")
                        }
                    }
                }
                items(cards, key = { it.id }) { card ->
                    ReferenceCardItem(
                        card = card,
                        onEdit = { onEdit(card) },
                        onDelete = { onDelete(card.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BuiltInReferenceCardItem(card: BuiltInReferenceCard) {
    var expanded by rememberSaveable(card.key) { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable { expanded = !expanded }
            .testTag("builtin_reference_${card.key}"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = card.icon, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = card.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (expanded) {
                Text(
                    text = markdownLite(card.body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** **bold**, "- " bullets and "1. " lines, the subset reference cards use. */
internal fun markdownLite(text: String): AnnotatedString = buildAnnotatedString {
    text.lines().forEachIndexed { i, raw ->
        if (i > 0) append("\n")
        val line = if (raw.startsWith("- ")) "•  " + raw.removePrefix("- ") else raw
        val parts = line.split("**")
        parts.forEachIndexed { idx, part ->
            if (idx % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } else append(part)
        }
    }
}

@Composable
private fun ReferenceCardItem(
    card: ReadyReferenceCard,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val statusColors = LocalFieldsteadStatusColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onEdit),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(text = card.icon, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = card.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (card.isDirty) {
                    StatusPillBadge(
                        text = "QUEUED",
                        contentColor = statusColors.warning,
                        containerColor = statusColors.warningContainer
                    )
                }
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.testTag("reference_card_edit_${card.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = "Edit reference card",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Delete reference card",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Text(
                text = markdownLite(card.body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun ReferenceCardEditorDialog(
    initial: ReadyReferenceCard?,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var title by remember(initial?.id) { mutableStateOf(initial?.title ?: "") }
    var icon by remember(initial?.id) { mutableStateOf(initial?.icon ?: "📘") }
    var body by remember(initial?.id) { mutableStateOf(initial?.body ?: "") }
    var error by remember { mutableStateOf(false) }
    val iconPresets = listOf("📘", "🔧", "⚡", "💧", "🩺", "📻", "🔥", "🚪", "🗺️", "📋")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Household Reference Card" else "Edit Reference Card") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(iconPresets) { preset ->
                        FilterChip(
                            selected = icon == preset,
                            onClick = { icon = preset },
                            label = { Text(preset) }
                        )
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; error = false },
                    label = { Text("Title *") },
                    placeholder = { Text("e.g., Main Gas & Water Shutoffs") },
                    isError = error,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it; error = false },
                    label = { Text("Instructions *") },
                    placeholder = { Text("Step-by-step household procedure…") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isBlank() || body.isBlank()) error = true
                    else onSave(title, icon.ifBlank { "📘" }, body)
                }
            ) {
                Text("Save Offline")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun SurvivalGuideListCard(
    guide: SurvivalGuideEntity,
    onClick: () -> Unit,
    onToggleBookmark: () -> Unit
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val priority = guide.guidePriority()
    val (priorityFg, priorityBg) = when (priority) {
        GuidePriority.CRITICAL -> statusColors.critical to statusColors.criticalContainer
        GuidePriority.ESSENTIAL -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        GuidePriority.FIELD_SKILL -> MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.secondaryContainer
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .testTag("guide_card_${guide.id}"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
            ) {
                Image(
                    painter = painterResource(id = guideBannerResId(guide.bannerKey)),
                    contentDescription = stringResource(R.string.cd_guide_banner),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(listOf(Color(0x330F1410), Color(0xD90F1410)))
                        )
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 8.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPillBadge(text = priority.label, contentColor = priorityFg, containerColor = priorityBg)

                    IconButton(
                        onClick = onToggleBookmark,
                        modifier = Modifier.testTag("guide_bookmark_${guide.id}")
                    ) {
                        Icon(
                            imageVector = if (guide.isBookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                            contentDescription = stringResource(
                                if (guide.isBookmarked) R.string.guide_bookmark_remove
                                else R.string.guide_bookmark_add
                            ),
                            tint = if (guide.isBookmarked) MaterialTheme.colorScheme.primary else HeroOnImagePrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = guideCategoryIcon(guide.guideCategory()),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "${guide.guideCategory().label.uppercase()} • ${guide.readMinutes} MIN READ",
                        style = MaterialTheme.typography.labelSmall,
                        color = HeroOnImagePrimary
                    )
                    if (guide.isReviewed) {
                        Spacer(modifier = Modifier.weight(1f))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = statusColors.ready,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "REVIEWED",
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColors.ready
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = guide.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = guide.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
