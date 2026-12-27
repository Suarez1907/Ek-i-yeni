package com.example.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * Aynı anahtar için eşzamanlı istekleri tek bir işte birleştirir.
 *
 * İş, çağıranın değil [scope]'un içinde çalışır: bekleyenlerden biri (ör. arka plan ön yüklemesi)
 * iptal edilirse diğerleri sonucu almaya devam eder. İş ancak bekleyen kimse kalmayınca iptal edilir.
 */
internal class RequestCoalescer<T>(private val scope: CoroutineScope) {

    private class Flight<T>(val deferred: Deferred<T>) {
        var waiters = 0
    }

    private val lock = Any()
    private val flights = HashMap<String, Flight<T>>()

    /** [fresh] `true` ise süren bir işe katılmaz; yeni iş başlatır. */
    suspend fun run(key: String, fresh: Boolean = false, block: suspend () -> T): T {
        val flight = synchronized(lock) {
            val existing = flights[key]?.takeIf { !fresh && it.deferred.isActive }
            val chosen = existing ?: Flight(
                scope.async(start = CoroutineStart.LAZY) { block() }
            ).also { flights[key] = it }
            chosen.waiters++
            chosen
        }
        try {
            return flight.deferred.await()
        } finally {
            synchronized(lock) {
                flight.waiters--
                if (flight.waiters == 0) {
                    if (flights[key] === flight) flights.remove(key)
                    flight.deferred.cancel()
                }
            }
        }
    }
}
