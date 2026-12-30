package com.velvet.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class EntryStoresTest {

    class ProbeVm : ViewModel() {
        var cleared = false
        override fun onCleared() {
            cleared = true
        }
    }

    @Test
    fun `ownerFor reuses store for same uid and isolates distinct uids`() {
        val stores = EntryStores()
        val a1 = stores.ownerFor(1L)
        val a2 = stores.ownerFor(1L)
        val b = stores.ownerFor(2L)
        assertSame(a1.viewModelStore, a2.viewModelStore)
        assertNotSame(a1.viewModelStore, b.viewModelStore)
    }

    @Test
    fun `retain clears only removed uids and returns them`() {
        val stores = EntryStores()
        val vm1 = ViewModelProvider(stores.ownerFor(1L))[ProbeVm::class.java]
        val vm2 = ViewModelProvider(stores.ownerFor(2L))[ProbeVm::class.java]
        val vm3 = ViewModelProvider(stores.ownerFor(3L))[ProbeVm::class.java]

        val removed = stores.retain(setOf(2L))
        assertEquals(listOf(1L, 3L), removed.sorted())
        assertEquals(true, vm1.cleared)
        assertEquals(false, vm2.cleared)
        assertEquals(true, vm3.cleared)
    }

    @Test
    fun `retain keeps alive uids across tab switches`() {
        val stores = EntryStores()
        val vmHome = ViewModelProvider(stores.ownerFor(10L))[ProbeVm::class.java]
        val vmSearch = ViewModelProvider(stores.ownerFor(20L))[ProbeVm::class.java]

        val removed = stores.retain(setOf(10L, 20L))
        assertEquals(emptyList<Long>(), removed)
        assertEquals(false, vmHome.cleared)
        assertEquals(false, vmSearch.cleared)
    }
}
