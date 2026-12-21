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

    companion object {
        const val TTL_SECONDS: Long = 3600L
        const val CLOCK_SKEW_TOLERANCE_SECS: Long = 60L

        fun isCacheEntryExpired(fetchedAtSecs: Long, nowSecs: Long): Boolean {
            if (nowSecs >= 0L && fetchedAtSecs > nowSecs && fetchedAtSecs - nowSecs > CLOCK_SKEW_TOLERANCE_SECS) {
                return true
            }
            return (nowSecs - fetchedAtSecs) >= TTL_SECONDS
        }

        fun ttlRemainingSeconds(fetchedAtSecs: Long, nowSecs: Long): Long {
            if (isCacheEntryExpired(fetchedAtSecs, nowSecs)) return 0L
            val age = (nowSecs - fetchedAtSecs).coerceAtLeast(0L)
            return (TTL_SECONDS - age).coerceAtLeast(0L)
        }
    }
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
