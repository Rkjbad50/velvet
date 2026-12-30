package com.velvet.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * Holds one [ViewModelStore] per open detail-route entry uid so closing a page
 * (Artist, Album, Genre, Mood, Import) immediately clears its ViewModel memory
 * instead of leaking inside the Activity's store.
 */
class EntryStores : ViewModel() {
    private val stores = HashMap<Long, ViewModelStore>()

    fun ownerFor(uid: Long): ViewModelStoreOwner {
        val store = stores.getOrPut(uid) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    /** Clears every store whose uid is not in [alive] and returns the removed uids. */
    fun retain(alive: Set<Long>): List<Long> {
        val removed = stores.keys.filter { it !in alive }
        for (uid in removed) {
            stores.remove(uid)?.clear()
        }
        return removed
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}
