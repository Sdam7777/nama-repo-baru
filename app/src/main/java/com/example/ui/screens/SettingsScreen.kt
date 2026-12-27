package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.AppThemeMode
import com.example.data.local.EyeCareFilter
import com.example.data.local.ReaderMargin
import com.example.data.local.ReaderMode
import com.example.ui.components.DebugLogSheet
import com.example.ui.components.PatternSetupDialog
import com.example.ui.components.PatternVerifyDialog
import com.example.ui.viewmodel.SettingsViewModel
import com.example.util.AppDebugLogger
import com.example.util.Formatters

private enum class SettingsCategory(val label: String) {
    ALL("Semua"),
    READER("Baca"),
    DOWNLOAD("Unduhan"),
    PRIVACY("Privasi"),
    BROWSER("Browser"),
    STORAGE("Memori")
}

private enum class PendingPatternAction {
    NONE,
    ENABLE_NEW,
    VERIFY_TO_DISABLE,
    VERIFY_TO_CHANGE,
    SETUP_AFTER_VERIFY
}

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onLockAppNow: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var selectedCategory by remember { mutableStateOf(SettingsCategory.ALL) }
    var showCleanConfirm by remember { mutableStateOf(false) }
    var showDebugLog by remember { mutableStateOf(false) }
    var selectedSolverHost by remember { mutableStateOf("voratoon.co") }
    var patternAction by remember { mutableStateOf(PendingPatternAction.NONE) }
    val debugEntries by AppDebugLogger.entries.collectAsStateWithLifecycle()

    if (showDebugLog) {
        DebugLogSheet(onDismiss = { showDebugLog = false })
    }

    val show = { cat: SettingsCategory ->
        selectedCategory == SettingsCategory.ALL || selectedCategory == cat
    }

    LaunchedEffect(Unit) {
        viewModel.refreshStorageBreakdown(context)
    }

    val safLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.importSafLibrary(uri)
        }
    }

    if (showCleanConfirm) {
        AlertDialog(
            onDismissRequest = { showCleanConfirm = false },
            title = { Text("Hapus Chapter Terbaca?") },
            text = { Text("Gambar chapter yang sudah dibaca akan dihapus. Riwayat tetap aman.") },
            confirmButton = {
                Button(
                    onClick = {
                        showCleanConfirm = false
                        viewModel.deleteAllReadChapters(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Hapus")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCleanConfirm = false }) { Text("Batal") }
            }
        )
    }

    when (patternAction) {
        PendingPatternAction.ENABLE_NEW, PendingPatternAction.SETUP_AFTER_VERIFY -> {
            PatternSetupDialog(
                title = if (patternAction == PendingPatternAction.SETUP_AFTER_VERIFY) "Pola Baru" else "Aktifkan Kunci Pola",
                onPatternSaved = { pattern ->
                    viewModel.saveNewPattern(pattern)
                    patternAction = PendingPatternAction.NONE
                },
                onDismiss = { patternAction = PendingPatternAction.NONE }
            )
        }
        PendingPatternAction.VERIFY_TO_DISABLE -> {
            PatternVerifyDialog(
                title = "Matikan Kunci Pola",
                subtitle = "Verifikasi pola saat ini",
                onVerify = viewModel::verifyCurrentPattern,
                onVerified = {
                    viewModel.disablePatternLock()
                    patternAction = PendingPatternAction.NONE
                },
                onDismiss = { patternAction = PendingPatternAction.NONE }
            )
        }
        PendingPatternAction.VERIFY_TO_CHANGE -> {
            PatternVerifyDialog(
                title = "Verifikasi Pola Lama",
                subtitle = "Gambar pola saat ini dulu",
                onVerify = viewModel::verifyCurrentPattern,
                onVerified = { patternAction = PendingPatternAction.SETUP_AFTER_VERIFY },
                onDismiss = { patternAction = PendingPatternAction.NONE }
            )
        }
        PendingPatternAction.NONE -> Unit
    }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Setelan",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    QuickSettingStatPill(
                        label = Formatters.formatBytes(state.totalStorageBytes + state.localComicsStorageBytes),
                        modifier = Modifier
                    )
                }

                // Quick Category Filter Chips
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(SettingsCategory.entries) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label, maxLines = 1) },
                            modifier = Modifier.testTag("settings_cat_${cat.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // Status Feedback Banner
        item {
            AnimatedVisibility(visible = state.statusMessage != null) {
                state.statusMessage?.let { msg ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = viewModel::clearStatus) { Text("OK") }
                        }
                    }
                }
            }
        }

        // PRIVACY & SECURITY (placed prominently right at top!)
        if (show(SettingsCategory.PRIVACY)) {
            item {
                val lockActive = state.preferences.patternLockEnabled && state.preferences.patternHash.isNotBlank()
                SettingsCard(title = "Privasi & Keamanan", icon = Icons.Rounded.Lock) {
                    SettingsToggleRow(
                        title = "Kunci Pola 3×3",
                        hint = if (lockActive) "Aktif • wajib pola saat dibuka" else "Kunci aplikasi dengan pola",
                        checked = lockActive,
                        onCheckedChange = { wantEnable ->
                            patternAction = if (wantEnable) {
                                PendingPatternAction.ENABLE_NEW
                            } else {
                                PendingPatternAction.VERIFY_TO_DISABLE
                            }
                        },
                        switchTestTag = "pattern_lock_switch"
                    )

                    if (lockActive) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Kunci Otomatis",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                0 to "Segera",
                                30 to "30 dtk",
                                60 to "1 mnt",
                                300 to "5 mnt"
                            ).forEach { (sec, label) ->
                                FilterChip(
                                    selected = state.preferences.lockTimeoutSeconds == sec,
                                    onClick = { viewModel.setLockTimeoutSeconds(sec) },
                                    label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("lock_timeout_$sec")
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { patternAction = PendingPatternAction.VERIFY_TO_CHANGE },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("change_pattern_button")
                            ) {
                                Text("Ganti Pola", maxLines = 1)
                            }
                            Button(
                                onClick = onLockAppNow,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("lock_now_button")
                            ) {
                                Text("Kunci Sekarang", maxLines = 1)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Spacer(modifier = Modifier.height(10.dp))

                    SettingsToggleRow(
                        title = "Blokir Screenshot",
                        hint = "Sembunyikan layar dari Recent Apps",
                        checked = state.preferences.secureScreenEnabled,
                        onCheckedChange = viewModel::setSecureScreenEnabled,
                        switchTestTag = "secure_screen_switch"
                    )
                }
            }
        }

        // THEME & READER
        if (show(SettingsCategory.READER)) {
            item {
                SettingsCard(title = "Tampilan & Baca", icon = Icons.Rounded.Palette) {
                    Text(text = "Tema", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.preferences.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(mode.label, maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("theme_chip_${mode.name.lowercase()}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = "Mode Baca", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReaderMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.preferences.readerMode == mode,
                                onClick = { viewModel.setReaderMode(mode) },
                                label = { Text(mode.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = "Filter Mata", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EyeCareFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = state.preferences.eyeCareFilter == filter,
                                onClick = { viewModel.setEyeCareFilter(filter) },
                                label = { Text(filter.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = "Margin Webtoon", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReaderMargin.entries.forEach { margin ->
                            FilterChip(
                                selected = state.preferences.readerMargin == margin,
                                onClick = { viewModel.setReaderMargin(margin) },
                                label = { Text(margin.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Spacer(modifier = Modifier.height(10.dp))

                    SettingsToggleRow(
                        title = "Auto Chapter Berikutnya",
                        hint = "Lanjut otomatis di akhir chapter",
                        checked = state.preferences.autoNextChapter,
                        onCheckedChange = viewModel::setAutoNextChapter,
                        switchTestTag = "auto_next_chapter_switch"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "Auto Judul Berikutnya",
                        hint = "Pindah ke komik offline lain",
                        checked = state.preferences.autoNextManhwa,
                        onCheckedChange = viewModel::setAutoNextManhwa,
                        switchTestTag = "auto_next_manhwa_switch"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "Tombol Volume",
                        hint = "Pindah halaman pakai Vol +/-",
                        checked = state.preferences.volumeKeyNav,
                        onCheckedChange = viewModel::setVolumeKeyNav,
                        switchTestTag = "volume_nav_switch"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "Tap Tepi Layar",
                        hint = "Kiri/kanan pindah, tengah menu",
                        checked = state.preferences.tapZonesEnabled,
                        onCheckedChange = viewModel::setTapZonesEnabled,
                        switchTestTag = "tap_zones_switch"
                    )
                }
            }
        }

        // DOWNLOADS & AUTO UPDATE
        if (show(SettingsCategory.DOWNLOAD)) {
            item {
                SettingsCard(title = "Unduhan", icon = Icons.Rounded.Speed) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Worker paralel: ${state.preferences.workerCount}",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Maks 16",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = state.preferences.workerCount.toFloat(),
                        onValueChange = { viewModel.setWorkerCount(it.toInt().coerceIn(1, 16)) },
                        valueRange = 1f..16f,
                        steps = 14,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("worker_count_slider")
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Chapter paralel: ${state.preferences.concurrentChapters}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(1, 2, 3, 4, 5).forEach { count ->
                            FilterChip(
                                selected = state.preferences.concurrentChapters == count,
                                onClick = { viewModel.setConcurrentChapters(count) },
                                label = { Text("$count", maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("concurrent_chapter_chip_$count")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Spacer(modifier = Modifier.height(10.dp))

                    SettingsToggleRow(
                        title = "Khusus Wi-Fi",
                        hint = "Tunda unduhan saat data seluler",
                        checked = state.preferences.wifiOnlyDownload,
                        onCheckedChange = viewModel::setWifiOnlyDownload,
                        leadingIcon = Icons.Rounded.Wifi,
                        switchTestTag = "wifi_only_download_switch"
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = "Batas Memori", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0 to "Bebas", 2 to "2 GB", 5 to "5 GB", 10 to "10 GB", 20 to "20 GB").forEach { (gb, label) ->
                            FilterChip(
                                selected = state.preferences.maxStorageLimitGb == gb,
                                onClick = { viewModel.setMaxStorageLimitGb(gb) },
                                label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("storage_limit_chip_$gb")
                            )
                        }
                    }
                }
            }

            item {
                SettingsCard(title = "Update Otomatis", icon = Icons.Rounded.Update) {
                    SettingsToggleRow(
                        title = "Cek Saat Dibuka",
                        hint = "Cari chapter baru saat app mulai",
                        checked = state.preferences.autoCheckUpdatesOnStart,
                        onCheckedChange = viewModel::setAutoCheckUpdatesOnStart,
                        switchTestTag = "auto_check_updates_switch"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingsToggleRow(
                        title = "Auto Unduh Baru",
                        hint = "Langsung unduh chapter terbaru",
                        checked = state.preferences.autoDownloadNewChapters,
                        onCheckedChange = viewModel::setAutoDownloadNewChapters,
                        switchTestTag = "auto_download_new_chapters_switch"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = "Jadwal Background", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0 to "Mati", 6 to "6 Jam", 12 to "12 Jam", 24 to "24 Jam").forEach { (hours, label) ->
                            FilterChip(
                                selected = state.preferences.backgroundUpdateIntervalHours == hours,
                                onClick = { viewModel.setBackgroundUpdateIntervalHours(context, hours) },
                                label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("bg_update_chip_$hours")
                            )
                        }
                    }
                }
            }
        }

        // BROWSER & CLOUDFLARE
        if (show(SettingsCategory.BROWSER)) {
            item {
                SettingsCard(title = "Browser & Cloudflare", icon = Icons.Rounded.Shield) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = if (state.hasCfSession) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (state.hasCfSession) "Cookie aktif" else "Belum ada cookie",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = "Situs Verifikasi Solver", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "voratoon.co" to "Voratoon",
                            "s2.shinigami.mx" to "Shinigami",
                            "komiku.org" to "Komiku"
                        ).forEach { (host, label) ->
                            FilterChip(
                                selected = selectedSolverHost == host,
                                onClick = { selectedSolverHost = host },
                                label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cf_solver_site_$label")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                viewModel.openCfSolver(
                                    host = selectedSolverHost,
                                    explicitUrl = "https://$selectedSolverHost/"
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("open_cf_solver_button")
                        ) {
                            Text("Buka Solver")
                        }
                        if (state.hasCfSession) {
                            OutlinedButton(
                                onClick = viewModel::clearCfSession,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                            ) {
                                Text("Hapus Cookie")
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showDebugLog = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_debug_log_button")
                    ) {
                        Text("Log Diagnostik (${debugEntries.size})")
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(text = "Hibernasi WebView", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(0 to "Mati", 2 to "2 Mnt", 5 to "5 Mnt", 10 to "10 Mnt").forEach { (mins, label) ->
                            FilterChip(
                                selected = state.preferences.browserHibernateMinutes == mins,
                                onClick = { viewModel.setBrowserHibernateMinutes(mins) },
                                label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("browser_hibernate_chip_$mins")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = viewModel::hibernateBrowserNow,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("hibernate_browser_now_button")
                    ) {
                        Text("Lepas RAM Browser")
                    }
                }
            }
        }

        // STORAGE & IMPORTS
        if (show(SettingsCategory.STORAGE)) {
            item {
                SettingsCard(title = "Memori & Data", icon = Icons.Rounded.Storage) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickSettingStatPill("Katalog: ${Formatters.formatBytes(state.totalStorageBytes)}", Modifier.weight(1f))
                        QuickSettingStatPill("Lokal: ${Formatters.formatBytes(state.localComicsStorageBytes)}", Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickSettingStatPill("Terbaca: ${Formatters.formatBytes(state.totalReadBytes)}", Modifier.weight(1f))
                        QuickSettingStatPill("Cache: ${Formatters.formatBytes(state.cacheTempBytes)}", Modifier.weight(1f))
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { showCleanConfirm = true },
                        enabled = state.totalReadChapters > 0,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("delete_read_chapters_button")
                    ) {
                        Icon(Icons.Rounded.CleaningServices, null, Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (state.totalReadChapters > 0) {
                                "Hapus ${state.totalReadChapters} Ch Terbaca (${Formatters.formatBytes(state.totalReadBytes)})"
                            } else {
                                "Hapus Chapter Terbaca"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.clearCacheAndTemp(context) },
                        enabled = !state.isCleaningCache && state.cacheTempBytes > 0L,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("clear_cache_button")
                    ) {
                        if (state.isCleaningCache) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Membersihkan…")
                        } else {
                            Text("Hapus Cache (${Formatters.formatBytes(state.cacheTempBytes)})")
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    SettingsToggleRow(
                        title = "Auto Hapus ZIP Asli",
                        hint = "Setelah arsip lokal selesai diekstrak",
                        checked = state.preferences.autoDeleteLocalZipAfterImport,
                        onCheckedChange = viewModel::setAutoDeleteLocalZipAfterImport,
                        switchTestTag = "settings_auto_delete_zip_switch"
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { safLauncher.launch(null) },
                        enabled = !state.isImporting,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("import_saf_button")
                    ) {
                        if (state.isImporting) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Mengimpor…")
                        } else {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Import Folder Library")
                        }
                    }
                }
            }

            if (state.mangaStorageList.isNotEmpty()) {
                item {
                    Text(
                        text = "Memori per Judul",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(state.mangaStorageList, key = { it.mangaId }) { manga ->
                    val readStat = state.readStatsByManga[manga.mangaId]
                    val readCount = readStat?.first ?: 0
                    val readBytes = readStat?.second ?: 0L
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = manga.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${manga.downloadedChapters} ch • ${Formatters.formatBytes(manga.storageBytes)}" +
                                        if (readCount > 0) " • Terbaca: $readCount" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (readCount > 0) {
                                IconButton(
                                    onClick = { viewModel.deleteReadChaptersForManga(context, manga.mangaId, manga.title) },
                                    modifier = Modifier.testTag("clean_read_${manga.mangaId}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CleaningServices,
                                        contentDescription = "Hapus terbaca (${Formatters.formatBytes(readBytes)})",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            IconButton(onClick = { viewModel.deleteManga(context, manga.mangaId, manga.title) }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Hapus judul",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }

        // Feature Tour Replay (always visible on ALL)
        if (selectedCategory == SettingsCategory.ALL) {
            item {
                OutlinedButton(
                    onClick = viewModel::replayOnboarding,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("replay_onboarding_button")
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Putar Ulang Tur Fitur")
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    leadingIcon: ImageVector? = null,
    switchTestTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (switchTestTag != null) Modifier.testTag(switchTestTag) else Modifier
        )
    }
}

@Composable
private fun QuickSettingStatPill(
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.border(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant,
            RoundedCornerShape(10.dp)
        )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(vertical = 6.dp, horizontal = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector? = null,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(16.dp)
            )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}
