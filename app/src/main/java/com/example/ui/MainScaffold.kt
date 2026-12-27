package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.example.data.local.BookmarkedEntryEntity
import com.example.data.local.TopicReadStateEntity
import com.example.data.model.AuthorEntryTab
import com.example.data.model.DebeAndStatsCategory
import com.example.data.model.DebeAndStatsUiState
import com.example.data.model.EksiChannel
import com.example.data.model.LeftFrameSection
import com.example.data.model.PeriodicRankingTab
import com.example.data.model.PeriodicTimeRange
import com.example.data.model.RankedTopicOrEntryItem
import com.example.data.model.SearchSortOrder
import com.example.data.model.TopicItem
import com.example.ui.auth.AuthWebViewScreen
import com.example.ui.components.ThemeSelectorDialog
import com.example.ui.components.TopicListSkeletonShimmer
import com.example.ui.sheets.SettingsBottomSheet
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.EksiNeonGreen
import com.example.ui.theme.OledCardSurface
import com.example.ui.theme.OledHairlineDivider
import com.example.ui.theme.OledOnAccentColor
import com.example.ui.theme.OledPillGreenBg
import com.example.ui.theme.OledTextMuted
import com.example.ui.theme.OledTextPrimary
import com.example.ui.theme.OledTextSecondary
import com.example.ui.theme.OledTopicRead
import com.example.ui.theme.OledTopicUnread
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Liste bu kadar süre durduğunda görünen öğeler için ön yükleme başlar. */
private const val VISIBLE_ITEMS_SETTLE_MS = 350L

/**
 * Tek elle kullanıma uygun Alt Navigasyon Barı sekmeleri:
 * Gündem, Bugün, Kanallar, DEBE & Enler, Arama, Profil
 */
enum class MainNavDestination(
    val title: String,
    val icon: ImageVector,
    val testTag: String
) {
    GUNDEM("Gündem", Icons.Default.Whatshot, "nav_gundem"),
    BUGUN("Bugün", Icons.Default.Today, "nav_bugun"),
    KANALLAR("Kanallar", Icons.Default.Tag, "nav_kanallar"),
    DEBE_ENLER("DEBE", Icons.Default.EmojiEvents, "nav_debe_enler"),
    ARAMA("Arama", Icons.Default.Search, "nav_arama"),
    PROFIL("Profilim", Icons.Default.Person, "nav_profil")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScaffold(
    viewModel: EksinViewModel
) {
    val activeAuthSheet by viewModel.activeAuthSheet.collectAsStateWithLifecycle()
    val pendingCfChallenge by viewModel.pendingCloudflareChallenge.collectAsStateWithLifecycle()
    val selectedTopic by viewModel.selectedTopic.collectAsStateWithLifecycle()
    val selectedSection by viewModel.selectedSection.collectAsStateWithLifecycle()
    val hasCfClearance by viewModel.hasCfClearance.collectAsStateWithLifecycle()
    val hasUserSession by viewModel.hasUserSession.collectAsStateWithLifecycle()
    val allReadStates by viewModel.allReadStates.collectAsStateWithLifecycle()
    val lastSeenEntryCounts by viewModel.lastSeenEntryCounts.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val showThemeDialog by viewModel.showThemeDialog.collectAsStateWithLifecycle()
    val activeAuthorNick by viewModel.activeAuthorNick.collectAsStateWithLifecycle()
    val authorProfileState by viewModel.selectedAuthorProfileState.collectAsStateWithLifecycle()
    val authorEntryTab by viewModel.authorEntryTab.collectAsStateWithLifecycle()
    val authorProfileEntriesState by viewModel.authorProfileEntriesState.collectAsStateWithLifecycle()
    val messageSubmitState by viewModel.messageSubmitState.collectAsStateWithLifecycle()
    val profileIsUserLoggedIn by viewModel.isUserLoggedIn.collectAsStateWithLifecycle()
    val settingsUsername by viewModel.currentUsername.collectAsStateWithLifecycle()
    val geminiApiKey by viewModel.geminiApiKey.collectAsStateWithLifecycle()
    val isGeminiKeyConfigured by viewModel.isGeminiKeyConfigured.collectAsStateWithLifecycle()

    val readStateByUrl = remember(allReadStates) {
        allReadStates.associateBy { it.topicKey }
    }

    val coroutineScope = rememberCoroutineScope()
    var currentDestination by rememberSaveable { mutableStateOf(MainNavDestination.GUNDEM) }
    var showSettingsSheet by remember { mutableStateOf(false) }

    // 2. KURAL: Her sekme için ayrı LazyListState ve ayrı LazyPagingItems en üst seviyede (TopicDetailScreen
    // veya AuthWebViewScreen açıldığında bile silinmeyecek şekilde) tutulur. Böylece bir başlığa tıklayıp
    // geri dönüldüğünde kaydırma konumu (firstVisibleItemIndex ve scrollOffset) %100 korunur.
    val gundemListState = rememberLazyListState()
    val bugunListState = rememberLazyListState()
    val olaylarListState = rememberLazyListState()
    val kanallarListState = rememberLazyListState()
    val debeListState = rememberLazyListState()
    val searchListState = rememberLazyListState()

    val gundemPagingItems = viewModel.gundemTopicsPagingFlow.collectAsLazyPagingItems()
    val bugunPagingItems = viewModel.bugunTopicsPagingFlow.collectAsLazyPagingItems()
    val isBugunApproximate by viewModel.isBugunApproximate.collectAsStateWithLifecycle()

    // Sekme verisi yalnızca sekme ilk açıldığında yüklenir.
    LaunchedEffect(currentDestination, selectedSection) {
        when (currentDestination) {
            MainNavDestination.GUNDEM -> if (selectedSection == LeftFrameSection.OLAYLAR) {
                viewModel.markTabVisible(EksinViewModel.TAB_OLAYLAR)
            }
            MainNavDestination.BUGUN -> viewModel.markTabVisible(EksinViewModel.TAB_BUGUN)
            MainNavDestination.KANALLAR -> viewModel.markTabVisible(EksinViewModel.TAB_KANALLAR)
            MainNavDestination.DEBE_ENLER -> viewModel.markTabVisible(EksinViewModel.TAB_DEBE)
            MainNavDestination.ARAMA -> viewModel.markTabVisible(EksinViewModel.TAB_ARAMA)
            MainNavDestination.PROFIL -> Unit
        }
    }
    val olaylarPagingItems = viewModel.olaylarTopicsPagingFlow.collectAsLazyPagingItems()
    val channelPagingItems = viewModel.channelTopicsPagingFlow.collectAsLazyPagingItems()
    val searchPagingItems = viewModel.searchTopicsPagingFlow.collectAsLazyPagingItems()

    var didInitialCookieSync by remember { mutableStateOf(false) }

    LaunchedEffect(activeAuthorNick) {
        viewModel.resetAuthorEntryTab()
        activeAuthorNick?.let { nick ->
            viewModel.selectAuthorEntryTab(nick, AuthorEntryTab.RECENT)
        }
    }

    LaunchedEffect(gundemPagingItems.itemCount, bugunPagingItems.itemCount) {
        if (!didInitialCookieSync && (gundemPagingItems.itemCount > 0 || bugunPagingItems.itemCount > 0)) {
            didInitialCookieSync = true
            viewModel.refreshCookieState()
        }
    }

    val topAppBarScrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val isDebeActive = currentDestination == MainNavDestination.DEBE_ENLER

    val handleBugunClick: () -> Unit = {
        val alreadyOnBugun = currentDestination == MainNavDestination.BUGUN
        currentDestination = MainNavDestination.BUGUN
        viewModel.selectSection(LeftFrameSection.BUGUN)
        if (alreadyOnBugun) {
            viewModel.forceRefreshBugun()
            coroutineScope.launch {
                bugunListState.animateScrollToItem(0)
            }
        }
    }

    // 1. KURAL: Alt veya üst bardaki "Gündem" butonuna tıklandığında:
    // - Başka sekmedeyse Gündem sekmesine geçer.
    // - Zaten Gündem sekmesindeyse (re-click) Gündem önbelleğini temizler, baştan çeker ve en üste kaydırır.
    val handleGundemClick: () -> Unit = {
        val alreadyOnGundem = currentDestination == MainNavDestination.GUNDEM &&
            selectedSection == LeftFrameSection.GUNDEM
        if (alreadyOnGundem) {
            viewModel.forceRefreshGundem()
            coroutineScope.launch {
                gundemListState.animateScrollToItem(0)
            }
        } else {
            currentDestination = MainNavDestination.GUNDEM
            viewModel.selectSection(LeftFrameSection.GUNDEM)
        }
    }

    // 4. KURAL: Üst bardaki "DEBE", üst çipteki "🏆 DEBE & Enler" ve alt bardaki "DEBE" butonlarının
    // tamamı aynı DEBE ekranını ve "Dünün En Beğenilenleri (DEBE)" sekmesini açar.
    val handleDebeClick: () -> Unit = {
        val alreadyOnDebe = currentDestination == MainNavDestination.DEBE_ENLER
        currentDestination = MainNavDestination.DEBE_ENLER
        viewModel.openDebeSection(forceReload = alreadyOnDebe)
        if (alreadyOnDebe) {
            coroutineScope.launch {
                debeListState.animateScrollToItem(0)
            }
        }
    }

    if (showThemeDialog) {
        ThemeSelectorDialog(
            currentTheme = themeMode,
            onSelectTheme = { viewModel.selectThemeMode(it) },
            onDismiss = { viewModel.dismissThemeDialog() }
        )
    }

    val blockedAuthorsForSettings by viewModel.blockedAuthors.collectAsStateWithLifecycle()
    val blockedTopicsForSettings by viewModel.blockedTopics.collectAsStateWithLifecycle()

    if (showSettingsSheet) {
        SettingsBottomSheet(
            isUserLoggedIn = profileIsUserLoggedIn,
            currentUsername = settingsUsername,
            hasSavedApiKey = isGeminiKeyConfigured,
            savedApiKey = geminiApiKey,
            currentThemeTitle = themeMode.title,
            hasCfClearance = hasCfClearance,
            blockedAuthors = blockedAuthorsForSettings,
            blockedTopics = blockedTopicsForSettings,
            onUnblockAuthor = { viewModel.unblockAuthor(it) },
            onUnblockTopic = { viewModel.unblockTopic(it) },
            onOpenLogin = {
                showSettingsSheet = false
                viewModel.openUserLogin()
            },
            onLogout = {
                showSettingsSheet = false
                viewModel.logout()
            },
            onSaveApiKey = { key ->
                viewModel.saveGeminiApiKey(key)
                showSettingsSheet = false
            },
            onClearApiKey = { viewModel.clearGeminiApiKey() },
            onOpenThemeSelector = {
                showSettingsSheet = false
                viewModel.openThemeDialog()
            },
            onOpenCloudflare = {
                showSettingsSheet = false
                viewModel.openCloudflareVerification()
            },
            onDismiss = { showSettingsSheet = false }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(topAppBarScrollBehavior.nestedScrollConnection),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    TopAppBar(
                        scrollBehavior = topAppBarScrollBehavior,
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            titleContentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(EksiNeonGreen)
                                    )
                                }
                                Text(
                                    text = "Ekşi+",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = (-0.5).sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        },
                        actions = {
                            // Kompakt tonal DEBE rozeti
                            Surface(
                                color = if (isDebeActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                                },
                                contentColor = if (isDebeActive) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .padding(end = 2.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { handleDebeClick() }
                                    .testTag("debe_capsule_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Whatshot,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "DEBE",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.3.sp
                                    )
                                }
                            }

                            TopBarIconAction(
                                icon = Icons.Default.Palette,
                                contentDescription = "Tema Seçici",
                                tint = MaterialTheme.colorScheme.primary,
                                testTag = "top_theme_button",
                                onClick = { viewModel.openThemeDialog() }
                            )

                            TopBarIconAction(
                                icon = Icons.Default.Security,
                                contentDescription = "Cloudflare Durumu",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                testTag = "top_cloudflare_button",
                                onClick = { viewModel.openCloudflareVerification() }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (hasCfClearance) EksiNeonGreen else Color(0xFFFFB74D)
                                        )
                                        .border(1.2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                        .testTag("cf_status_badge")
                                )
                            }

                            TopBarIconAction(
                                icon = Icons.Default.Refresh,
                                contentDescription = "Yenile",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                testTag = "top_refresh_button",
                                onClick = {
                                    if (currentDestination == MainNavDestination.GUNDEM &&
                                        selectedSection == LeftFrameSection.GUNDEM
                                    ) {
                                        handleGundemClick()
                                    } else if (currentDestination == MainNavDestination.BUGUN) {
                                        handleBugunClick()
                                    } else {
                                        viewModel.triggerRefresh()
                                    }
                                }
                            )

                            TopBarIconAction(
                                icon = Icons.Default.Settings,
                                contentDescription = "Ayarlar",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                testTag = "top_settings_button",
                                onClick = { showSettingsSheet = true }
                            )
                        }
                    )

                    // Yalnızca Gündem ekranına ait ikincil görünüm segmenti (alt bar ile mükerrer değil)
                    if (currentDestination == MainNavDestination.GUNDEM) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TopQuickSectionChip(
                                label = "Gündem",
                                selected = selectedSection == LeftFrameSection.GUNDEM,
                                onClick = { handleGundemClick() }
                            )
                            TopQuickSectionChip(
                                label = "Olaylar",
                                selected = selectedSection == LeftFrameSection.OLAYLAR,
                                onClick = { viewModel.selectSection(LeftFrameSection.OLAYLAR) }
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        thickness = 0.5.dp
                    )
                }
            },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    thickness = 0.5.dp
                )
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 0.dp
                ) {
                    val navColors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    MainNavDestination.entries.forEach { destination ->
                        val isSelected = currentDestination == destination
                        NavigationBarItem(
                            selected = isSelected,
                            onClick = {
                                when (destination) {
                                    MainNavDestination.GUNDEM -> handleGundemClick()
                                    MainNavDestination.BUGUN -> handleBugunClick()
                                    MainNavDestination.KANALLAR -> {
                                        val alreadyOnKanallar = currentDestination == MainNavDestination.KANALLAR
                                        currentDestination = MainNavDestination.KANALLAR
                                        if (alreadyOnKanallar) {
                                            viewModel.invalidateChannelCache()
                                            channelPagingItems.refresh()
                                            coroutineScope.launch {
                                                kanallarListState.animateScrollToItem(0)
                                            }
                                        }
                                    }
                                    MainNavDestination.DEBE_ENLER -> handleDebeClick()
                                    MainNavDestination.ARAMA -> {
                                        currentDestination = MainNavDestination.ARAMA
                                    }
                                    MainNavDestination.PROFIL -> {
                                        currentDestination = MainNavDestination.PROFIL
                                    }
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = destination.icon,
                                    contentDescription = destination.title
                                )
                            },
                            label = {
                                Text(
                                    text = destination.title,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            colors = navColors,
                            modifier = Modifier.testTag(destination.testTag)
                        )
                    }
                }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                if (!hasCfClearance && pendingCfChallenge != null) {
                    val challenge = pendingCfChallenge
                    if (challenge != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = challenge.reason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = OledTextPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                AssistChip(
                                    onClick = {
                                        viewModel.openCloudflareVerification(challenge.targetUrl)
                                    },
                                    label = {
                                        Text(
                                            text = "Doğrula",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = EksiNeonGreen
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    when (currentDestination) {
                        MainNavDestination.GUNDEM -> {
                            val activePaging = if (selectedSection == LeftFrameSection.OLAYLAR) {
                                olaylarPagingItems
                            } else {
                                gundemPagingItems
                            }
                            val activeState = if (selectedSection == LeftFrameSection.OLAYLAR) {
                                olaylarListState
                            } else {
                                gundemListState
                            }
                            val emptyTitle = if (selectedSection == LeftFrameSection.OLAYLAR) {
                                "Olaylar"
                            } else {
                                "Gündem"
                            }

                            TopicPagingList(
                                pagingItems = activePaging,
                                listState = activeState,
                                isDebeMode = false,
                                readStateByUrl = readStateByUrl,
                                lastSeenEntryCounts = lastSeenEntryCounts,
                                onTopicClick = { topic ->
                                    viewModel.openTopic(topic = topic, preferTodayMode = true)
                                },
                                onOpenCloudflare = { viewModel.openCloudflareVerification() },
                                emptyMessage = "$emptyTitle sekmesinde başlık bulunamadı.",
                                onTopicsVisible = { topics ->
                                    if (selectedSection == LeftFrameSection.GUNDEM) {
                                        viewModel.prefetchVisibleTopics(topics)
                                    }
                                }
                            )
                        }

                        MainNavDestination.BUGUN -> Column(modifier = Modifier.fillMaxSize()) {
                            if (isBugunApproximate) {
                                Text(
                                    text = "Bugün listesi alınamadı. Yerine gündem ve kanal başlıkları gösteriliyor.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                            TopicPagingList(
                                pagingItems = bugunPagingItems,
                                listState = bugunListState,
                                isDebeMode = false,
                                readStateByUrl = readStateByUrl,
                                lastSeenEntryCounts = lastSeenEntryCounts,
                                onTopicClick = { topic ->
                                    viewModel.openTopic(
                                        topic = topic,
                                        preferTodayMode = true
                                    )
                                },
                                onOpenCloudflare = { viewModel.openCloudflareVerification() },
                                emptyMessage = "Bugün sekmesinde başlık bulunamadı.",
                                onTopicsVisible = { viewModel.prefetchVisibleTopics(it) }
                            )
                        }

                        MainNavDestination.KANALLAR -> {
                            ChannelsScreenContent(
                                viewModel = viewModel,
                                channelPagingItems = channelPagingItems,
                                listState = kanallarListState,
                                readStateByUrl = readStateByUrl,
                                lastSeenEntryCounts = lastSeenEntryCounts,
                                onTopicClick = { topic ->
                                    viewModel.openTopic(topic = topic, preferTodayMode = true)
                                },
                                onOpenCloudflare = { viewModel.openCloudflareVerification() }
                            )
                        }

                        MainNavDestination.DEBE_ENLER -> {
                            DebeAndPeriodicBestsScreenContent(
                                viewModel = viewModel,
                                listState = debeListState,
                                readStateByUrl = readStateByUrl,
                                lastSeenEntryCounts = lastSeenEntryCounts
                            )
                        }

                        MainNavDestination.ARAMA -> {
                            SearchScreenContent(
                                viewModel = viewModel,
                                searchPagingItems = searchPagingItems,
                                searchListState = searchListState,
                                readStateByUrl = readStateByUrl,
                                lastSeenEntryCounts = lastSeenEntryCounts,
                                onTopicClick = { viewModel.openTopic(it, preferTodayMode = false) },
                                onOpenCloudflare = { viewModel.openCloudflareVerification() }
                            )
                        }

                        MainNavDestination.PROFIL -> {
                            ProfileScreen(
                                viewModel = viewModel,
                                onOpenTopic = { topic ->
                                    viewModel.openTopic(topic, preferTodayMode = false)
                                },
                                onOpenAuthorProfile = { nick -> viewModel.openAuthorProfile(nick) },
                                onRequestLogin = { viewModel.openUserLogin() }
                            )
                        }
                    }
                }
            }
        }

        // Başlık Detay Ekranı (Alt katmandaki Scaffold ve LazyListState'leri yok etmeden üstte açılır)
        selectedTopic?.let { topic ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                TopicDetailScreen(
                    topic = topic,
                    viewModel = viewModel,
                    onBack = { viewModel.closeTopicDetail() }
                )
            }
        }

        // Yazar Profili Ekranı (seçili başlık detayının da üzerine açılır)
        activeAuthorNick?.let { nick ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                BackHandler { viewModel.closeAuthorProfile() }
                AuthorProfileScreen(
                    authorNick = nick,
                    profileState = authorProfileState,
                    entryTab = authorEntryTab,
                    entryTabState = authorProfileEntriesState,
                    onEntryTabChange = { tab -> viewModel.selectAuthorEntryTab(nick, tab) },
                    messageSubmitState = messageSubmitState,
                    isUserLoggedIn = profileIsUserLoggedIn,
                    onBack = { viewModel.closeAuthorProfile() },
                    onRefresh = { viewModel.openAuthorProfile(nick) },
                    onOpenTopic = { topic ->
                        viewModel.closeAuthorProfile()
                        viewModel.openTopic(topic, preferTodayMode = false)
                    },
                    onSendMessage = { toNick, message ->
                        viewModel.sendDirectMessage(toNick, message)
                    },
                    onResetMessageState = { viewModel.resetMessageSubmitState() },
                    onRequestLogin = { viewModel.openUserLogin() }
                )
            }
        }

        // Cloudflare Doğrulama veya Giriş WebView Ekranı
        activeAuthSheet?.let { sheet ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                AuthWebViewScreen(
                    initialUrl = sheet.url,
                    mode = sheet.mode,
                    cookieJar = viewModel.cookieJar,
                    userAgentProvider = viewModel.userAgentProvider,
                    webViewFetchBridge = viewModel.webViewFetchBridge,
                    onVerificationSuccess = { viewModel.onAuthVerificationCompleted() },
                    onDismiss = { viewModel.onAuthVerificationDismissed() }
                )
            }
        }
    }
}

@Composable
private fun TopBarIconAction(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    testTag: String,
    onClick: () -> Unit,
    overlay: (@Composable BoxScope.() -> Unit)? = null
) {
    Box(
        modifier = Modifier
            .padding(start = 4.dp)
            .size(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
        overlay?.invoke(this)
    }
}

@Composable
private fun ProfileStatusRow(
    label: String,
    statusText: String,
    active: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (active) EksiNeonGreen else Color(0xFFFFB74D))
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = OledTextPrimary,
            maxLines = 1,
            modifier = Modifier.weight(1f)
        )
        Surface(
            color = if (active) OledPillGreenBg else MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(
                width = 0.5.dp,
                color = if (active) EksiNeonGreen.copy(alpha = 0.5f) else OledHairlineDivider
            )
        ) {
            Text(
                text = statusText,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (active) EksiNeonGreen else OledTextSecondary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun TopQuickSectionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        label = "chip_container"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "chip_content"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        label = "chip_border"
    )

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(0.8.dp, borderColor)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

/**
 * 1. ÖZELLİK: KANALLAR SEKMESİ (`https://eksisozluk.com/basliklar/kanal/{kanal_slug}?p={page}`).
 * Üst kısımda yatay kaydırılabilir 14 kanal çipi (`#spor`, `#teknoloji`, `#siyaset`, `#ekonomi`,
 * `#sinema`, `#oyun`, `#bilim`, `#müzik`, `#edebiyat`, `#tarih`, `#otomotiv`, `#havacılık`,
 * `#ilişkiler`, `#sağlık`) ve altında o kanalın güncel başlıkları yer alır.
 */
@Composable
private fun ChannelsScreenContent(
    viewModel: EksinViewModel,
    channelPagingItems: LazyPagingItems<TopicItem>,
    listState: LazyListState,
    readStateByUrl: Map<String, TopicReadStateEntity>,
    lastSeenEntryCounts: Map<String, Int>,
    onTopicClick: (TopicItem) -> Unit,
    onOpenCloudflare: () -> Unit
) {
    val selectedChannel by viewModel.selectedChannel.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Yatay kaydırılabilir Kanal Çipleri (FilterChip)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("channels_filter_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EksiChannel.entries.forEach { channel ->
                val isSelected = selectedChannel == channel
                FilterChip(
                    selected = isSelected,
                    onClick = {
                        if (isSelected) {
                            viewModel.invalidateChannelCache()
                            channelPagingItems.refresh()
                            coroutineScope.launch { listState.animateScrollToItem(0) }
                        } else {
                            viewModel.selectChannel(channel)
                            coroutineScope.launch { listState.scrollToItem(0) }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    label = {
                        Text(
                            text = channel.hashtag,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EksiNeonGreen,
                        selectedLabelColor = OledOnAccentColor,
                        containerColor = OledCardSurface,
                        labelColor = OledTextPrimary
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = isSelected,
                        borderColor = OledHairlineDivider,
                        selectedBorderColor = EksiNeonGreen
                    ),
                    modifier = Modifier.testTag("channel_chip_${channel.slug}")
                )
            }
        }

        // Seçili kanal bilgi bandı
        Surface(
            color = OledPillGreenBg,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${selectedChannel.hashtag} kanalı",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = EksiNeonGreen,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = EksiNeonGreen.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "Güncel Başlıklar",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = EksiNeonGreen,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = OledHairlineDivider, thickness = 0.5.dp)

        TopicPagingList(
            pagingItems = channelPagingItems,
            listState = listState,
            isDebeMode = false,
            readStateByUrl = readStateByUrl,
            lastSeenEntryCounts = lastSeenEntryCounts,
            onTopicClick = onTopicClick,
            onOpenCloudflare = onOpenCloudflare,
            emptyMessage = "${selectedChannel.hashtag} kanalında güncel başlık bulunamadı.",
            onTopicsVisible = { viewModel.prefetchVisibleTopics(it) }
        )
    }
}

/**
 * 3. ÖZELLİK: GELİŞMİŞ DEBE VE DÖNEMSEL ENLER (GÜN / HAFTA / AY) SEKMESİ.
 * - Kategori 1: Dünün En Beğenilen Entry'leri (DEBE 50 - `/debe`)
 * - Kategori 2: Dönemsel Enler (`Önceki Gün`, `Önceki Hafta`, `Önceki Ay`)
 *   ve alt sekmeler (`En Beğenilen Entry'ler`, `En Popüler Konular`).
 */
@Composable
private fun DebeAndPeriodicBestsScreenContent(
    viewModel: EksinViewModel,
    listState: LazyListState,
    readStateByUrl: Map<String, TopicReadStateEntity>,
    lastSeenEntryCounts: Map<String, Int>
) {
    val activeCategory by viewModel.debeAndStatsCategory.collectAsStateWithLifecycle()
    val activePeriod by viewModel.periodicTimeRange.collectAsStateWithLifecycle()
    val activeRankingTab by viewModel.periodicRankingTab.collectAsStateWithLifecycle()
    val uiState by viewModel.debeAndStatsUiState.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Ana Kategori Seçici: 1) Dünün En Beğenilenleri (DEBE) | 2) Dönemsel Enler (Gün/Hafta/Ay)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DebeAndStatsCategory.entries.forEach { category ->
                    val isSelected = activeCategory == category
                    FilterChip(
                        selected = isSelected,
                        onClick = { viewModel.selectDebeAndStatsCategory(category) },
                        shape = RoundedCornerShape(50),
                        label = {
                            Text(
                                text = category.title,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EksiNeonGreen,
                            selectedLabelColor = OledOnAccentColor,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            labelColor = OledTextPrimary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = OledHairlineDivider,
                            selectedBorderColor = EksiNeonGreen
                        ),
                        modifier = Modifier.testTag("debe_cat_${category.name.lowercase()}")
                    )
                }
            }

            // Dönemsel Enler aktifse: Dönem Çipleri (Önceki Gün / Önceki Hafta / Önceki Ay) +
            // Alt Sekmeler (En Beğenilen Entry'ler / En Popüler Konular)
            AnimatedVisibility(visible = activeCategory == DebeAndStatsCategory.PERIODIC_BESTS) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PeriodicTimeRange.entries.forEach { period ->
                            val isSelected = activePeriod == period
                            FilterChip(
                                selected = isSelected,
                                onClick = { viewModel.selectPeriodicTimeRange(period) },
                                shape = RoundedCornerShape(50),
                                label = {
                                    Text(
                                        text = period.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = OledPillGreenBg,
                                    selectedLabelColor = EksiNeonGreen,
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    labelColor = OledTextPrimary
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSelected,
                                    borderColor = OledHairlineDivider,
                                    selectedBorderColor = EksiNeonGreen
                                ),
                                modifier = Modifier.testTag("period_chip_${period.name.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PeriodicRankingTab.entries.forEach { tab ->
                            val isSelected = activeRankingTab == tab
                            Surface(
                                color = if (isSelected) EksiNeonGreen else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { viewModel.selectPeriodicRankingTab(tab) }
                                    .border(
                                        width = 0.8.dp,
                                        color = if (isSelected) EksiNeonGreen else OledHairlineDivider,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .testTag("periodic_tab_${tab.name.lowercase()}")
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = tab.title,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                        color = if (isSelected) OledOnAccentColor else OledTextPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = OledHairlineDivider, thickness = 0.5.dp)

        when (val state = uiState) {
            is DebeAndStatsUiState.Loading -> {
                TopicListSkeletonShimmer(itemCount = 10)
            }

            is DebeAndStatsUiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = OledTextSecondary
                        )
                        Button(
                            onClick = { viewModel.loadDebeAndStats() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EksiNeonGreen,
                                contentColor = OledOnAccentColor
                            ),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text("Tekrar Dene", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            is DebeAndStatsUiState.Success -> {
                val latestItems by rememberUpdatedState(state.items)
                LaunchedEffect(listState) {
                    snapshotFlow {
                        if (listState.isScrollInProgress) {
                            emptyList()
                        } else {
                            listState.layoutInfo.visibleItemsInfo.map { it.index to it.key }
                        }
                    }
                        .distinctUntilChanged()
                        .collectLatest { visible ->
                            if (visible.isEmpty()) return@collectLatest
                            delay(VISIBLE_ITEMS_SETTLE_MS)
                            viewModel.loadRankedDetailsForVisible(
                                visible.mapNotNull { (index, _) -> latestItems.getOrNull(index) }
                            )
                        }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    Surface(
                        color = OledPillGreenBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = state.subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = EksiNeonGreen
                            )
                            Text(
                                text = "Yenile ↻",
                                style = MaterialTheme.typography.labelSmall,
                                color = OledTextSecondary,
                                modifier = Modifier.clickable { viewModel.refreshDebeAndStats() }
                            )
                        }
                    }

                    HorizontalDivider(color = OledHairlineDivider, thickness = 0.5.dp)

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .testTag("debe_stats_list"),
                        contentPadding = PaddingValues(vertical = 2.dp)
                    ) {
                        itemsIndexed(
                            items = state.items,
                            key = { idx, item -> "${idx}_${item.url}" }
                        ) { index, item ->
                            val cleanUrl = item.url.substringBefore('?').trim().lowercase()
                            val titleKey = "title:${item.title.trim().lowercase()}"
                            val lastSeenCount = lastSeenEntryCounts[cleanUrl]
                                ?: lastSeenEntryCounts[titleKey]
                                ?: if (readStateByUrl.containsKey(item.url.substringBefore('?'))) 0 else null
                            val currentCount = item.badgeText.filter { it.isDigit() }.toIntOrNull() ?: 0
                            val hasNewEntriesAfterRead = lastSeenCount != null &&
                                lastSeenCount > 0 &&
                                currentCount > lastSeenCount
                            val isRead = lastSeenCount != null && !hasNewEntriesAfterRead

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.background)
                                    .clickable { viewModel.openRankedItem(item) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        color = OledPillGreenBg,
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .size(30.dp)
                                            .border(0.6.dp, EksiNeonGreen.copy(alpha = 0.45f), CircleShape)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "${index + 1}",
                                                color = EksiNeonGreen,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                        }
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            fontSize = 15.sp,
                                            lineHeight = 21.sp,
                                            color = if (isRead) OledTopicRead else OledTopicUnread,
                                            fontWeight = if (isRead) FontWeight.Normal else FontWeight.Medium
                                        )
                                        if (!item.author.isNullOrBlank() || !item.entryId.isNullOrBlank()) {
                                            Spacer(modifier = Modifier.height(3.dp))
                                            val metaText = buildString {
                                                if (!item.author.isNullOrBlank()) {
                                                    append("@${item.author}")
                                                }
                                                if (!item.entryId.isNullOrBlank()) {
                                                    if (isNotEmpty()) append(" • ")
                                                    append("Entry #${item.entryId}")
                                                }
                                            }
                                            Text(
                                                text = metaText,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontSize = 11.sp,
                                                color = EksiNeonGreen.copy(alpha = 0.8f)
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                val pillText = when {
                                    (activeCategory == DebeAndStatsCategory.DEBE || activeRankingTab == PeriodicRankingTab.TOP_ENTRIES) &&
                                        item.favoriteCount > 0 -> "♥ ${item.favoriteCount}"
                                    item.badgeText.isNotBlank() -> item.badgeText
                                    else -> "♥ ..."
                                }

                                Surface(
                                    color = OledPillGreenBg,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier
                                        .border(
                                            width = 0.6.dp,
                                            color = EksiNeonGreen.copy(alpha = 0.45f),
                                            shape = RoundedCornerShape(50)
                                        )
                                        .testTag("debe_fav_pill_${index + 1}")
                                ) {
                                    Text(
                                        text = pillText,
                                        color = EksiNeonGreen,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            HorizontalDivider(color = OledHairlineDivider, thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 3. ÖZELLİK: ANLIK ARAMA ÖNERİLERİ (AUTOCOMPLETE - BAŞLIKLAR VE @YAZARLAR) + SAYFALAMALI ARAMA.
 */
@Composable
private fun SearchScreenContent(
    viewModel: EksinViewModel,
    searchPagingItems: LazyPagingItems<TopicItem>,
    searchListState: LazyListState,
    readStateByUrl: Map<String, TopicReadStateEntity>,
    lastSeenEntryCounts: Map<String, Int>,
    onTopicClick: (TopicItem) -> Unit,
    onOpenCloudflare: () -> Unit
) {
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val sortOrder by viewModel.searchSortOrder.collectAsStateWithLifecycle()
    val submittedFilter by viewModel.submittedSearchFilter.collectAsStateWithLifecycle()
    val autocompleteState by viewModel.autocompleteState.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { viewModel.updateSearchQuery(it) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("search_input_field"),
            placeholder = {
                Text(
                    text = "Başlık veya @yazar ara (anlık öneri + p=1,2..)",
                    color = OledTextMuted
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = EksiNeonGreen
                )
            },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (autocompleteState.isLoading) {
                        CircularProgressIndicator(
                            color = EksiNeonGreen,
                            strokeWidth = 2.dp,
                            modifier = Modifier
                                .size(18.dp)
                                .padding(end = 4.dp)
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Temizle",
                                tint = OledTextSecondary
                            )
                        }
                    }
                }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    focusManager.clearFocus()
                    viewModel.submitSearch()
                }
            ),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                focusedTextColor = MaterialTheme.colorScheme.onSurface,
                unfocusedTextColor = MaterialTheme.colorScheme.onSurface
            ),
            shape = RoundedCornerShape(28.dp)
        )

        // Anlık Arama Önerileri (Autocomplete) Açılır Kartı / Listesi:
        // Kullanıcı en az 2 harf yazdığında ve öneri varsa arama kutusunun hemen altında belirir.
        AnimatedVisibility(
            visible = query.trim().length >= 2 &&
                (autocompleteState.hasAnySuggestion || autocompleteState.isLoading)
        ) {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("autocomplete_suggestions_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (!autocompleteState.hasAnySuggestion && autocompleteState.isLoading) {
                        Text(
                            text = "Öneriler aranıyor…",
                            fontSize = 12.sp,
                            color = OledTextMuted,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Anlık Öneriler (\"${autocompleteState.query}\")",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "Kapat ✕",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                            modifier = Modifier.clickable { viewModel.dismissAutocomplete() }
                        )
                    }

                    HorizontalDivider(color = OledHairlineDivider, thickness = 0.5.dp)

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .testTag("autocomplete_suggestions_list")
                    ) {
                        // 1) Başlık Önerileri (Titles)
                        itemsIndexed(
                            items = autocompleteState.titleSuggestions,
                            key = { idx, item -> "ac_title_${idx}_${item.title}" }
                        ) { _, suggestion ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        viewModel.dismissAutocomplete()
                                        onTopicClick(suggestion)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Search,
                                        contentDescription = null,
                                        tint = EksiNeonGreen,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Text(
                                        text = suggestion.title,
                                        fontSize = 14.sp,
                                        color = OledTextPrimary,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                if (suggestion.entryCountText.isNotBlank() || suggestion.entryCount > 0) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        color = OledPillGreenBg,
                                        shape = RoundedCornerShape(50)
                                    ) {
                                        Text(
                                            text = suggestion.entryCountText.ifBlank {
                                                suggestion.entryCount.toString()
                                            },
                                            color = EksiNeonGreen,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = OledHairlineDivider, thickness = 0.5.dp)
                        }

                        // 2) Yazar Önerileri (Nicks)
                        itemsIndexed(
                            items = autocompleteState.nickSuggestions,
                            key = { idx, nick -> "ac_nick_${idx}_$nick" }
                        ) { _, nick ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        viewModel.openAuthorSuggestion(nick)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        tint = EksiNeonGreen,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Text(
                                        text = "@$nick",
                                        fontSize = 14.sp,
                                        color = EksiNeonGreen,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Surface(
                                    color = OledPillGreenBg,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.border(
                                        width = 0.6.dp,
                                        color = EksiNeonGreen.copy(alpha = 0.45f),
                                        shape = RoundedCornerShape(50)
                                    )
                                ) {
                                    Text(
                                        text = "@yazar",
                                        color = EksiNeonGreen,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            HorizontalDivider(color = OledHairlineDivider, thickness = 0.5.dp)
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SearchSortOrder.entries.forEach { order ->
                FilterChip(
                    selected = sortOrder == order,
                    onClick = { viewModel.selectSearchSortOrder(order) },
                    label = { Text(order.label, fontSize = 12.sp) },
                    shape = RoundedCornerShape(50),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EksiNeonGreen,
                        selectedLabelColor = OledOnAccentColor,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        labelColor = OledTextPrimary
                    )
                )
            }
        }

        HorizontalDivider(color = OledHairlineDivider, thickness = 0.5.dp)

        if (submittedFilter.keywords.isBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Aramak istediğiniz başlığı veya @yazarı yazın; anlık önerilerden seçin ya da klavyeden Ara tuşuna basın.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = OledTextSecondary
                )
            }
        } else {
            TopicPagingList(
                pagingItems = searchPagingItems,
                listState = searchListState,
                isDebeMode = false,
                readStateByUrl = readStateByUrl,
                lastSeenEntryCounts = lastSeenEntryCounts,
                onTopicClick = onTopicClick,
                onOpenCloudflare = onOpenCloudflare,
                emptyMessage = "\"${submittedFilter.keywords}\" için başlık sonucu bulunamadı."
            )
        }
    }
}

/**
 * 1. ÖZELLİK: AKILLI OKUNDU TAKİBİ (OKUNAN BAŞLIĞA YENİ ENTRY GİRİLDİĞİNDE SOLUKLUĞUN KALKMASI).
 * - Hiç tıklanmadıysa (`lastSeenCount == null`): Parlak (Okunmamış - `OledTopicUnread`)
 * - Daha önce tıklandıysa ve `güncelEntrySayısı <= lastSeenEntryCount` ise: Soluk (Okundu - `OledTopicRead`)
 * - Daha önce tıklandıysa AMA `güncelEntrySayısı > lastSeenEntryCount` ise (yeni entry girildiyse):
 *   Solukluk kalkar ve yeniden Parlak (Okunmamış - `OledTopicUnread`) gösterilir!
 */
@Composable
private fun TopicPagingList(
    pagingItems: LazyPagingItems<TopicItem>,
    listState: LazyListState,
    isDebeMode: Boolean,
    readStateByUrl: Map<String, TopicReadStateEntity>,
    lastSeenEntryCounts: Map<String, Int>,
    onTopicClick: (TopicItem) -> Unit,
    onOpenCloudflare: () -> Unit,
    emptyMessage: String,
    onTopicsVisible: ((List<TopicItem>) -> Unit)? = null
) {
    val refreshState = pagingItems.loadState.refresh
    val currentOnTopicsVisible by rememberUpdatedState(onTopicsVisible)

    LaunchedEffect(listState, pagingItems) {
        snapshotFlow {
            if (listState.isScrollInProgress) {
                emptyList()
            } else {
                listState.layoutInfo.visibleItemsInfo.map { it.index to it.key }
            }
        }
            .distinctUntilChanged()
            .collectLatest { visible ->
                if (visible.isEmpty()) return@collectLatest
                delay(VISIBLE_ITEMS_SETTLE_MS)
                val topics = visible.mapNotNull { (index, _) ->
                    if (index < pagingItems.itemCount) pagingItems.peek(index) else null
                }
                if (topics.isNotEmpty()) currentOnTopicsVisible?.invoke(topics)
            }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (refreshState is LoadState.Loading && pagingItems.itemCount == 0) {
            TopicListSkeletonShimmer()
            return@Box
        }

        Column(modifier = Modifier.fillMaxSize()) {
            if (refreshState is LoadState.Loading && pagingItems.itemCount > 0) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = EksiNeonGreen,
                    trackColor = Color.Transparent
                )
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .testTag("topic_paging_list"),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(
                    count = pagingItems.itemCount,
                    key = { index -> "${index}_${pagingItems.peek(index)?.url ?: "topic"}" },
                    contentType = { "topic_item" }
                ) { index ->
                    val item = pagingItems[index] ?: return@items
                    val savedRead = readStateByUrl[item.cleanUrl]
                    val normalizedUrlKey = item.cleanUrl.trim().lowercase()
                    val titleKey = "title:${item.title.trim().lowercase()}"

                    val lastSeenCount: Int? = lastSeenEntryCounts[normalizedUrlKey]
                        ?: lastSeenEntryCounts[titleKey]
                        ?: if (savedRead != null) 0 else null

                    val hasNewEntriesAfterRead = lastSeenCount != null &&
                        lastSeenCount > 0 &&
                        item.entryCount > lastSeenCount

                    val isRead = lastSeenCount != null && !hasNewEntriesAfterRead

                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .clickable { onTopicClick(item) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Yeni entry olan başlıklarda ince zümrüt dikey vurgu
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(
                                        if (hasNewEntriesAfterRead) EksiNeonGreen else Color.Transparent
                                    )
                            )
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (isDebeMode) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.size(26.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = "${index + 1}",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            fontSize = 15.sp,
                                            lineHeight = 21.sp,
                                            color = if (isRead) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            fontWeight = when {
                                                hasNewEntriesAfterRead -> FontWeight.SemiBold
                                                isRead -> FontWeight.Normal
                                                else -> FontWeight.Medium
                                            }
                                        )
                                        if (hasNewEntriesAfterRead && lastSeenCount != null) {
                                            val addedCount = (item.entryCount - lastSeenCount).coerceAtLeast(1)
                                            Spacer(modifier = Modifier.height(5.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Surface(
                                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        text = "+$addedCount yeni",
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                                savedRead?.let { read ->
                                                    Text(
                                                        text = "Sayfa ${read.pageNumber}",
                                                        fontSize = 11.sp,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                                    )
                                                }
                                            }
                                        } else if (savedRead != null) {
                                            Spacer(modifier = Modifier.height(5.dp))
                                            Text(
                                                text = "Sayfa ${savedRead.pageNumber}",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                            )
                                        }
                                    }
                                }

                                val badgeText = when {
                                    isDebeMode && item.favoriteCount > 0 -> "♥ ${item.favoriteCount}"
                                    isDebeMode && item.entryCountText.isNotBlank() -> item.entryCountText
                                    isDebeMode -> "♥ ..."
                                    item.entryCountText.isNotBlank() -> item.entryCountText
                                    item.entryCount > 0 -> item.entryCount.toString()
                                    else -> ""
                                }

                                if (badgeText.isNotBlank()) {
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Surface(
                                        color = if (hasNewEntriesAfterRead) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        },
                                        contentColor = if (hasNewEntriesAfterRead) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (pagingItems.loadState.append is LoadState.Loading) {
                    item(contentType = "shimmer") {
                        TopicListSkeletonShimmer(itemCount = 3)
                    }
                }
            }
        }

        if (refreshState is LoadState.Error && pagingItems.itemCount == 0) {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(20.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = EksiNeonGreen,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "Bağlantı Kontrolü",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = OledTextPrimary
                    )
                    Text(
                        text = refreshState.error.localizedMessage ?: "Bağlantı hatası",
                        style = MaterialTheme.typography.bodySmall,
                        color = OledTextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AssistChip(
                            onClick = { pagingItems.retry() },
                            label = { Text("Tekrar Dene") },
                            colors = AssistChipDefaults.assistChipColors(
                                labelColor = OledTextPrimary
                            )
                        )
                        Button(
                            onClick = onOpenCloudflare,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EksiNeonGreen,
                                contentColor = OledOnAccentColor
                            )
                        ) {
                            Text("Doğrula", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else if (refreshState is LoadState.NotLoading && pagingItems.itemCount == 0) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = emptyMessage,
                    color = OledTextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileAndStudioScreenContent(
    viewModel: EksinViewModel,
    hasUserSession: Boolean,
    onOpenTopicUrl: (String, String) -> Unit
) {
    val readStates by viewModel.allReadStates.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarkedEntries.collectAsStateWithLifecycle()
    val hasCfClearance by viewModel.hasCfClearance.collectAsStateWithLifecycle()
    val currentTheme by viewModel.themeMode.collectAsStateWithLifecycle()
    val savedGeminiKey by viewModel.geminiApiKey.collectAsStateWithLifecycle()
    val isGeminiKeyConfigured by viewModel.isGeminiKeyConfigured.collectAsStateWithLifecycle()

    val selectedModel by viewModel.selectedImageModel.collectAsStateWithLifecycle()
    val selectedSize by viewModel.selectedImageSize.collectAsStateWithLifecycle()
    val selectedRatio by viewModel.selectedAspectRatio.collectAsStateWithLifecycle()
    val aiImageState by viewModel.aiImageState.collectAsStateWithLifecycle()

    var apiKeyInput by rememberSaveable(savedGeminiKey) {
        mutableStateOf(savedGeminiKey)
    }
    var showApiKeyPlain by rememberSaveable { mutableStateOf(false) }
    var apiKeyFeedbackMessage by remember { mutableStateOf<String?>(null) }

    var promptInput by rememberSaveable {
        mutableStateOf("Gece yarısı OLED siyah ekranda yeşil neon ışıklarla aydınlanan fütüristik sözlük kütüphanesi")
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. Tema / Renk Seçici Kartı (OLED Siyah, Koyu Gri, Açık)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, OledHairlineDivider, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Palette,
                            contentDescription = null,
                            tint = EksiNeonGreen,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Arayüz Teması",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = EksiNeonGreen,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            val isSelected = currentTheme == mode
                            val previewBg = when {
                                mode.storageKey.contains("oled", ignoreCase = true) ||
                                    mode.title.contains("OLED", ignoreCase = true) -> Color(0xFF000000)
                                mode.storageKey.contains("dark", ignoreCase = true) ||
                                    mode.storageKey.contains("koyu", ignoreCase = true) ||
                                    mode.title.contains("Koyu", ignoreCase = true) -> Color(0xFF18181B)
                                else -> Color(0xFFFFFFFF)
                            }
                            val shortLabel = when {
                                mode.title.contains("OLED", ignoreCase = true) -> "OLED"
                                mode.title.contains("Koyu", ignoreCase = true) -> "Koyu"
                                mode.title.contains("Beyaz", ignoreCase = true) ||
                                    mode.title.contains("Açık", ignoreCase = true) -> "Açık"
                                else -> mode.title.substringBefore(' ').take(6)
                            }
                            Surface(
                                onClick = { viewModel.selectThemeMode(mode) },
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                } else {
                                    MaterialTheme.colorScheme.background
                                },
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(
                                    width = if (isSelected) 1.2.dp else 0.5.dp,
                                    color = if (isSelected) EksiNeonGreen else OledHairlineDivider
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("profile_theme_${mode.storageKey}")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(CircleShape)
                                            .background(previewBg)
                                            .border(
                                                width = 2.dp,
                                                color = EksiNeonGreen.copy(alpha = if (isSelected) 1f else 0.35f),
                                                shape = CircleShape
                                            )
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = EksiNeonGreen,
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .size(12.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = shortLabel,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) EksiNeonGreen else OledTextPrimary,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 1. Oturum & Cloudflare Kartı
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, OledHairlineDivider, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = EksiNeonGreen,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Profil, Oturum & Bağlantı",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = EksiNeonGreen,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            onClick = {
                                viewModel.cookieJar.clearAllCookies {
                                    viewModel.refreshCookieState()
                                }
                            },
                            color = MaterialTheme.colorScheme.background,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.5.dp, OledHairlineDivider),
                            modifier = Modifier.testTag("profile_reset_session_button")
                        ) {
                            Text(
                                text = "Sıfırla",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = OledTextSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    ProfileStatusRow(
                        label = "Ekşi Sözlük Oturumu",
                        statusText = if (hasUserSession) "Açık" else "Misafir",
                        active = hasUserSession
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    ProfileStatusRow(
                        label = "Bağlantı Durumu",
                        statusText = if (hasCfClearance) "Doğrulandı" else "Bekleniyor",
                        active = hasCfClearance
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { viewModel.openUserLogin() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EksiNeonGreen,
                                contentColor = OledOnAccentColor
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("profile_login_button")
                        ) {
                            Text(
                                text = "Ekşi Giriş Yap",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.openCloudflareVerification() },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, EksiNeonGreen.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("open_auth_webview_button")
                        ) {
                            Text(
                                text = "Doğrulama",
                                fontSize = 13.sp,
                                color = EksiNeonGreen,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        // 1.5 Gemini API Anahtarı (Google AI Studio - Free Tier & SharedPreferences)
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, OledHairlineDivider, RoundedCornerShape(14.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = EksiNeonGreen
                            )
                            Text(
                                text = "Gemini API Anahtarı",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = EksiNeonGreen,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Surface(
                            color = if (isGeminiKeyConfigured) OledPillGreenBg else MaterialTheme.colorScheme.background,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.border(
                                width = 0.6.dp,
                                color = if (isGeminiKeyConfigured) EksiNeonGreen else OledHairlineDivider,
                                shape = RoundedCornerShape(50)
                            )
                        ) {
                            Text(
                                text = if (isGeminiKeyConfigured) "Aktif" else "Girilmedi",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isGeminiKeyConfigured) EksiNeonGreen else OledTextSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = "Başlık içi '✨ AI Özet' (gemini-3.5-flash-lite) özelliği için ücretsiz Google AI Studio API anahtarınızı buraya girin. Anahtarınız yalnızca cihazınızda (SharedPreferences) saklanır.",
                        style = MaterialTheme.typography.bodySmall,
                        color = OledTextSecondary
                    )

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = {
                            apiKeyInput = it
                            apiKeyFeedbackMessage = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("gemini_api_key_input"),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("AIzaSy... (Gemini API Key)") },
                        visualTransformation = if (showApiKeyPlain) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AssistChip(
                                    onClick = { showApiKeyPlain = !showApiKeyPlain },
                                    label = {
                                        Text(
                                            text = if (showApiKeyPlain) "Gizle" else "Göster",
                                            fontSize = 11.sp
                                        )
                                    },
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EksiNeonGreen,
                            unfocusedBorderColor = OledHairlineDivider,
                            focusedContainerColor = MaterialTheme.colorScheme.background,
                            unfocusedContainerColor = MaterialTheme.colorScheme.background,
                            focusedTextColor = OledTextPrimary,
                            unfocusedTextColor = OledTextPrimary
                        )
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = {
                                viewModel.saveGeminiApiKey(apiKeyInput)
                                apiKeyFeedbackMessage = "Gemini API anahtarı cihazınıza (SharedPreferences) kaydedildi."
                            },
                            enabled = apiKeyInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EksiNeonGreen,
                                contentColor = OledOnAccentColor
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("save_gemini_api_key_button")
                        ) {
                            Text(
                                text = "Anahtarı Kaydet",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        if (savedGeminiKey.isNotBlank() || apiKeyInput.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    apiKeyInput = ""
                                    viewModel.clearGeminiApiKey()
                                    apiKeyFeedbackMessage = "Kayıtlı API anahtarı temizlendi."
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("clear_gemini_api_key_button")
                            ) {
                                Text(
                                    text = "Temizle",
                                    color = OledTextSecondary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    apiKeyFeedbackMessage?.let { feedback ->
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.labelSmall,
                            color = EksiNeonGreen,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 2. Okunan Yer Takibi (Room ReadStateDao)
        item {
            Text(
                text = "Son Okunan Başlıklar & Kalınan Yer (${readStates.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = EksiNeonGreen
            )
        }

        if (readStates.isEmpty()) {
            item {
                Text(
                    text = "Henüz okunan başlık kaydı yok. Başlık okurken kaldığınız entryId, pageNumber ve scrollOffset otomatik kaydedilir.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OledTextSecondary
                )
            }
        } else {
            items(readStates, key = { it.topicKey }) { state: TopicReadStateEntity ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(0.5.dp, OledHairlineDivider, RoundedCornerShape(12.dp))
                        .clickable { onOpenTopicUrl(state.topicTitle, state.topicUrl) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.topicTitle,
                                style = MaterialTheme.typography.titleSmall,
                                color = OledTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Kalınan Sayfa: ${state.pageNumber}/${state.totalKnownPages} • Entry #${state.entryId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = EksiNeonGreen
                            )
                        }
                        IconButton(
                            onClick = { viewModel.deleteReadState(state.topicKey) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Kaydı Sil",
                                tint = OledTextSecondary
                            )
                        }
                    }
                }
            }
        }

        // 3. Favorilenen / Şükela Entry Arşivi
        item {
            Text(
                text = "Favorilenen Entry'ler (${bookmarks.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = OledTextPrimary
            )
        }

        items(bookmarks, key = { it.entryId }) { item: BookmarkedEntryEntity ->
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, OledHairlineDivider, RoundedCornerShape(12.dp))
                    .clickable { onOpenTopicUrl(item.topicTitle, item.topicUrl) }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.topicTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = EksiNeonGreen,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { viewModel.removeBookmark(item.entryId) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Sil",
                                tint = OledTextSecondary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = item.contentText,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                        color = OledTextPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "@${item.author} • ${item.dateText}",
                        style = MaterialTheme.typography.labelSmall,
                        color = OledTextMuted
                    )
                }
            }
        }

        // 4. Gemini Görsel Üretim Stüdyosu (1K/2K/4K ve 8 Aspect Ratio seçeneği)
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, OledHairlineDivider, RoundedCornerShape(14.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Gemini Görsel Stüdyosu (1K/2K/4K & En-Boy Oranı)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = EksiNeonGreen
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StudioImageModel.entries.forEach { model ->
                            FilterChip(
                                selected = selectedModel == model,
                                onClick = { viewModel.selectImageModel(model) },
                                label = { Text(model.displayName, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EksiNeonGreen,
                                    selectedLabelColor = OledOnAccentColor,
                                    containerColor = MaterialTheme.colorScheme.background,
                                    labelColor = OledTextPrimary
                                )
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioImageSize.entries.forEach { size ->
                            FilterChip(
                                selected = selectedSize == size,
                                onClick = { viewModel.selectImageSize(size) },
                                label = { Text(size.label, fontWeight = FontWeight.Bold) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EksiNeonGreen,
                                    selectedLabelColor = OledOnAccentColor,
                                    containerColor = MaterialTheme.colorScheme.background,
                                    labelColor = OledTextPrimary
                                )
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StudioAspectRatio.entries.forEach { ratio ->
                            FilterChip(
                                selected = selectedRatio == ratio,
                                onClick = { viewModel.selectAspectRatio(ratio) },
                                label = { Text(ratio.label, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EksiNeonGreen,
                                    selectedLabelColor = OledOnAccentColor,
                                    containerColor = MaterialTheme.colorScheme.background,
                                    labelColor = OledTextPrimary
                                )
                            )
                        }
                    }

                    OutlinedTextField(
                        value = promptInput,
                        onValueChange = { promptInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Görsel İstemi (Prompt)") },
                        minLines = 2,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EksiNeonGreen,
                            unfocusedBorderColor = OledHairlineDivider,
                            focusedContainerColor = MaterialTheme.colorScheme.background,
                            unfocusedContainerColor = MaterialTheme.colorScheme.background,
                            focusedTextColor = OledTextPrimary,
                            unfocusedTextColor = OledTextPrimary
                        )
                    )

                    Button(
                        onClick = { viewModel.generateEntryVisual(promptInput) },
                        enabled = aiImageState !is AiImageState.Loading && promptInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EksiNeonGreen,
                            contentColor = OledOnAccentColor
                        ),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Görsel Üret (${selectedSize.label} • ${selectedRatio.label})",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    when (val state = aiImageState) {
                        is AiImageState.Idle -> Unit
                        is AiImageState.Loading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = EksiNeonGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Görsel üretiliyor...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = OledTextSecondary
                                )
                            }
                        }
                        is AiImageState.Success -> {
                            Image(
                                bitmap = state.bitmap.asImageBitmap(),
                                contentDescription = "Üretilen Görsel",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.FillWidth
                            )
                        }
                        is AiImageState.Error -> {
                            Text(
                                text = state.message,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }
}
