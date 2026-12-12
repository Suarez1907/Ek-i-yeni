package com.example.util

import java.util.concurrent.ConcurrentHashMap

/**
 * Bellek baskısında temizlenecek önbellekleri tutar.
 * Henüz oluşturulmamış nesneler kayıtlı olmadığından, temizlik hiçbir şeyi zorla başlatmaz.
 */
object MemoryTrimRegistry {
    private val cleaners = ConcurrentHashMap<String, () -> Unit>()

    fun register(key: String, cleaner: () -> Unit) {
        cleaners[key] = cleaner
    }

    fun unregister(key: String) {
        cleaners.remove(key)
    }

    fun trimAll() {
        cleaners.values.forEach { cleaner -> runCatching { cleaner() } }
    }
}
