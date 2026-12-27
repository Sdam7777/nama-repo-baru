package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenLockRotation
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ChapterEntity
import com.example.data.local.EyeCareFilter
import com.example.data.local.LocalComicEntity
import com.example.data.local.ReaderMargin
import com.example.data.local.ReaderMode
import com.example.util.Formatters

@Composable
fun ReaderHudOverlay(
    visible: Boolean,
    title: String,
    subtitle: String,
    currentPage: Int,
    totalPages: Int,
    readerMode: ReaderMode,
    brightness: Float,
    lockRotation: Boolean,
    autoNextChapter: Boolean,
    autoNextManhwa: Boolean,
    eyeCareFilter: EyeCareFilter,
    readerMargin: ReaderMargin,
    autoScrolling: Boolean,
    autoScrollSpeed: Float,
    tapZonesEnabled: Boolean,
    onBack: () -> Unit,
    onOpenChapterSheet: () -> Unit,
    onJumpTop: () -> Unit,
    onSeekPage: (Int) -> Unit,
    onChangeMode: (ReaderMode) -> Unit,
    onChangeBrightness: (Float) -> Unit,
    onToggleLockRotation: () -> Unit,
    onToggleAutoNextChapter: () -> Unit,
    onToggleAutoNextManhwa: () -> Unit,
    onChangeEyeCare: (EyeCareFilter) -> Unit,
    onChangeMargin: (ReaderMargin) -> Unit,
    onToggleAutoScroll: () -> Unit,
    onChangeAutoScrollSpeed: (Float) -> Unit,
    onToggleTapZones: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.90f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("reader_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Kembali",
                            tint = Color.White
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.72f)
                        )
                    }
                    IconButton(
                        onClick = onJumpTop,
                        modifier = Modifier.testTag("reader_jump_top_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerticalAlignTop,
                            contentDescription = "Ke halaman awal",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = onOpenChapterSheet,
                        modifier = Modifier.testTag("reader_chapter_sheet_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.List,
                            contentDescription = "Daftar chapter cepat",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = onToggleLockRotation,
                        modifier = Modifier.testTag("reader_lock_rotation_button")
                    ) {
                        Icon(
                            imageVector = if (lockRotation) {
                                Icons.Rounded.ScreenLockRotation
                            } else {
                                Icons.Rounded.LockOpen
                            },
                            contentDescription = "Kunci rotasi layar",
                            tint = if (lockRotation) MaterialTheme.colorScheme.primary else Color.White
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.93f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Page slider
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${currentPage + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                        Slider(
                            value = currentPage.toFloat(),
                            onValueChange = { onSeekPage(it.toInt()) },
                            valueRange = 0f..(totalPages - 1).coerceAtLeast(1).toFloat(),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp)
                                .testTag("reader_page_slider")
                        )
                        Text(
                            text = "$totalPages",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                    }

                    // Mode baca row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ReaderMode.entries.forEach { mode ->
                            FilterChip(
                                selected = readerMode == mode,
                                onClick = { onChangeMode(mode) },
                                label = {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reader_mode_${mode.name.lowercase()}")
                            )
                        }
                    }

                    // Eye-Care Filter & Side Margin chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        EyeCareFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = eyeCareFilter == filter,
                                onClick = { onChangeEyeCare(filter) },
                                label = {
                                    Text(
                                        text = filter.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("eye_care_${filter.name.lowercase()}")
                            )
                        }
                    }

                    if (readerMode == ReaderMode.WEBTOON) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ReaderMargin.entries.forEach { margin ->
                                FilterChip(
                                    selected = readerMargin == margin,
                                    onClick = { onChangeMargin(margin) },
                                    label = {
                                        Text(
                                            text = "Margin ${margin.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1
                                        )
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("margin_${margin.name.lowercase()}")
                                )
                            }
                        }

                        // Hands-free Auto-Scroll control row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = autoScrolling,
                                onClick = onToggleAutoScroll,
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (autoScrolling) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        text = "Auto-Scroll",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                modifier = Modifier.testTag("hud_auto_scroll_toggle")
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Slider(
                                value = autoScrollSpeed,
                                onValueChange = onChangeAutoScrollSpeed,
                                valueRange = 80f..700f,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auto_scroll_speed_slider")
                            )
                            Text(
                                text = "${autoScrollSpeed.toInt()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.8f)
                            )
                        }
                    }

                    // Auto-advance & Tap Zones toggles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = autoNextChapter,
                            onClick = onToggleAutoNextChapter,
                            label = {
                                Text("Next Ch", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hud_auto_next_chapter")
                        )
                        FilterChip(
                            selected = autoNextManhwa,
                            onClick = onToggleAutoNextManhwa,
                            label = {
                                Text("Next Manhwa", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hud_auto_next_manhwa")
                        )
                        FilterChip(
                            selected = tapZonesEnabled,
                            onClick = onToggleTapZones,
                            label = {
                                Text("Tap Tepi", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hud_tap_zones")
                        )
                    }

                    // Brightness slider
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Brightness6,
                            contentDescription = "Kecerahan layar reader",
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                        Slider(
                            value = if (brightness < 0f) 0.5f else brightness,
                            onValueChange = onChangeBrightness,
                            valueRange = 0.05f..1f,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp)
                                .testTag("reader_brightness_slider")
                        )
                        Text(
                            text = if (brightness < 0f) "Auto" else "${(brightness * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickChapterSwitcherSheet(
    title: String,
    chapters: List<ChapterEntity>,
    currentChapterId: String?,
    onSelectChapter: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pindah Chapter Cepat",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Tutup")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
            ) {
                items(chapters.asReversed(), key = { it.chapterId }) { ch ->
                    val isCurrent = ch.chapterId == currentChapterId
                    Surface(
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            Color.Transparent
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectChapter(ch.chapterId)
                                onDismiss()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Chapter ${Formatters.formatChapterNumber(ch.chapterNumber)}",
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else if (ch.isRead) {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.weight(1f)
                            )
                            if (ch.isDownloaded) {
                                Icon(
                                    imageVector = Icons.Rounded.DownloadDone,
                                    contentDescription = "Offline",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickLocalComicSwitcherSheet(
    comics: List<LocalComicEntity>,
    currentComicId: String?,
    onSelectComic: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pindah Komik Lokal",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "${comics.size} arsip ZIP di katalog lokal",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Tutup")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
            ) {
                items(comics, key = { it.comicId }) { comic ->
                    val isCurrent = comic.comicId == currentComicId
                    Surface(
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                        } else {
                            Color.Transparent
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectComic(comic.comicId)
                                onDismiss()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = comic.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isCurrent) {
                                        MaterialTheme.colorScheme.secondary
                                    } else if (comic.isRead) {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                Text(
                                    text = "${comic.totalPages} hal • ${(comic.lastReadPercent * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (comic.isRead) {
                                Icon(
                                    imageVector = Icons.Rounded.DownloadDone,
                                    contentDescription = "Sudah dibaca",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

