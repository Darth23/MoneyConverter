package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.FxConverterScreen
import com.example.ui.FxViewModel
import com.example.ui.theme.DivisaFxTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DivisaFxTheme {
                val fxViewModel: FxViewModel = viewModel()
                val uiState by fxViewModel.uiState.collectAsStateWithLifecycle()

                FxConverterScreen(
                    state = uiState,
                    onAmountChange = fxViewModel::onAmountChanged,
                    onQuickAmountSelect = fxViewModel::onQuickAmountSelected,
                    onBaseCurrencySelect = fxViewModel::onBaseCurrencySelected,
                    onQuoteCurrencySelect = fxViewModel::onQuoteCurrencySelected,
                    onSwapCurrencies = fxViewModel::onSwapCurrencies,
                    onManualRefresh = fxViewModel::onManualRefresh,
                    onToggleBackgroundSync = fxViewModel::onToggleBackgroundSync,
                    onOpenCacheModal = fxViewModel::onOpenCacheModal,
                    onDismissCacheModal = fxViewModel::onDismissCacheModal,
                )
            }
        }
    }
}
