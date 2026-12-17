package com.example.model

data class CurrencyInfo(
    val code: String,
    val nameEs: String,
    val symbol: String?,
    val flag: String,
)

object SupportedCurrencies {
    val all: List<CurrencyInfo> = listOf(
        CurrencyInfo("EUR", "Euro", "€", "🇪🇺"),
        CurrencyInfo("USD", "Dólar estadounidense", "$", "🇺🇸"),
        CurrencyInfo("MXN", "Peso mexicano", "$", "🇲🇽"),
        CurrencyInfo("GBP", "Libra esterlina", "£", "🇬🇧"),
        CurrencyInfo("JPY", "Yen japonés", "¥", "🇯🇵"),
        CurrencyInfo("CAD", "Dólar canadiense", null, "🇨🇦"),
        CurrencyInfo("CHF", "Franco suizo", null, "🇨🇭"),
        CurrencyInfo("AUD", "Dólar australiano", null, "🇦🇺"),
        CurrencyInfo("BRL", "Real brasileño", "R$", "🇧🇷"),
        CurrencyInfo("CNY", "Yuan chino", "¥", "🇨🇳"),
        CurrencyInfo("SEK", "Corona sueca", null, "🇸🇪"),
        CurrencyInfo("NOK", "Corona noruega", null, "🇳🇴"),
        CurrencyInfo("DKK", "Corona danesa", null, "🇩🇰"),
        CurrencyInfo("PLN", "Złoty polaco", "zł", "🇵🇱"),
        CurrencyInfo("CZK", "Corona checa", null, "🇨🇿"),
        CurrencyInfo("HUF", "Forinto húngaro", null, "🇭🇺"),
        CurrencyInfo("RON", "Leu rumano", null, "🇷🇴"),
        CurrencyInfo("TRY", "Lira turca", "₺", "🇹🇷"),
        CurrencyInfo("INR", "Rupia india", "₹", "🇮🇳"),
        CurrencyInfo("KRW", "Won surcoreano", "₩", "🇰🇷"),
        CurrencyInfo("SGD", "Dólar de Singapur", null, "🇸🇬"),
        CurrencyInfo("HKD", "Dólar de Hong Kong", null, "🇭🇰"),
        CurrencyInfo("NZD", "Dólar neozelandés", null, "🇳🇿"),
        CurrencyInfo("ZAR", "Rand sudafricano", null, "🇿🇦"),
        CurrencyInfo("ILS", "Nuevo séquel israelí", "₪", "🇮🇱"),
        CurrencyInfo("PHP", "Peso filipino", "₱", "🇵🇭"),
        CurrencyInfo("THB", "Baht tailandés", "฿", "🇹🇭"),
        CurrencyInfo("MYR", "Ringgit malasio", null, "🇲🇾"),
        CurrencyInfo("IDR", "Rupia indonesia", null, "🇮🇩"),
        CurrencyInfo("ISK", "Corona islandesa", null, "🇮🇸"),
    )

    fun findByCode(code: String): CurrencyInfo =
        all.firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?: CurrencyInfo(code.uppercase(), code.uppercase(), null, "🏳️")
}
