package com.example.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.FxRepository
import com.example.model.CacheStatus
import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.FxLoadResult
import com.example.worker.FxWorkScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class FxUiState(
    val baseCurrency: String = "EUR",
    val quoteCurrency: String = "USD",
    val amountInput: String = "100",
    val convertedAmount: String = "—",
    val appliedRate: String? = null,
    val rawRate: String? = null,
    val inverseRate: String? = null,
    val referenceDate: String? = null,
    val fetchedAtSeconds: Long? = null,
    val cacheStatus: CacheStatus? = null,
    val engineRuntime: EngineRuntime = EngineRuntime.JVM_BIGDECIMAL_MIRROR,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val inputError: String? = null,
    val loadError: String? = null,
    val warningMessage: String? = null,
    val backgroundSyncEnabled: Boolean = false,
    val showCacheModal: Boolean = false,
    val cachedRates: List<CachedRateSummary> = emptyList(),
)

class FxViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = FxRepository(application)
    private var fetchJob: Job? = null
    private var cacheTickerJob: Job? = null
    private var activeRequestId: Long = 0L
    private var lastManualRefreshMs: Long = 0L

    private val _uiState = MutableStateFlow(
        FxUiState(
            baseCurrency = repository.getSavedPair().first,
            quoteCurrency = repository.getSavedPair().second,
            engineRuntime = repository.activeRuntime,
            backgroundSyncEnabled = repository.isBackgroundSyncEnabled(),
        )
    )
    val uiState: StateFlow<FxUiState> = _uiState.asStateFlow()

    init {
        loadRate(forceRefresh = false)
    }

    fun onAmountChanged(newInput: String) {
        val currentState = _uiState.value
        if (newInput.length > MAX_AMOUNT_LENGTH && newInput.length > currentState.amountInput.length) {
            return
        }
        val calculationRate = currentState.rawRate ?: currentState.appliedRate
        if (calculationRate == null) {
            _uiState.update { it.copy(amountInput = newInput, inputError = null) }
            return
        }

        val recalc = repository.recalculateWithRate(newInput, calculationRate)
        if (recalc.ok) {
            _uiState.update {
                it.copy(
                    amountInput = newInput,
                    convertedAmount = recalc.convertedAmount,
                    inputError = null,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    amountInput = newInput,
                    convertedAmount = "—",
                    inputError = recalc.errorMessage,
                )
            }
        }
    }

    fun onQuickAmountSelected(amount: String) {
        onAmountChanged(amount)
    }

    fun onBaseCurrencySelected(code: String) {
        val current = _uiState.value
        if (code == current.baseCurrency) return
        val newQuote = if (code == current.quoteCurrency) current.baseCurrency else current.quoteCurrency
        applyPairChange(newBase = code, newQuote = newQuote)
    }

    fun onQuoteCurrencySelected(code: String) {
        val current = _uiState.value
        if (code == current.quoteCurrency) return
        val newBase = if (code == current.baseCurrency) current.quoteCurrency else current.baseCurrency
        applyPairChange(newBase = newBase, newQuote = code)
    }

    fun onSwapCurrencies() {
        val current = _uiState.value
        applyPairChange(newBase = current.quoteCurrency, newQuote = current.baseCurrency)
    }

    private fun applyPairChange(newBase: String, newQuote: String) {
        repository.saveActivePair(newBase, newQuote)
        _uiState.update {
            it.copy(
                baseCurrency = newBase,
                quoteCurrency = newQuote,
                convertedAmount = "—",
                appliedRate = null,
                rawRate = null,
                inverseRate = null,
                referenceDate = null,
                fetchedAtSeconds = null,
                cacheStatus = null,
                warningMessage = null,
                loadError = null,
            )
        }
        loadRate(forceRefresh = false)
    }

    fun onManualRefresh() {
        val now = SystemClock.elapsedRealtime()
        if (_uiState.value.isRefreshing || now - lastManualRefreshMs < MANUAL_REFRESH_DEBOUNCE_MS) {
            return
        }
        lastManualRefreshMs = now
        loadRate(forceRefresh = true)
    }

    fun onToggleBackgroundSync(enabled: Boolean) {
        repository.setBackgroundSyncEnabled(enabled)
        FxWorkScheduler.setPeriodicSyncEnabled(getApplication(), enabled)
        _uiState.update { it.copy(backgroundSyncEnabled = enabled) }
    }

    fun onOpenCacheModal() {
        _uiState.update { it.copy(showCacheModal = true) }
        cacheTickerJob?.cancel()
        cacheTickerJob = viewModelScope.launch {
            while (isActive) {
                val snapshot = repository.getCachedRatesSnapshot()
                _uiState.update { state ->
                    if (!state.showCacheModal) return@update state
                    state.copy(cachedRates = snapshot)
                }
                delay(CACHE_MODAL_TICK_MS)
            }
        }
    }

    fun onDismissCacheModal() {
        cacheTickerJob?.cancel()
        cacheTickerJob = null
        _uiState.update { it.copy(showCacheModal = false) }
    }

    override fun onCleared() {
        super.onCleared()
        fetchJob?.cancel()
        cacheTickerJob?.cancel()
        repository.cancelInFlight()
    }

    private fun loadRate(forceRefresh: Boolean) {
        val requestId = ++activeRequestId
        fetchJob?.cancel()
        repository.cancelInFlight()

        val snapshot = _uiState.value
        _uiState.update {
            it.copy(
                isLoading = it.appliedRate == null,
                isRefreshing = forceRefresh,
                loadError = null,
            )
        }

        fetchJob = viewModelScope.launch {
            val result = repository.fetchOrReadRate(
                base = snapshot.baseCurrency,
                quote = snapshot.quoteCurrency,
                amountInput = snapshot.amountInput.ifBlank { "0" },
                forceRefresh = forceRefresh,
            )

            if (requestId != activeRequestId) return@launch

            when (result) {
                is FxLoadResult.Success -> {
                    val data = result.data
                    _uiState.update { state ->
                        if (requestId != activeRequestId) return@update state
                        val recalc = if (state.amountInput.ifBlank { "0" } == snapshot.amountInput.ifBlank { "0" }) {
                            null
                        } else {
                            repository.recalculateWithRate(state.amountInput, data.rawRate)
                        }
                        state.copy(
                            convertedAmount = if (recalc == null) {
                                data.convertedAmount
                            } else if (recalc.ok) {
                                recalc.convertedAmount
                            } else {
                                "—"
                            },
                            appliedRate = data.rate,
                            rawRate = data.rawRate,
                            inverseRate = data.inverseRate,
                            referenceDate = data.referenceDate,
                            fetchedAtSeconds = data.fetchedAtSeconds,
                            cacheStatus = data.status,
                            engineRuntime = data.engineRuntime,
                            isLoading = false,
                            isRefreshing = false,
                            inputError = recalc?.let { r -> if (r.ok) null else r.errorMessage },
                            loadError = null,
                            warningMessage = data.warning,
                        )
                    }
                }

                is FxLoadResult.Error -> {
                    _uiState.update { state ->
                        if (requestId != activeRequestId) return@update state
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            loadError = result.message,
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val MAX_AMOUNT_LENGTH = 18
        private const val MANUAL_REFRESH_DEBOUNCE_MS = 1500L
        private const val CACHE_MODAL_TICK_MS = 1000L
    }
}
