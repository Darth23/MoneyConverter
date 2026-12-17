package com.example.data

import com.example.model.CacheStatus
import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.FxConversionResult
import com.example.model.FxLoadResult
import com.example.model.RecalculationResult
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.BufferedSource
import java.io.File
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.concurrent.TimeUnit

data class RawRateResponse(
    val date: String,
    val base: String,
    val quote: String,
    val rate: BigDecimal,
)

fun interface FrankfurterFetcher {
    fun fetch(base: String, quote: String): Result<RawRateResponse>
}

class OkHttpFrankfurterV2Fetcher(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) : FrankfurterFetcher {

    override fun fetch(base: String, quote: String): Result<RawRateResponse> = runCatching {
        val url = "https://api.frankfurter.dev/v2/rate/${base.uppercase()}/${quote.uppercase()}"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "DivisaFX-Android/1.0")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("HTTP ${response.code}")
            }
            val body = response.body?.string() ?: error("Respuesta vacía")
            parseFrankfurterV2Json(body)
        }
    }

    companion object {
        fun parseFrankfurterV2Json(jsonBody: String): RawRateResponse {
            val source: BufferedSource = Buffer().writeUtf8(jsonBody)
            val reader = JsonReader.of(source)
            var date: String? = null
            var base: String? = null
            var quote: String? = null
            var rateStr: String? = null

            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "date" -> date = reader.nextString()
                    "base" -> base = reader.nextString().uppercase()
                    "quote" -> quote = reader.nextString().uppercase()
                    // nextString() en Moshi lee tokens numéricos como texto exacto sin pasar por Double
                    "rate" -> rateStr = reader.nextString()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()

            val rate = BigDecimal(requireNotNull(rateStr) { "Falta campo rate" })
            require(rate > BigDecimal.ZERO) { "La tasa debe ser positiva" }
            return RawRateResponse(
                date = requireNotNull(date) { "Falta campo date" },
                base = requireNotNull(base) { "Falta campo base" },
                quote = requireNotNull(quote) { "Falta campo quote" },
                rate = rate,
            )
        }
    }
}

/**
 * Motor espejo en Kotlin/BigDecimal que implementa exactamente el mismo contrato de
 * Frankfurter v2, caché JSON con TTL de 1 hora (3600 s) y fallback offline que el crate Rust,
 * usado únicamente cuando `libfx_core.so` aún no se ha compilado con `cargo-ndk`.
 */
class JvmMirrorFxEngine(
    private val cacheDir: File,
    private val fetcher: FrankfurterFetcher = OkHttpFrankfurterV2Fetcher(),
) : CurrencyEngine {
    private val cacheFile = File(cacheDir, "fx_rates_cache.json")

    override val runtime: EngineRuntime = EngineRuntime.JVM_BIGDECIMAL_MIRROR

    override fun getRateAndConvert(
        base: String,
        quote: String,
        amountInput: String,
        forceRefresh: Boolean,
        nowSecs: Long,
    ): FxLoadResult {
        val baseCode = base.trim().uppercase()
        val quoteCode = quote.trim().uppercase()
        if (!isValidCurrencyCode(baseCode) || !isValidCurrencyCode(quoteCode)) {
            return FxLoadResult.Error("INVALID_CURRENCY", "Código de divisa inválido.")
        }

        val amount = parseDecimalAmount(amountInput)
            ?: return FxLoadResult.Error(
                "INVALID_AMOUNT",
                "Ingresa un monto numérico válido mayor o igual a cero."
            )

        if (baseCode == quoteCode) {
            return FxLoadResult.Success(
                buildResult(
                    base = baseCode,
                    quote = quoteCode,
                    rate = BigDecimal.ONE,
                    amount = amount,
                    date = "1:1",
                    fetchedAt = nowSecs,
                    status = CacheStatus.UPDATED,
                    warning = null,
                )
            )
        }

        val pairKey = "${baseCode}_${quoteCode}"
        val cacheMap = loadCacheMap()

        if (!forceRefresh) {
            val cached = cacheMap[pairKey]
            if (cached != null) {
                val age = (nowSecs - cached.fetchedAt).coerceAtLeast(0L)
                if (age < TTL_SECONDS) {
                    return FxLoadResult.Success(
                        buildResult(
                            base = cached.base,
                            quote = cached.quote,
                            rate = cached.rate,
                            amount = amount,
                            date = cached.date,
                            fetchedAt = cached.fetchedAt,
                            status = CacheStatus.CACHED,
                            warning = null,
                        )
                    )
                }
            }
        }

        val networkResult = fetcher.fetch(baseCode, quoteCode)
        return networkResult.fold(
            onSuccess = { fresh ->
                val updated = CachedEntry(
                    base = fresh.base,
                    quote = fresh.quote,
                    rate = fresh.rate,
                    date = fresh.date,
                    fetchedAt = nowSecs,
                )
                cacheMap[pairKey] = updated
                saveCacheMap(cacheMap)
                FxLoadResult.Success(
                    buildResult(
                        base = updated.base,
                        quote = updated.quote,
                        rate = updated.rate,
                        amount = amount,
                        date = updated.date,
                        fetchedAt = updated.fetchedAt,
                        status = CacheStatus.UPDATED,
                        warning = null,
                    )
                )
            },
            onFailure = { error ->
                val stale = cacheMap[pairKey]
                if (stale != null) {
                    FxLoadResult.Success(
                        buildResult(
                            base = stale.base,
                            quote = stale.quote,
                            rate = stale.rate,
                            amount = amount,
                            date = stale.date,
                            fetchedAt = stale.fetchedAt,
                            status = CacheStatus.OFFLINE_STALE,
                            warning = error.message,
                        )
                    )
                } else {
                    FxLoadResult.Error(
                        "NO_OFFLINE_CACHE",
                        "Sin conexión y sin tasa guardada para $pairKey."
                    )
                }
            }
        )
    }

    override fun convertWithRate(amountInput: String, rateStr: String): RecalculationResult {
        val rate = runCatching { BigDecimal(rateStr.trim()) }.getOrNull()
        if (rate == null || rate <= BigDecimal.ZERO) {
            return RecalculationResult(
                ok = false,
                normalizedAmount = "0",
                convertedAmount = "0.00",
                errorMessage = "Tasa inválida",
            )
        }
        val amount = parseDecimalAmount(amountInput)
            ?: return RecalculationResult(
                ok = false,
                normalizedAmount = "0",
                convertedAmount = "0.00",
                errorMessage = "Ingresa un monto numérico válido mayor o igual a cero.",
            )

        val converted = amount.multiply(rate)
            .setScale(2, RoundingMode.HALF_UP)
            .toPlainString()

        return RecalculationResult(
            ok = true,
            normalizedAmount = amount.stripTrailingZeros().toPlainString(),
            convertedAmount = converted,
            errorMessage = null,
        )
    }

    override fun listCachedRates(nowSecs: Long): List<CachedRateSummary> {
        val map = loadCacheMap()
        return map.entries
            .map { (pairKey, entry) ->
                val age = (nowSecs - entry.fetchedAt).coerceAtLeast(0L)
                val remaining = (TTL_SECONDS - age).coerceAtLeast(0L)
                CachedRateSummary(
                    pairKey = pairKey,
                    base = entry.base,
                    quote = entry.quote,
                    rate = entry.rate.setScale(6, RoundingMode.HALF_UP)
                        .stripTrailingZeros()
                        .toPlainString(),
                    date = entry.date,
                    fetchedAtSeconds = entry.fetchedAt,
                    ttlRemainingSeconds = remaining,
                    isExpired = age >= TTL_SECONDS,
                )
            }
            .sortedByDescending { it.fetchedAtSeconds }
    }

    private fun buildResult(
        base: String,
        quote: String,
        rate: BigDecimal,
        amount: BigDecimal,
        date: String,
        fetchedAt: Long,
        status: CacheStatus,
        warning: String?,
    ): FxConversionResult {
        val converted = amount.multiply(rate)
            .setScale(2, RoundingMode.HALF_UP)
            .toPlainString()
        val inverse = BigDecimal.ONE
            .divide(rate, MathContext(12, RoundingMode.HALF_UP))
            .setScale(6, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
        val cleanRate = rate.setScale(6, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()

        return FxConversionResult(
            base = base,
            quote = quote,
            rate = cleanRate,
            inverseRate = inverse,
            normalizedAmount = amount.stripTrailingZeros().toPlainString(),
            convertedAmount = converted,
            referenceDate = date,
            fetchedAtSeconds = fetchedAt,
            status = status,
            engineRuntime = EngineRuntime.JVM_BIGDECIMAL_MIRROR,
            warning = warning,
        )
    }

    private fun loadCacheMap(): MutableMap<String, CachedEntry> {
        if (!cacheFile.exists()) return mutableMapOf()
        return runCatching {
            val source: BufferedSource = Buffer().writeUtf8(cacheFile.readText())
            val reader = JsonReader.of(source)
            val map = mutableMapOf<String, CachedEntry>()
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                var base = ""
                var quote = ""
                var rate = BigDecimal.ZERO
                var date = ""
                var fetchedAt = 0L
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "base" -> base = reader.nextString()
                        "quote" -> quote = reader.nextString()
                        "rate" -> rate = BigDecimal(reader.nextString())
                        "date" -> date = reader.nextString()
                        "fetched_at" -> fetchedAt = reader.nextLong()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                map[key] = CachedEntry(base, quote, rate, date, fetchedAt)
            }
            reader.endObject()
            map
        }.getOrElse { mutableMapOf() }
    }

    private fun saveCacheMap(map: Map<String, CachedEntry>) {
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val buffer = Buffer()
        val writer = JsonWriter.of(buffer)
        writer.indent = "  "
        writer.beginObject()
        for ((key, entry) in map) {
            writer.name(key)
            writer.beginObject()
            writer.name("base").value(entry.base)
            writer.name("quote").value(entry.quote)
            writer.name("rate").value(entry.rate.toPlainString())
            writer.name("date").value(entry.date)
            writer.name("fetched_at").value(entry.fetchedAt)
            writer.endObject()
        }
        writer.endObject()
        writer.flush()

        val jsonText = buffer.readUtf8()
        val tmpFile = File(cacheDir, "fx_rates_cache.json.tmp")
        tmpFile.writeText(jsonText)
        if (!tmpFile.renameTo(cacheFile)) {
            cacheFile.writeText(jsonText)
            tmpFile.delete()
        }
    }

    private data class CachedEntry(
        val base: String,
        val quote: String,
        val rate: BigDecimal,
        val date: String,
        val fetchedAt: Long,
    )

    companion object {
        const val TTL_SECONDS: Long = 3600L

        fun isValidCurrencyCode(code: String): Boolean =
            code.length == 3 && code.all { it in 'A'..'Z' }

        fun parseDecimalAmount(raw: String): BigDecimal? {
            val trimmed = raw.trim().replace(" ", "")
            if (trimmed.isEmpty()) return BigDecimal.ZERO
            if (trimmed.startsWith("-")) return null

            val hasDot = '.' in trimmed
            val hasComma = ',' in trimmed
            val normalized = when {
                !hasDot && !hasComma -> trimmed
                hasDot && !hasComma -> {
                    if (trimmed.count { it == '.' } > 1) return null
                    trimmed
                }
                !hasDot && hasComma -> {
                    if (trimmed.count { it == ',' } > 1) return null
                    trimmed.replace(',', '.')
                }
                else -> {
                    val lastDot = trimmed.lastIndexOf('.')
                    val lastComma = trimmed.lastIndexOf(',')
                    if (lastComma > lastDot) {
                        trimmed.replace(".", "").replace(',', '.')
                    } else {
                        trimmed.replace(",", "")
                    }
                }
            }

            if (normalized == ".") return BigDecimal.ZERO
            if (normalized.any { !it.isDigit() && it != '.' }) return null
            if (normalized.count { it == '.' } > 1) return null

            return runCatching {
                BigDecimal(normalized).takeIf { it >= BigDecimal.ZERO }
            }.getOrNull()
        }
    }
}
