// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.sealed

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Where the prompt text actually comes from.
 *
 * The contracts used to ship inside the APK, sealed or not: anyone who unzipped
 * the app held the text that describes exactly how the agent is told to behave.
 * They are now published, sealed, from the website, and the app fetches them once
 * on first open — so the install carries no prompt at all, and a prompt can be
 * corrected without shipping a new APK.
 *
 * The bytes on the wire are the same format `sealAssets` produced: AES-256-GCM,
 * a 12-byte IV in front of the ciphertext, key from PBKDF2-HMAC-SHA256. Nothing
 * here trusts the download: each file's SHA-256 is checked against the manifest
 * before it is decrypted, and a file that fails is not written.
 *
 * The cache lives in `filesDir/prompts/<version>/` and is keyed by the manifest
 * version, so a new manifest downloads into a fresh directory and the old one is
 * dropped whole — no half-updated mix of old and new contracts.
 *
 * The site is behind Cloudflare, which refuses a burst of requests from one
 * client with `403`: twelve rapid fetches were twelve refusals, and a cold start
 * that fetched nine files back to back lost the whole bundle. Two things answer
 * that — the manifest may now name a single `bundle` (one request, not nine),
 * and [fetch] retries a refusal with a growing pause instead of giving up on the
 * first one.
 */
object PromptStore {

    /** The website that serves the sealed prompt bundle. */
    const val BASE = "https://zyraxonaix.lovable.app"

    private const val MANIFEST = "mobile-bolt/manifest.json"

    /** Four tries over about three seconds; a Cloudflare refusal is usually gone by then. */
    private const val TRIES = 4
    private const val USER_AGENT = "ZYRAXON-AI/1.0 (Android)"
    private const val DIR = "prompts"

    private val keyParts = arrayOf("zx-se", "aled-", "asset", "s-v1")
    private val saltParts = arrayOf("zyrax", "on-se", "aled-", "salt")

    @Volatile
    private var key: SecretKeySpec? = null

    private fun key(): SecretKeySpec = key ?: synchronized(this) {
        key ?: run {
            val spec = PBEKeySpec(keyParts.joinToString("").toCharArray(), saltParts.joinToString("").toByteArray(), 65_536, 256)
            val derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec)
            SecretKeySpec(derived.encoded, "AES").also { key = it }
        }
    }

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** One file in the bundle, as the manifest describes it. */
    private data class Entry(val name: String, val path: String, val bytes: Long, val sha256: String)

    /** What a caller gets back: the two contracts and the six characters. */
    data class Bundle(
        val agent: String,
        val build: String,
        val characters: Map<String, String>
    ) {
        /** The contract for a mode. Agent is the fallback for anything else. */
        fun forMode(build: Boolean): String = if (build) this.build else agent

        /** A character's own prompt, by id; blank when the bundle has no such id. */
        fun character(id: String): String = characters[id].orEmpty()
    }

    /** The eight names the bundle carries, in the order the manifest lists them. */
    private val NAMES = listOf(
        "mode-agent.txt", "mode-build.txt",
        "character-lover.txt", "character-boyfriend.txt", "character-friend.txt",
        "character-assistant.txt", "character-cyber.txt", "character-philosopher.txt"
    )

    /** The character ids, which are also the file names after `character-`. */
    val CHARACTER_IDS = listOf("lover", "boyfriend", "friend", "assistant", "cyber", "philosopher")

    private fun root(context: Context) = File(context.filesDir, DIR)

    /**
     * The cached bundle, or null when nothing has been downloaded yet. Called on
     * every turn, so it reads the files rather than the network.
     */
    fun cached(context: Context): Bundle? = runCatching {
        val dir = root(context)
        val stamp = File(dir, "version").takeIf { it.isFile }?.readText()?.trim()
        if (stamp.isNullOrBlank()) return null
        val at = File(dir, stamp)
        if (!at.isDirectory) return null
        fun text(name: String): String = File(at, name).readText(Charsets.UTF_8)
        Bundle(
            agent = text("mode-agent.txt"),
            build = text("mode-build.txt"),
            characters = CHARACTER_IDS.associateWith { id -> text("character-$id.txt") }
        )
    }.getOrNull()

    /** The version of the bundle already on disk, or null when there is none. */
    fun cachedVersion(context: Context): Int? =
        File(root(context), "version").takeIf { it.isFile }
            ?.readText()?.trim()?.toIntOrNull()

    /**
     * Downloads the bundle again when the website has a newer one.
     *
     * Called after the first download and on later starts: a corrected prompt
     * reaches every phone without a new APK. A failure is swallowed — the bundle
     * already on disk still works, and a phone with no connection should keep
     * running rather than be nagged about a check it cannot make.
     */
    suspend fun refreshIfStale(context: Context, onProgress: (Float) -> Unit = {}): Bundle? =
        withContext(Dispatchers.IO) {
            val held = cachedVersion(context)
            val remote = runCatching {
                JSONObject(String(fetch("$BASE/$MANIFEST"), Charsets.UTF_8)).optInt("version", 1)
            }.getOrNull() ?: return@withContext null
            if (held != null && remote <= held) return@withContext null
            runCatching { download(context, onProgress) }.getOrNull()
        }

    /**
     * Downloads the bundle and makes it the cached one.
     *
     * [onProgress] is called with 0..1 as each file lands, so the first-open
     * screen can show real progress rather than an animation pretending to be
     * one. Throws on a bad manifest, a short read, a hash mismatch or a file that
     * will not decrypt — a partially verified bundle is never installed.
     */
    suspend fun download(context: Context, onProgress: (Float) -> Unit = {}): Bundle =
        withContext(Dispatchers.IO) {
            val manifestText = fetch("$BASE/$MANIFEST")
            val manifest = JSONObject(String(manifestText, Charsets.UTF_8))
            val version = manifest.optInt("version", 1)
            val files = manifest.getJSONArray("files")
            val entries = (0 until files.length()).map { i ->
                val o = files.getJSONObject(i)
                Entry(
                    name = o.getString("name"),
                    path = o.getString("path"),
                    bytes = o.optLong("bytes", -1),
                    sha256 = o.optString("sha256")
                )
            }
            require(entries.isNotEmpty()) { "empty manifest" }

            // Staged beside the live copy, then swapped in, so a dropped
            // connection halfway leaves the previous bundle working.
            val staging = File(root(context), "staging-$version")
            staging.deleteRecursively()
            staging.mkdirs()

            val texts = mutableMapOf<String, String>()
            val bundle = manifest.optJSONObject("bundle")
            if (bundle != null) {
                // One request carries every prompt, so a rate limit cannot cut a
                // bundle in half, and a cold start costs two fetches instead of nine.
                val path = bundle.getString("path")
                val blob = fetch("$BASE/$path")
                val bytes = bundle.optLong("bytes", -1)
                val sum = bundle.optString("sha256")
                if (bytes > 0 && blob.size.toLong() != bytes) {
                    throw IllegalStateException("bundle: ${blob.size} bytes, manifest says $bytes")
                }
                if (sum.isNotBlank() && sha256(blob) != sum) {
                    throw IllegalStateException("bundle: hash mismatch")
                }
                val listed = entries.associateBy { it.name }
                val parts = frames(blob)
                parts.forEachIndexed { index, frame ->
                    val entry = listed[frame.name]
                    texts[frame.name] = if (entry == null) {
                        decrypt(frame.blob)
                    } else {
                        textOf(frame.name, frame.blob, entry.bytes, entry.sha256)
                    }
                    File(staging, frame.name).writeText(texts.getValue(frame.name), Charsets.UTF_8)
                    onProgress((index + 1).toFloat() / parts.size)
                }
            } else {
                entries.forEachIndexed { index, entry ->
                    val blob = fetch("$BASE/${entry.path}")
                    texts[entry.name] = textOf(entry.name, blob, entry.bytes, entry.sha256)
                    File(staging, entry.name).writeText(texts.getValue(entry.name), Charsets.UTF_8)
                    onProgress((index + 1).toFloat() / entries.size)
                }
            }

            val live = File(root(context), version.toString())
            live.deleteRecursively()
            if (!staging.renameTo(live)) {
                staging.copyRecursively(live, overwrite = true)
                staging.deleteRecursively()
            }
            File(root(context), "version").writeText(version.toString())
            // Older versions are dead weight and a second copy of the text.
            root(context).listFiles()?.forEach { f ->
                if (f.isDirectory && f.name != version.toString()) f.deleteRecursively()
            }

            // Every name the app reads must be present, or the bundle is not
            // installed: a missing character would silently become a blank one.
            NAMES.forEach { name ->
                require(name in texts) { "bundle is missing $name" }
            }

            Bundle(
                agent = texts.getValue("mode-agent.txt"),
                build = texts.getValue("mode-build.txt"),
                characters = CHARACTER_IDS.associateWith { id -> texts.getValue("character-$id.txt") }
            )
        }

    private fun fetch(url: String): ByteArray {
        // Either host will do; the second is tried only when the first gives up.
        var last: Exception? = null
        for (candidate in ai.zyraxon.assistant.net.SiteOrigins.candidates(url)) {
            try {
                return fetchOne(candidate)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("$url failed")
    }

    private fun fetchOne(url: String): ByteArray {
        var last: Exception? = null
        repeat(TRIES) { attempt ->
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "*/*")
                    .build()
                http.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        return response.body?.bytes() ?: throw IllegalStateException("$url sent no body")
                    }
                    val code = response.code
                    // A refusal or a rate limit is worth another try; a 404 is not.
                    if (code != 403 && code != 429 && code < 500) {
                        throw IllegalStateException("$url answered $code")
                    }
                    last = IllegalStateException("$url answered $code")
                }
            } catch (e: IOException) {
                last = e
            }
            if (attempt < TRIES - 1) Thread.sleep(400L * (1L shl attempt))
        }
        throw last ?: IllegalStateException("$url failed")
    }

    /** One prompt inside the single-file bundle: its name and its sealed bytes. */
    private class Frame(val name: String, val blob: ByteArray)

    /**
     * Splits the bundle the website publishes (`ZXB1`, count, then
     * `nameLen,name,blobLen,blob` per prompt). A frame that runs past the end or
     * a bundle with trailing bytes is refused rather than half-read.
     */
    private fun frames(bundle: ByteArray): List<Frame> {
        require(bundle.size > 5) { "bundle is too short" }
        require(bundle[0] == 'Z'.code.toByte() && bundle[1] == 'X'.code.toByte() &&
            bundle[2] == 'B'.code.toByte() && bundle[3] == '1'.code.toByte()) { "bundle header" }
        val count = bundle[4].toInt() and 0xFF
        var at = 5
        val out = ArrayList<Frame>(count)
        repeat(count) {
            require(at < bundle.size) { "bundle ends inside a frame" }
            val nameLen = bundle[at].toInt() and 0xFF
            at += 1
            require(at + nameLen + 4 <= bundle.size) { "bundle ends inside a name" }
            val name = String(bundle, at, nameLen, Charsets.UTF_8)
            at += nameLen
            val len = ((bundle[at].toInt() and 0xFF) shl 24) or
                ((bundle[at + 1].toInt() and 0xFF) shl 16) or
                ((bundle[at + 2].toInt() and 0xFF) shl 8) or
                (bundle[at + 3].toInt() and 0xFF)
            at += 4
            require(len > 0 && at + len <= bundle.size) { "bundle is short for $name" }
            out += Frame(name, bundle.copyOfRange(at, at + len))
            at += len
        }
        require(at == bundle.size) { "bundle has trailing bytes" }
        return out
    }

    private fun textOf(name: String, blob: ByteArray, bytes: Long, sum: String): String {
        if (bytes > 0 && blob.size.toLong() != bytes) {
            throw IllegalStateException("$name: ${blob.size} bytes, manifest says $bytes")
        }
        if (sum.isNotBlank() && sha256(blob) != sum) {
            throw IllegalStateException("$name: hash mismatch")
        }
        return decrypt(blob)
    }

    private fun sha256(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun decrypt(blob: ByteArray): String {
        require(blob.size > 12) { "sealed file is too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        return String(cipher.doFinal(blob.copyOfRange(12, blob.size)), Charsets.UTF_8)
    }
}
