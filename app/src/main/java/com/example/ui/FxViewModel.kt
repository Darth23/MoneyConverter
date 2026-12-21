package com.example.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.FxRepository
import com.example.data.JvmMirrorFxEngine
import com.example.model.AppLanguage
import com.example.model.CacheStatus
import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.FxLoadResult
import com.example.worker.FxWorkScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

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
    val inputErrorCode: String? = null,
    val loadError: String? = null,
    val loadErrorCode: String? = null,
    val warningMessage: String? = null,
    val backgroundSyncEnabled: Boolean = true,
    val appLanguage: AppLanguage = AppLanguage.ES,
    val showCacheModal: Boolean = false,
    val cachedRates: List<CachedRateSummary> = emptyList(),
)

class FxViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = FxRepository(application)
    private var fetchJob: Job? = null
    private var cacheModalJob: Job? = null
    private var activeRequestId: Long = 0L
    private var lastManualRefreshMs: Long = -MANUAL_REFRESH_DEBOUNCE_MS

    private val _uiState = MutableStateFlow(
        FxUiState(
            baseCurrency = repository.getSavedPair().first,
            quoteCurrency = repository.getSavedPair().second,
            engineRuntime = repository.activeRuntime,
            backgroundSyncEnabled = repository.isBackgroundSyncEnabled(),
            appLanguage = repository.getSavedLanguage(),
        )
    )
    val uiState: StateFlow<FxUiState> = _uiState.asStateFlow()

    init {
        if (_uiState.value.backgroundSyncEnabled) {
            FxWorkScheduler.setPeriodicSyncEnabled(
                context = getApplication(),
                enabled = true,
                replaceExisting = false,
            )
        }
        loadRate(forceRefresh = false)
    }

    fun onAmountChanged(newInput: String) {
        val currentState = _uiState.value
        if (newInput.length > MAX_AMOUNT_LENGTH && newInput.length > currentState.amountInput.length) {
            return
        }
        val calculationRate = currentState.rawRate ?: currentState.appliedRate
        if (calculationRate == null) {
            _uiState.update { it.copy(amountInput = newInput, inputError = null, inputErrorCode = null) }
            return
        }

        val recalc = repository.recalculateWithRate(newInput, calculationRate)
        if (recalc.ok) {
            _uiState.update {
                it.copy(
                    amountInput = newInput,
                    convertedAmount = recalc.convertedAmount,
                    inputError = null,
                    inputErrorCode = null,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    amountInput = newInput,
                    convertedAmount = "—",
                    inputError = recalc.errorMessage,
                    inputErrorCode = recalc.errorCode,
                )
            }
        }
    }

    fun onQuickAmountSelected(amount: String) {
        onAmountChanged(amount)
    }

    fun onBaseCurrencySelected(code: String) {
        val normalized = code.trim().uppercase(Locale.ROOT)
        if (!JvmMirrorFxEngine.isValidCurrencyCode(normalized)) return
        val current = _uiState.value
        if (normalized == current.baseCurrency) return
        val newQuote = if (normalized == current.quoteCurrency) current.baseCurrency else current.quoteCurrency
        applyPairChange(newBase = normalized, newQuote = newQuote)
    }

    fun onQuoteCurrencySelected(code: String) {
        val normalized = code.trim().uppercase(Locale.ROOT)
        if (!JvmMirrorFxEngine.isValidCurrencyCode(normalized)) return
        val current = _uiState.value
        if (normalized == current.quoteCurrency) return
        val newBase = if (normalized == current.baseCurrency) current.quoteCurrency else current.baseCurrency
        applyPairChange(newBase = newBase, newQuote = normalized)
    }

    fun onSwapCurrencies() {
        val current = _uiState.value
        applyPairChange(newBase = current.quoteCurrency, newQuote = current.baseCurrency)
    }

    private fun applyPairChange(newBase: String, newQuote: String) {
        lastManualRefreshMs = -MANUAL_REFRESH_DEBOUNCE_MS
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
                loadErrorCode = null,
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
        FxWorkScheduler.setPeriodicSyncEnabled(
            context = getApplication(),
            enabled = enabled,
            replaceExisting = true,
        )
        _uiState.update { it.copy(backgroundSyncEnabled = enabled) }
    }

    fun onLanguageSelected(language: AppLanguage) {
        if (language == _uiState.value.appLanguage) return
        repository.saveLanguage(language)
        _uiState.update { it.copy(appLanguage = language) }
    }

    fun onOpenCacheModal() {
        cacheModalJob?.cancel()
        cacheModalJob = viewModelScope.launch {
            val snapshot = repository.getCachedRatesSnapshot()
            if (!isActive) return@launch
            _uiState.update {
                it.copy(
                    showCacheModal = true,
                    cachedRates = snapshot,
                )
            }
        }
    }

    fun onDismissCacheModal() {
        cacheModalJob?.cancel()
        cacheModalJob = null
        _uiState.update { it.copy(showCacheModal = false) }
    }

    override fun onCleared() {
        super.onCleared()
        fetchJob?.cancel()
        cacheModalJob?.cancel()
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
                loadErrorCode = null,
            )
        }

        fetchJob = viewModelScope.launch {
            // Desacoplamos la descarga de la tasa de la validación del monto pasando "0":
            // así un monto inválido o incompleto nunca impide refrescar o cambiar de divisa.
            val result = repository.fetchOrReadRate(
                base = snapshot.baseCurrency,
                quote = snapshot.quoteCurrency,
                amountInput = "0",
                forceRefresh = forceRefresh,
            )

            if (requestId != activeRequestId) return@launch

            when (result) {
                is FxLoadResult.Success -> {
                    val data = result.data
                    val refreshedCache = if (_uiState.value.showCacheModal) {
                        repository.getCachedRatesSnapshot()
                    } else {
                        null
                    }
                    val amountSnapshot = _uiState.value.amountInput
                    val precomputedRecalc = repository.recalculateWithRate(amountSnapshot, data.rawRate)
                    _uiState.update { state ->
                        if (requestId != activeRequestId) return@update state
                        val recalc = if (state.amountInput == amountSnapshot) {
                            precomputedRecalc
                        } else {
                            repository.recalculateWithRate(state.amountInput, data.rawRate)
                        }
                        state.copy(
                            convertedAmount = if (recalc.ok) recalc.convertedAmount else "—",
                            appliedRate = data.rate,
                            rawRate = data.rawRate,
                            inverseRate = data.inverseRate,
                            referenceDate = data.referenceDate,
                            fetchedAtSeconds = data.fetchedAtSeconds,
                            cacheStatus = data.status,
                            engineRuntime = data.engineRuntime,
                            isLoading = false,
                            isRefreshing = false,
                            inputError = if (recalc.ok) null else recalc.errorMessage,
                            inputErrorCode = if (recalc.ok) null else recalc.errorCode,
                            loadError = null,
                            loadErrorCode = null,
                            warningMessage = data.warning,
                            cachedRates = refreshedCache ?: state.cachedRates,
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
                            loadErrorCode = result.code,
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val MAX_AMOUNT_LENGTH = 18
        private const val MANUAL_REFRESH_DEBOUNCE_MS = 1500L
    }
}
