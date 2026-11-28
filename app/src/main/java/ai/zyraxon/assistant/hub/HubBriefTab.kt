package ai.zyraxon.assistant.hub

import ai.zyraxon.assistant.brief.Brief
import ai.zyraxon.assistant.brief.BriefRuntime
import ai.zyraxon.assistant.i18n.t
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun HubBriefTab() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf(BriefRuntime.plan(c)) }
    var style by remember { mutableStateOf(plan.style) }
    var info by remember { mutableStateOf("") }
    fun apply(vararg kv: Pair<String, Any?>) { scope.launch { val r = HubApi.call(c, "brief_schedule", *kv); info = HubApi.text(r); plan = BriefRuntime.plan(c) } }

    HubCard {
        HubTitle(t("সকালের ব্রিফ"))
        HubBody(t("প্রতিদিন নির্দিষ্ট সময়ে ZYRAXON নিজে জেগে আপনার দিনটা কণ্ঠে শোনায়: কী কী আছে, কী বাকি, কী জানা দরকার। কী বলবে সেটা সে নিজেই ঠিক করে।"))
        HubGap(6)
        Row {
            HubButton(if (plan.enabled) t("চালু") else t("বন্ধ"), {
                if (plan.enabled) apply("action" to "off") else apply("action" to "on")
            })
            Spacer(Modifier.width(6.dp))
            HubButton(t("এখনই শোনাও"), { apply("action" to "run_now") }, primary = false)
        }
        HubGap(8)
        HubBody(t("সময়") + ": " + Brief.clock(plan) + " · " + Brief.daysText(plan.days), muted = false)
        HubGap(4)
        Row {
            HubButton("−15", { shift(plan, -15)?.let { apply("action" to "set", "time" to it) } }, primary = false)
            Spacer(Modifier.width(6.dp))
            HubButton("+15", { shift(plan, 15)?.let { apply("action" to "set", "time" to it) } }, primary = false)
            Spacer(Modifier.width(6.dp))
            HubButton("−1h", { shift(plan, -60)?.let { apply("action" to "set", "time" to it) } }, primary = false)
            Spacer(Modifier.width(6.dp))
            HubButton("+1h", { shift(plan, 60)?.let { apply("action" to "set", "time" to it) } }, primary = false)
        }
        HubGap(6)
        Row {
            HubButton(t("প্রতিদিন"), { apply("action" to "set", "days" to "all") }, primary = Brief.daysText(plan.days) == "daily")
            Spacer(Modifier.width(6.dp))
            HubButton(t("কর্মদিবস"), { apply("action" to "set", "days" to "weekdays") }, primary = Brief.daysText(plan.days) == "weekdays")
            Spacer(Modifier.width(6.dp))
            HubButton(if (plan.speak) t("কণ্ঠে") else t("নোটিফিকেশনে"), { apply("action" to "set", "speak" to !plan.speak) }, primary = false)
        }
        HubGap(6)
        HubField(style, { style = it }, t("কী বেশি জানাবে? (ঐচ্ছিক)"))
        HubGap(4)
        HubButton(t("সেভ"), { apply("action" to "set", "style" to style) }, primary = false)
        if (info.isNotBlank()) { HubGap(6); HubBody(info, muted = false) }
    }
}

private fun shift(p: ai.zyraxon.assistant.brief.BriefPlan, minutes: Int): String? {
    val total = ((p.hour * 60 + p.minute + minutes) % 1440 + 1440) % 1440
    return "%02d:%02d".format(total / 60, total % 60)
}
