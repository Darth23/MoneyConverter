package com.example

import com.example.data.CurrencyEngine
import com.example.data.FrankfurterFetcher
import com.example.data.JvmMirrorFxEngine
import com.example.data.OkHttpFrankfurterV2Fetcher
import com.example.data.RawRateResponse
import com.example.model.CacheStatus
import com.example.model.FxLoadResult
import com.example.model.SupportedCurrencies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.nio.file.Files

class FxEngineTest {

    @Test
    fun parsesCommaAndDotAmountsAccurately() {
        assertEquals(BigDecimal("1250.50"), JvmMirrorFxEngine.parseDecimalAmount("1250,50"))
        assertEquals(BigDecimal("1250.50"), JvmMirrorFxEngine.parseDecimalAmount("1250.50"))
        assertEquals(BigDecimal("1250.75"), JvmMirrorFxEngine.parseDecimalAmount("1.250,75"))
        assertEquals(BigDecimal("1250.75"), JvmMirrorFxEngine.parseDecimalAmount("1,250.75"))
        assertEquals(BigDecimal.ZERO, JvmMirrorFxEngine.parseDecimalAmount(""))
        assertNull(JvmMirrorFxEngine.parseDecimalAmount("-5"))
        assertNull(JvmMirrorFxEngine.parseDecimalAmount("12abc"))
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

        // 30 minutos después -> debe usar caché sin llamada de red
        val cached = engine.getRateAndConvert("EUR", "USD", "200", forceRefresh = false, nowSecs = 11_800L)
        cached as FxLoadResult.Success
        assertEquals(CacheStatus.CACHED, cached.data.status)
        assertEquals("210.00", cached.data.convertedAmount)
        assertEquals(1, networkCalls)

        // Inspección de caché para el modal: quedan 1800 s de 3600 s
        val entries = engine.listCachedRates(nowSecs = 11_800L)
        assertEquals(1, entries.size)
        assertEquals("EUR_USD", entries[0].pairKey)
        assertEquals(1800L, entries[0].ttlRemainingSeconds)
        assertFalse(entries[0].isExpired)

        // Después de 1 hora -> expirado en listado
        val expiredEntries = engine.listCachedRates(nowSecs = 13_600L)
        assertEquals(0L, expiredEntries[0].ttlRemainingSeconds)
        assertTrue(expiredEntries[0].isExpired)

        // Actualización manual -> ignora TTL
        val forced = engine.getRateAndConvert("EUR", "USD", "200", forceRefresh = true, nowSecs = 11_850L)
        forced as FxLoadResult.Success
        assertEquals(CacheStatus.UPDATED, forced.data.status)
        assertEquals(2, networkCalls)

        tempDir.deleteRecursively()
    }

    @Test
    fun fallsBackToStaleCacheWhenOffline() {
        val tempDir = Files.createTempDirectory("fx_offline_test").toFile()
        var isOnline = true
        val fetcher = FrankfurterFetcher { base, quote ->
            if (isOnline) {
                Result.success(
                    RawRateResponse(
                        date = "2026-12-15",
                        base = base,
                        quote = quote,
                        rate = BigDecimal("20.50"),
                    )
                )
            } else {
                Result.failure(RuntimeException("Sin conexión a Internet"))
            }
        }

        val engine: CurrencyEngine = JvmMirrorFxEngine(tempDir, fetcher)
        val initial = engine.getRateAndConvert("USD", "MXN", "10", forceRefresh = false, nowSecs = 1_000L)
        assertTrue(initial is FxLoadResult.Success)

        isOnline = false
        val stale = engine.getRateAndConvert("USD", "MXN", "10", forceRefresh = false, nowSecs = 20_000L)
        assertTrue(stale is FxLoadResult.Success)
        stale as FxLoadResult.Success
        assertEquals(CacheStatus.OFFLINE_STALE, stale.data.status)
        assertEquals("2026-12-15", stale.data.referenceDate)
        assertEquals("205.00", stale.data.convertedAmount)
        assertNotNull(stale.data.warning)

        tempDir.deleteRecursively()
    }
}
