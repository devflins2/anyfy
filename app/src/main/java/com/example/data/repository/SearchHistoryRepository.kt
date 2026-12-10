package com.example.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.example.data.local.dao.MusicDao
import com.example.data.local.entity.SearchHistoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

data class SearchHistoryItem(
    val id: Long = 0L,
    val query: String,
    val category: String = "All",
    val searchedAtMs: Long = 0L
)

interface SearchHistoryRepository {
    fun getRecentSearches(userId: String): List<String>
    fun getRecentSearchItems(userId: String): List<SearchHistoryItem> =
        getRecentSearches(userId).map { SearchHistoryItem(query = it) }
    fun addRecentSearch(userId: String, query: String)
    fun addRecentSearch(userId: String, query: String, category: String) {
        addRecentSearch(userId, query)
    }
    fun removeRecentSearch(userId: String, query: String)
    fun removeRecentSearchById(userId: String, id: Long, queryFallback: String = "") {
        if (queryFallback.isNotBlank()) removeRecentSearch(userId, queryFallback)
    }
    fun clearRecentSearches(userId: String)
}

class PersistentSearchHistoryRepository(
    private val context: Context? = null,
    private val dao: MusicDao? = null,
    private val maxHistoryItems: Int = 25
) : SearchHistoryRepository {

    // In-memory fallback cache used for tests or zero-IO memory access
    private val memoryStore = ConcurrentHashMap<String, MutableList<SearchHistoryItem>>()

    private fun normalizeUser(userId: String): String = userId.ifBlank { "guest" }

    private fun normalizeCategory(category: String): String {
        val clean = category.trim()
        return if (clean.isBlank()) "All" else clean
    }

    private fun getPrefs(userId: String): SharedPreferences? {
        val cleanUserId = normalizeUser(userId).replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return context?.getSharedPreferences("anyfy_search_history_$cleanUserId", Context.MODE_PRIVATE)
    }

    override fun getRecentSearches(userId: String): List<String> =
        getRecentSearchItems(userId).map { it.query }

    override fun getRecentSearchItems(userId: String): List<SearchHistoryItem> {
        val cleanUser = normalizeUser(userId)
        val activeDao = dao
        if (activeDao != null) {
            return runCatching {
                runBlocking(Dispatchers.IO) {
                    activeDao.getRecentSearchHistory(cleanUser, maxHistoryItems).map {
                        SearchHistoryItem(
                            id = it.id,
                            query = it.query,
                            category = it.category.ifBlank { "All" },
                            searchedAtMs = it.searchedAtMs
                        )
                    }
                }
            }.getOrElse { memoryStore[cleanUser]?.toList() ?: emptyList() }
        }

        val prefs = getPrefs(cleanUser)
        if (prefs != null && prefs.contains("history_items")) {
            val json = prefs.getString("history_items", null)
            if (!json.isNullOrBlank()) {
                try {
                    val arr = JSONArray(json)
                    val list = mutableListOf<SearchHistoryItem>()
                    for (i in 0 until arr.length()) {
                        val el = arr.get(i)
                        if (el is org.json.JSONObject) {
                            val q = el.optString("query").trim()
                            if (q.isNotBlank()) {
                                list.add(
                                    SearchHistoryItem(
                                        query = q,
                                        category = el.optString("category", "All").ifBlank { "All" },
                                        searchedAtMs = el.optLong("searchedAtMs", 0L)
                                    )
                                )
                            }
                        } else {
                            val q = el.toString().trim()
                            if (q.isNotBlank()) list.add(SearchHistoryItem(query = q))
                        }
                    }
                    memoryStore[cleanUser] = list
                    return list
                } catch (_: Exception) {}
            }
        }
        return memoryStore[cleanUser]?.toList() ?: emptyList()
    }

    override fun addRecentSearch(userId: String, query: String) {
        addRecentSearch(userId, query, "All")
    }

    override fun addRecentSearch(userId: String, query: String, category: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return
        val cleanUser = normalizeUser(userId)
        val cleanCategory = normalizeCategory(category)
        val nowMs = System.currentTimeMillis()

        val activeDao = dao
        if (activeDao != null) {
            runCatching {
                runBlocking(Dispatchers.IO) {
                    val latest = activeDao.getLatestSearchHistory(cleanUser)
                    if (latest != null &&
                        latest.query.equals(cleanQuery, ignoreCase = true) &&
                        latest.category.equals(cleanCategory, ignoreCase = true)
                    ) {
                        // Avoid duplicate consecutive searches
                        return@runBlocking
                    }
                    activeDao.deleteSearchHistoryByQuery(cleanUser, cleanQuery)
                    activeDao.insertSearchHistory(
                        SearchHistoryEntity(
                            userId = cleanUser,
                            query = cleanQuery,
                            category = cleanCategory,
                            searchedAtMs = nowMs
                        )
                    )
                    activeDao.trimSearchHistory(cleanUser, maxHistoryItems)
                }
            }
            return
        }

        val current = getRecentSearchItems(cleanUser).toMutableList()
        val latest = current.firstOrNull()
        if (latest != null &&
            latest.query.equals(cleanQuery, ignoreCase = true) &&
            latest.category.equals(cleanCategory, ignoreCase = true)
        ) {
            return
        }
        current.removeAll { it.query.equals(cleanQuery, ignoreCase = true) }
        current.add(0, SearchHistoryItem(query = cleanQuery, category = cleanCategory, searchedAtMs = nowMs))
        val trimmed = current.take(maxHistoryItems)
        memoryStore[cleanUser] = trimmed.toMutableList()
        persistToPrefs(cleanUser, trimmed)
    }

    override fun removeRecentSearch(userId: String, query: String) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return
        val cleanUser = normalizeUser(userId)

        val activeDao = dao
        if (activeDao != null) {
            runCatching {
                runBlocking(Dispatchers.IO) {
                    activeDao.deleteSearchHistoryByQuery(cleanUser, cleanQuery)
                }
            }
            return
        }

        val current = getRecentSearchItems(cleanUser).toMutableList()
        current.removeAll { it.query.equals(cleanQuery, ignoreCase = true) }
        memoryStore[cleanUser] = current
        persistToPrefs(cleanUser, current)
    }

    override fun removeRecentSearchById(userId: String, id: Long, queryFallback: String) {
        val cleanUser = normalizeUser(userId)
        val activeDao = dao
        if (activeDao != null && id > 0L) {
            runCatching {
                runBlocking(Dispatchers.IO) {
                    activeDao.deleteSearchHistoryById(id)
                }
            }
            return
        }
        if (queryFallback.isNotBlank()) {
            removeRecentSearch(cleanUser, queryFallback)
        }
    }

    override fun clearRecentSearches(userId: String) {
        val cleanUser = normalizeUser(userId)
        val activeDao = dao
        if (activeDao != null) {
            runCatching {
                runBlocking(Dispatchers.IO) {
                    activeDao.clearSearchHistory(cleanUser)
                }
            }
            return
        }

        memoryStore[cleanUser] = mutableListOf()
        val prefs = getPrefs(cleanUser)
        prefs?.edit()?.remove("history_items")?.apply()
    }

    private fun persistToPrefs(userId: String, items: List<SearchHistoryItem>) {
        val prefs = getPrefs(userId) ?: return
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                org.json.JSONObject().apply {
                    put("query", item.query)
                    put("category", item.category)
                    put("searchedAtMs", item.searchedAtMs)
                }
            )
        }
        prefs.edit().putString("history_items", arr.toString()).apply()
    }
}
