package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.ChapterEntity
import com.example.data.local.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.data.remote.MangaSource
import com.example.ui.components.MangaCoverImage
import com.example.ui.components.StatusPill
import com.example.ui.viewmodel.SeriesDetailViewModel
import com.example.util.Formatters

private enum class ChapterFilter(val label: String) {
    ALL("Semua"),
    UNREAD("Belum"),
    DOWNLOADED("Unduh")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SeriesDetailScreen(
    viewModel: SeriesDetailViewModel,
    onBack: () -> Unit,
    onReadChapter: (mangaId: String, chapterId: String) -> Unit,
    onEnsureNotificationPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var expandSynopsis by remember { mutableStateOf(false) }
    var showBatchPanel by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var chapterFilter by remember { mutableStateOf(ChapterFilter.ALL) }
    var chapterSearch by remember { mutableStateOf("") }
    var rangeFrom by remember { mutableStateOf("") }
    var rangeTo by remember { mutableStateOf("") }

    val manga = state.manga
    val cleanSynopsis = remember(manga?.description) {
        Formatters.cleanSynopsis(manga?.description.orEmpty())
    }

    val filteredChapters = remember(state.chapters, chapterFilter, chapterSearch) {
        val q = chapterSearch.trim()
        state.chapters.filter { ch ->
            val matchFilter = when (chapterFilter) {
                ChapterFilter.ALL -> true
                ChapterFilter.UNREAD -> !ch.isRead
                ChapterFilter.DOWNLOADED -> ch.isDownloaded
            }
            val matchSearch = q.isEmpty() ||
                Formatters.formatChapterNumber(ch.chapterNumber).contains(q, ignoreCase = true) ||
                ch.title.contains(q, ignoreCase = true)
            matchFilter && matchSearch
        }
    }

    val unreadCount = remember(state.chapters) { state.chapters.count { !it.isRead } }
    val downloadedCount = remember(state.chapters) { state.chapters.count { it.isDownloaded } }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 32.dp),
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        item {
            Box(modifier = Modifier.fillMaxWidth()) {
                // Soft atmospheric top backdrop
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
                                    MaterialTheme.colorScheme.background
                                )
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp)
                ) {
                    // Compact Top Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("detail_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Kembali"
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        if (manga != null) {
                            IconButton(
                                onClick = { viewModel.toggleFavorite() },
                                modifier = Modifier.testTag("detail_favorite_button")
                            ) {
                                Icon(
                                    imageVector = if (manga.isFavorite) {
                                        Icons.Rounded.Favorite
                                    } else {
                                        Icons.Outlined.FavoriteBorder
                                    },
                                    contentDescription = if (manga.isFavorite) "Hapus favorit" else "Favoritkan",
                                    tint = if (manga.isFavorite) {
                                        Color(0xFFF43F5E)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                        IconButton(
                            onClick = { viewModel.checkUpdates() },
                            enabled = !state.isRefreshing,
                            modifier = Modifier.testTag("check_updates_button")
                        ) {
                            if (state.isRefreshing) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Cek update"
                                )
                            }
                        }
                        Box {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier.testTag("detail_more_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "Opsi lain"
                                )
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Tandai semua dibaca") },
                                    leadingIcon = { Icon(Icons.Rounded.DoneAll, null) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.markAllRead()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Tandai belum dibaca") },
                                    leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.markAllUnread()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Hapus unduhan terbaca") },
                                    leadingIcon = { Icon(Icons.Rounded.CleaningServices, null) },
                                    onClick = {
                                        showMoreMenu = false
                                        viewModel.deleteReadDownloads()
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    if (manga != null) {
                        // Hero header
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            MangaCoverImage(
                                localPath = manga.localCoverPath,
                                remoteUrl = manga.coverPortraitUrl.ifBlank { manga.coverImageUrl },
                                contentDescription = manga.title,
                                cornerRadius = 14.dp,
                                modifier = Modifier
                                    .width(108.dp)
                                    .height(156.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = manga.title,
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    StatusPill(
                                        label = MangaSource.label(manga.source),
                                        containerColor = when (manga.source) {
                                            MangaSource.NHENTAI -> Color(0xFFBE123C).copy(alpha = 0.22f)
                                            MangaSource.DOUJINDESU -> Color(0xFF6D28D9).copy(alpha = 0.22f)
                                            MangaSource.KOMIKU -> Color(0xFF047857).copy(alpha = 0.22f)
                                            MangaSource.VORATOON -> Color(0xFF0284C7).copy(alpha = 0.22f)
                                            else -> MaterialTheme.colorScheme.primaryContainer
                                        },
                                        contentColor = when (manga.source) {
                                            MangaSource.NHENTAI -> Color(0xFFFB7185)
                                            MangaSource.DOUJINDESU -> Color(0xFFA78BFA)
                                            MangaSource.KOMIKU -> Color(0xFF34D399)
                                            MangaSource.VORATOON -> Color(0xFF38BDF8)
                                            else -> MaterialTheme.colorScheme.primary
                                        }
                                    )
                                    StatusPill(
                                        label = if (manga.status == 1) "Ongoing" else "Tamat",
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
                                    if (manga.userRate > 0.0) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(top = 2.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Star,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.tertiary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Text(
                                                text = String.format(java.util.Locale.US, "%.1f", manga.userRate),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onBackground
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                val sizePart = if (manga.storageBytes > 0L) {
                                    " • ${Formatters.formatBytes(manga.storageBytes)}"
                                } else ""
                                Text(
                                    text = "${manga.downloadedChapters}/${manga.totalChapters} ch$sizePart",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (unreadCount > 0 && unreadCount < state.chapters.size) {
                                    Text(
                                        text = "$unreadCount belum dibaca",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                Spacer(modifier = Modifier.height(12.dp))

                                val resumeChapter = state.chapters.firstOrNull { it.chapterId == manga.lastReadChapterId }
                                    ?: state.chapters.filter { !it.isRead }.minByOrNull { it.chapterNumber }
                                    ?: state.chapters.filter { it.isDownloaded }.minByOrNull { it.chapterNumber }
                                    ?: state.chapters.minByOrNull { it.chapterNumber }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (resumeChapter != null) {
                                        Button(
                                            onClick = { onReadChapter(manga.mangaId, resumeChapter.chapterId) },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 14.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("detail_quick_read_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = if (manga.lastReadChapterId != null) {
                                                    "Lanjut ${Formatters.formatChapterNumber(resumeChapter.chapterNumber)}"
                                                } else {
                                                    "Baca ${Formatters.formatChapterNumber(resumeChapter.chapterNumber)}"
                                                },
                                                style = MaterialTheme.typography.labelLarge,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { showBatchPanel = !showBatchPanel },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("toggle_batch_panel_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = "Unduh massal",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Clean HTML-stripped synopsis
                        if (cleanSynopsis.isNotBlank()) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(14.dp),
                                onClick = { expandSynopsis = !expandSynopsis },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("synopsis_toggle")
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = cleanSynopsis,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = if (expandSynopsis) 40 else 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (cleanSynopsis.length > 110 || cleanSynopsis.contains('\n')) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (expandSynopsis) "Ringkas" else "Selengkapnya",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Icon(
                                                imageVector = if (expandSynopsis) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Transient status banner
                    AnimatedVisibility(visible = state.message != null) {
                        state.message?.let { msg ->
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.8f),
                                shape = RoundedCornerShape(12.dp),
                                onClick = viewModel::clearMessage,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Tutup",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Collapsible Batch Download Panel (FlowRow — zero clipping!)
                    AnimatedVisibility(visible = showBatchPanel) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp)
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(16.dp)
                                )
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Unduh Massal",
                                        style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { showBatchPanel = false }
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Tutup", modifier = Modifier.size(18.dp))
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    AssistChip(
                                        onClick = {
                                            onEnsureNotificationPermission()
                                            viewModel.enqueueChapters(
                                                state.chapters.sortedWith(
                                                    compareBy<ChapterEntity> { it.chapterNumber }.thenBy { it.sortIndex }
                                                )
                                            )
                                        },
                                        label = { Text("Semua") },
                                        modifier = Modifier.testTag("batch_all_chip")
                                    )
                                    AssistChip(
                                        onClick = {
                                            onEnsureNotificationPermission()
                                            viewModel.enqueueChapters(
                                                state.chapters.sortedWith(
                                                    compareBy<ChapterEntity> { it.chapterNumber }.thenBy { it.sortIndex }
                                                ).takeLast(10)
                                            )
                                        },
                                        label = { Text("10 Akhir") },
                                        modifier = Modifier.testTag("batch_last_10_chip")
                                    )
                                    AssistChip(
                                        onClick = {
                                            onEnsureNotificationPermission()
                                            viewModel.enqueueChapters(
                                                state.chapters.sortedWith(
                                                    compareBy<ChapterEntity> { it.chapterNumber }.thenBy { it.sortIndex }
                                                ).takeLast(50)
                                            )
                                        },
                                        label = { Text("50 Akhir") },
                                        modifier = Modifier.testTag("batch_last_50_chip")
                                    )
                                    AssistChip(
                                        onClick = {
                                            onEnsureNotificationPermission()
                                            viewModel.enqueueChapters(
                                                state.chapters.filter { !it.isDownloaded }.sortedWith(
                                                    compareBy<ChapterEntity> { it.chapterNumber }.thenBy { it.sortIndex }
                                                )
                                            )
                                        },
                                        label = { Text("Belum Unduh") },
                                        modifier = Modifier.testTag("batch_undownloaded_chip")
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = rangeFrom,
                                        onValueChange = { rangeFrom = it },
                                        label = { Text("Dari") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("range_from_input")
                                    )
                                    OutlinedTextField(
                                        value = rangeTo,
                                        onValueChange = { rangeTo = it },
                                        label = { Text("Ke") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("range_to_input")
                                    )
                                    Button(
                                        onClick = {
                                            val from = rangeFrom.toDoubleOrNull()
                                            val to = rangeTo.toDoubleOrNull()
                                            if (from != null && to != null) {
                                                onEnsureNotificationPermission()
                                                viewModel.enqueueRange(from, to)
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .height(52.dp)
                                            .testTag("batch_range_button")
                                    ) {
                                        Text("Unduh")
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Chapter header + Search + Sort
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Chapter (${filteredChapters.size})",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                showSearchBar = !showSearchBar
                                if (!showSearchBar) chapterSearch = ""
                            },
                            modifier = Modifier.testTag("chapter_search_toggle")
                        ) {
                            Icon(
                                imageVector = if (showSearchBar) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = "Cari chapter"
                            )
                        }
                        AssistChip(
                            onClick = { viewModel.toggleChapterSort() },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(if (state.sortDescending) "Terbaru" else "Terlama")
                            },
                            modifier = Modifier.testTag("chapter_sort_toggle")
                        )
                    }

                    AnimatedVisibility(visible = showSearchBar) {
                        OutlinedTextField(
                            value = chapterSearch,
                            onValueChange = { chapterSearch = it },
                            placeholder = { Text("Cari nomor atau judul chapter…") },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (chapterSearch.isNotEmpty()) {
                                    IconButton(onClick = { chapterSearch = "" }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Hapus", modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                                .testTag("chapter_search_input")
                        )
                    }

                    // Filter chips
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        ChapterFilter.entries.forEach { filter ->
                            val count = when (filter) {
                                ChapterFilter.ALL -> state.chapters.size
                                ChapterFilter.UNREAD -> unreadCount
                                ChapterFilter.DOWNLOADED -> downloadedCount
                            }
                            FilterChip(
                                selected = chapterFilter == filter,
                                onClick = { chapterFilter = filter },
                                label = { Text("${filter.label} ($count)", maxLines = 1) },
                                modifier = Modifier.testTag("chapter_filter_${filter.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        }

        items(filteredChapters, key = { it.chapterId }) { chapter ->
            val task = state.tasksByChapter[chapter.chapterId]
            val isLastRead = manga?.lastReadChapterId == chapter.chapterId
            ChapterListRow(
                chapter = chapter,
                task = task,
                isLastRead = isLastRead,
                onRead = { onReadChapter(chapter.mangaId, chapter.chapterId) },
                onDownload = {
                    onEnsureNotificationPermission()
                    viewModel.enqueueChapters(listOf(chapter))
                },
                onToggleRead = { viewModel.toggleRead(chapter) },
                onDelete = { viewModel.deleteDownload(chapter) },
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

@Composable
private fun ChapterListRow(
    chapter: ChapterEntity,
    task: DownloadTaskEntity?,
    isLastRead: Boolean,
    onRead: () -> Unit,
    onDownload: () -> Unit,
    onToggleRead: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeDownload = task != null && (
        task.status == DownloadStatus.DOWNLOADING.name ||
            task.status == DownloadStatus.QUEUED.name ||
            task.status == DownloadStatus.FETCHING_META.name
        )
    val contentAlpha = if (chapter.isRead && !isLastRead) 0.5f else 1f
    val showPartialProgress = !chapter.isRead && chapter.lastReadPercent > 0.01f && chapter.lastReadPercent < 0.99f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onRead)
            .padding(vertical = 8.dp)
            .testTag("chapter_row_${chapter.chapterId}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Subtle unread dot / bookmark accent
            if (isLastRead) {
                Icon(
                    imageVector = Icons.Rounded.Bookmark,
                    contentDescription = "Terakhir dibaca",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(16.dp)
                )
            } else if (!chapter.isRead) {
                Box(
                    modifier = Modifier
                        .padding(end = 10.dp, start = 4.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .alpha(contentAlpha)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Ch. ${Formatters.formatChapterNumber(chapter.chapterNumber)}",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = if (isLastRead) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (isLastRead) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
                    )
                    if (chapter.isDownloaded) {
                        Icon(
                            imageVector = Icons.Rounded.DownloadDone,
                            contentDescription = "Terunduh",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(15.dp)
                        )
                    } else if (chapter.isRead) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Dibaca",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (isLastRead) {
                        Text(
                            text = "Terakhir",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (chapter.title.isNotBlank() &&
                    !chapter.title.equals("Chapter ${Formatters.formatChapterNumber(chapter.chapterNumber)}", ignoreCase = true)
                ) {
                    Text(
                        text = chapter.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val metaParts = buildList {
                    if (chapter.totalPages > 0) add("${chapter.downloadedPages}/${chapter.totalPages} hal")
                    if (chapter.sizeBytes > 0L) add(Formatters.formatBytes(chapter.sizeBytes))
                    if (chapter.failedPages > 0) add("${chapter.failedPages} gagal")
                    if (showPartialProgress) add("${(chapter.lastReadPercent * 100).toInt()}%")
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (chapter.failedPages > 0) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            IconButton(onClick = onToggleRead) {
                Icon(
                    imageVector = if (chapter.isRead) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (chapter.isRead) "Tandai belum dibaca" else "Tandai dibaca",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (chapter.isDownloaded) {
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Hapus unduhan",
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            } else {
                IconButton(onClick = onDownload) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "Unduh",
                        tint = if (activeDownload) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        if (showPartialProgress && task == null) {
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { chapter.lastReadPercent.coerceIn(0f, 1f) },
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(CircleShape)
            )
        }

        if (task != null) {
            Spacer(modifier = Modifier.height(6.dp))
            val fraction = if (task.totalPages > 0) {
                task.completedPages.toFloat() / task.totalPages.toFloat()
            } else 0f
            if (task.totalPages > 0) {
                LinearProgressIndicator(
                    progress = { fraction.coerceIn(0f, 1f) },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                )
            } else {
                LinearProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                )
            }
        }
    }
}
