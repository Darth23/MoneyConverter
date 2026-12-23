package com.example

import com.example.data.CurrencyEngine
import com.example.data.FrankfurterFetcher
import com.example.data.FxHttpException
import com.example.data.FxParseException
import com.example.data.JvmMirrorFxEngine
import com.example.data.OkHttpFrankfurterV2Fetcher
import com.example.data.RawRateResponse
import com.example.model.AppLanguage
import com.example.model.CacheStatus
import com.example.model.FxLoadResult
import com.example.model.SupportedCurrencies
import com.example.ui.filterCurrencies
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FxEngineTest {

    @Test
    fun parsesCommaAndDotAmountsAccurately() {
        assertEquals(BigDecimal("1250.50"), JvmMirrorFxEngine.parseDecimalAmount("1250,50"))
        assertEquals(BigDecimal("1250.50"), JvmMirrorFxEngine.parseDecimalAmount("1250.50"))
        assertEquals(BigDecimal("1250.75"), JvmMirrorFxEngine.parseDecimalAmount("1.250,75"))
        assertEquals(BigDecimal("1250.75"), JvmMirrorFxEngine.parseDecimalAmount("1,250.75"))
        assertEquals(BigDecimal("1000000"), JvmMirrorFxEngine.parseDecimalAmount("1.000.000"))
        assertEquals(BigDecimal("1000000"), JvmMirrorFxEngine.parseDecimalAmount("1,000,000"))
        assertEquals(BigDecimal("1250.50"), JvmMirrorFxEngine.parseDecimalAmount("1\u00A0250,50"))
        assertEquals(BigDecimal("12"), JvmMirrorFxEngine.parseDecimalAmount("12."))
        assertEquals(BigDecimal("12"), JvmMirrorFxEngine.parseDecimalAmount("12,"))
        assertEquals(BigDecimal.ZERO, JvmMirrorFxEngine.parseDecimalAmount(""))
        assertNull(JvmMirrorFxEngine.parseDecimalAmount("-5"))
        assertNull(JvmMirrorFxEngine.parseDecimalAmount("12abc"))
        assertNull(JvmMirrorFxEngine.parseDecimalAmount("1.23.4"))
        assertNull(JvmMirrorFxEngine.parseDecimalAmount("1.2.3,4"))
        assertNull(JvmMirrorFxEngine.parseDecimalAmount("1,2.3"))
    }

    @Test
    fun resolvesDynamicCurrencySymbolsOrIsoOnly() {
        assertEquals("€", SupportedCurrencies.findByCode("EUR").symbol)
        assertEquals("£", SupportedCurrencies.findByCode("GBP").symbol)
        assertEquals("¥", SupportedCurrencies.findByCode("JPY").symbol)
        assertEquals("$", SupportedCurrencies.findByCode("USD").symbol)
        assertEquals("$", SupportedCurrencies.findByCode("MXN").symbol)
        assertNull(SupportedCurrencies.findByCode("CHF").symbol)
        assertNull(SupportedCurrencies.findByCode("SEK").symbol)
    }

    @Test
    fun parsesFrankfurterV2PayloadExactly() {
        val json = """{"date":"2026-12-15","base":"EUR","quote":"USD","rate":1.0503123}"""
        val parsed = OkHttpFrankfurterV2Fetcher.parseFrankfurterV2Json(json)
        assertEquals("2026-12-15", parsed.date)
        assertEquals("EUR", parsed.base)
        assertEquals("USD", parsed.quote)
        assertEquals(BigDecimal("1.0503123"), parsed.rate)
    }

    @Test
    fun preservesUnroundedRawRateForExactRecalculation() {
        val tempDir = Files.createTempDirectory("fx_raw_rate_test").toFile()
        val fetcher = FrankfurterFetcher { base, quote ->
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = base,
                    quote = quote,
                    rate = BigDecimal("1.0503129"),
                )
            )
        }
        val engine = JvmMirrorFxEngine(tempDir, fetcher)
        val res = engine.getRateAndConvert("EUR", "USD", "1000000", forceRefresh = false, nowSecs = 10_000L)
        res as FxLoadResult.Success
        assertEquals("1.050313", res.data.rate)
        assertEquals("1.0503129", res.data.rawRate)
        assertEquals("1050312.90", res.data.convertedAmount)

        val recalc = engine.convertWithRate("1000000", res.data.rawRate)
        assertTrue(recalc.ok)
        assertEquals("1050312.90", recalc.convertedAmount)
        tempDir.deleteRecursively()
    }

    @Test
    fun keepsNonZeroInverseRateForVeryLargeRates() {
        val tempDir = Files.createTempDirectory("fx_large_rate_test").toFile()
        val fetcher = FrankfurterFetcher { base, quote ->
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = base,
                    quote = quote,
                    rate = BigDecimal("2500000"),
                )
            )
        }
        val engine = JvmMirrorFxEngine(tempDir, fetcher)
        val res = engine.getRateAndConvert("EUR", "IDR", "1", forceRefresh = false, nowSecs = 10_000L)
        res as FxLoadResult.Success
        assertEquals("0.0000004", res.data.inverseRate)
        tempDir.deleteRecursively()
    }

    @Test
    fun honorsOneHourTtlAndManualRefreshAndListsCacheRemaining() {
        val tempDir = Files.createTempDirectory("fx_ttl_test").toFile()
        var networkCalls = 0
        val fetcher = FrankfurterFetcher { base, quote ->
            networkCalls++
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = base,
                    quote = quote,
                    rate = BigDecimal("1.0500"),
                )
            )
        }

        val engine: CurrencyEngine = JvmMirrorFxEngine(tempDir, fetcher)

        val first = engine.getRateAndConvert("EUR", "USD", "100,50", forceRefresh = false, nowSecs = 10_000L)
        assertTrue(first is FxLoadResult.Success)
        first as FxLoadResult.Success
        assertEquals(CacheStatus.UPDATED, first.data.status)
        assertEquals("105.53", first.data.convertedAmount)
        assertEquals(1, networkCalls)

        val cached = engine.getRateAndConvert("EUR", "USD", "200", forceRefresh = false, nowSecs = 11_800L)
        cached as FxLoadResult.Success
        assertEquals(CacheStatus.CACHED, cached.data.status)
        assertEquals("210.00", cached.data.convertedAmount)
        assertEquals(1, networkCalls)

        val entries = engine.listCachedRates(nowSecs = 11_800L)
        assertEquals(1, entries.size)
        assertEquals("EUR_USD", entries[0].pairKey)
        assertEquals(1800L, entries[0].ttlRemainingSeconds)
        assertFalse(entries[0].isExpired)

        val expiredEntries = engine.listCachedRates(nowSecs = 13_600L)
        assertEquals(0L, expiredEntries[0].ttlRemainingSeconds)
        assertTrue(expiredEntries[0].isExpired)

        val forced = engine.getRateAndConvert("EUR", "USD", "200", forceRefresh = true, nowSecs = 11_850L)
        forced as FxLoadResult.Success
        assertEquals(CacheStatus.UPDATED, forced.data.status)
        assertEquals(2, networkCalls)

        tempDir.deleteRecursively()
    }

    @Test
    fun fallsBackToStaleCacheOnlyForNetworkOrTransientErrors() {
        val tempDir = Files.createTempDirectory("fx_offline_test").toFile()
        var failure: Throwable? = null
        val fetcher = FrankfurterFetcher { base, quote ->
            val err = failure
            if (err == null) {
                Result.success(
                    RawRateResponse(
                        date = "2026-12-15",
                        base = base,
                        quote = quote,
                        rate = BigDecimal("20.50"),
                    )
                )
            } else {
                Result.failure(err)
            }
        }

        val engine: CurrencyEngine = JvmMirrorFxEngine(tempDir, fetcher)
        val initial = engine.getRateAndConvert("USD", "MXN", "10", forceRefresh = false, nowSecs = 1_000L)
        assertTrue(initial is FxLoadResult.Success)

        failure = IOException("Sin conexión a Internet")
        val stale = engine.getRateAndConvert("USD", "MXN", "10", forceRefresh = false, nowSecs = 20_000L)
        assertTrue(stale is FxLoadResult.Success)
        stale as FxLoadResult.Success
        assertEquals(CacheStatus.OFFLINE_STALE, stale.data.status)
        assertEquals("2026-12-15", stale.data.referenceDate)
        assertEquals("205.00", stale.data.convertedAmount)
        assertNotNull(stale.data.warning)

        failure = FxHttpException(404)
        val notFound = engine.getRateAndConvert("USD", "MXN", "10", forceRefresh = false, nowSecs = 20_000L)
        assertTrue(notFound is FxLoadResult.Error)
        assertEquals("HTTP_STATUS", (notFound as FxLoadResult.Error).code)

        failure = FxParseException("JSON corrupto")
        val parseErr = engine.getRateAndConvert("USD", "MXN", "10", forceRefresh = false, nowSecs = 20_000L)
        assertTrue(parseErr is FxLoadResult.Error)
        assertEquals("PARSE_ERROR", (parseErr as FxLoadResult.Error).code)

        tempDir.deleteRecursively()
    }

    @Test
    fun writesCacheConcurrentlyWithoutLostUpdates() {
        val tempDir = Files.createTempDirectory("fx_concurrency_test").toFile()
        val quotes = listOf("USD", "GBP", "JPY", "MXN", "CAD", "CHF")
        val executor = Executors.newFixedThreadPool(6)
        val fetcher = FrankfurterFetcher { base, quote ->
            Thread.sleep(10)
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = base,
                    quote = quote,
                    rate = BigDecimal("1.25"),
                )
            )
        }

        val futures = quotes.map { q ->
            executor.submit {
                val engine = JvmMirrorFxEngine(tempDir, fetcher)
                val res = engine.getRateAndConvert("EUR", q, "10", forceRefresh = true, nowSecs = 5_000L)
                assertTrue(res is FxLoadResult.Success)
            }
        }
        futures.forEach { it.get(10, TimeUnit.SECONDS) }
        executor.shutdown()

        val reader = JvmMirrorFxEngine(tempDir, fetcher)
        assertEquals(quotes.size, reader.listCachedRates(nowSecs = 5_010L).size)
        tempDir.deleteRecursively()
    }

    @Test
    fun rejectsMismatchedPairResponseWithoutPollutingCache() {
        val tempDir = Files.createTempDirectory("fx_mismatch_test").toFile()
        val fetcher = FrankfurterFetcher { _, _ ->
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = "GBP",
                    quote = "JPY",
                    rate = BigDecimal("195.50"),
                )
            )
        }
        val engine: CurrencyEngine = JvmMirrorFxEngine(tempDir, fetcher)
        val res = engine.getRateAndConvert("EUR", "USD", "100", forceRefresh = false, nowSecs = 10_000L)
        assertTrue(res is FxLoadResult.Error)
        assertEquals("PARSE_ERROR", (res as FxLoadResult.Error).code)
        assertTrue(engine.listCachedRates(nowSecs = 10_000L).isEmpty())
        tempDir.deleteRecursively()
    }

    @Test
    fun rejectsExtremeRateExponentsWithoutOomOrHang() {
        val badPayloads = listOf(
            """{"date":"2026-12-15","base":"EUR","quote":"USD","rate":1e+999999}""",
            """{"date":"2026-12-15","base":"EUR","quote":"USD","rate":1e-999999}""",
            """{"date":"2026-12-15","base":"EUR","quote":"USD","rate":1.0001e12}""",
            """{"date":"2026-12-15","base":"EUR","quote":"USD","rate":0.0000000000001}""",
        )
        for (payload in badPayloads) {
            val result = runCatching { OkHttpFrankfurterV2Fetcher.parseFrankfurterV2Json(payload) }
            assertTrue("Expected failure for $payload", result.isFailure)
        }
    }

    @Test
    fun rejectsOversizedAndEmptyHttpBodies() {
        val oversized = Buffer().writeUtf8("a".repeat(OkHttpFrankfurterV2Fetcher.MAX_RESPONSE_BYTES + 1))
        val oversizedResult = runCatching {
            OkHttpFrankfurterV2Fetcher.readBoundedUtf8(oversized)
        }
        assertTrue(oversizedResult.isFailure)
        assertTrue(oversizedResult.exceptionOrNull() is FxParseException)

        val empty = Buffer()
        val emptyResult = runCatching {
            OkHttpFrankfurterV2Fetcher.readBoundedUtf8(empty)
        }
        assertTrue(emptyResult.isFailure)
        assertTrue(emptyResult.exceptionOrNull() is FxParseException)

        val exact = """{"date":"2026-12-15","base":"EUR","quote":"USD","rate":1.05}"""
        val valid = OkHttpFrankfurterV2Fetcher.readBoundedUtf8(Buffer().writeUtf8(exact))
        assertEquals(exact, valid)
    }

    @Test
    fun skipsSingleCorruptOrMismatchedCacheEntryAndKeepsValidEntries() {
        val tempDir = Files.createTempDirectory("fx_cache_lenient_test").toFile()
        val cacheFile = File(tempDir, "fx_rates_cache.json")
        cacheFile.writeText(
            """
            {
              "EUR_USD": {"base":"EUR","quote":"USD","rate":"1.05","date":"2026-12-15","fetched_at":1000},
              "GBP_JPY": {"base":"GBP","quote":"JPY","rate":"not-a-number","date":"2026-12-15","fetched_at":1000},
              "WRONG_KEY": {"base":"USD","quote":"MXN","rate":"20.0","date":"2026-12-15","fetched_at":1000},
              "USD_CAD": {"base":"USD","quote":"CAD","rate":"1e+999999","date":"2026-12-15","fetched_at":1000}
            }
            """.trimIndent()
        )

        val engine = JvmMirrorFxEngine(tempDir)
        val entries = engine.listCachedRates(nowSecs = 1_500L)
        assertEquals(1, entries.size)
        assertEquals("EUR_USD", entries[0].pairKey)
        assertEquals("1.05", entries[0].rate)
        tempDir.deleteRecursively()
    }

    @Test
    fun ignoresOversizedCacheFileAndCleansStaleTempFiles() {
        val tempDir = Files.createTempDirectory("fx_cache_oversized_test").toFile()
        val cacheFile = File(tempDir, "fx_rates_cache.json")
        cacheFile.writeText("x".repeat(JvmMirrorFxEngine.MAX_CACHE_FILE_BYTES + 10))

        val staleTmp = File(tempDir, "fx_rates_cache.99.tmp")
        staleTmp.writeText("{}")
        staleTmp.setLastModified(System.currentTimeMillis() - 600_000L)

        val fetcher = FrankfurterFetcher { base, quote ->
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = base,
                    quote = quote,
                    rate = BigDecimal("1.10"),
                )
            )
        }
        val engine = JvmMirrorFxEngine(tempDir, fetcher)
        assertTrue(engine.listCachedRates(nowSecs = 1_000L).isEmpty())

        val res = engine.getRateAndConvert("EUR", "USD", "10", forceRefresh = true, nowSecs = 1_000L)
        assertTrue(res is FxLoadResult.Success)
        assertFalse(staleTmp.exists())
        tempDir.deleteRecursively()
    }

    @Test
    fun expiresCacheWhenSystemClockMovesBackwardBeyondTolerance() {
        val tempDir = Files.createTempDirectory("fx_clock_skew_test").toFile()
        var networkCalls = 0
        val fetcher = FrankfurterFetcher { base, quote ->
            networkCalls++
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = base,
                    quote = quote,
                    rate = BigDecimal("1.08"),
                )
            )
        }
        val engine: CurrencyEngine = JvmMirrorFxEngine(tempDir, fetcher)
        val first = engine.getRateAndConvert("EUR", "USD", "10", forceRefresh = false, nowSecs = 10_000L)
        assertTrue(first is FxLoadResult.Success)
        assertEquals(1, networkCalls)

        // Dentro de la tolerancia de 60 s -> sigue en caché
        val withinSkew = engine.getRateAndConvert("EUR", "USD", "10", forceRefresh = false, nowSecs = 9_970L)
        withinSkew as FxLoadResult.Success
        assertEquals(CacheStatus.CACHED, withinSkew.data.status)
        assertEquals(1, networkCalls)

        // Reloj retrocedido > 60 s -> expira en listado y fuerza refresco
        val listExpired = engine.listCachedRates(nowSecs = 9_939L)
        assertEquals(1, listExpired.size)
        assertTrue(listExpired[0].isExpired)
        assertEquals(0L, listExpired[0].ttlRemainingSeconds)

        val refreshed = engine.getRateAndConvert("EUR", "USD", "10", forceRefresh = false, nowSecs = 9_939L)
        refreshed as FxLoadResult.Success
        assertEquals(CacheStatus.UPDATED, refreshed.data.status)
        assertEquals(2, networkCalls)
        tempDir.deleteRecursively()
    }

    @Test
    fun rejectsInvalidEmptyOrOversizedReferenceDate() {
        val badDates = listOf("", "   ", "2026-12-15\\n", "2026-12\\u0000-15", "9".repeat(33))
        for (date in badDates) {
            val payload = """{"date":"$date","base":"EUR","quote":"USD","rate":1.05}"""
            val res = runCatching { OkHttpFrankfurterV2Fetcher.parseFrankfurterV2Json(payload) }
            assertTrue("Expected failure for date='$date'", res.isFailure)
        }

        val tempDir = Files.createTempDirectory("fx_bad_date_cache_test").toFile()
        File(tempDir, "fx_rates_cache.json").writeText(
            """
            {
              "EUR_USD": {"base":"EUR","quote":"USD","rate":"1.05","date":"2026-12-15","fetched_at":1000},
              "GBP_USD": {"base":"GBP","quote":"USD","rate":"1.25","date":"","fetched_at":1000},
              "USD_MXN": {"base":"USD","quote":"MXN","rate":"20.1","date":"${"x".repeat(40)}","fetched_at":1000}
            }
            """.trimIndent()
        )
        val entries = JvmMirrorFxEngine(tempDir).listCachedRates(nowSecs = 1_100L)
        assertEquals(1, entries.size)
        assertEquals("EUR_USD", entries[0].pairKey)
        tempDir.deleteRecursively()
    }

    @Test
    fun handlesBoundaryAmountsAndRejectsInvalidRatesInConvertWithRate() {
        val tempDir = Files.createTempDirectory("fx_boundary_test").toFile()
        val engine = JvmMirrorFxEngine(tempDir)
        assertEquals("0.00", engine.convertWithRate(".", "1.05").convertedAmount)
        assertEquals("0.00", engine.convertWithRate(",", "1.05").convertedAmount)
        assertEquals("0.00", engine.convertWithRate("", "1.05").convertedAmount)
        val zeroRate = engine.convertWithRate("10", "0")
        assertFalse(zeroRate.ok)
        assertEquals("INVALID_RATE", zeroRate.errorCode)

        val negativeRate = engine.convertWithRate("10", "-1.5")
        assertFalse(negativeRate.ok)
        assertEquals("INVALID_RATE", negativeRate.errorCode)

        val extremeRate = engine.convertWithRate("10", "1e+999999")
        assertFalse(extremeRate.ok)
        assertEquals("INVALID_RATE", extremeRate.errorCode)

        val invalidAmount = engine.convertWithRate("12abc", "1.05")
        assertFalse(invalidAmount.ok)
        assertEquals("INVALID_AMOUNT", invalidAmount.errorCode)
        tempDir.deleteRecursively()
    }

    @Test
    fun disablesHttpRedirectsOnSharedOkHttpClient() {
        val client = OkHttpFrankfurterV2Fetcher.sharedHttpClient
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        assertEquals(20_000, client.callTimeoutMillis)
    }

    @Test
    fun exposesFiftyUniqueValidIsoCurrenciesWithLocalizedNames() {
        val all = SupportedCurrencies.all
        assertTrue("Expected at least 50 currencies, got ${all.size}", all.size >= 50)
        assertEquals(all.size, all.map { it.code }.toSet().size)
        for (currency in all) {
            assertTrue("Invalid ISO code ${currency.code}", JvmMirrorFxEngine.isValidCurrencyCode(currency.code))
            assertTrue(currency.displayName(AppLanguage.ES).isNotBlank())
            assertTrue(currency.displayName(AppLanguage.EN).isNotBlank())
            assertTrue(currency.displayName(AppLanguage.FR).isNotBlank())
            assertTrue(currency.displayName(AppLanguage.PT).isNotBlank())
        }

        val usd = SupportedCurrencies.findByCode("usd")
        assertEquals("Dólar estadounidense", usd.displayName(AppLanguage.ES))
        assertEquals("US Dollar", usd.displayName(AppLanguage.EN))
        assertEquals("Dollar américain", usd.displayName(AppLanguage.FR))
        assertEquals("Dólar americano", usd.displayName(AppLanguage.PT))

        val unknown = SupportedCurrencies.findByCode("zzz")
        assertEquals("ZZZ", unknown.code)
        assertEquals("ZZZ", unknown.displayName(AppLanguage.EN))
    }

    @Test
    fun parsesAppLanguageTagsSafelyWithSpanishFallback() {
        assertEquals(AppLanguage.EN, AppLanguage.fromTag("en-US"))
        assertEquals(AppLanguage.FR, AppLanguage.fromTag("FR"))
        assertEquals(AppLanguage.PT, AppLanguage.fromTag(" pt_BR "))
        assertEquals(AppLanguage.ES, AppLanguage.fromTag("es"))
        assertEquals(AppLanguage.ES, AppLanguage.fromTag(null))
        assertEquals(AppLanguage.ES, AppLanguage.fromTag("xx"))
    }

    @Test
    fun rejectsTrailingGarbageAfterFrankfurterJsonObject() {
        val payload = """{"date":"2026-12-15","base":"EUR","quote":"USD","rate":1.05} {"extra":true}"""
        val res = runCatching { OkHttpFrankfurterV2Fetcher.parseFrankfurterV2Json(payload) }
        assertTrue("Expected failure on trailing JSON token", res.isFailure)
    }

    @Test
    fun prunesCacheToMaxEntriesKeepingMostRecentAndKeepsTinyRatePrecision() {
        val tempDir = Files.createTempDirectory("fx_prune_test").toFile()
        val quotes = SupportedCurrencies.all.map { it.code }.filter { it != "EUR" }
        val fetcher = FrankfurterFetcher { base, quote ->
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = base,
                    quote = quote,
                    rate = BigDecimal("0.0000004"),
                )
            )
        }
        val engine = JvmMirrorFxEngine(tempDir, fetcher)
        val tiny = engine.getRateAndConvert("EUR", "USD", "10", forceRefresh = true, nowSecs = 1_000L)
        assertTrue(tiny is FxLoadResult.Success)
        assertEquals("0.0000004", engine.listCachedRates(nowSecs = 1_000L).first().rate)

        // Llenar más allá de MAX_CACHE_ENTRIES con timestamps crecientes usando un archivo pre-poblado
        val cacheEntriesJson = (0 until JvmMirrorFxEngine.MAX_CACHE_ENTRIES + 5).joinToString(",") { idx ->
            val b = "${'A' + (idx / 26)}${'A' + (idx % 26)}X"
            val q = "ZZZ"
            """"${b}_${q}":{"base":"$b","quote":"$q","rate":"1.05","date":"2026-12-15","fetched_at":${1000 + idx}}"""
        }
        File(tempDir, "fx_rates_cache.json").writeText("{$cacheEntriesJson}")
        val save = engine.getRateAndConvert("EUR", quotes.first(), "1", forceRefresh = true, nowSecs = 9_999L)
        assertTrue(save is FxLoadResult.Success)

        val entries = engine.listCachedRates(nowSecs = 9_999L)
        assertEquals(JvmMirrorFxEngine.MAX_CACHE_ENTRIES, entries.size)
        assertEquals("EUR_${quotes.first()}", entries.first().pairKey)
        tempDir.deleteRecursively()
    }

    @Test
    fun rejectsExcessivelyLongAmountAndOverflowMatchingRustDecimalRange() {
        val tempDir = Files.createTempDirectory("fx_overflow_test").toFile()
        val engine = JvmMirrorFxEngine(tempDir)
        assertNull(JvmMirrorFxEngine.parseDecimalAmount("9".repeat(JvmMirrorFxEngine.MAX_AMOUNT_INPUT_LENGTH + 1)))
        val overflow = engine.convertWithRate("999999999999999999", "1000000000000")
        assertFalse(overflow.ok)
        assertEquals("OVERFLOW", overflow.errorCode)
        assertNotNull(overflow.errorMessage)
        tempDir.deleteRecursively()
    }

    @Test
    fun filtersAllFiftyCurrenciesAccentInsensitivelyByCodeOrLocalizedName() {
        val all = SupportedCurrencies.all
        assertEquals(all.size, filterCurrencies(all, "", AppLanguage.ES).size)
        assertTrue(filterCurrencies(all, "vnd", AppLanguage.EN).any { it.code == "VND" })
        assertTrue(filterCurrencies(all, "dolar", AppLanguage.ES).any { it.code == "USD" })
        assertTrue(filterCurrencies(all, "égypt", AppLanguage.FR).any { it.code == "EGP" })
        assertTrue(filterCurrencies(all, "turca", AppLanguage.PT).any { it.code == "TRY" })
        assertTrue(filterCurrencies(all, "zzzzz", AppLanguage.ES).isEmpty())
    }

    @Test
    fun filtersCurrenciesConsistentlyUnderTurkishDefaultLocale() {
        val previous = Locale.getDefault()
        val tempDir = Files.createTempDirectory("fx_tr_locale_test").toFile()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val all = SupportedCurrencies.all
            assertTrue(filterCurrencies(all, "ILS", AppLanguage.EN).any { it.code == "ILS" })
            assertTrue(filterCurrencies(all, "inr", AppLanguage.EN).any { it.code == "INR" })
            assertTrue(filterCurrencies(all, "idr", AppLanguage.EN).any { it.code == "IDR" })
            assertTrue(filterCurrencies(all, "TRY", AppLanguage.ES).any { it.code == "TRY" })

            assertEquals("ILS", SupportedCurrencies.findByCode("ils").code)
            assertEquals("🇮🇱", SupportedCurrencies.findByCode("ils").flag)
            assertEquals(AppLanguage.ES, AppLanguage.fromTag("ES"))
            assertEquals(AppLanguage.ES, AppLanguage.fromTag("IN"))

            val fetcher = FrankfurterFetcher { base, quote ->
                Result.success(
                    RawRateResponse(
                        date = "2026-12-15",
                        base = base,
                        quote = quote,
                        rate = BigDecimal("22.5"),
                    )
                )
            }
            val engine = JvmMirrorFxEngine(tempDir, fetcher)
            val res = engine.getRateAndConvert("ils", "inr", "10", forceRefresh = true, nowSecs = 1_000L)
            assertTrue(res is FxLoadResult.Success)
            res as FxLoadResult.Success
            assertEquals("ILS", res.data.base)
            assertEquals("INR", res.data.quote)
        } finally {
            Locale.setDefault(previous)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun returnsOverflowErrorInGetRateAndConvertAndRejectsTrailingGarbageInCache() {
        val tempDir = Files.createTempDirectory("fx_overflow_and_trailing_test").toFile()
        val fetcher = FrankfurterFetcher { base, quote ->
            Result.success(
                RawRateResponse(
                    date = "2026-12-15",
                    base = base,
                    quote = quote,
                    rate = BigDecimal("1000000000000"),
                )
            )
        }
        val engine = JvmMirrorFxEngine(tempDir, fetcher)
        val overflow = engine.getRateAndConvert(
            base = "EUR",
            quote = "USD",
            amountInput = "999999999999999999",
            forceRefresh = true,
            nowSecs = 1_000L,
        )
        assertTrue(overflow is FxLoadResult.Error)
        assertEquals("OVERFLOW", (overflow as FxLoadResult.Error).code)

        File(tempDir, "fx_rates_cache.json").writeText(
            """{"EUR_USD":{"base":"EUR","quote":"USD","rate":"1.05","date":"2026-12-15","fetched_at":1000}} {"extra":1}"""
        )
        val reader = JvmMirrorFxEngine(tempDir)
        assertTrue(reader.listCachedRates(nowSecs = 1_100L).isEmpty())
        tempDir.deleteRecursively()
    }
}
