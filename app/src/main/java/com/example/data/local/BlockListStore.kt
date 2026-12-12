package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Kullanıcının gizlemek istediği yazarları ve başlıkları cihazda saklar.
 * Gizlenen yazarların entry'leri ve gizlenen başlıklar listelerde gösterilmez.
 */
class BlockListStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _blockedAuthors = MutableStateFlow(readSet(KEY_AUTHORS))
    val blockedAuthors: StateFlow<Set<String>> = _blockedAuthors.asStateFlow()

    private val _blockedTopics = MutableStateFlow(readSet(KEY_TOPICS))
    val blockedTopics: StateFlow<Set<String>> = _blockedTopics.asStateFlow()

    fun blockAuthor(author: String) = update(KEY_AUTHORS, _blockedAuthors, normalize(author), add = true)
    fun unblockAuthor(author: String) = update(KEY_AUTHORS, _blockedAuthors, normalize(author), add = false)
    fun blockTopic(title: String) = update(KEY_TOPICS, _blockedTopics, normalize(title), add = true)
    fun unblockTopic(title: String) = update(KEY_TOPICS, _blockedTopics, normalize(title), add = false)

    fun isAuthorBlocked(author: String): Boolean = normalize(author) in _blockedAuthors.value
    fun isTopicBlocked(title: String): Boolean = normalize(title) in _blockedTopics.value

    private fun update(key: String, state: MutableStateFlow<Set<String>>, value: String, add: Boolean) {
        if (value.isBlank()) return
        val next = if (add) state.value + value else state.value - value
        state.value = next
        prefs.edit().putStringSet(key, next).apply()
    }

    private fun readSet(key: String): Set<String> =
        prefs.getStringSet(key, emptySet())?.toSet().orEmpty()

    companion object {
        private const val PREFS_NAME = "eksin_block_list"
        private const val KEY_AUTHORS = "blocked_authors"
        private const val KEY_TOPICS = "blocked_topics"
        private val TURKISH = Locale.forLanguageTag("tr-TR")

        fun normalize(value: String): String =
            value.trim().removePrefix("@").lowercase(TURKISH).replace(Regex("\\s+"), " ")
    }
}
