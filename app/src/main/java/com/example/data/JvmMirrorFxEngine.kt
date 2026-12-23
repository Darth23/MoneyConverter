package com.example.data

import com.example.model.CacheStatus
import com.example.model.CachedRateSummary
import com.example.model.EngineRuntime
import com.example.model.FxConversionResult
import com.example.model.FxLoadResult
import com.example.model.RecalculationResult
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import kotlinx.coroutines.Dispatchers
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.EmptyCoroutineContext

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
        val url = "https://api.frankfurter.dev/v2/rate/${base.uppercase(Locale.ROOT)}/${quote.uppercase(Locale.ROOT)}"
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
                val rawBody = response.body
                    ?: throw FxParseException("Respuesta vacía de Frankfurter v2")
                val declaredLength = rawBody.contentLength()
                if (declaredLength > MAX_RESPONSE_BYTES.toLong()) {
                    throw FxParseException(
                        "La respuesta de Frankfurter v2 excede el límite de ${MAX_RESPONSE_BYTES / 1024} KB"
                    )
                }
                val body = readBoundedUtf8(rawBody.source(), MAX_RESPONSE_BYTES)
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
        if (snapshot.isEmpty()) return
        // Capturar las llamadas activas antes del dispatch evita cancelar una petición nueva iniciada justo después.
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            for (call in snapshot) {
                call.cancel()
            }
        }
    }

    companion object {
        const val MAX_RESPONSE_BYTES: Int = 64 * 1024
        private const val MAX_RATE_STRING_LENGTH: Int = 64
        private const val READ_CHUNK_BYTES: Long = 8_192L
        internal val MIN_RATE: BigDecimal = BigDecimal("1e-12")
        internal val MAX_RATE: BigDecimal = BigDecimal("1e12")

        val sharedHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }

        internal fun readBoundedUtf8(
            source: BufferedSource,
            maxBytes: Int = MAX_RESPONSE_BYTES,
        ): String {
            val buffer = Buffer()
            val limitPlusOne = maxBytes.toLong() + 1L
            while (buffer.size < limitPlusOne) {
                val toRead = minOf(READ_CHUNK_BYTES, limitPlusOne - buffer.size)
                val read = source.read(buffer, toRead)
                if (read == -1L) break
            }
            if (buffer.size > maxBytes.toLong()) {
                throw FxParseException("La respuesta de Frankfurter v2 excede el límite de ${maxBytes / 1024} KB")
            }
            if (buffer.size == 0L) {
                throw FxParseException("Respuesta vacía de Frankfurter v2")
            }
            return buffer.readUtf8()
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
                    "base" -> base = reader.nextString().uppercase(Locale.ROOT)
                    "quote" -> quote = reader.nextString().uppercase(Locale.ROOT)
                    // nextString() en Moshi lee tokens numéricos como texto exacto sin pasar por Double
                    "rate" -> rateStr = reader.nextString()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            require(reader.peek() == JsonReader.Token.END_DOCUMENT) {
                "Contenido JSON inesperado tras el objeto"
            }

            val rawRate = requireNotNull(rateStr) { "Falta campo rate" }.trim()
            require(rawRate.length <= MAX_RATE_STRING_LENGTH) { "Tasa excede la longitud máxima permitida" }
            val rate = BigDecimal(rawRate)
            require(JvmMirrorFxEngine.isValidRate(rate)) { "La tasa está fuera del rango válido" }
            val parsedBase = requireNotNull(base) { "Falta campo base" }
            val parsedQuote = requireNotNull(quote) { "Falta campo quote" }
            require(JvmMirrorFxEngine.isValidCurrencyCode(parsedBase)) { "Divisa base inválida" }
            require(JvmMirrorFxEngine.isValidCurrencyCode(parsedQuote)) { "Divisa destino inválida" }

            val rawDate = requireNotNull(date) { "Falta campo date" }
            require(JvmMirrorFxEngine.isValidReferenceDate(rawDate)) { "Fecha de referencia inválida" }

            return RawRateResponse(
                date = rawDate.trim(),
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
        val baseCode = base.trim().uppercase(Locale.ROOT)
        val quoteCode = quote.trim().uppercase(Locale.ROOT)
        if (!isValidCurrencyCode(baseCode) || !isValidCurrencyCode(quoteCode)) {
            return FxLoadResult.Error("INVALID_CURRENCY", "Código de divisa inválido.")
        }

        val amount = parseDecimalAmount(amountInput)
            ?: return FxLoadResult.Error(
                "INVALID_AMOUNT",
                "Ingresa un monto numérico válido mayor o igual a cero."
            )

        if (baseCode == quoteCode) {
            return buildResultOrOverflow(
                base = baseCode,
                quote = quoteCode,
                rate = BigDecimal.ONE,
                amount = amount,
                date = "1:1",
                fetchedAt = nowSecs,
                status = CacheStatus.UPDATED,
                warning = null,
            )
        }

        val pairKey = "${baseCode}_${quoteCode}"
        val staleCandidate = synchronized(CACHE_LOCK) {
            val cacheMap = loadCacheMapLocked()
            val existing = cacheMap[pairKey]
            if (!forceRefresh && existing != null) {
                if (!CurrencyEngine.isCacheEntryExpired(existing.fetchedAt, nowSecs)) {
                    return buildResultOrOverflow(
                        base = existing.base,
                        quote = existing.quote,
                        rate = existing.rate,
                        amount = amount,
                        date = existing.date,
                        fetchedAt = existing.fetchedAt,
                        status = CacheStatus.CACHED,
                        warning = null,
                    )
                }
            }
            existing
        }

        // La petición HTTP se ejecuta fuera de CACHE_LOCK para no bloquear lecturas ni otros pares.
        val networkResult = fetcher.fetch(baseCode, quoteCode)
        return networkResult.fold(
            onSuccess = { fresh ->
                if (fresh.base != baseCode || fresh.quote != quoteCode) {
                    return FxLoadResult.Error(
                        "PARSE_ERROR",
                        "La respuesta de Frankfurter v2 no coincide con el par solicitado ($baseCode/$quoteCode)."
                    )
                }
                if (!isValidRate(fresh.rate)) {
                    return FxLoadResult.Error(
                        "PARSE_ERROR",
                        "La tasa recibida para $baseCode/$quoteCode está fuera de rango."
                    )
                }
                if (!isValidReferenceDate(fresh.date)) {
                    return FxLoadResult.Error(
                        "PARSE_ERROR",
                        "La fecha de referencia recibida para $baseCode/$quoteCode es inválida."
                    )
                }
                val validDate = fresh.date.trim()
                val updated = CachedEntry(
                    base = fresh.base,
                    quote = fresh.quote,
                    rate = fresh.rate,
                    date = validDate,
                    fetchedAt = nowSecs,
                )
                val prunedToSave: Map<String, CachedEntry>
                try {
                    synchronized(CACHE_LOCK) {
                        val cacheMap = loadCacheMapLocked()
                        cacheMap[pairKey] = updated
                        prunedToSave = pruneCacheMap(cacheMap)
                        saveCacheMapLocked(prunedToSave)
                    }
                } catch (storageError: IOException) {
                    return FxLoadResult.Error(
                        "STORAGE_ERROR",
                        "No se pudo guardar la caché local: ${storageError.message}"
                    )
                }
                buildResultOrOverflow(
                    base = updated.base,
                    quote = updated.quote,
                    rate = updated.rate,
                    amount = amount,
                    date = updated.date,
                    fetchedAt = updated.fetchedAt,
                    status = CacheStatus.UPDATED,
                    warning = null,
                )
            },
            onFailure = { error ->
                if (isOfflineOrTransientError(error)) {
                    if (staleCandidate != null) {
                        buildResultOrOverflow(
                            base = staleCandidate.base,
                            quote = staleCandidate.quote,
                            rate = staleCandidate.rate,
                            amount = amount,
                            date = staleCandidate.date,
                            fetchedAt = staleCandidate.fetchedAt,
                            status = CacheStatus.OFFLINE_STALE,
                            warning = error.message,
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
        val trimmedRate = rateStr.trim()
        val rate = if (trimmedRate.length <= 64) {
            runCatching { BigDecimal(trimmedRate) }.getOrNull()
        } else {
            null
        }
        if (rate == null || !isValidRate(rate)) {
            return RecalculationResult(
                ok = false,
                normalizedAmount = "0",
                convertedAmount = "0.00",
                errorMessage = "Tasa inválida",
                errorCode = "INVALID_RATE",
            )
        }
        val amount = parseDecimalAmount(amountInput)
            ?: return RecalculationResult(
                ok = false,
                normalizedAmount = "0",
                convertedAmount = "0.00",
                errorMessage = "Ingresa un monto numérico válido mayor o igual a cero.",
                errorCode = "INVALID_AMOUNT",
            )

        val rawConverted = amount.multiply(rate)
        if (!isWithinConvertibleRange(rawConverted)) {
            return RecalculationResult(
                ok = false,
                normalizedAmount = "0",
                convertedAmount = "0.00",
                errorMessage = "Desbordamiento aritmético al convertir",
                errorCode = "OVERFLOW",
            )
        }
        val converted = rawConverted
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
                val expired = CurrencyEngine.isCacheEntryExpired(entry.fetchedAt, nowSecs)
                val remaining = CurrencyEngine.ttlRemainingSeconds(entry.fetchedAt, nowSecs)
                CachedRateSummary(
                    pairKey = pairKey,
                    base = entry.base,
                    quote = entry.quote,
                    rate = formatRateDisplay(entry.rate),
                    date = entry.date,
                    fetchedAtSeconds = entry.fetchedAt,
                    ttlRemainingSeconds = remaining,
                    isExpired = expired,
                )
            }
            .sortedByDescending { it.fetchedAtSeconds }
    }

    private fun buildResultOrOverflow(
        base: String,
        quote: String,
        rate: BigDecimal,
        amount: BigDecimal,
        date: String,
        fetchedAt: Long,
        status: CacheStatus,
        warning: String?,
    ): FxLoadResult {
        val rawConverted = amount.multiply(rate)
        if (!isWithinConvertibleRange(rawConverted)) {
            return FxLoadResult.Error("OVERFLOW", "Desbordamiento aritmético al convertir")
        }
        val converted = rawConverted
            .setScale(2, RoundingMode.HALF_UP)
            .toPlainString()
        val rawInverse = BigDecimal.ONE
            .divide(rate, MathContext(16, RoundingMode.HALF_UP))
        val roundedInverse6 = rawInverse.setScale(6, RoundingMode.HALF_UP)
        val inverse = (if (roundedInverse6.compareTo(BigDecimal.ZERO) != 0) {
            roundedInverse6
        } else {
            rawInverse.setScale(12, RoundingMode.HALF_UP)
        }).stripTrailingZeros().toPlainString()

        val cleanRate = formatRateDisplay(rate)

        return FxLoadResult.Success(
            FxConversionResult(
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

        cleanupStaleTempFiles()
        val parsed = runCatching {
            if (length > MAX_CACHE_FILE_BYTES.toLong()) {
                return@runCatching mutableMapOf<String, CachedEntry>()
            }
            val content = cacheFile.source().buffer().use { buffered ->
                OkHttpFrankfurterV2Fetcher.readBoundedUtf8(buffered, MAX_CACHE_FILE_BYTES)
            }
            parseCacheEntriesLenient(content)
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
        cleanupStaleTempFiles()

        val (jsonText, finalMap) = serializeWithinByteLimit(map)
        val seq = tempFileSeq.incrementAndGet()
        val tmpFile = File(cacheDir, "fx_rates_cache.$processTag.$seq.tmp")
        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(jsonText.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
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
            entries = finalMap,
        )
    }

    private fun serializeWithinByteLimit(map: Map<String, CachedEntry>): Pair<String, Map<String, CachedEntry>> {
        val working = pruneCacheMap(map).toMutableMap()
        while (true) {
            val serialized = serializeCacheMap(working)
            if (serialized.toByteArray(Charsets.UTF_8).size <= MAX_CACHE_FILE_BYTES || working.size <= 1) {
                return serialized to working.toMap()
            }
            val oldestKey = working.entries.minByOrNull { it.value.fetchedAt }?.key
                ?: return serialized to working.toMap()
            working.remove(oldestKey)
        }
    }

    private fun serializeCacheMap(map: Map<String, CachedEntry>): String {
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
        return buffer.readUtf8()
    }

    private fun pruneCacheMap(map: Map<String, CachedEntry>): Map<String, CachedEntry> {
        if (map.size <= MAX_CACHE_ENTRIES) return map.toMap()
        return map.entries
            .sortedByDescending { it.value.fetchedAt }
            .take(MAX_CACHE_ENTRIES)
            .associate { it.key to it.value }
    }

    private fun cleanupStaleTempFiles() {
        val nowMs = System.currentTimeMillis()
        val files = cacheDir.listFiles { _, name ->
            name.startsWith("fx_rates_cache.") && name.endsWith(".tmp")
        } ?: return
        for (file in files) {
            if (nowMs - file.lastModified() >= STALE_TMP_AGE_MS) {
                file.delete()
            }
        }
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
        const val MAX_CACHE_FILE_BYTES: Int = 512 * 1024
        const val MAX_CACHE_ENTRIES: Int = 250
        const val MAX_AMOUNT_INPUT_LENGTH: Int = 32
        private val MAX_CONVERTED_ABS: BigDecimal = BigDecimal("7.9e28")
        private const val STALE_TMP_AGE_MS: Long = 300_000L
        private val CACHE_LOCK = Any()
        private val tempFileSeq = AtomicLong(0L)
        private val processTag: String = UUID.randomUUID().toString().take(8)
        private val memoryCache = ConcurrentHashMap<String, MemorySnapshot>()

        fun formatRateDisplay(rate: BigDecimal): String {
            val rounded6 = rate.setScale(6, RoundingMode.HALF_UP)
            return (if (rounded6.compareTo(BigDecimal.ZERO) != 0 || rate.compareTo(BigDecimal.ZERO) == 0) {
                rounded6
            } else {
                rate.setScale(12, RoundingMode.HALF_UP)
            }).stripTrailingZeros().toPlainString()
        }

        fun isWithinConvertibleRange(value: BigDecimal): Boolean {
            if (value.signum() == 0) return true
            val orderOfMagnitude = value.precision().toLong() - value.scale().toLong() - 1L
            if (orderOfMagnitude > 28L) return false
            return value.abs().compareTo(MAX_CONVERTED_ABS) <= 0
        }

        private fun parseCacheEntriesLenient(content: String): MutableMap<String, CachedEntry> {
            val map = mutableMapOf<String, CachedEntry>()
            val reader = JsonReader.of(Buffer().writeUtf8(content))
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                val entry = runCatching {
                    reader.peekJson().use { entryReader ->
                        var base = ""
                        var quote = ""
                        var rateStr = ""
                        var date = ""
                        var fetchedAt = -1L
                        entryReader.beginObject()
                        while (entryReader.hasNext()) {
                            when (entryReader.nextName()) {
                                "base" -> base = entryReader.nextString().trim().uppercase(Locale.ROOT)
                                "quote" -> quote = entryReader.nextString().trim().uppercase(Locale.ROOT)
                                "rate" -> rateStr = entryReader.nextString().trim()
                                "date" -> date = entryReader.nextString()
                                "fetched_at" -> fetchedAt = entryReader.nextLong()
                                else -> entryReader.skipValue()
                            }
                        }
                        entryReader.endObject()
                        if (rateStr.length > 64 || !isValidCurrencyCode(base) || !isValidCurrencyCode(quote)) {
                            return@runCatching null
                        }
                        if (key != "${base}_${quote}" || fetchedAt < 0L || !isValidReferenceDate(date)) {
                            return@runCatching null
                        }
                        val trimmedDate = date.trim()
                        val rate = BigDecimal(rateStr)
                        if (!isValidRate(rate)) return@runCatching null
                        CachedEntry(base, quote, rate, trimmedDate, fetchedAt)
                    }
                }.getOrNull()
                reader.skipValue()
                if (entry != null) {
                    map[key] = entry
                }
            }
            reader.endObject()
            require(reader.peek() == JsonReader.Token.END_DOCUMENT) {
                "Contenido JSON inesperado tras el objeto de caché"
            }
            return map
        }

        private const val MAX_DATE_LENGTH: Int = 32

        fun isValidCurrencyCode(code: String): Boolean =
            code.length == 3 && code.all { it in 'A'..'Z' }

        fun isValidReferenceDate(date: String): Boolean {
            if (date.any { it.isISOControl() }) return false
            val trimmed = date.trim()
            return trimmed.isNotEmpty() && trimmed.length <= MAX_DATE_LENGTH
        }

        fun isValidRate(rate: BigDecimal): Boolean {
            if (rate.signum() <= 0) return false
            // Validar magnitud antes de compareTo/stripTrailingZeros evita consumo excesivo con exponentes extremos
            val orderOfMagnitude = rate.precision().toLong() - rate.scale().toLong() - 1L
            if (orderOfMagnitude !in -12L..12L) return false
            if (rate.compareTo(OkHttpFrankfurterV2Fetcher.MIN_RATE) < 0 ||
                rate.compareTo(OkHttpFrankfurterV2Fetcher.MAX_RATE) > 0
            ) {
                return false
            }
            return rate.stripTrailingZeros().scale() <= 18
        }

        private fun isValidThousandsGrouping(input: String, sep: Char, minGroups: Int = 2): Boolean {
            val parts = input.split(sep)
            if (parts.size < minGroups + 1) return false
            val first = parts[0]
            if (first.isEmpty() || first.length > 3 || first.any { !it.isDigit() }) return false
            return parts.drop(1).all { it.length == 3 && it.all { ch -> ch.isDigit() } }
        }

        fun parseDecimalAmount(raw: String): BigDecimal? {
            if (raw.length > MAX_AMOUNT_INPUT_LENGTH * 2) return null
            val trimmed = buildString(raw.length) {
                for (ch in raw.trim()) {
                    if (ch != ' ' && ch != '\u00A0' && ch != '\u202F') {
                        append(ch)
                    }
                }
            }
            if (trimmed.isEmpty()) return BigDecimal.ZERO
            if (trimmed.length > MAX_AMOUNT_INPUT_LENGTH) return null
            if (trimmed.startsWith("-")) return null

            val hasDot = '.' in trimmed
            val hasComma = ',' in trimmed
            var normalized = when {
                !hasDot && !hasComma -> trimmed
                hasDot && !hasComma -> {
                    if (trimmed.count { it == '.' } > 1) {
                        if (isValidThousandsGrouping(trimmed, '.', minGroups = 2)) {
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
                        if (isValidThousandsGrouping(trimmed, ',', minGroups = 2)) {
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
                    val (decIdx, thousandsSep) = if (lastComma > lastDot) {
                        lastComma to '.'
                    } else {
                        lastDot to ','
                    }
                    val intPart = trimmed.substring(0, decIdx)
                    val fracPart = trimmed.substring(decIdx + 1)
                    if (!isValidThousandsGrouping(intPart, thousandsSep, minGroups = 1) ||
                        fracPart.any { !it.isDigit() }
                    ) {
                        return null
                    }
                    val cleanInt = intPart.replace(thousandsSep.toString(), "")
                    if (fracPart.isEmpty()) cleanInt else "$cleanInt.$fracPart"
                }
            }

            if (normalized.endsWith('.') && normalized.length > 1) {
                normalized = normalized.dropLast(1)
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
