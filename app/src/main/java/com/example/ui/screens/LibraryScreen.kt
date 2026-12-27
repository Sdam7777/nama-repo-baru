package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.MangaEntity
import com.example.data.local.ReadingHistoryEntity
import com.example.data.remote.MangaSource
import com.example.ui.components.AssignShelfDialog
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ManageShelvesDialog
import com.example.ui.components.MangaCoverImage
import com.example.ui.components.SelectionActionBar
import com.example.ui.components.StatusPill
import com.example.ui.viewmodel.LibraryFilter
import com.example.ui.viewmodel.LibrarySort
import com.example.ui.viewmodel.LibraryViewModel
import com.example.ui.viewmodel.ReadStatusFilter
import com.example.util.Formatters
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenSeries: (String) -> Unit,
    onContinueReading: (mangaId: String, chapterId: String) -> Unit,
    onOpenSettingsImport: () -> Unit,
    onOpenBrowser: () -> Unit = {},
    onEnsureNotificationPermission: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf("") }
    var showSortMenu by remember { mutableStateOf(false) }
    var showUrlBox by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showManageShelves by remember { mutableStateOf(false) }
    var showAssignShelf by remember { mutableStateOf(false) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    val selectionMode = selectedIds.isNotEmpty()
    val urlBoxVisible = !selectionMode && (showUrlBox || state.mangaList.isEmpty() || state.isLoadingUrl || state.feedbackMessage != null)

    BackHandler(enabled = selectionMode) {
        selectedIds = emptySet()
    }

    if (showManageShelves) {
        ManageShelvesDialog(
            title = "Kelola Rak Katalog",
            shelves = state.customShelves,
            itemCountByShelf = state.itemCountByShelf,
            onAddShelf = viewModel::addShelf,
            onDeleteShelfKeepItems = viewModel::deleteShelfKeepItems,
            onDeleteShelfWithItems = viewModel::deleteShelfWithItems,
            onDismiss = { showManageShelves = false }
        )
    }

    if (showAssignShelf && selectedIds.isNotEmpty()) {
        val currentCommonShelf = state.mangaList
            .filter { it.mangaId in selectedIds }
            .map { it.shelf }
            .distinct()
            .singleOrNull()
        AssignShelfDialog(
            title = "Pindahkan ${selectedIds.size} Judul ke Rak",
            currentShelf = currentCommonShelf,
            shelves = state.customShelves,
            onSelectShelf = { shelf ->
                viewModel.assignShelf(selectedIds.toList(), shelf)
                selectedIds = emptySet()
                showAssignShelf = false
            },
            onCreateAndAssign = { newShelf ->
                viewModel.assignShelf(selectedIds.toList(), newShelf)
                selectedIds = emptySet()
                showAssignShelf = false
            },
            onDismiss = { showAssignShelf = false }
        )
    }

    if (showBulkDeleteConfirm && selectedIds.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteConfirm = false },
            title = { Text("Hapus ${selectedIds.size} Judul?") },
            text = { Text("Metadata dan file offline akan dihapus permanen.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteMangaBatch(selectedIds.toList())
                        selectedIds = emptySet()
                        showBulkDeleteConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_bulk_delete_manga")
                ) {
                    Text("Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteConfirm = false }) { Text("Batal") }
            }
        )
    }

    LaunchedEffect(Unit) {
        viewModel.triggerStartupUpdateCheckIfNeeded(onNewChaptersQueued = onEnsureNotificationPermission)
    }

    LaunchedEffect(state.loadedMangaIdEvent) {
        val targetId = state.loadedMangaIdEvent
        if (targetId != null) {
            urlInput = ""
            viewModel.consumeOpenMangaEvent()
            onOpenSeries(targetId)
        }
    }

    val headerContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            // Branded compact header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (state.totalCatalogCount > 0) {
                            val srcCount = state.sourceCounts.size
                            val srcPart = if (srcCount > 1) " • $srcCount sumber" else ""
                            "${state.mangaList.size} judul • ${state.mangaList.sumOf { it.downloadedChapters }} ch$srcPart"
                        } else {
                            "Katalog Multi-Sumber Offline"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = { viewModel.checkAllUpdatesNow(onNewChaptersQueued = onEnsureNotificationPermission) },
                    enabled = !state.isCheckingUpdates && state.mangaList.isNotEmpty(),
                    modifier = Modifier.testTag("check_all_updates_button")
                ) {
                    if (state.isCheckingUpdates) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Cek update semua manhwa",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onOpenBrowser,
                    modifier = Modifier.testTag("open_browser_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = "Buka Jelajah Web",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = { showUrlBox = !showUrlBox },
                    modifier = Modifier.testTag("toggle_url_input_button")
                ) {
                    Icon(
                        imageVector = if (urlBoxVisible && state.mangaList.isNotEmpty()) {
                            Icons.Rounded.Close
                        } else {
                            Icons.Rounded.Add
                        },
                        contentDescription = "Tambah URL atau ID manga",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                IconButton(
                    onClick = { viewModel.toggleGridView() },
                    modifier = Modifier.testTag("toggle_grid_button")
                ) {
                    Icon(
                        imageVector = if (state.isGridView) {
                            Icons.AutoMirrored.Rounded.ViewList
                        } else {
                            Icons.Rounded.GridView
                        },
                        contentDescription = "Ganti tampilan grid atau daftar",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Box {
                    IconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier.testTag("sort_library_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "Urutkan katalog",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false }
                    ) {
                        LibrarySort.entries.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = option.label,
                                        color = if (option == state.sort) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                },
                                onClick = {
                                    viewModel.setSort(option)
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // Live auto-update check status banner
            AnimatedVisibility(visible = state.updateStatusMessage != null) {
                state.updateStatusMessage?.let { msg ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .testTag("library_update_status_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (state.isCheckingUpdates) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!state.isCheckingUpdates) {
                                TextButton(onClick = viewModel::clearUpdateStatus) {
                                    Text("OK")
                                }
                            }
                        }
                    }
                }
            }

            // Quick URL / UUID input card (auto-collapsed once library has items for cleaner browsing)
            AnimatedVisibility(visible = urlBoxVisible) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .border(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                            shape = RoundedCornerShape(16.dp)
                        )
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.quick_input_hint),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (urlInput.isNotEmpty()) {
                                    IconButton(onClick = { urlInput = "" }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Bersihkan input",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            val clip = clipboard.getClipEntry()?.clipData
                                            val text = if (clip != null && clip.itemCount > 0) {
                                                clip.getItemAt(0)?.text?.toString()
                                            } else null
                                            if (!text.isNullOrBlank()) {
                                                urlInput = text
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("paste_url_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentPaste,
                                        contentDescription = stringResource(R.string.action_paste),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = { if (!state.isLoadingUrl) viewModel.loadFromInput(urlInput) }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_url_input")
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = { viewModel.loadFromInput(urlInput) },
                        enabled = !state.isLoadingUrl,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("load_url_button")
                    ) {
                        if (state.isLoadingUrl) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Mengambil data API…")
                        } else {
                            Text(
                                text = stringResource(R.string.action_load),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }

                    AnimatedVisibility(visible = state.feedbackMessage != null) {
                        state.feedbackMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                    }
                }
            }
            }

            // "Lanjut Baca" Hero Card
            state.latestRead?.let { latest ->
                Spacer(modifier = Modifier.height(14.dp))
                ContinueReadingCard(
                    history = latest,
                    onClick = { onContinueReading(latest.mangaId, latest.chapterId) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Search Bar
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::setSearch,
                placeholder = {
                    Text(
                        text = stringResource(R.string.search_library_hint),
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setSearch("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Hapus pencarian",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_library_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Selection mode toolbar
            AnimatedVisibility(visible = selectionMode) {
                SelectionActionBar(
                    selectedCount = selectedIds.size,
                    totalCount = state.mangaList.size,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onSelectAll = {
                        selectedIds = if (selectedIds.size == state.mangaList.size) {
                            emptySet()
                        } else {
                            state.mangaList.map { it.mangaId }.toSet()
                        }
                    },
                    onToggleFavoriteSelected = {
                        val allFav = state.mangaList
                            .filter { it.mangaId in selectedIds }
                            .all { it.isFavorite }
                        viewModel.setFavoriteBatch(selectedIds.toList(), !allFav)
                        selectedIds = emptySet()
                    },
                    onAssignShelf = { showAssignShelf = true },
                    onDeleteSelected = { showBulkDeleteConfirm = true },
                    onCancel = { selectedIds = emptySet() },
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            // Multi-domain Source Filter Row (shown whenever >=2 domains exist or filter is active)
            val showSourceRow = state.sourceCounts.size >= 2 || state.selectedSource != null
            if (showSourceRow) {
                val sourceOptions = listOf(
                    null to "Semua (${state.totalCatalogCount})",
                    MangaSource.SHINIGAMI to "Shinigami (${state.sourceCounts[MangaSource.SHINIGAMI] ?: 0})",
                    MangaSource.VORATOON to "Voratoon (${state.sourceCounts[MangaSource.VORATOON] ?: 0})",
                    MangaSource.KOMIKU to "Komiku (${state.sourceCounts[MangaSource.KOMIKU] ?: 0})",
                    MangaSource.NHENTAI to "nhentai (${state.sourceCounts[MangaSource.NHENTAI] ?: 0})",
                    MangaSource.DOUJINDESU to "DoujinDesu (${state.sourceCounts[MangaSource.DOUJINDESU] ?: 0})"
                ).filter { (src, _) ->
                    src == null || (state.sourceCounts[src] ?: 0) > 0 || state.selectedSource == src
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (selectionMode) 8.dp else 0.dp)
                        .testTag("source_filter_row")
                ) {
                    items(sourceOptions, key = { it.first ?: "all_sources" }) { (src, label) ->
                        val selected = state.selectedSource == src
                        val chipContainer = when (src) {
                            MangaSource.NHENTAI -> Color(0xFFBE123C).copy(alpha = 0.24f)
                            MangaSource.DOUJINDESU -> Color(0xFF6D28D9).copy(alpha = 0.24f)
                            MangaSource.KOMIKU -> Color(0xFF047857).copy(alpha = 0.24f)
                            MangaSource.VORATOON -> Color(0xFF0284C7).copy(alpha = 0.24f)
                            else -> MaterialTheme.colorScheme.secondaryContainer
                        }
                        val chipLabel = when (src) {
                            MangaSource.NHENTAI -> Color(0xFFFB7185)
                            MangaSource.DOUJINDESU -> Color(0xFFA78BFA)
                            MangaSource.KOMIKU -> Color(0xFF34D399)
                            MangaSource.VORATOON -> Color(0xFF38BDF8)
                            else -> MaterialTheme.colorScheme.onSecondaryContainer
                        }
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.selectSource(src) },
                            label = {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = chipContainer,
                                selectedLabelColor = chipLabel
                            ),
                            modifier = Modifier.testTag("source_chip_${src ?: "all"}")
                        )
                    }
                }
            }

            // Combinable Read-Status Filter Row (Belum Dibaca / Lagi Dibaca / Selesai)
            if (state.totalCatalogCount > 0) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = if (selectionMode && !showSourceRow) 8.dp else 0.dp)
                        .testTag("read_status_filter_row")
                ) {
                    items(
                        items = ReadStatusFilter.entries.filter { it != ReadStatusFilter.ALL || state.readStatusFilter != ReadStatusFilter.ALL },
                        key = { "read_${it.name}" }
                    ) { status ->
                        val selected = state.readStatusFilter == status
                        val count = state.readStatusCounts[status] ?: 0
                        FilterChip(
                            selected = selected,
                            onClick = {
                                viewModel.setReadStatusFilter(
                                    if (selected) ReadStatusFilter.ALL else status
                                )
                            },
                            label = {
                                Text(
                                    text = if (status == ReadStatusFilter.ALL) "Reset Status" else "${status.label} ($count)",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer
                            ),
                            modifier = Modifier.testTag("read_status_chip_${status.name.lowercase()}")
                        )
                    }
                }
            }

            // Filter & Custom Shelf Chips
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
            ) {
                items(LibraryFilter.entries) { filter ->
                    val selected = state.selectedShelf == null && filter == state.filter
                    FilterChip(
                        selected = selected,
                        onClick = { viewModel.setFilter(filter) },
                        leadingIcon = if (filter == LibraryFilter.FAVORITE) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Favorite,
                                    contentDescription = null,
                                    tint = if (selected) MaterialTheme.colorScheme.primary else Color(0xFFF43F5E),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null,
                        label = {
                            Text(
                                text = filter.label,
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                    )
                }
                items(state.customShelves, key = { "shelf_$it" }) { shelf ->
                    val selected = state.selectedShelf == shelf
                    val count = state.itemCountByShelf[shelf] ?: 0
                    FilterChip(
                        selected = selected,
                        onClick = { viewModel.selectShelf(if (selected) null else shelf) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = {
                            Text(
                                text = if (count > 0) "$shelf ($count)" else shelf,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("shelf_chip_$shelf")
                    )
                }
                item(key = "manage_shelves_chip") {
                    FilterChip(
                        selected = false,
                        onClick = { showManageShelves = true },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.CreateNewFolder,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = if (state.customShelves.isEmpty()) "+ Rak" else "Kelola Rak",
                                style = MaterialTheme.typography.labelLarge
                            )
                        },
                        modifier = Modifier.testTag("manage_shelves_chip")
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    val toggleSelection: (String) -> Unit = { id ->
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    if (state.isGridView) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 152.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { headerContent() }

            if (state.mangaList.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyStatePanel(
                        icon = Icons.Rounded.AutoStories,
                        title = stringResource(R.string.empty_library_title),
                        description = stringResource(R.string.empty_library_desc),
                        action = {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onOpenBrowser,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("empty_open_browser_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Public,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Buka Jelajah Web")
                                }
                                TextButton(
                                    onClick = onOpenSettingsImport,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("empty_import_button")
                                ) {
                                    Text(stringResource(R.string.import_saf_library))
                                }
                            }
                        }
                    )
                }
            } else {
                items(
                    items = state.mangaList,
                    key = { it.mangaId },
                    contentType = { "manga_grid_card" }
                ) { manga ->
                    val isSelected = manga.mangaId in selectedIds
                    MangaGridCard(
                        manga = manga,
                        isSelected = isSelected,
                        onClick = {
                            if (selectionMode) toggleSelection(manga.mangaId)
                            else onOpenSeries(manga.mangaId)
                        },
                        onLongClick = { toggleSelection(manga.mangaId) },
                        onToggleFavorite = { viewModel.toggleFavorite(manga) },
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            item(key = "header", contentType = "header") { headerContent() }
            if (state.mangaList.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    EmptyStatePanel(
                        icon = Icons.Rounded.AutoStories,
                        title = stringResource(R.string.empty_library_title),
                        description = stringResource(R.string.empty_library_desc),
                        action = {
                            Button(
                                onClick = onOpenBrowser,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("empty_list_open_browser_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Buka Jelajah Web")
                            }
                        }
                    )
                }
            } else {
                items(
                    items = state.mangaList,
                    key = { it.mangaId },
                    contentType = { "manga_list_row" }
                ) { manga ->
                    val isSelected = manga.mangaId in selectedIds
                    MangaListRow(
                        manga = manga,
                        isSelected = isSelected,
                        onClick = {
                            if (selectionMode) toggleSelection(manga.mangaId)
                            else onOpenSeries(manga.mangaId)
                        },
                        onLongClick = { toggleSelection(manga.mangaId) },
                        onToggleFavorite = { viewModel.toggleFavorite(manga) },
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinueReadingCard(
    history: ReadingHistoryEntity,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                shape = RoundedCornerShape(16.dp)
            )
            .testTag("continue_reading_card")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                            MaterialTheme.colorScheme.surfaceContainer
                        )
                    )
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MangaCoverImage(
                    localPath = history.mangaCoverPath,
                    remoteUrl = history.mangaCoverPath,
                    contentDescription = history.mangaTitle,
                    cornerRadius = 10.dp,
                    modifier = Modifier
                        .width(56.dp)
                        .height(78.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.continue_reading).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = history.mangaTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Chapter ${Formatters.formatChapterNumber(history.chapterNumber)} • Hal ${history.currentPage}/${history.totalPages}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { history.readPercent.coerceIn(0f, 1f) },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.outline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Lanjut membaca",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MangaGridCard(
    manga: MangaEntity,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = if (isSelected) 2.dp else 0.dp,
                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = RoundedCornerShape(14.dp)
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("manga_card_${manga.mangaId}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.70f)
                .clip(RoundedCornerShape(14.dp))
        ) {
            MangaCoverImage(
                localPath = manga.localCoverPath,
                remoteUrl = manga.coverPortraitUrl.ifBlank { manga.coverImageUrl },
                contentDescription = manga.title,
                cornerRadius = 14.dp,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.55f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.85f)
                        )
                    )
            )
            val sourceBadge = MangaSource.shortBadge(manga.source)
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                )
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Dipilih",
                    tint = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .size(24.dp)
                )
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    if (sourceBadge != null) {
                        StatusPill(
                            label = sourceBadge,
                            containerColor = if (manga.source == MangaSource.NHENTAI) {
                                Color(0xFFBE123C).copy(alpha = 0.88f)
                            } else {
                                Color(0xFF6D28D9).copy(alpha = 0.88f)
                            },
                            contentColor = Color.White
                        )
                    }
                    if (manga.unreadNewChapters > 0) {
                        StatusPill(
                            label = "${manga.unreadNewChapters} Baru",
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        )
                    }
                }
            }
            // Top-right always-visible Favorite toggle with full 48dp accessible touch target
            if (!isSelected) {
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .testTag("favorite_toggle_${manga.mangaId}")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.58f))
                    ) {
                        Icon(
                            imageVector = if (manga.isFavorite) {
                                Icons.Rounded.Favorite
                            } else {
                                Icons.Outlined.FavoriteBorder
                            },
                            contentDescription = if (manga.isFavorite) {
                                "Hapus dari favorit"
                            } else {
                                "Tambah ke favorit"
                            },
                            tint = if (manga.isFavorite) Color(0xFFF43F5E) else Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            // Bottom downloaded & shelf indicator (left) + ON/END status pill (right)
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (manga.shelf.isNotBlank()) {
                        Text(
                            text = manga.shelf,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF93C5FD),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.DownloadDone,
                            contentDescription = null,
                            tint = if (manga.downloadedChapters > 0) Color(0xFF34D399) else Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${manga.downloadedChapters}/${manga.totalChapters} Ch",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
                StatusPill(
                    label = if (manga.status == 1) "ON" else "END",
                    containerColor = Color.Black.copy(alpha = 0.65f),
                    contentColor = if (manga.status == 1) Color(0xFF6EE7B7) else Color(0xFFFCD34D)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = manga.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MangaListRow(
    manga: MangaEntity,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = if (isSelected) 1.5.dp else 0.dp,
                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                shape = RoundedCornerShape(14.dp)
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("manga_row_${manga.mangaId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Dipilih",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(22.dp)
                )
            }
            MangaCoverImage(
                localPath = manga.localCoverPath,
                remoteUrl = manga.coverPortraitUrl.ifBlank { manga.coverImageUrl },
                contentDescription = manga.title,
                cornerRadius = 10.dp,
                modifier = Modifier
                    .width(58.dp)
                    .height(82.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = manga.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val sourceBadge = MangaSource.shortBadge(manga.source)
                    if (sourceBadge != null) {
                        StatusPill(
                            label = sourceBadge,
                            containerColor = if (manga.source == MangaSource.NHENTAI) {
                                Color(0xFFBE123C).copy(alpha = 0.88f)
                            } else {
                                Color(0xFF6D28D9).copy(alpha = 0.88f)
                            },
                            contentColor = Color.White
                        )
                    }
                    StatusPill(
                        label = if (manga.status == 1) "Ongoing" else "Selesai",
                        containerColor = if (manga.status == 1) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer
                        },
                        contentColor = if (manga.status == 1) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        }
                    )
                    if (manga.shelf.isNotBlank()) {
                        StatusPill(
                            label = manga.shelf,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = "${manga.downloadedChapters}/${manga.totalChapters} ch",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (manga.storageBytes > 0L) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = Formatters.formatBytes(manga.storageBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = if (manga.isFavorite) "Hapus dari favorit" else "Tambah ke favorit",
                    tint = if (manga.isFavorite) Color(0xFFF43F5E) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.size(20.dp)
                )
            }
            if (manga.unreadNewChapters > 0) {
                StatusPill(
                    label = "${manga.unreadNewChapters}",
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White
                )
            }
        }
    }
}
