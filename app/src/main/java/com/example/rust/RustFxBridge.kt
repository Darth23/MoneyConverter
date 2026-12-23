package com.example.rust

import com.example.data.CurrencyEngine
import com.example.model.CacheStatus
import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.FxConversionResult
import com.example.model.FxLoadResult
import com.example.model.RecalculationResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Implementación de [CurrencyEngine] respaldada directamente por la biblioteca nativa
 * en Rust (`libfx_core.so`) mediante JNI.
 */
class RustFxBridge(cacheDir: File) : CurrencyEngine {

    private val cacheDirPath: String = cacheDir.absolutePath

    override val runtime: EngineRuntime = EngineRuntime.RUST_JNI

    override fun getRateAndConvert(
        base: String,
        quote: String,
        amountInput: String,
        forceRefresh: Boolean,
        nowSecs: Long,
    ): FxLoadResult {
        val rawJson = runCatching {
            nativeGetRateAndConvert(
                cacheDir = cacheDirPath,
                base = base,
                quote = quote,
                amountInput = amountInput,
                forceRefresh = forceRefresh,
                nowSecs = nowSecs,
            )
        }.getOrElse { err ->
            return FxLoadResult.Error("JNI_CALL", err.message ?: "Error al invocar núcleo Rust")
        } ?: return FxLoadResult.Error("JNI_NULL", "El núcleo Rust devolvió una respuesta nula")

        return parseRustRateResponse(rawJson)
    }

    override fun convertWithRate(amountInput: String, rateStr: String): RecalculationResult {
        val rawJson = runCatching {
            nativeConvertWithRate(amountInput, rateStr)
        }.getOrNull() ?: return RecalculationResult(
            ok = false,
            normalizedAmount = "0",
            convertedAmount = "0.00",
            errorMessage = "Error procesando respuesta decimal de Rust",
            errorCode = "JNI_NULL",
        )

        return runCatching {
            val obj = JSONObject(rawJson)
            val ok = obj.optBoolean("ok", false)
            val errMsg = obj.optNonBlankString("errorMessage")
            val explicitCode = obj.optNonBlankString("errorCode")
            val derivedCode = explicitCode ?: when {
                errMsg?.contains("Desbordamiento", ignoreCase = true) == true -> "OVERFLOW"
                errMsg?.contains("Tasa", ignoreCase = true) == true -> "INVALID_RATE"
                errMsg != null -> "INVALID_AMOUNT"
                else -> "RUST_ERROR"
            }
            RecalculationResult(
                ok = ok,
                normalizedAmount = obj.optString("normalizedAmount", "0"),
                convertedAmount = obj.optString("convertedAmount", "0.00"),
                errorMessage = errMsg,
                errorCode = if (ok) null else derivedCode,
            )
        }.getOrElse {
            RecalculationResult(
                ok = false,
                normalizedAmount = "0",
                convertedAmount = "0.00",
                errorMessage = "Error procesando respuesta decimal de Rust",
                errorCode = "JNI_PARSE",
            )
        }
    }

    override fun listCachedRates(nowSecs: Long): List<CachedRateSummary> {
        val rawJson = runCatching {
            nativeListCachedRates(cacheDirPath, nowSecs)
        }.getOrNull() ?: return emptyList()

        return runCatching {
            val array = JSONArray(rawJson)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        CachedRateSummary(
                            pairKey = obj.getString("pairKey"),
                            base = obj.getString("base"),
                            quote = obj.getString("quote"),
                            rate = obj.getString("rate"),
                            date = obj.getString("date"),
                            fetchedAtSeconds = obj.getLong("fetchedAt"),
                            ttlRemainingSeconds = obj.getLong("ttlRemainingSeconds"),
                            isExpired = obj.getBoolean("isExpired"),
                        )
                    )
                }
            }
        }.getOrElse { emptyList() }
    }

    private fun parseRustRateResponse(rawJson: String): FxLoadResult = runCatching {
        val obj = JSONObject(rawJson)
        if (!obj.optBoolean("ok", false)) {
            return@runCatching FxLoadResult.Error(
                code = obj.optNonBlankString("errorCode") ?: "RUST_ERROR",
                message = obj.optNonBlankString("errorMessage") ?: "Error desconocido en núcleo Rust",
            )
        }

        val status = when (obj.optString("status")) {
            "UPDATED" -> CacheStatus.UPDATED
            "CACHED" -> CacheStatus.CACHED
            else -> CacheStatus.OFFLINE_STALE
        }

        val formattedRate = obj.getString("rate")
        val rawRate = obj.optNonBlankString("rawRate") ?: formattedRate

        FxLoadResult.Success(
            FxConversionResult(
                base = obj.getString("base"),
                quote = obj.getString("quote"),
                rate = formattedRate,
                rawRate = rawRate,
                inverseRate = obj.getString("inverseRate"),
                normalizedAmount = obj.getString("normalizedAmount"),
                convertedAmount = obj.getString("convertedAmount"),
                referenceDate = obj.getString("date"),
                fetchedAtSeconds = obj.getLong("fetchedAt"),
                status = status,
                engineRuntime = EngineRuntime.RUST_JNI,
                warning = obj.optNonBlankString("warning"),
            )
        )
    }.getOrElse { err ->
        FxLoadResult.Error("JNI_PARSE", err.message ?: "Error al decodificar JSON de Rust")
    }

    private fun JSONObject.optNonBlankString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    companion object {
        val isNativeLibraryLoaded: Boolean = try {
            System.loadLibrary("fx_core")
            true
        } catch (_: LinkageError) {
            false
        } catch (_: SecurityException) {
            false
        }

        @JvmStatic
        external fun nativeGetRateAndConvert(
            cacheDir: String,
            base: String,
            quote: String,
            amountInput: String,
            forceRefresh: Boolean,
            nowSecs: Long,
        ): String?

        @JvmStatic
        external fun nativeConvertWithRate(
            amountInput: String,
            rateStr: String,
        ): String?

        @JvmStatic
        external fun nativeListCachedRates(
            cacheDir: String,
            nowSecs: Long,
        ): String?
    }
}
