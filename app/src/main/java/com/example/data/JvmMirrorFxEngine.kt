package com.example.data

import com.example.model.CacheStatus
import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.FxConversionResult
import com.example.model.FxLoadResult
import com.example.model.RecalculationResult
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.BufferedSource
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class RawRateResponse(
    val date: String,
    val base: String,
    val quote: String,
    val rate: BigDecimal,
)

class FxHttpException(val statusCode: Int) : RuntimeException("HTTP $statusCode")
class FxParseException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

fun interface FrankfurterFetcher {
    fun fetch(base: String, quote: String): Result<RawRateResponse>
    fun cancelAll() {}
}

class OkHttpFrankfurterV2Fetcher(
    private val client: OkHttpClient = sharedHttpClient,
) : FrankfurterFetcher {

    private val activeCalls: MutableSet<Call> = ConcurrentHashMap.newKeySet()

    override fun fetch(base: String, quote: String): Result<RawRateResponse> = runCatching {
        val url = "https://api.frankfurter.dev/v2/rate/${base.uppercase()}/${quote.uppercase()}"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "DivisaFX-Android/1.0")
            .get()
            .build()

        val call = client.newCall(request)
        activeCalls.add(call)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw FxHttpException(response.code)
                }
                val body = response.body?.string()
                    ?: throw FxParseException("Respuesta vacía de Frankfurter v2")
                try {
                    parseFrankfurterV2Json(body)
                } catch (e: Exception) {
                    throw FxParseException("JSON inválido de Frankfurter v2: ${e.message}", e)
                }
            }
        } finally {
            activeCalls.remove(call)
        }
    }

    override fun cancelAll() {
        val snapshot = activeCalls.toList()
        for (call in snapshot) {
            call.cancel()
        }
    }

    companion object {
        val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .build()
        }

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
            val parsedBase = requireNotNull(base) { "Falta campo base" }
            val parsedQuote = requireNotNull(quote) { "Falta campo quote" }
            require(JvmMirrorFxEngine.isValidCurrencyCode(parsedBase)) { "Divisa base inválida" }
            require(JvmMirrorFxEngine.isValidCurrencyCode(parsedQuote)) { "Divisa destino inválida" }

            return RawRateResponse(
                date = requireNotNull(date) { "Falta campo date" },
                base = parsedBase,
                quote = parsedQuote,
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
    private val cacheKey = runCatching { cacheFile.canonicalPath }.getOrElse { cacheFile.absolutePath }

    override val runtime: EngineRuntime = EngineRuntime.JVM_BIGDECIMAL_MIRROR

    override fun cancelInFlight() {
        fetcher.cancelAll()
    }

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
        val staleCandidate = synchronized(CACHE_LOCK) {
            val cacheMap = loadCacheMapLocked()
            val existing = cacheMap[pairKey]
            if (!forceRefresh && existing != null) {
                val age = (nowSecs - existing.fetchedAt).coerceAtLeast(0L)
                if (age < TTL_SECONDS) {
                    return FxLoadResult.Success(
                        buildResult(
                            base = existing.base,
                            quote = existing.quote,
                            rate = existing.rate,
                            amount = amount,
                            date = existing.date,
                            fetchedAt = existing.fetchedAt,
                            status = CacheStatus.CACHED,
                            warning = null,
                        )
                    )
                }
            }
            existing
        }

        // La petición HTTP se ejecuta fuera de CACHE_LOCK para no bloquear lecturas ni otros pares.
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
                try {
                    synchronized(CACHE_LOCK) {
                        val cacheMap = loadCacheMapLocked()
                        cacheMap[pairKey] = updated
                        saveCacheMapLocked(cacheMap)
                    }
                } catch (storageError: IOException) {
                    return FxLoadResult.Error(
                        "STORAGE_ERROR",
                        "No se pudo guardar la caché local: ${storageError.message}"
                    )
                }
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
                if (isOfflineOrTransientError(error)) {
                    if (staleCandidate != null) {
                        FxLoadResult.Success(
                            buildResult(
                                base = staleCandidate.base,
                                quote = staleCandidate.quote,
                                rate = staleCandidate.rate,
                                amount = amount,
                                date = staleCandidate.date,
                                fetchedAt = staleCandidate.fetchedAt,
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
                } else {
                    val code = when (error) {
                        is FxHttpException -> "HTTP_STATUS"
                        is FxParseException -> "PARSE_ERROR"
                        else -> "FETCH_ERROR"
                    }
                    FxLoadResult.Error(
                        code,
                        error.message ?: "Error al consultar Frankfurter v2."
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
        val map = synchronized(CACHE_LOCK) { loadCacheMapLocked() }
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
            rawRate = rate.toPlainString(),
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

    private fun loadCacheMapLocked(): MutableMap<String, CachedEntry> {
        if (!cacheFile.exists()) {
            memoryCache.remove(cacheKey)
            return mutableMapOf()
        }

        val lastModified = cacheFile.lastModified()
        val length = cacheFile.length()
        val snapshot = memoryCache[cacheKey]
        if (snapshot != null && snapshot.lastModified == lastModified && snapshot.length == length) {
            return snapshot.entries.toMutableMap()
        }

        val parsed = runCatching {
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
                if (isValidCurrencyCode(base) && isValidCurrencyCode(quote) && rate > BigDecimal.ZERO) {
                    map[key] = CachedEntry(base, quote, rate, date, fetchedAt)
                }
            }
            reader.endObject()
            map
        }.getOrElse { mutableMapOf() }

        memoryCache[cacheKey] = MemorySnapshot(
            lastModified = lastModified,
            length = length,
            entries = parsed.toMap(),
        )
        return parsed.toMutableMap()
    }

    private fun saveCacheMapLocked(map: Map<String, CachedEntry>) {
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            throw IOException("No se pudo crear directorio de caché")
        }

        val buffer = Buffer()
        val writer = JsonWriter.of(buffer)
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
        val seq = tempFileSeq.incrementAndGet()
        val tmpFile = File(cacheDir, "fx_rates_cache.$seq.tmp")
        try {
            tmpFile.writeText(jsonText)
            if (!tmpFile.renameTo(cacheFile)) {
                throw IOException("No se pudo reemplazar el archivo de caché de forma atómica")
            }
        } catch (e: IOException) {
            tmpFile.delete()
            throw e
        }

        memoryCache[cacheKey] = MemorySnapshot(
            lastModified = cacheFile.lastModified(),
            length = cacheFile.length(),
            entries = map.toMap(),
        )
    }

    private fun isOfflineOrTransientError(error: Throwable): Boolean = when (error) {
        is FxHttpException -> error.statusCode == 429 || error.statusCode >= 500
        is FxParseException -> false
        is IOException -> true
        else -> error !is IllegalArgumentException
    }

    private data class CachedEntry(
        val base: String,
        val quote: String,
        val rate: BigDecimal,
        val date: String,
        val fetchedAt: Long,
    )

    private data class MemorySnapshot(
        val lastModified: Long,
        val length: Long,
        val entries: Map<String, CachedEntry>,
    )

    companion object {
        const val TTL_SECONDS: Long = 3600L
        private val CACHE_LOCK = Any()
        private val tempFileSeq = AtomicLong(0L)
        private val memoryCache = ConcurrentHashMap<String, MemorySnapshot>()

        fun isValidCurrencyCode(code: String): Boolean =
            code.length == 3 && code.all { it in 'A'..'Z' }

        private fun isValidThousandsGrouping(input: String, sep: Char): Boolean {
            val parts = input.split(sep)
            if (parts.size < 3) return false
            val first = parts[0]
            if (first.isEmpty() || first.length > 3 || first.any { !it.isDigit() }) return false
            return parts.drop(1).all { it.length == 3 && it.all { ch -> ch.isDigit() } }
        }

        fun parseDecimalAmount(raw: String): BigDecimal? {
            val trimmed = buildString(raw.length) {
                for (ch in raw.trim()) {
                    if (ch != ' ' && ch != '\u00A0' && ch != '\u202F') {
                        append(ch)
                    }
                }
            }
            if (trimmed.isEmpty()) return BigDecimal.ZERO
            if (trimmed.startsWith("-")) return null

            val hasDot = '.' in trimmed
            val hasComma = ',' in trimmed
            val normalized = when {
                !hasDot && !hasComma -> trimmed
                hasDot && !hasComma -> {
                    if (trimmed.count { it == '.' } > 1) {
                        if (isValidThousandsGrouping(trimmed, '.')) {
                            trimmed.replace(".", "")
                        } else {
                            return null
                        }
                    } else {
                        trimmed
                    }
                }
                !hasDot && hasComma -> {
                    if (trimmed.count { it == ',' } > 1) {
                        if (isValidThousandsGrouping(trimmed, ',')) {
                            trimmed.replace(",", "")
                        } else {
                            return null
                        }
                    } else {
                        trimmed.replace(',', '.')
                    }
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
