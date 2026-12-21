package com.example.model

enum class CacheStatus {
    UPDATED,
    CACHED,
    OFFLINE_STALE,
}

enum class EngineRuntime {
    RUST_JNI,
    JVM_BIGDECIMAL_MIRROR,
}

data class FxConversionResult(
    val base: String,
    val quote: String,
    val rate: String,
    val rawRate: String = rate,
    val inverseRate: String,
    val normalizedAmount: String,
    val convertedAmount: String,
    val referenceDate: String,
    val fetchedAtSeconds: Long,
    val status: CacheStatus,
    val engineRuntime: EngineRuntime,
    val warning: String? = null,
)

data class CachedRateSummary(
    val pairKey: String,
    val base: String,
    val quote: String,
    val rate: String,
    val date: String,
    val fetchedAtSeconds: Long,
    val ttlRemainingSeconds: Long,
    val isExpired: Boolean,
)

sealed interface FxLoadResult {
    data class Success(val data: FxConversionResult) : FxLoadResult
    data class Error(val code: String, val message: String) : FxLoadResult
}

data class RecalculationResult(
    val ok: Boolean,
    val normalizedAmount: String,
    val convertedAmount: String,
    val errorMessage: String? = null,
    val errorCode: String? = null,
)
