package com.personal.automator

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Category(val name: String, val keywords: List<String>, val enabled: Boolean)

class TagCategoryManager(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("categories", Context.MODE_PRIVATE)

    fun getAll(): List<Category> {
        val json = prefs.getString("json", null)
        if (json == null) {
            val sample = listOf(
                Category("Faction Assist", listOf("Stray Human", "Kid", "Bully", "Teacher"), true)
            )
            write(sample)
            return sample
        }
        val array = JSONArray(json)
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val words = item.getJSONArray("keywords")
            Category(
                item.getString("name"),
                (0 until words.length()).map { words.getString(it) },
                item.getBoolean("enabled")
            )
        }
    }

    fun find(name: String): Category? =
        getAll().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** Adds a category, or replaces the one called originalName (supports renaming). */
    fun save(category: Category, originalName: String?) {
        val list = getAll().toMutableList()
        val index = list.indexOfFirst {
            it.name.equals(originalName ?: category.name, ignoreCase = true)
        }
        if (index >= 0) list[index] = category else list.add(category)
        write(list)
    }

    fun setEnabled(name: String, enabled: Boolean) {
        write(getAll().map { if (it.name == name) it.copy(enabled = enabled) else it })
    }

    fun delete(name: String) {
        write(getAll().filter { it.name != name })
    }

    private fun write(list: List<Category>) {
        val array = JSONArray()
        for (category in list) {
            array.put(
                JSONObject()
                    .put("name", category.name)
                    .put("keywords", JSONArray(category.keywords))
                    .put("enabled", category.enabled)
            )
        }
        prefs.edit().putString("json", array.toString()).apply()
    }
}
