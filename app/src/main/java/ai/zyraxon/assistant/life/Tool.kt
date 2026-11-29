// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.life

import ai.zyraxon.assistant.auto.AutoTools
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What the six life tools share: the reply shape the agent expects, and one small file per store. */
internal object Tool {
    fun ok(data: Any?, summary: String): JSONObject = JSONObject().put("ok", true).put("summary", summary).put("data", data)
    fun err(error: String, summary: String): JSONObject = JSONObject().put("ok", false).put("error", error).put("summary", summary)
    fun arr(items: List<JSONObject>): JSONArray = JSONArray().also { a -> items.forEach { a.put(it) } }

    fun file(c: android.content.Context, name: String): File = File(AutoTools.dir(c), name)
    fun read(c: android.content.Context, name: String): String = runCatching { file(c, name).takeIf { it.isFile }?.readText().orEmpty() }.getOrDefault("")
    fun write(c: android.content.Context, name: String, text: String) { runCatching { file(c, name).writeText(text) } }

    /** Epoch ms from "2026-12-05", "2026-12-05 17:30" or raw milliseconds; 0 when empty or not understood. */
    fun moment(s: String): Long = ai.zyraxon.assistant.radar.Radar.parseDue(s)?.ms ?: 0L
}
