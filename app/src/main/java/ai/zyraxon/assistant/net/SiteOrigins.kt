// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * The two hosts the ZYRAXON site answers on.
 *
 * [PRIMARY] is the host every call is written against. [ALTERNATE] is the first
 * deployment: it is still served, so an install, bookmark or saved settings entry
 * that already points there keeps working, and a call that the primary cannot
 * answer is tried there before it is reported as a failure.
 *
 * Pure and dependency-free, so a unit test can assert the rewriting without a
 * phone.
 */
object SiteOrigins {
    const val PRIMARY = "https://zyraxonaix.lovable.app"
    const val ALTERNATE = "https://zyraxonaix.lovable.app"

    val ALL: List<String> = listOf(PRIMARY, ALTERNATE)

    /** The same URL on the other host, or null when it is not one of ours. */
    fun alternate(url: String): String? = when {
        url.startsWith(PRIMARY) -> ALTERNATE + url.removePrefix(PRIMARY)
        url.startsWith(ALTERNATE) -> PRIMARY + url.removePrefix(ALTERNATE)
        else -> null
    }

    /** Every host [url] should be tried against, in order. */
    fun candidates(url: String): List<String> = listOfNotNull(url, alternate(url))

    /**
     * Asks both hosts at once and keeps the first answer.
     *
     * Both deployments serve the same source, so either can answer any call. A
     * race costs the faster host's latency instead of the slower one's, and one
     * host being down stops being a wait. The losing request is cancelled the
     * moment the winner answers, so this is a race and not a broadcast; if both
     * fail, the last failure is the one reported.
     */
    suspend fun <T> firstOf(url: String, block: suspend (String) -> T): T = coroutineScope {
        val hosts = candidates(url)
        if (hosts.size == 1) return@coroutineScope block(hosts[0])
        val winner = CompletableDeferred<T>()
        val lock = Any()
        var pending = hosts.size
        val jobs = hosts.map { host ->
            launch(Dispatchers.IO) {
                try {
                    val value = block(host)
                    winner.complete(value)
                } catch (failure: Throwable) {
                    synchronized(lock) {
                        pending -= 1
                        if (pending == 0) winner.completeExceptionally(failure)
                    }
                }
            }
        }
        try {
            winner.await()
        } finally {
            jobs.forEach { it.cancel() }
        }
    }
}
