// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.net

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
    const val PRIMARY = "https://zyraxonai.lovable.app"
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
}
