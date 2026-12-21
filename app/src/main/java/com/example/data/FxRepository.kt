package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.model.AppLanguage
import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.FxLoadResult
import com.example.model.RecalculationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

class FxRepository(
    context: Context,
    private val engine: CurrencyEngine = CurrencyEngineProvider.create(context.applicationContext.filesDir),
) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val activeRuntime: EngineRuntime
        get() = engine.runtime

    suspend fun fetchOrReadRate(
        base: String,
        quote: String,
        amountInput: String,
        forceRefresh: Boolean,
    ): FxLoadResult = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val result = engine.getRateAndConvert(
            base = base,
            quote = quote,
            amountInput = amountInput,
            forceRefresh = forceRefresh,
        )
        currentCoroutineContext().ensureActive()
        result
    }

    fun cancelInFlight() {
        engine.cancelInFlight()
    }

    fun recalculateWithRate(amountInput: String, rateStr: String): RecalculationResult {
        return engine.convertWithRate(amountInput = amountInput, rateStr = rateStr)
    }

    suspend fun getCachedRatesSnapshot(): List<CachedRateSummary> = withContext(Dispatchers.IO) {
        engine.listCachedRates()
    }

    fun getSavedPair(): Pair<String, String> {
        val rawBase = prefs.getString(KEY_BASE, "EUR")?.trim()?.uppercase(Locale.ROOT).orEmpty()
        val rawQuote = prefs.getString(KEY_QUOTE, "USD")?.trim()?.uppercase(Locale.ROOT).orEmpty()
        return if (
            JvmMirrorFxEngine.isValidCurrencyCode(rawBase) &&
            JvmMirrorFxEngine.isValidCurrencyCode(rawQuote) &&
            rawBase != rawQuote
        ) {
            rawBase to rawQuote
        } else {
            "EUR" to "USD"
        }
    }

    fun saveActivePair(base: String, quote: String) {
        prefs.edit()
            .putString(KEY_BASE, base.uppercase(Locale.ROOT))
            .putString(KEY_QUOTE, quote.uppercase(Locale.ROOT))
            .apply()
    }

    fun isBackgroundSyncEnabled(): Boolean = prefs.getBoolean(KEY_SYNC_ENABLED, true)

    fun setBackgroundSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SYNC_ENABLED, enabled).apply()
    }

    fun getSavedLanguage(): AppLanguage =
        AppLanguage.fromTag(prefs.getString(KEY_LANGUAGE, AppLanguage.ES.tag))

    fun saveLanguage(language: AppLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.tag).apply()
    }

    companion object {
        private const val PREFS_NAME = "divisa_fx_prefs"
        private const val KEY_BASE = "active_base"
        private const val KEY_QUOTE = "active_quote"
        private const val KEY_SYNC_ENABLED = "bg_sync_enabled"
        private const val KEY_LANGUAGE = "app_language"
    }
}
