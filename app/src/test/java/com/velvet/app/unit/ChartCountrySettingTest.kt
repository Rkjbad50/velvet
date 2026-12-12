package com.velvet.app.unit

import com.velvet.app.data.charts.ChartCountries
import com.velvet.app.data.LibraryData
import com.velvet.app.data.LibraryStore
import com.velvet.app.data.LoadResult
import com.velvet.app.data.mergeLibraries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

class ChartCountrySettingTest {

    @JvmField
    @Rule
    val tmp = TemporaryFolder()

    @Test
    fun countryDefaultsToDeviceCountryAndFallsBackToIndia() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ROOT)
            assertEquals("IN", ChartCountries.defaultDeviceCountry())
            Locale.setDefault(Locale.Builder().setLanguage("en").setRegion("US").build())
            assertEquals("US", ChartCountries.defaultDeviceCountry())
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun supportedCountriesAreKeptInOneTenItemConstant() {
        assertEquals(
            listOf("IN", "US", "GB", "PK", "BD", "NP", "AE", "CA", "AU", "SG"),
            ChartCountries.OPTIONS.map { it.first },
        )
        assertEquals("US", ChartCountries.normalize("us", "IN"))
        assertEquals("US", ChartCountries.normalize(" us ", "IN"))
        assertEquals("IN", ChartCountries.normalize("not-a-country", "IN"))
    }

    @Test
    fun countryRoundTripsThroughTheExistingLibraryStore() {
        val store = LibraryStore(tmp.root)
        store.save(LibraryData(country = "GB"))

        val loaded = store.load() as LoadResult.Loaded

        assertEquals("GB", loaded.data.country)
    }

    @Test
    fun backupMergeTakesTheIncomingChartRegion() {
        val current = LibraryData(country = "IN")
        val incoming = LibraryData(country = "CA")

        assertEquals("CA", mergeLibraries(current, incoming).country)
        assertTrue(ChartCountries.OPTIONS.any { it.first == "CA" })
    }
}
