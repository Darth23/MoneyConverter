package com.example

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.AppLanguage
import com.example.ui.FxConverterScreen
import com.example.ui.FxViewModel
import com.example.ui.theme.DivisaFxTheme
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DivisaFxTheme {
                val fxViewModel: FxViewModel = viewModel()
                val uiState by fxViewModel.uiState.collectAsStateWithLifecycle()
                val baseContext = LocalContext.current
                val localizedCtx = remember(baseContext, uiState.appLanguage) {
                    createLocalizedContext(baseContext, uiState.appLanguage)
                }

                CompositionLocalProvider(
                    LocalContext provides localizedCtx,
                    LocalConfiguration provides localizedCtx.resources.configuration,
                ) {
                    FxConverterScreen(
                        state = uiState,
                        onAmountChange = fxViewModel::onAmountChanged,
                        onQuickAmountSelect = fxViewModel::onQuickAmountSelected,
                        onBaseCurrencySelect = fxViewModel::onBaseCurrencySelected,
                        onQuoteCurrencySelect = fxViewModel::onQuoteCurrencySelected,
                        onSwapCurrencies = fxViewModel::onSwapCurrencies,
                        onManualRefresh = fxViewModel::onManualRefresh,
                        onToggleBackgroundSync = fxViewModel::onToggleBackgroundSync,
                        onLanguageSelect = fxViewModel::onLanguageSelected,
                        onOpenCacheModal = fxViewModel::onOpenCacheModal,
                        onDismissCacheModal = fxViewModel::onDismissCacheModal,
                    )
                }
            }
        }
    }
}

private fun createLocalizedContext(base: Context, language: AppLanguage): Context {
    val locale = Locale.forLanguageTag(language.tag)
    val config = Configuration(base.resources.configuration).apply {
        setLocale(locale)
        setLocales(LocaleList(locale))
    }
    return base.createConfigurationContext(config)
}

