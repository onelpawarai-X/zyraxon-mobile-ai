package ai.zyraxon.assistant.hub

import ai.zyraxon.assistant.continuity.LifeRuntime
import ai.zyraxon.assistant.evidence.EvidenceRuntime
import ai.zyraxon.assistant.i18n.t
import ai.zyraxon.assistant.shield.ShieldRuntime
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/** The six "for your life" systems in one tab: each has a switch, one line of status, and the few buttons that matter. */
@Composable
fun HubLifeTab() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    var info by remember { mutableStateOf("") }
    fun call(tool: String, vararg kv: Pair<String, Any?>) { scope.launch { val r = HubApi.call(c, tool, *kv); info = HubApi.text(r); tick++ } }
    val reread = tick

    // ---- Scam shield
    val shield = ShieldRuntime.settings(c)
    HubCard {
        HubTitle(t("স্ক্যাম ঢাল"))
        HubBody(t("আসা প্রতিটি SMS ও নোটিফিকেশন নিজে পড়ে প্রতারণার লক্ষণ ধরে এবং সঙ্গে সঙ্গে সতর্ক করে।"))
        HubGap(6)
        Row {
            HubButton(if (shield.enabled) t("চালু") else t("বন্ধ"), { call("shield_settings", "enabled" to !shield.enabled) })
            Spacer(Modifier.width(6.dp))
            HubButton(if (shield.warnFrom == ai.zyraxon.assistant.shield.Risk.CAUTION) t("সন্দেহেও সতর্ক") else t("শুধু বিপদে সতর্ক"),
                { call("shield_settings", "warn_from" to (if (shield.warnFrom == ai.zyraxon.assistant.shield.Risk.CAUTION) "danger" else "caution")) }, primary = false)
        }
    }

    // ---- Continuity
    val life = LifeRuntime.plan(c)
    var phone by remember { mutableStateOf("") }
    var who by remember { mutableStateOf("") }
    HubGap(6)
    HubCard {
        HubTitle(t("জরুরি মোড"))
        HubBody(t("অনেকক্ষণ ফোনে আপনার কোনো সাড়া না পেলে আগে আপনাকে জিজ্ঞেস করে \"ঠিক আছেন তো?\"; উত্তর না এলে আপনার বিশ্বস্ত মানুষদের জানায়।"))
        HubGap(4)
        HubBody(t("বিশ্বস্ত মানুষ") + ": " + (if (life.contacts.isEmpty()) "—" else life.contacts.joinToString(", ") { it.name.ifBlank { it.phone } }), muted = false)
        HubGap(4)
        HubField(who, { who = it }, t("নাম"))
        HubGap(4)
        HubField(phone, { phone = it }, t("ফোন নম্বর"))
        HubGap(4)
        Row {
            HubButton(t("যোগ করুন"), { call("life_set", "add_name" to who, "add_phone" to phone); phone = ""; who = "" }, primary = false)
            Spacer(Modifier.width(6.dp))
            HubButton(if (life.enabled) t("চালু") else t("বন্ধ"), { call("life_set", "enabled" to !life.enabled) })
            Spacer(Modifier.width(6.dp))
            HubButton(t("আমি ঠিক আছি"), { call("life_checkin") }, primary = false)
        }
        HubGap(4)
        HubBody(t("SMS অনুমতি") + ": " + (if (c.checkSelfPermission(android.Manifest.permission.SEND_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED) t("আছে") else t("নেই")), muted = false)
        if (c.checkSelfPermission(android.Manifest.permission.SEND_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            HubGap(4)
            HubButton(t("অনুমতি দিন"), { runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, primary = false)
        }
        HubGap(4)
        HubBody(t("জীবন-মানচিত্র") + ": " + LifeRuntime.notes(c).size + " " + t("টি নোট (এআইকে বলুন কী কোথায় আছে)"))
    }

    // ---- Evidence
    val book = EvidenceRuntime.book(c)
    HubGap(6)
    HubCard {
        HubTitle(t("প্রমাণ-রক্ষক"))
        HubBody(t("কে কী বলল, কী কথা দিল, কত টাকা গেল — তারিখসহ ফোনেই জমা থাকে। প্রতিটি এন্ট্রি আগেরটির সঙ্গে হ্যাশে বাঁধা, তাই বদলালে ধরা পড়ে।"))
        HubGap(4)
        HubBody(book.size.toString() + " " + t("টি এন্ট্রি") + " · " + (if (book.verify()) t("অক্ষত") else t("বদলানো হয়েছে")), muted = false)
        HubGap(4)
        HubButton(t("রিপোর্ট বানিয়ে শেয়ার"), {
            scope.launch {
                val r = HubApi.call(c, "evidence_export")
                val path = HubApi.obj(r).optString("path")
                if (path.isNotBlank()) HubApi.shareFile(c, File(path), "text/plain")
                info = HubApi.text(r)
            }
        }, primary = false)
    }

    // ---- The other three live mostly in chat; the tab shows how to use them and their state.
    HubGap(6)
    HubCard {
        HubTitle(t("মনোযোগ, স্বাস্থ্য, দর কষাকষি"))
        HubBody(t("এআইকে বললেই হয়: \"রিলস দিনে ৩০ মিনিটের বেশি দেখতে দিও না\", \"আমার মাথাব্যথা আজ ৬/১০\", \"ওষুধ সকাল-রাত ৮টায়\", \"ইন্টারনেট বিল কমাও\"। এআই নিজে টুল চালিয়ে করে দেবে।"))
        HubGap(6)
        Row {
            HubButton(t("আজকের ফোন ব্যবহার"), { call("attention_status") }, primary = false)
            Spacer(Modifier.width(6.dp))
            HubButton(t("স্বাস্থ্য সারাংশ"), { call("health_summary") }, primary = false)
            Spacer(Modifier.width(6.dp))
            HubButton(t("দর কষাকষি"), { call("deal_list") }, primary = false)
        }
    }
    if (info.isNotBlank()) { HubGap(6); HubCard { HubBody(info, muted = false) } }
}
