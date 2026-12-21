package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.data.CurrencyEngine
import com.example.model.AppLanguage
import com.example.model.CacheStatus
import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.SupportedCurrencies
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.StatusCachedContainerDark
import com.example.ui.theme.StatusCachedContainerLight
import com.example.ui.theme.StatusCachedContentDark
import com.example.ui.theme.StatusCachedContentLight
import com.example.ui.theme.StatusFreshContainerDark
import com.example.ui.theme.StatusFreshContainerLight
import com.example.ui.theme.StatusFreshContentDark
import com.example.ui.theme.StatusFreshContentLight
import com.example.ui.theme.StatusOfflineContainerDark
import com.example.ui.theme.StatusOfflineContainerLight
import com.example.ui.theme.StatusOfflineContentDark
import com.example.ui.theme.StatusOfflineContentLight
import android.text.format.DateFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FxConverterScreen(
    state: FxUiState,
    onAmountChange: (String) -> Unit,
    onQuickAmountSelect: (String) -> Unit,
    onBaseCurrencySelect: (String) -> Unit,
    onQuoteCurrencySelect: (String) -> Unit,
    onSwapCurrencies: () -> Unit,
    onManualRefresh: () -> Unit,
    onToggleBackgroundSync: (Boolean) -> Unit,
    onLanguageSelect: (AppLanguage) -> Unit,
    onOpenCacheModal: () -> Unit,
    onDismissCacheModal: () -> Unit,
) {
    val scrollState = rememberScrollState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            DrawerMenuSheetContent(
                engineRuntime = state.engineRuntime,
                backgroundSyncEnabled = state.backgroundSyncEnabled,
                appLanguage = state.appLanguage,
                onToggleBackgroundSync = onToggleBackgroundSync,
                onLanguageSelect = onLanguageSelect,
                onOpenCacheModal = {
                    scope.launch {
                        drawerState.close()
                        onOpenCacheModal()
                    }
                },
                onCloseDrawer = {
                    scope.launch { drawerState.close() }
                },
            )
        },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HeaderSection(
                        engineRuntime = state.engineRuntime,
                        onOpenMenu = { scope.launch { drawerState.open() } },
                        onOpenCacheModal = onOpenCacheModal,
                    )

                    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        ConversionResultCard(
                            baseCurrency = state.baseCurrency,
                            quoteCurrency = state.quoteCurrency,
                            convertedAmount = state.convertedAmount,
                            appliedRate = state.appliedRate,
                            inverseRate = state.inverseRate,
                            referenceDate = state.referenceDate,
                            fetchedAtSeconds = state.fetchedAtSeconds,
                            cacheStatus = state.cacheStatus,
                            isLoading = state.isLoading,
                            isRefreshing = state.isRefreshing,
                            warningMessage = state.warningMessage,
                            appLanguage = state.appLanguage,
                            onManualRefresh = onManualRefresh,
                        )
                    }

                    LoadErrorBanner(
                        loadError = state.loadError,
                        loadErrorCode = state.loadErrorCode,
                        isRefreshing = state.isRefreshing,
                        onRetry = onManualRefresh,
                    )

                    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        AmountAndCurrencyCard(
                            amountInput = state.amountInput,
                            inputError = state.inputError,
                            inputErrorCode = state.inputErrorCode,
                            baseCurrency = state.baseCurrency,
                            quoteCurrency = state.quoteCurrency,
                            appLanguage = state.appLanguage,
                            onAmountChange = onAmountChange,
                            onQuickAmountSelect = onQuickAmountSelect,
                            onBaseCurrencySelect = onBaseCurrencySelect,
                            onQuoteCurrencySelect = onQuoteCurrencySelect,
                            onSwapCurrencies = onSwapCurrencies,
                        )
                    }

                    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        RefreshActionButton(
                            isRefreshing = state.isRefreshing,
                            onManualRefresh = onManualRefresh,
                        )
                    }
                }
            }
        }
    }

    if (state.showCacheModal) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismissCacheModal,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.testTag("cache_history_modal"),
        ) {
            CacheHistorySheetContent(
                cachedRates = state.cachedRates,
                appLanguage = state.appLanguage,
                onClose = onDismissCacheModal,
            )
        }
    }
}

@Composable
private fun DrawerMenuSheetContent(
    engineRuntime: EngineRuntime,
    backgroundSyncEnabled: Boolean,
    appLanguage: AppLanguage,
    onToggleBackgroundSync: (Boolean) -> Unit,
    onLanguageSelect: (AppLanguage) -> Unit,
    onOpenCacheModal: () -> Unit,
    onCloseDrawer: () -> Unit,
) {
    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        windowInsets = WindowInsets.safeDrawing,
        modifier = Modifier
            .widthIn(max = 320.dp)
            .testTag("navigation_drawer_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.menu_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.subtitle_api_source),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onCloseDrawer,
                    modifier = Modifier.testTag("menu_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.menu_close),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                EngineBadge(engineRuntime = engineRuntime)

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = stringResource(R.string.menu_sync_section),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )

                OutlinedCard(
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("background_sync_switch")
                            .toggleable(
                                value = backgroundSyncEnabled,
                                role = Role.Switch,
                                onValueChange = onToggleBackgroundSync,
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.label_background_sync),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.desc_background_sync),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = backgroundSyncEnabled,
                            onCheckedChange = null,
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.menu_language_section),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AppLanguage.all.forEach { language ->
                        val isSelected = language == appLanguage
                        NavigationDrawerItem(
                            label = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(text = language.flag)
                                    Text(
                                        text = language.nativeName,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            },
                            selected = isSelected,
                            onClick = { onLanguageSelect(language) },
                            badge = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            colors = NavigationDrawerItemDefaults.colors(
                                unselectedContainerColor = Color.Transparent,
                            ),
                            modifier = Modifier.testTag("language_option_${language.tag}"),
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                NavigationDrawerItem(
                    label = { Text(stringResource(R.string.menu_cache_action)) },
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                        )
                    },
                    selected = false,
                    onClick = onOpenCacheModal,
                    colors = NavigationDrawerItemDefaults.colors(
                        unselectedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    ),
                    modifier = Modifier.testTag("drawer_cache_history_button"),
                )
            }
        }
    }
}

@Composable
private fun LoadErrorBanner(
    loadError: String?,
    loadErrorCode: String?,
    isRefreshing: Boolean,
    onRetry: () -> Unit,
) {
    // Mantener el último mensaje no nulo durante la animación de salida evita que desaparezca en el primer frame.
    val lastErrorState = remember { mutableStateOf<Pair<String, String?>?>(null) }
    if (loadError != null) {
        lastErrorState.value = loadError to loadErrorCode
    }
    AnimatedVisibility(visible = loadError != null) {
        lastErrorState.value?.let { (errorMsg, errorCode) ->
            val displayMessage = when (errorCode) {
                "NO_OFFLINE_CACHE" -> stringResource(R.string.error_no_cache_offline)
                "NETWORK_ERROR" -> stringResource(R.string.error_network_generic)
                "HTTP_STATUS" -> stringResource(R.string.error_http_status)
                "PARSE_ERROR" -> stringResource(R.string.error_parse_response)
                "STORAGE_ERROR" -> stringResource(R.string.error_storage)
                "FETCH_ERROR" -> stringResource(R.string.error_fetch_generic)
                else -> errorMsg.ifBlank { stringResource(R.string.error_fetch_generic) }
            }
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .testTag("error_banner"),
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = displayMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onRetry,
                        enabled = !isRefreshing,
                        modifier = Modifier.testTag("error_retry_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.action_retry),
                            color = MaterialTheme.colorScheme.onErrorContainer.copy(
                                alpha = if (isRefreshing) 0.38f else 1f
                            ),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AmountAndCurrencyCard(
    amountInput: String,
    inputError: String?,
    inputErrorCode: String?,
    baseCurrency: String,
    quoteCurrency: String,
    appLanguage: AppLanguage,
    onAmountChange: (String) -> Unit,
    onQuickAmountSelect: (String) -> Unit,
    onBaseCurrencySelect: (String) -> Unit,
    onQuoteCurrencySelect: (String) -> Unit,
    onSwapCurrencies: () -> Unit,
) {
    var swapRotationTarget by remember { mutableFloatStateOf(0f) }
    val swapRotation by animateFloatAsState(
        targetValue = swapRotationTarget,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "swap_rotation",
    )
    val baseInfo = remember(baseCurrency) { SupportedCurrencies.findByCode(baseCurrency) }

    ElevatedCard(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = amountInput,
                onValueChange = onAmountChange,
                label = { Text(stringResource(R.string.label_amount)) },
                placeholder = { Text(stringResource(R.string.hint_amount)) },
                prefix = baseInfo.symbol?.let { symbol ->
                    {
                        Text(
                            text = "$symbol ",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("amount_currency_prefix"),
                        )
                    }
                },
                suffix = {
                    Text(
                        text = baseCurrency,
                        fontFamily = JetBrainsMonoFamily,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("amount_currency_suffix"),
                    )
                },
                trailingIcon = {
                    if (amountInput.isNotEmpty()) {
                        IconButton(
                            onClick = { onAmountChange("") },
                            modifier = Modifier.testTag("clear_amount_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Clear,
                                contentDescription = stringResource(R.string.cd_clear_amount),
                            )
                        }
                    }
                },
                isError = inputError != null,
                supportingText = {
                    val msg = when {
                        inputError == null -> stringResource(R.string.supporting_amount_input)
                        inputErrorCode == "OVERFLOW" -> stringResource(R.string.error_amount_overflow)
                        else -> stringResource(R.string.error_invalid_amount)
                    }
                    Text(msg)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("amount_input"),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                QUICK_AMOUNTS.forEach { preset ->
                    FilterChip(
                        selected = amountInput == preset,
                        onClick = { onQuickAmountSelect(preset) },
                        label = {
                            Text(
                                text = preset,
                                fontFamily = JetBrainsMonoFamily,
                            )
                        },
                        modifier = Modifier.testTag("quick_amount_$preset"),
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            CurrencySelectorField(
                label = stringResource(R.string.label_from_currency),
                pickerTitle = stringResource(R.string.picker_title_from),
                selectedCode = baseCurrency,
                currencies = SupportedCurrencies.all,
                appLanguage = appLanguage,
                onCurrencySelected = onBaseCurrencySelect,
                testTagPrefix = "base_currency",
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HorizontalDivider(
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                FilledTonalIconButton(
                    onClick = {
                        swapRotationTarget += 180f
                        onSwapCurrencies()
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("swap_currencies_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = stringResource(R.string.cd_swap_currencies),
                        modifier = Modifier.rotate(swapRotation),
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }

            CurrencySelectorField(
                label = stringResource(R.string.label_to_currency),
                pickerTitle = stringResource(R.string.picker_title_to),
                selectedCode = quoteCurrency,
                currencies = SupportedCurrencies.all,
                appLanguage = appLanguage,
                onCurrencySelected = onQuoteCurrencySelect,
                testTagPrefix = "quote_currency",
            )
        }
    }
}

@Composable
private fun RefreshActionButton(
    isRefreshing: Boolean,
    onManualRefresh: () -> Unit,
) {
    Button(
        onClick = onManualRefresh,
        enabled = !isRefreshing,
        shape = MaterialTheme.shapes.medium,
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .testTag("manual_refresh_button"),
    ) {
        if (isRefreshing) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(stringResource(R.string.action_refreshing))
        } else {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(stringResource(R.string.action_refresh))
        }
    }
}

@Composable
private fun HeaderSection(
    engineRuntime: EngineRuntime,
    onOpenMenu: () -> Unit,
    onOpenCacheModal: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onOpenMenu,
                modifier = Modifier.testTag("menu_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = stringResource(R.string.cd_open_menu),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.subtitle_api_source),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onOpenCacheModal,
                modifier = Modifier.testTag("cache_history_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = stringResource(R.string.cd_cache_history),
                )
            }
        }

        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
            EngineBadge(engineRuntime = engineRuntime)
        }
    }
}

@Composable
private fun EngineBadge(engineRuntime: EngineRuntime) {
    // Badge informativo de alto contraste (sin nodo clickable inactivo)
    val badgeShape = RoundedCornerShape(8.dp)
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = badgeShape,
        modifier = Modifier
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, badgeShape)
            .testTag("engine_runtime_chip"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Memory,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            val labelText = when (engineRuntime) {
                EngineRuntime.RUST_JNI -> stringResource(R.string.engine_rust_native)
                EngineRuntime.JVM_BIGDECIMAL_MIRROR -> stringResource(R.string.engine_jvm_mirror)
            }
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CacheHistorySheetContent(
    cachedRates: List<CachedRateSummary>,
    appLanguage: AppLanguage,
    onClose: () -> Unit,
) {
    val isDark = isSystemInDarkTheme()
    val lifecycleOwner = LocalLifecycleOwner.current
    val nowSecondsState = remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }

    // Ticker en memoria consciente del ciclo de vida; la lectura se difiere a CacheTtlBadge
    // para evitar recomponer toda la hoja y la lista en cada segundo.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(1000L)
                nowSecondsState.longValue = System.currentTimeMillis() / 1000L
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = CircleShape,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.cache_modal_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(R.string.cache_modal_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (cachedRates.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Timer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = stringResource(R.string.cache_modal_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(cachedRates, key = { it.pairKey }) { entry ->
                    val savedAtText = remember(entry.fetchedAtSeconds, appLanguage) {
                        formatTimestamp(entry.fetchedAtSeconds, appLanguage)
                    }

                    OutlinedCard(
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cache_entry_${entry.pairKey}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${entry.base} → ${entry.quote}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = JetBrainsMonoFamily,
                                )
                                CacheTtlBadge(
                                    fetchedAtSeconds = entry.fetchedAtSeconds,
                                    isDark = isDark,
                                    nowSecondsProvider = { nowSecondsState.longValue },
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "1 ${entry.base} = ${entry.rate} ${entry.quote}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.cache_api_label, entry.date),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            Text(
                                text = stringResource(R.string.cache_entry_saved, savedAtText),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        FilledTonalButton(
            onClick = onClose,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("cache_modal_close_button"),
        ) {
            Text(stringResource(R.string.cache_modal_close))
        }
    }
}

@Composable
private fun CacheTtlBadge(
    fetchedAtSeconds: Long,
    isDark: Boolean,
    nowSecondsProvider: () -> Long,
) {
    val nowSeconds = nowSecondsProvider()
    val isExpired = CurrencyEngine.isCacheEntryExpired(fetchedAtSeconds, nowSeconds)
    val remainingSeconds = CurrencyEngine.ttlRemainingSeconds(fetchedAtSeconds, nowSeconds)

    val badgeBg = if (isExpired) {
        if (isDark) StatusOfflineContainerDark else StatusOfflineContainerLight
    } else {
        if (isDark) StatusFreshContainerDark else StatusFreshContainerLight
    }
    val badgeFg = if (isExpired) {
        if (isDark) StatusOfflineContentDark else StatusOfflineContentLight
    } else {
        if (isDark) StatusFreshContentDark else StatusFreshContentLight
    }

    Surface(
        color = badgeBg,
        shape = CircleShape,
    ) {
        Text(
            text = formatTtlRemaining(
                remainingSeconds = remainingSeconds,
                isExpired = isExpired,
            ),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = badgeFg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ConversionResultCard(
    baseCurrency: String,
    quoteCurrency: String,
    convertedAmount: String,
    appliedRate: String?,
    inverseRate: String?,
    referenceDate: String?,
    fetchedAtSeconds: Long?,
    cacheStatus: CacheStatus?,
    isLoading: Boolean,
    isRefreshing: Boolean,
    warningMessage: String?,
    appLanguage: AppLanguage,
    onManualRefresh: () -> Unit,
) {
    val quoteInfo = remember(quoteCurrency) {
        SupportedCurrencies.findByCode(quoteCurrency)
    }
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val secondaryContainer = MaterialTheme.colorScheme.secondaryContainer
    val cardBrush = remember(primaryContainer, secondaryContainer) {
        Brush.linearGradient(
            colors = listOf(
                primaryContainer.copy(alpha = 0.72f),
                secondaryContainer.copy(alpha = 0.55f),
            )
        )
    }
    val lastSyncText = remember(fetchedAtSeconds, appLanguage) {
        fetchedAtSeconds?.let { formatTimestamp(it, appLanguage) } ?: "—"
    }

    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .testTag("result_card"),
    ) {
        Column(
            modifier = Modifier
                .background(cardBrush)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.label_converted_result),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                StatusBadge(status = cacheStatus, isLoading = isLoading)
            }

            if (isLoading && appliedRate == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp,
                    )
                    Text(
                        text = stringResource(R.string.status_loading),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            } else {
                val formattedValue = if (quoteInfo.symbol != null) {
                    "${quoteInfo.symbol} $convertedAmount"
                } else {
                    convertedAmount
                }

                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = formattedValue,
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .testTag("converted_amount_text"),
                    )
                    Text(
                        text = quoteCurrency,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = JetBrainsMonoFamily,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .testTag("converted_currency_iso"),
                    )
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.14f)
            )

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                MetricRow(
                    label = stringResource(R.string.label_applied_rate),
                    value = appliedRate?.let {
                        "1 $baseCurrency = $it $quoteCurrency"
                    } ?: "—",
                    testTag = "applied_rate_text",
                )
                MetricRow(
                    label = stringResource(R.string.label_inverse_rate),
                    value = inverseRate?.let {
                        "1 $quoteCurrency = $it $baseCurrency"
                    } ?: "—",
                    testTag = "inverse_rate_text",
                )
                MetricRow(
                    label = stringResource(R.string.label_reference_date),
                    value = referenceDate ?: "—",
                    testTag = "reference_date_text",
                )
                MetricRow(
                    label = stringResource(R.string.label_last_sync),
                    value = lastSyncText,
                    testTag = "last_sync_text",
                )
            }

            if (cacheStatus == CacheStatus.OFFLINE_STALE) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    shape = MaterialTheme.shapes.small,
                    enabled = !isRefreshing,
                    onClick = onManualRefresh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_retry_banner"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.offline_banner_message,
                                referenceDate ?: stringResource(R.string.date_not_available),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (warningMessage != null) {
                            Text(
                                text = stringResource(R.string.warning_offline_fallback),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricRow(
    label: String,
    value: String,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun StatusBadge(status: CacheStatus?, isLoading: Boolean) {
    val isDark = isSystemInDarkTheme()
    val (label, icon, bg, fg) = when {
        isLoading && status == null -> Quad(
            stringResource(R.string.status_loading_short),
            Icons.Rounded.Cached,
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.onSurface,
        )

        status == CacheStatus.UPDATED -> Quad(
            stringResource(R.string.status_updated),
            Icons.Rounded.CheckCircle,
            if (isDark) StatusFreshContainerDark else StatusFreshContainerLight,
            if (isDark) StatusFreshContentDark else StatusFreshContentLight,
        )

        status == CacheStatus.CACHED -> Quad(
            stringResource(R.string.status_cached),
            Icons.Rounded.Cached,
            if (isDark) StatusCachedContainerDark else StatusCachedContainerLight,
            if (isDark) StatusCachedContentDark else StatusCachedContentLight,
        )

        status == CacheStatus.OFFLINE_STALE -> Quad(
            stringResource(R.string.status_offline_stale),
            Icons.Rounded.CloudOff,
            if (isDark) StatusOfflineContainerDark else StatusOfflineContainerLight,
            if (isDark) StatusOfflineContentDark else StatusOfflineContentLight,
        )

        else -> Quad(
            stringResource(R.string.label_cache_ttl),
            Icons.Rounded.Cached,
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Surface(
        color = bg,
        shape = CircleShape,
        modifier = Modifier.testTag("cache_status_badge"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = fg,
            )
        }
    }
}

private data class Quad(
    val label: String,
    val icon: ImageVector,
    val bg: Color,
    val fg: Color,
)

private val QUICK_AMOUNTS = listOf("1", "50", "100", "500", "1000")

private val timestampFormatter: ThreadLocal<Pair<Locale, SimpleDateFormat>> = ThreadLocal()

private fun formatTimestamp(epochSeconds: Long, language: AppLanguage): String {
    val currentLocale = Locale.forLanguageTag(language.tag)
    val cached = timestampFormatter.get()
    val formatter = if (cached != null && cached.first == currentLocale) {
        cached.second
    } else {
        val pattern = DateFormat.getBestDateTimePattern(currentLocale, "ddMMHHmm")
            .ifBlank { "dd/MM HH:mm" }
        SimpleDateFormat(pattern, currentLocale).also {
            timestampFormatter.set(currentLocale to it)
        }
    }
    return formatter.format(Date(epochSeconds * 1000L))
}

@Composable
private fun formatTtlRemaining(remainingSeconds: Long, isExpired: Boolean): String {
    if (isExpired || remainingSeconds <= 0L) return stringResource(R.string.ttl_expired)
    val mins = remainingSeconds / 60L
    val secs = remainingSeconds % 60L
    return if (mins > 0L) {
        stringResource(R.string.ttl_remaining_mins_secs, mins, secs)
    } else {
        stringResource(R.string.ttl_remaining_secs, secs)
    }
}
