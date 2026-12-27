package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.local.AppThemeMode
import com.example.data.local.EyeCareFilter
import com.example.data.local.ReaderMargin
import com.example.data.local.ReaderMode
import com.example.data.local.UserPreferences

/**
 * Callbacks used by the first-launch onboarding wizard to persist settings in real time.
 */
data class OnboardingSetupCallbacks(
    val onThemeMode: (AppThemeMode) -> Unit,
    val onLibraryGridView: (Boolean) -> Unit,
    val onReaderMode: (ReaderMode) -> Unit,
    val onEyeCareFilter: (EyeCareFilter) -> Unit,
    val onReaderMargin: (ReaderMargin) -> Unit,
    val onAutoNextChapter: (Boolean) -> Unit,
    val onVolumeKeyNav: (Boolean) -> Unit,
    val onTapZonesEnabled: (Boolean) -> Unit,
    val onWifiOnly: (Boolean) -> Unit,
    val onWorkerCount: (Int) -> Unit,
    val onMaxStorageLimitGb: (Int) -> Unit,
    val onAutoCheckUpdates: (Boolean) -> Unit,
    val onAutoDeleteZip: (Boolean) -> Unit,
    val onSecureScreen: (Boolean) -> Unit,
    val onLockTimeoutSeconds: (Int) -> Unit,
    val onBrowserAdShield: (Boolean) -> Unit,
    val onBrowserHibernateMinutes: (Int) -> Unit,
    val onOpenPatternSetup: () -> Unit,
    val onDisablePatternLock: () -> Unit
)

@Composable
private fun OnboardingStepScaffold(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(6.dp))
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.12f))
            )
            Box(
                modifier = Modifier
                    .size(66.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.20f))
                    .border(1.dp, accent.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accent,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 340.dp)
        )
        Spacer(modifier = Modifier.height(18.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            content()
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun SetupSectionCard(
    title: String? = null,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            content()
        }
    }
}

@Composable
private fun SetupToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

/**
 * Step 1: Complete overview of the 5 main tabs & core highlights.
 */
@Composable
fun OnboardingWelcomeStep(accent: Color) {
    val tabs = listOf(
        Triple(Icons.Rounded.AutoStories, "Katalog", "Koleksi online yang diunduh, rak kustom, & status baca."),
        Triple(Icons.Rounded.FolderZip, "Lokal", "Impor ZIP/CBZ langsung dari memori HP."),
        Triple(Icons.Rounded.Public, "Jelajah", "Browser bawaan multi-sumber dengan blokir popup."),
        Triple(Icons.Rounded.History, "Aktivitas", "Riwayat baca terakhir & pantau antrean unduhan."),
        Triple(Icons.Rounded.Settings, "Setelan", "Atur tema, pembaca, memori, kunci pola, & log.")
    )

    OnboardingStepScaffold(
        icon = Icons.Rounded.AutoStories,
        accent = accent,
        title = "Selamat Datang!",
        subtitle = "Tur singkat sekaligus atur tampilan, baca, unduhan, dan privasi sesuai seleramu."
    ) {
        SetupSectionCard(title = "5 Tab Utama") {
            tabs.forEachIndexed { idx, (icon, label, desc) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (idx < tabs.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                }
            }
        }
        Surface(
            color = accent.copy(alpha = 0.10f),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Tips: Semua pengaturan di tur ini langsung tersimpan. Bisa tekan Lewati kapan saja dan ulangi lewat Setelan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(12.dp)
            )
        }
    }
}

/**
 * Step 2: Live Theme & Katalog Layout setup.
 */
@Composable
fun OnboardingAppearanceStep(
    prefs: UserPreferences,
    accent: Color,
    callbacks: OnboardingSetupCallbacks
) {
    OnboardingStepScaffold(
        icon = Icons.Rounded.Palette,
        accent = accent,
        title = "Pilih Tampilan",
        subtitle = "Tema langsung berubah agar kamu bisa melihat hasilnya sekarang."
    ) {
        SetupSectionCard(title = "Tema Aplikasi") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    Triple(AppThemeMode.AMOLED, "AMOLED", "Hitam pekat"),
                    Triple(AppThemeMode.DARK, "Gelap", "Lembut"),
                    Triple(AppThemeMode.LIGHT, "Terang", "Bersih")
                ).forEach { (mode, label, hint) ->
                    val selected = prefs.themeMode == mode
                    val previewBg = when (mode) {
                        AppThemeMode.AMOLED -> Color(0xFF000000)
                        AppThemeMode.DARK -> Color(0xFF1A1C22)
                        AppThemeMode.LIGHT -> Color(0xFFF6F7FB)
                    }
                    val previewFg = if (mode == AppThemeMode.LIGHT) Color(0xFF1B1D24) else Color(0xFFECEEF4)
                    Surface(
                        onClick = { callbacks.onThemeMode(mode) },
                        color = if (selected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerLowest,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .testTag("onboarding_theme_${mode.name}")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(previewBg)
                                    .border(1.dp, Color.Gray.copy(alpha = 0.3f), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Terpilih",
                                        tint = accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                } else {
                                    Text(
                                        text = "Aa",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = previewFg
                                    )
                                }
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = hint,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        SetupSectionCard(title = "Tampilan Katalog") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    Triple(true, Icons.Rounded.GridView, "Grid Cover"),
                    Triple(false, Icons.Rounded.ViewAgenda, "Daftar Detail")
                ).forEach { (isGrid, icon, label) ->
                    val selected = prefs.libraryGridView == isGrid
                    Surface(
                        onClick = { callbacks.onLibraryGridView(isGrid) },
                        color = if (selected) accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerLowest,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .testTag(if (isGrid) "onboarding_layout_grid" else "onboarding_layout_list")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Step 3: Default reader mode, eye-care filter, margins, and quick controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingReaderStep(
    prefs: UserPreferences,
    accent: Color,
    callbacks: OnboardingSetupCallbacks
) {
    OnboardingStepScaffold(
        icon = Icons.Rounded.AutoStories,
        accent = accent,
        title = "Kenyamanan Baca",
        subtitle = "Tentukan gaya baca favoritmu agar langsung pas di chapter pertama."
    ) {
        SetupSectionCard(title = "Mode Baca Bawaan") {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ReaderMode.entries.forEach { mode ->
                    FilterChip(
                        selected = prefs.readerMode == mode,
                        onClick = { callbacks.onReaderMode(mode) },
                        label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.2f),
                            selectedLabelColor = accent
                        ),
                        modifier = Modifier.testTag("onboarding_reader_mode_${mode.name}")
                    )
                }
            }
        }

        SetupSectionCard(title = "Filter Mata & Margin Webtoon") {
            Text(
                text = "Filter Kenyamanan Mata",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                EyeCareFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = prefs.eyeCareFilter == filter,
                        onClick = { callbacks.onEyeCareFilter(filter) },
                        label = { Text(filter.label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.2f),
                            selectedLabelColor = accent
                        ),
                        modifier = Modifier.testTag("onboarding_eyecare_${filter.name}")
                    )
                }
            }
            Text(
                text = "Margin Samping",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ReaderMargin.entries.forEach { margin ->
                    FilterChip(
                        selected = prefs.readerMargin == margin,
                        onClick = { callbacks.onReaderMargin(margin) },
                        label = { Text(margin.label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.2f),
                            selectedLabelColor = accent
                        ),
                        modifier = Modifier.testTag("onboarding_margin_${margin.name}")
                    )
                }
            }
        }

        SetupSectionCard(title = "Navigasi Cepat") {
            SetupToggleRow(
                title = "Auto Chapter Berikutnya",
                hint = "Lanjut otomatis saat selesai baca",
                checked = prefs.autoNextChapter,
                onCheckedChange = callbacks.onAutoNextChapter,
                testTag = "onboarding_auto_next_switch"
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            SetupToggleRow(
                title = "Tombol Volume",
                hint = "Gunakan Vol +/- untuk pindah halaman",
                checked = prefs.volumeKeyNav,
                onCheckedChange = callbacks.onVolumeKeyNav,
                testTag = "onboarding_volume_nav_switch"
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            SetupToggleRow(
                title = "Tap Tepi Layar",
                hint = "Kiri/kanan pindah, tengah buka menu",
                checked = prefs.tapZonesEnabled,
                onCheckedChange = callbacks.onTapZonesEnabled,
                testTag = "onboarding_tap_zones_switch"
            )
        }
    }
}

/**
 * Step 4: Downloads, Wi-Fi-only, speed presets, storage limit, and local ZIP handling.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingDownloadStep(
    prefs: UserPreferences,
    accent: Color,
    callbacks: OnboardingSetupCallbacks
) {
    OnboardingStepScaffold(
        icon = Icons.Rounded.CloudDownload,
        accent = accent,
        title = "Unduhan & Memori",
        subtitle = "Atur kuota, kecepatan unduhan paralel, dan batas penyimpanan HP."
    ) {
        SetupSectionCard(title = "Kecepatan Worker Paralel") {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(4 to "4", 8 to "8", 12 to "12", 16 to "16").forEach { (count, label) ->
                    FilterChip(
                        selected = prefs.workerCount == count,
                        onClick = { callbacks.onWorkerCount(count) },
                        label = { Text("$label W", style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.2f),
                            selectedLabelColor = accent
                        ),
                        modifier = Modifier.testTag("onboarding_worker_$count")
                    )
                }
            }
            Text(
                text = "Rekomendasi: 8 worker seimbang antara cepat dan aman dari limit server.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SetupSectionCard(title = "Batas Memori Katalog") {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(0 to "Bebas", 5 to "5 GB", 10 to "10 GB", 20 to "20 GB").forEach { (gb, label) ->
                    FilterChip(
                        selected = prefs.maxStorageLimitGb == gb,
                        onClick = { callbacks.onMaxStorageLimitGb(gb) },
                        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.2f),
                            selectedLabelColor = accent
                        ),
                        modifier = Modifier.testTag("onboarding_storage_$gb")
                    )
                }
            }
        }

        SetupSectionCard(title = "Preferensi Jaringan & Arsip") {
            SetupToggleRow(
                title = "Unduh Lewat Wi-Fi Saja",
                hint = "Hemat kuota seluler saat batch download",
                checked = prefs.wifiOnlyDownload,
                onCheckedChange = callbacks.onWifiOnly,
                testTag = "onboarding_wifi_only_switch"
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            SetupToggleRow(
                title = "Cek Update Saat Dibuka",
                hint = "Notifikasi chapter baru di katalog",
                checked = prefs.autoCheckUpdatesOnStart,
                onCheckedChange = callbacks.onAutoCheckUpdates,
                testTag = "onboarding_auto_check_switch"
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            SetupToggleRow(
                title = "Auto Hapus ZIP Asli",
                hint = "Hemat ruang setelah arsip lokal diekstrak",
                checked = prefs.autoDeleteLocalZipAfterImport,
                onCheckedChange = callbacks.onAutoDeleteZip,
                testTag = "onboarding_auto_delete_zip_switch"
            )
        }
    }
}

/**
 * Step 5: Privacy & strict 3x3 pattern lock setup (optional, right inside onboarding).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingPrivacyStep(
    prefs: UserPreferences,
    accent: Color,
    callbacks: OnboardingSetupCallbacks
) {
    val hasPattern = prefs.patternLockEnabled && prefs.patternHash.isNotBlank()

    OnboardingStepScaffold(
        icon = Icons.Rounded.Lock,
        accent = accent,
        title = "Privasi & Keamanan",
        subtitle = "Opsional — lindungi koleksimu dengan kunci pola 3×3 otomatis."
    ) {
        SetupSectionCard(title = "Kunci Pola Aplikasi") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (hasPattern) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = if (hasPattern) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasPattern) "Kunci pola aktif!" else "Belum ada kunci pola",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (hasPattern) "Akan mengunci saat aplikasi dibuka ulang." else "Bisa diatur sekarang atau nanti di Setelan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = callbacks.onOpenPatternSetup,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("onboarding_setup_pattern_button")
                ) {
                    Text(if (hasPattern) "Ubah Pola" else "Buat Pola 3×3")
                }
                if (hasPattern) {
                    OutlinedButton(
                        onClick = callbacks.onDisablePatternLock,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("onboarding_disable_pattern_button")
                    ) {
                        Text("Matikan")
                    }
                }
            }

            if (hasPattern) {
                Text(
                    text = "Jeda Kunci Otomatis",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(0 to "Segera", 30 to "30 dtk", 60 to "1 mnt", 300 to "5 mnt").forEach { (sec, label) ->
                        FilterChip(
                            selected = prefs.lockTimeoutSeconds == sec,
                            onClick = { callbacks.onLockTimeoutSeconds(sec) },
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accent.copy(alpha = 0.2f),
                                selectedLabelColor = accent
                            ),
                            modifier = Modifier.testTag("onboarding_timeout_$sec")
                        )
                    }
                }
            }
        }

        SetupSectionCard(title = "Proteksi Layar") {
            SetupToggleRow(
                title = "Anti-Screenshot & Recent Apps",
                hint = "Blokir tangkapan layar & samarkan pratinjau",
                checked = prefs.secureScreenEnabled,
                onCheckedChange = callbacks.onSecureScreen,
                testTag = "onboarding_secure_screen_switch"
            )
        }
    }
}

/**
 * Step 6: Browser defaults + summary of everything the user configured.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingReadyStep(
    prefs: UserPreferences,
    accent: Color,
    callbacks: OnboardingSetupCallbacks
) {
    val hasPattern = prefs.patternLockEnabled && prefs.patternHash.isNotBlank()
    val summaryItems = listOf(
        "Tema: ${prefs.themeMode.label}",
        "Katalog: ${if (prefs.libraryGridView) "Grid" else "Daftar"}",
        "Baca: ${prefs.readerMode.label}",
        "Mata: ${prefs.eyeCareFilter.label}",
        "Worker: ${prefs.workerCount}",
        "Memori: ${if (prefs.maxStorageLimitGb == 0) "Bebas" else "${prefs.maxStorageLimitGb} GB"}",
        "Wi-Fi Saja: ${if (prefs.wifiOnlyDownload) "Ya" else "Tidak"}",
        "Kunci Pola: ${if (hasPattern) "Aktif" else "Mati"}",
        "Anti-SS: ${if (prefs.secureScreenEnabled) "Aktif" else "Mati"}"
    )

    OnboardingStepScaffold(
        icon = Icons.Rounded.Shield,
        accent = accent,
        title = "Browser & Siap Baca!",
        subtitle = "Terakhir, atur browser bawaan lalu cek ringkasan pilihanmu."
    ) {
        SetupSectionCard(title = "Browser Bawaan") {
            SetupToggleRow(
                title = "Blokir Popup & Redirect Iklan",
                hint = "Aman saat menjelajah situs komik",
                checked = prefs.browserAdShieldEnabled,
                onCheckedChange = callbacks.onBrowserAdShield,
                testTag = "onboarding_ad_shield_switch"
            )
            Text(
                text = "Hibernasi RAM WebView",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(0 to "Mati", 2 to "2 Mnt", 5 to "5 Mnt", 10 to "10 Mnt").forEach { (mins, label) ->
                    FilterChip(
                        selected = prefs.browserHibernateMinutes == mins,
                        onClick = { callbacks.onBrowserHibernateMinutes(mins) },
                        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.2f),
                            selectedLabelColor = accent
                        ),
                        modifier = Modifier.testTag("onboarding_hibernate_$mins")
                    )
                }
            }
        }

        SetupSectionCard(title = "Ringkasan Pengaturanmu") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                summaryItems.forEach { label ->
                    Surface(
                        color = accent.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
            Text(
                text = "Mendukung Shinigami, Voratoon, Komiku, DoujinDesu, nhentai, serta arsip ZIP/CBZ lokal.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
