package com.example.model

import java.util.Locale

data class CurrencyInfo(
    val code: String,
    val nameEs: String,
    val nameEn: String,
    val nameFr: String,
    val namePt: String,
    val symbol: String?,
    val flag: String,
) {
    fun displayName(language: AppLanguage): String = when (language) {
        AppLanguage.ES -> nameEs
        AppLanguage.EN -> nameEn
        AppLanguage.FR -> nameFr
        AppLanguage.PT -> namePt
    }
}

object SupportedCurrencies {
    val all: List<CurrencyInfo> = listOf(
        // Principales / globales
        CurrencyInfo("EUR", "Euro", "Euro", "Euro", "Euro", "€", "🇪🇺"),
        CurrencyInfo("USD", "Dólar estadounidense", "US Dollar", "Dollar américain", "Dólar americano", "$", "🇺🇸"),
        CurrencyInfo("MXN", "Peso mexicano", "Mexican Peso", "Peso mexicain", "Peso mexicano", "$", "🇲🇽"),
        CurrencyInfo("GBP", "Libra esterlina", "British Pound", "Livre sterling", "Libra esterlina", "£", "🇬🇧"),
        CurrencyInfo("JPY", "Yen japonés", "Japanese Yen", "Yen japonais", "Iene japonês", "¥", "🇯🇵"),
        CurrencyInfo("CAD", "Dólar canadiense", "Canadian Dollar", "Dollar canadien", "Dólar canadense", null, "🇨🇦"),
        CurrencyInfo("CHF", "Franco suizo", "Swiss Franc", "Franc suisse", "Franco suíço", null, "🇨🇭"),
        CurrencyInfo("AUD", "Dólar australiano", "Australian Dollar", "Dollar australien", "Dólar australiano", null, "🇦🇺"),
        CurrencyInfo("BRL", "Real brasileño", "Brazilian Real", "Réal brésilien", "Real brasileiro", "R$", "🇧🇷"),
        CurrencyInfo("CNY", "Yuan chino", "Chinese Yuan", "Yuan chinois", "Yuan chinês", "¥", "🇨🇳"),

        // América Latina
        CurrencyInfo("ARS", "Peso argentino", "Argentine Peso", "Peso argentin", "Peso argentino", null, "🇦🇷"),
        CurrencyInfo("CLP", "Peso chileno", "Chilean Peso", "Peso chilien", "Peso chileno", null, "🇨🇱"),
        CurrencyInfo("COP", "Peso colombiano", "Colombian Peso", "Peso colombien", "Peso colombiano", null, "🇨🇴"),
        CurrencyInfo("PEN", "Sol peruano", "Peruvian Sol", "Sol péruvien", "Sol peruano", null, "🇵🇪"),
        CurrencyInfo("UYU", "Peso uruguayo", "Uruguayan Peso", "Peso uruguayen", "Peso uruguaio", null, "🇺🇾"),
        CurrencyInfo("CRC", "Colón costarricense", "Costa Rican Colón", "Colón costaricien", "Colón costarriquenho", "₡", "🇨🇷"),
        CurrencyInfo("DOP", "Peso dominicano", "Dominican Peso", "Peso dominicain", "Peso dominicano", null, "🇩🇴"),
        CurrencyInfo("GTQ", "Quetzal guatemalteco", "Guatemalan Quetzal", "Quetzal guatémaltèque", "Quetzal guatemalteco", null, "🇬🇹"),

        // Europa
        CurrencyInfo("SEK", "Corona sueca", "Swedish Krona", "Couronne suédoise", "Coroa sueca", null, "🇸🇪"),
        CurrencyInfo("NOK", "Corona noruega", "Norwegian Krone", "Couronne norvégienne", "Coroa norueguesa", null, "🇳🇴"),
        CurrencyInfo("DKK", "Corona danesa", "Danish Krone", "Couronne danoise", "Coroa dinamarquesa", null, "🇩🇰"),
        CurrencyInfo("PLN", "Złoty polaco", "Polish Złoty", "Złoty polonais", "Złoty polonês", "zł", "🇵🇱"),
        CurrencyInfo("CZK", "Corona checa", "Czech Koruna", "Couronne tchèque", "Coroa tcheca", null, "🇨🇿"),
        CurrencyInfo("HUF", "Forinto húngaro", "Hungarian Forint", "Forint hongrois", "Forint húngaro", null, "🇭🇺"),
        CurrencyInfo("RON", "Leu rumano", "Romanian Leu", "Leu roumain", "Leu romeno", null, "🇷🇴"),
        CurrencyInfo("BGN", "Lev búlgaro", "Bulgarian Lev", "Lev bulgare", "Lev búlgaro", null, "🇧🇬"),
        CurrencyInfo("RSD", "Dinar serbio", "Serbian Dinar", "Dinar serbe", "Dinar sérvio", null, "🇷🇸"),
        CurrencyInfo("UAH", "Grivna ucraniana", "Ukrainian Hryvnia", "Hryvnia ukrainienne", "Hryvnia ucraniana", "₴", "🇺🇦"),
        CurrencyInfo("GEL", "Lari georgiano", "Georgian Lari", "Lari géorgien", "Lari georgiano", "₾", "🇬🇪"),
        CurrencyInfo("ISK", "Corona islandesa", "Icelandic Króna", "Couronne islandaise", "Coroa islandesa", null, "🇮🇸"),
        CurrencyInfo("TRY", "Lira turca", "Turkish Lira", "Livre turque", "Lira turca", "₺", "🇹🇷"),

        // Medio Oriente y África
        CurrencyInfo("AED", "Dírham de EAU", "UAE Dirham", "Dirham des Émirats", "Dirham dos EAU", null, "🇦🇪"),
        CurrencyInfo("SAR", "Riyal saudí", "Saudi Riyal", "Riyal saoudien", "Riyal saudita", null, "🇸🇦"),
        CurrencyInfo("QAR", "Riyal catarí", "Qatari Riyal", "Riyal qatarien", "Riyal catariano", null, "🇶🇦"),
        CurrencyInfo("ILS", "Nuevo séquel israelí", "Israeli New Shekel", "Nouveau shekel israélien", "Novo shekel israelense", "₪", "🇮🇱"),
        CurrencyInfo("EGP", "Libra egipcia", "Egyptian Pound", "Livre égyptienne", "Libra egípcia", null, "🇪🇬"),
        CurrencyInfo("MAD", "Dírham marroquí", "Moroccan Dirham", "Dirham marocain", "Dirham marroquino", null, "🇲🇦"),
        CurrencyInfo("ZAR", "Rand sudafricano", "South African Rand", "Rand sud-africain", "Rand sul-africano", null, "🇿🇦"),
        CurrencyInfo("NGN", "Naira nigeriana", "Nigerian Naira", "Naira nigérian", "Naira nigeriana", "₦", "🇳🇬"),

        // Asia-Pacífico
        CurrencyInfo("INR", "Rupia india", "Indian Rupee", "Roupie indienne", "Rupia indiana", "₹", "🇮🇳"),
        CurrencyInfo("KRW", "Won surcoreano", "South Korean Won", "Won sud-coréen", "Won sul-coreano", "₩", "🇰🇷"),
        CurrencyInfo("SGD", "Dólar de Singapur", "Singapore Dollar", "Dollar de Singapour", "Dólar de Singapura", null, "🇸🇬"),
        CurrencyInfo("HKD", "Dólar de Hong Kong", "Hong Kong Dollar", "Dollar de Hong Kong", "Dólar de Hong Kong", null, "🇭🇰"),
        CurrencyInfo("TWD", "Dólar taiwanés", "New Taiwan Dollar", "Nouveau dollar de Taïwan", "Novo dólar de Taiwan", null, "🇹🇼"),
        CurrencyInfo("NZD", "Dólar neozelandés", "New Zealand Dollar", "Dollar néo-zélandais", "Dólar neozelandês", null, "🇳🇿"),
        CurrencyInfo("PHP", "Peso filipino", "Philippine Peso", "Peso philippin", "Peso filipino", "₱", "🇵🇭"),
        CurrencyInfo("THB", "Baht tailandés", "Thai Baht", "Baht thaïlandais", "Baht tailandês", "฿", "🇹🇭"),
        CurrencyInfo("MYR", "Ringgit malasio", "Malaysian Ringgit", "Ringgit malaisien", "Ringgit malaio", null, "🇲🇾"),
        CurrencyInfo("IDR", "Rupia indonesia", "Indonesian Rupiah", "Roupie indonésienne", "Rupia indonésia", null, "🇮🇩"),
        CurrencyInfo("VND", "Dong vietnamita", "Vietnamese Dong", "Dong vietnamien", "Dong vietnamita", "₫", "🇻🇳"),
    )

    private val byCode: Map<String, CurrencyInfo> = all.associateBy { it.code }

    fun findByCode(code: String): CurrencyInfo {
        val upper = code.uppercase(Locale.ROOT)
        return byCode[upper] ?: CurrencyInfo(upper, upper, upper, upper, upper, null, "🏳️")
    }
}
