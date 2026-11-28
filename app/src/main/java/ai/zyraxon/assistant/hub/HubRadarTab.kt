package ai.zyraxon.assistant.hub

import ai.zyraxon.assistant.i18n.t
import ai.zyraxon.assistant.radar.RadarRuntime
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun HubRadarTab() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableStateOf(0) }
    var data by remember { mutableStateOf(JSONObject()) }
    var enabled by remember { mutableStateOf(RadarRuntime.book(c).settings.enabled) }
    LaunchedEffect(version) { data = HubApi.obj(HubApi.call(c, "radar_list", "scope" to "brief")) }

    HubCard {
        HubTitle(t("আজকের রাডার"))
        HubBody(t("নোটিফিকেশন আর SMS থেকে বিল, মিটিং, ডেডলাইন, ডেলিভারি, ভ্রমণ আর কথা দেওয়া কাজ নিজে তুলে আনে (যেকোনো ভাষা, যেকোনো দেশ) এবং সময়মতো মনে করিয়ে দেয়।"))
        HubGap(6)
        Row {
            HubButton(if (enabled) t("চালু") else t("বন্ধ"), {
                scope.launch { enabled = !enabled; HubApi.call(c, "radar_settings", "enabled" to enabled); version++ }
            })
            Spacer(Modifier.width(6.dp))
            if (!RadarRuntime.notificationAccess(c)) HubButton(t("নোটিফিকেশন অ্যাক্সেস"), { HubApi.openListenerSettings(c) }, primary = false)
        }
    }
    val sections = listOf("overdue" to t("বাকি পড়েছে"), "today" to t("আজ"), "upcoming" to t("সামনে"), "undated" to t("তারিখ ছাড়া"))
    var any = false
    for ((k, label) in sections) {
        val arr = data.optJSONArray(k) ?: continue
        if (arr.length() == 0) continue
        any = true
        HubGap(4); HubTitle(label)
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            HubCard {
                HubTitle(it.optString("title"))
                val sub = listOf(it.optString("when"), it.optString("amount") + " " + it.optString("currency")).map { s -> s.trim() }.filter { s -> s.isNotEmpty() }.joinToString(" · ")
                if (sub.isNotBlank()) HubBody(sub, muted = false)
                HubGap(6)
                Row {
                    HubButton(t("হয়ে গেছে"), { scope.launch { HubApi.call(c, "radar_update", "action" to "done", "id" to it.optString("id")); version++ } })
                    Spacer(Modifier.width(6.dp))
                    HubButton(t("পরে"), { scope.launch { HubApi.call(c, "radar_update", "action" to "snooze", "id" to it.optString("id"), "minutes" to 60); version++ } }, primary = false)
                    Spacer(Modifier.width(6.dp))
                    HubButton(t("বাদ"), { scope.launch { HubApi.call(c, "radar_update", "action" to "dismiss", "id" to it.optString("id")); version++ } }, primary = false)
                }
            }
        }
    }
    if (!any) HubEmpty(t("এখন কিছু নেই"))
}
