// Adapted in part from Aeri Mobile (https://github.com/grapedjuice/aeri-mobile)
// Copyright (c) grapedjuice — Licensed under GPL-3.0.
package com.velvet.app.ui.home

import android.content.Context
import org.json.JSONArray

/**
 * Lightweight SharedPreferences store for [HomeSetup] (hidden sections and custom order).
 */
internal object HomeSetupStore {
    private const val PREFS = "velvet_home_setup"
    private const val KEY_HIDDEN = "hidden"
    private const val KEY_ORDER = "order"

    fun load(context: Context): HomeSetup {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hidden = readHidden(prefs.getString(KEY_HIDDEN, null))
        val order = readOrder(prefs.getString(KEY_ORDER, null))
        return HomeSetup(hidden = hidden, order = order)
    }

    fun save(context: Context, setup: HomeSetup) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_HIDDEN, writeHidden(setup.hidden))
            .putString(KEY_ORDER, writeOrder(setup.order))
            .apply()
    }

    private fun readHidden(raw: String?): List<Pair<String, String>> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val pair = arr.optJSONArray(i) ?: continue
                    val name = pair.optString(0).takeIf { it.isNotBlank() } ?: continue
                    val title = pair.optString(1).ifBlank { name }
                    add(name to title)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeHidden(items: List<Pair<String, String>>): String {
        val arr = JSONArray()
        for ((name, title) in items) {
            arr.put(JSONArray().put(name).put(title))
        }
        return arr.toString()
    }

    private fun readOrder(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i)
                    if (item.isNotBlank()) add(item)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeOrder(items: List<String>): String {
        val arr = JSONArray()
        for (item in items) arr.put(item)
        return arr.toString()
    }
}
