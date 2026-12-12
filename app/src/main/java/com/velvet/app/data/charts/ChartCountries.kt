package com.velvet.app.data.charts

import java.util.Locale

/** Countries offered for the regional Home chart, kept in one place. */
object ChartCountries {

    val OPTIONS: List<Pair<String, String>> = listOf(
        "IN" to "India",
        "US" to "United States",
        "GB" to "United Kingdom",
        "PK" to "Pakistan",
        "BD" to "Bangladesh",
        "NP" to "Nepal",
        "AE" to "United Arab Emirates",
        "CA" to "Canada",
        "AU" to "Australia",
        "SG" to "Singapore",
    )

    fun normalize(raw: String?, fallback: String = defaultDeviceCountry()): String {
        val code = raw?.trim()?.uppercase(Locale.ROOT).orEmpty()
        return if (code.length == 2 && code.all { it in 'A'..'Z' }) code else fallback
    }

    fun defaultDeviceCountry(): String {
        val country = Locale.getDefault().country.trim().uppercase(Locale.ROOT)
        return if (country.length == 2 && country.all { it in 'A'..'Z' }) country else "IN"
    }
}
