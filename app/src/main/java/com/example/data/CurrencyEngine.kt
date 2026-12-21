package com.example.data

import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.FxLoadResult
import com.example.model.RecalculationResult
import com.example.rust.RustFxBridge
import java.io.File

/**
 * Contrato limpio para la capa de red, caché (TTL 1 h) y cálculo decimal exacto.
 * Permite intercambiar de forma transparente entre el motor nativo en Rust (`libfx_core.so`)
 * y el motor espejo en JVM (`BigDecimal`) sin modificar `FxRepository`, `FxViewModel` ni la UI.
 */
interface CurrencyEngine {
    val runtime: EngineRuntime

    fun getRateAndConvert(
        base: String,
        quote: String,
        amountInput: String,
        forceRefresh: Boolean,
        nowSecs: Long = System.currentTimeMillis() / 1000L,
    ): FxLoadResult

    fun convertWithRate(
        amountInput: String,
        rateStr: String,
    ): RecalculationResult

    fun listCachedRates(
        nowSecs: Long = System.currentTimeMillis() / 1000L,
    ): List<CachedRateSummary>

    fun cancelInFlight() {}
}

object CurrencyEngineProvider {
    fun create(cacheDir: File): CurrencyEngine {
        return if (RustFxBridge.isNativeLibraryLoaded) {
            RustFxBridge(cacheDir)
        } else {
            JvmMirrorFxEngine(cacheDir)
        }
    }
}
