// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.evidence

import ai.zyraxon.assistant.core.MiniJson
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone

/** One thing that happened: a message, a call, a payment, a promise, a document. [hash] links it to the one before. */
data class Proof(
    val id: String, val whenMs: Long, val kind: String, val who: String, val text: String, val source: String,
    val tag: String, val createdMs: Long, val key: String, val hash: String
)

/**
 * The personal black box: a dated, ordered record of what was said, promised and paid, kept on the phone.
 *
 * Each entry's hash covers the entry and the hash before it, so an export can be checked: change, remove or
 * reorder one entry and every hash after it stops matching. That is what makes it useful as a record, and it
 * is checked with plain SHA-256, so anyone can repeat it.
 */
object Evidence {

    const val MAX = 5000
    const val MAX_TEXT = 600
    val KINDS = setOf("message", "call", "payment", "promise", "dispute", "document", "photo", "meeting", "note")

    fun sha256(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun kindOf(s: String): String = s.trim().lowercase().takeIf { it in KINDS } ?: "note"

    private fun hashOf(prev: String, p: Proof) = sha256(listOf(prev, p.id, p.whenMs, p.kind, p.who, p.text, p.source, p.tag, p.createdMs).joinToString("\u001f"))

    /** The identity of an event, so the same SMS seen twice (SMS and notification) is kept once. */
    fun keyOf(who: String, text: String, whenMs: Long): String = sha256(who.trim().lowercase() + "|" + text.trim().lowercase().replace(Regex("\\s+"), " ").take(300) + "|" + (whenMs / 60_000L))

    class Book(entries: List<Proof> = emptyList()) {
        private val list = ArrayList(entries)
        val entries: List<Proof> get() = list
        val size: Int get() = list.size
        val head: String get() = list.lastOrNull()?.hash ?: ""

        /** Adds an entry unless the same event is already kept. Returns it, or null when it was a duplicate. */
        fun add(kind: String, who: String, text: String, whenMs: Long, source: String, tag: String, nowMs: Long): Proof? {
            val t = text.trim().take(MAX_TEXT)
            if (t.isEmpty()) return null
            val key = keyOf(who, t, whenMs)
            if (list.any { it.key == key }) return null
            val id = "e" + sha256(key + nowMs).take(8)
            val base = Proof(id, whenMs, kindOf(kind), who.trim().take(80), t, source.trim().take(80), tag.trim().take(40), nowMs, key, "")
            val p = base.copy(hash = hashOf(head, base))
            list += p
            if (list.size > MAX) trim()
            return p
        }

        /** Drops the oldest entries and re-links the rest, so the chain is still valid. */
        private fun trim() {
            val keep = list.takeLast(MAX - 500)
            list.clear()
            var prev = ""
            for (e in keep) { val r = e.copy(hash = hashOf(prev, e.copy(hash = ""))); list += r; prev = r.hash }
        }

        fun verify(): Boolean {
            var prev = ""
            for (e in list) { if (e.hash != hashOf(prev, e.copy(hash = ""))) return false; prev = e.hash }
            return true
        }

        fun tags(): List<String> = list.map { it.tag }.filter { it.isNotBlank() }.distinct()

        fun find(query: String = "", tag: String = "", kind: String = "", sinceMs: Long = 0, untilMs: Long = Long.MAX_VALUE, limit: Int = 50): List<Proof> {
            val q = query.trim().lowercase()
            return list.asReversed().filter {
                (tag.isBlank() || it.tag.equals(tag, true)) && (kind.isBlank() || it.kind == kind) && it.whenMs in sinceMs..untilMs &&
                    (q.isEmpty() || it.text.lowercase().contains(q) || it.who.lowercase().contains(q))
            }.take(limit)
        }

        /** What was recorded on one local day: the answer to "what happened today?". */
        fun day(dayStartMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Proof> {
            val c = Calendar.getInstance(zone).also { it.timeInMillis = dayStartMs }
            c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
            val s = c.timeInMillis; c.add(Calendar.DAY_OF_MONTH, 1)
            return list.filter { it.whenMs >= s && it.whenMs < c.timeInMillis }.sortedBy { it.whenMs }
        }

        /** A readable report of a case, oldest first, ending with the chain head a reader can check. */
        fun report(tag: String, title: String, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): String {
            val rows = list.filter { tag.isBlank() || it.tag.equals(tag, true) }.sortedBy { it.whenMs }
            val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).also { it.timeZone = zone }
            return buildString {
                append(title.ifBlank { "Record" }).append(if (tag.isNotBlank()) " — $tag" else "").append('\n')
                append("Made ").append(f.format(java.util.Date(nowMs))).append(" (").append(zone.id).append("), ").append(rows.size).append(" entries\n")
                append("Chain head: ").append(head.ifEmpty { "-" }).append(if (verify()) " (verified)" else " (BROKEN)").append("\n\n")
                for (e in rows) {
                    append(f.format(java.util.Date(e.whenMs))).append("  [").append(e.kind).append("]")
                    if (e.who.isNotBlank()) append("  ").append(e.who)
                    if (e.source.isNotBlank()) append("  via ").append(e.source)
                    append('\n').append("    ").append(e.text.replace("\n", " ")).append('\n')
                    append("    ").append(e.id).append(' ').append(e.hash.take(16)).append("\n")
                }
            }
        }

        fun toJson(): String = MiniJson.stringify(
            mapOf("v" to 1, "entries" to list.map {
                mapOf("id" to it.id, "when" to it.whenMs, "kind" to it.kind, "who" to it.who, "text" to it.text, "source" to it.source, "tag" to it.tag, "at" to it.createdMs, "key" to it.key, "hash" to it.hash)
            })
        )

        companion object {
            fun fromJson(src: String): Book {
                if (src.isBlank()) return Book()
                return try {
                    Book(MiniJson.list(MiniJson.obj(MiniJson.parse(src))["entries"]).map { MiniJson.obj(it) }.map {
                        Proof(MiniJson.str(it["id"]), MiniJson.long(it["when"]), MiniJson.str(it["kind"]), MiniJson.str(it["who"]), MiniJson.str(it["text"]),
                            MiniJson.str(it["source"]), MiniJson.str(it["tag"]), MiniJson.long(it["at"]), MiniJson.str(it["key"]), MiniJson.str(it["hash"]))
                    })
                } catch (_: Exception) { Book() }
            }
        }
    }
}
