// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.radar

import ai.zyraxon.assistant.core.MiniJson
import java.util.Calendar
import java.util.TimeZone

/** What a radar item is about. The kinds are about the person's life, not about any one country or provider. */
enum class ItemKind { BILL, MEETING, DEADLINE, DELIVERY, TRAVEL, PROMISE, EVENT, OTHER;
    companion object { fun of(s: String): ItemKind = entries.firstOrNull { it.name.equals(s.trim(), true) } ?: OTHER }
}

enum class ItemState { OPEN, DONE, SNOOZED, DISMISSED;
    companion object { fun of(s: String): ItemState = entries.firstOrNull { it.name.equals(s.trim(), true) } ?: OPEN }
}

/**
 * One thing that is coming up, owed or promised.
 *
 * [dueMs] is 0 when no time is known. [allDay] means only the day is known (a bill due on the 5th),
 * so it is not "late" until the day is over, and its reminder comes in the morning.
 */
data class Item(
    val id: String,
    val kind: ItemKind,
    val title: String,
    val detail: String = "",
    val dueMs: Long = 0,
    val allDay: Boolean = false,
    val amount: String = "",
    val currency: String = "",
    val source: String = "",
    val createdMs: Long = 0,
    val state: ItemState = ItemState.OPEN,
    val snoozeUntilMs: Long = 0,
    val notifiedMs: Long = 0,
    val key: String = "",
    /** "auto" when the phone found it, "agent" when the agent added it after reading the message itself. */
    val via: String = "auto"
)

/** A message that looked time-related but that the rules could not settle; the agent reads it and decides. */
data class Candidate(val id: String, val source: String, val text: String, val atMs: Long, val key: String)

/** How the radar behaves. Every field can be changed by the person or by the agent. */
data class RadarSettings(
    val enabled: Boolean = true,
    /** Minutes before a timed item that its reminder is shown. */
    val leadMinutes: Int = 30,
    /** Local hour at which a day-only item reminds on its day. */
    val morningHour: Int = 9,
    /** Whether a reminder is also spoken aloud. */
    val speakReminders: Boolean = false,
    /** Days a finished or dismissed item is kept. */
    val keepDays: Int = 14
)

object Radar {

    private const val INBOX_MAX = 60
    private const val INBOX_TTL_MS = 3L * 86_400_000L
    private const val ITEMS_MAX = 400
    private const val SNIPPET = 220

    // ------------------------------------------------------------------ the words that classify
    // Each list is a handful of everyday words per language. The agent reads every other language
    // from the inbox; these exist so the common cases are caught even with no network and no model.

    val BILL = listOf(
        "due", "overdue", "bill", "invoice", "payment due", "pay by", "amount due", "minimum payment", "installment", "instalment", "emi", "premium", "renewal", "rent", "statement", "balance due", "outstanding",
        "বিল", "বকেয়া", "পরিশোধ", "কিস্তি", "ভাড়া", "ইনভয়েস", "बिल", "भुगतान", "किस्त", "बकाया", "किराया",
        "factura", "vence", "vencimiento", "pago", "cuota", "alquiler", "facture", "échéance", "paiement", "loyer", "rechnung", "fällig", "zahlung", "miete", "mahnung", "beitrag",
        "fatura", "vencimento", "pagamento", "aluguel", "vade", "ödeme", "borç", "счет", "счёт", "оплатить", "оплата", "задолженность", "платеж", "платёж", "аренда",
        "账单", "帐单", "缴费", "还款", "付款", "房租", "請求", "支払", "引き落とし", "家賃", "請求書", "فاتورة", "مستحق", "سداد", "دفع", "إيجار",
        "tagihan", "jatuh tempo", "bayar", "cicilan", "sewa", "fattura", "scadenza", "pagamento", "affitto", "rekening", "betaling", "płatność", "faktura", "termin płatności"
    )
    val MEETING = listOf(
        "meeting", "appointment", "interview", "class", "lecture", "booking", "booked", "reservation", "reserved", "consultation", "zoom", "google meet", "teams", "webex", "webinar", "dentist", "doctor", "session", "call at",
        "মিটিং", "অ্যাপয়েন্টমেন্ট", "অ্যাপয়েন্টমেন্ট", "ক্লাস", "সাক্ষাৎ", "ইন্টারভিউ", "ডাক্তার", "বুকিং", "मीटिंग", "अपॉइंटमेंट", "कक्षा", "इंटरव्यू", "डॉक्टर", "बुकिंग",
        "reunión", "cita", "entrevista", "clase", "reserva", "médico", "réunion", "rendez-vous", "entretien", "cours", "réservation", "besprechung", "termin", "vorstellungsgespräch", "unterricht", "reservierung", "arzt",
        "reunião", "consulta", "aula", "agendamento", "toplantı", "randevu", "görüşme", "ders", "rezervasyon", "doktor", "встреча", "собрание", "собеседование", "приём", "приём", "урок", "бронь", "врач",
        "会议", "會議", "预约", "預約", "面试", "面試", "课程", "医生", "会議", "予約", "打合せ", "面接", "授業", "診察", "اجتماع", "موعد", "حجز", "مقابلة", "محاضرة", "طبيب",
        "rapat", "janji temu", "wawancara", "kuliah", "dokter", "riunione", "appuntamento", "colloquio", "lezione", "prenotazione", "vergadering", "afspraak", "spotkanie", "wizyta"
    )
    val DEADLINE = listOf(
        "deadline", "due date", "submit by", "expires", "expiry", "expiring", "last date", "valid until", "valid till", "renew by", "last day", "closes", "cut-off", "cutoff",
        "শেষ দিন", "শেষ তারিখ", "মেয়াদ", "জমা", "অন্তিম", "अंतिम तिथि", "समय सीमा", "जमा करें", "समाप्त",
        "fecha límite", "plazo", "caduca", "date limite", "expire", "frist", "abgabe", "läuft ab", "gültig bis", "prazo", "expira", "validade", "son tarih", "geçerlilik", "срок", "дедлайн", "истекает", "действует до",
        "截止", "到期", "有效期", "期限", "締切", "締め切り", "有効期限", "الموعد النهائي", "ينتهي", "صالح حتى", "batas waktu", "kedaluwarsa", "berlaku hingga", "scadenza", "termine", "valido fino", "uiterlijk", "termin"
    )
    val DELIVERY = listOf(
        "delivered", "out for delivery", "arriving", "shipped", "tracking", "parcel", "package", "courier", "pickup", "pick up", "dispatched", "delivery",
        "ডেলিভারি", "পার্সেল", "কুরিয়ার", "ডেলিভারি", "डिलीवरी", "पार्सल", "कूरियर", "entrega", "envío", "paquete", "pedido", "livraison", "colis", "commande", "lieferung", "paket", "sendung",
        "encomenda", "teslimat", "kargo", "доставка", "посылка", "курьер", "заказ", "快递", "配送", "包裹", "発送", "配達", "お届け", "توصيل", "شحنة", "طرد", "pengiriman", "paket", "kurir", "consegna", "pacco", "spedizione", "bezorging", "pakket", "dostawa", "przesyłka"
    )
    val TRAVEL = listOf(
        "flight", "boarding", "gate", "departure", "check-in", "check in", "train", "bus", "pnr", "e-ticket", "itinerary", "hotel", "ticket", "booking ref", "terminal",
        "ফ্লাইট", "টিকিট", "ট্রেন", "বোর্ডিং", "বাস", "হোটেল", "फ्लाइट", "टिकट", "ट्रेन", "होटल", "vuelo", "billete", "embarque", "vol", "billet", "embarquement", "flug", "bordkarte", "abflug", "voo", "passagem",
        "uçuş", "bilet", "otel", "рейс", "билет", "посадка", "вылет", "поезд", "航班", "机票", "登机", "火车", "搭乗", "航空券", "便", "رحلة", "تذكرة", "قطار", "penerbangan", "tiket", "kereta", "volo", "biglietto", "imbarco", "vlucht", "lot", "bilet"
    )
    val PROMISE = listOf(
        "remind me", "reminder", "don't forget", "do not forget", "see you", "call you", "call me", "will send", "will bring", "let's meet", "lets meet", "promise", "i'll", "i will",
        "মনে করিয়ে", "ভুলো না", "ভুলবে না", "দেখা হবে", "কল করব", "জানাব", "দিয়ে দেব", "याद दिलाना", "भूलना मत", "मिलते हैं", "फोन करूँगा", "फोन करूंगा",
        "recuérdame", "no olvides", "nos vemos", "te llamo", "rappelle-moi", "n'oublie pas", "à demain", "je t'appelle", "erinnere mich", "vergiss nicht", "bis morgen", "ich rufe", "lembre-me", "não esqueça", "até amanhã", "te ligo",
        "hatırlat", "unutma", "görüşürüz", "напомни", "не забудь", "увидимся", "позвоню", "提醒", "别忘了", "明天见", "我会", "忘れないで", "リマインド", "また明日", "ذكرني", "لا تنسى", "نراك", "ingatkan", "jangan lupa", "sampai besok", "ricordami", "non dimenticare", "ci vediamo", "herinner me", "tot morgen", "przypomnij", "do zobaczenia"
    )

    private val URL_MEETING = listOf("zoom.us", "meet.google.com", "teams.microsoft.com", "webex.com", "whereby.com", "calendly.com")

    // ------------------------------------------------------------------ reading one message

    /** What a message turned into. */
    sealed class Reading {
        /** A one-time code or similar: nothing is kept. */
        data object Secret : Reading()
        /** Nothing time-related in it. */
        data object None : Reading()
        /** Clear enough to keep as a reminder. */
        data class Found(val item: Item) : Reading()
        /** Might matter, but the rules cannot tell: left for the agent. */
        data class Maybe(val candidate: Candidate) : Reading()
    }

    private fun snippet(s: String): String = s.replace(Regex("\\s+"), " ").trim().let { if (it.length > SNIPPET) it.take(SNIPPET - 1) + "…" else it }

    private fun hash(s: String): String = Integer.toHexString(s.hashCode())

    private fun dayKey(ms: Long, zone: TimeZone): String {
        if (ms <= 0) return "0"
        val c = Calendar.getInstance(zone); c.timeInMillis = ms
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH) + 1}-${c.get(Calendar.DAY_OF_MONTH)}"
    }

    private fun kindScores(text: String): Map<ItemKind, Int> {
        val lower = RadarText.norm(text)
        val scores = LinkedHashMap<ItemKind, Int>()
        scores[ItemKind.BILL] = RadarText.cueCount(text, BILL)
        scores[ItemKind.MEETING] = RadarText.cueCount(text, MEETING) + (if (URL_MEETING.any { lower.contains(it) }) 2 else 0)
        scores[ItemKind.DEADLINE] = RadarText.cueCount(text, DEADLINE)
        scores[ItemKind.DELIVERY] = RadarText.cueCount(text, DELIVERY)
        scores[ItemKind.TRAVEL] = RadarText.cueCount(text, TRAVEL)
        scores[ItemKind.PROMISE] = RadarText.cueCount(text, PROMISE)
        return scores
    }

    /**
     * Reads one message (an SMS, a notification, a chat line).
     *
     * @param source who it came from — a sender, a contact or an app name.
     * @param text   what it said.
     */
    fun read(source: String, text: String, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Reading {
        val body = text.trim()
        if (body.length < 6) return Reading.None
        if (RadarText.isSecret(body)) return Reading.Secret

        val moment = RadarText.findMoment(body, nowMs, zone)
        val money = RadarText.findMoney(body)
        val scores = kindScores(body)
        val promo = RadarText.isPromo(body)
        val best = scores.entries.filter { it.value > 0 }.maxByOrNull { it.value }
        val src = source.trim()
        val srcNorm = RadarText.norm(src)

        // The kind: the strongest cue. A bill with an amount and a day is a bill even when the word "meeting" also appears once.
        var kind = best?.key ?: ItemKind.OTHER
        var strength = best?.value ?: 0
        if (kind == ItemKind.PROMISE && moment == null) { strength = 0 }   // a promise needs a time to be a reminder
        if (money.isNotEmpty() && scores.getValue(ItemKind.BILL) > 0 && kind != ItemKind.BILL && scores.getValue(ItemKind.BILL) >= strength - 1) { kind = ItemKind.BILL; strength = scores.getValue(ItemKind.BILL) }

        val titleBase = snippet(body)
        val title = when {
            src.isNotEmpty() && !titleBase.lowercase().startsWith(src.lowercase()) -> "$src: ${titleBase.take(90)}"
            else -> titleBase.take(110)
        }
        val amount = money.firstOrNull()
        val key = listOf(kind.name, srcNorm, dayKey(moment?.ms ?: 0, zone), amount?.amount.orEmpty(), hash(RadarText.norm(body).take(48))).joinToString("|")

        // Strong enough to keep without asking anyone.
        val confident = !promo && strength >= 1 && (
            (moment != null && strength >= 2) ||
            (moment != null && kind in setOf(ItemKind.DEADLINE, ItemKind.MEETING, ItemKind.TRAVEL, ItemKind.DELIVERY, ItemKind.BILL, ItemKind.PROMISE) && strength >= 1 && (money.isNotEmpty() || kind != ItemKind.PROMISE || strength >= 2)) ||
            (kind == ItemKind.BILL && amount != null && strength >= 2)
        )
        if (confident) {
            return Reading.Found(
                Item(
                    id = "r" + hash(key + nowMs), kind = kind, title = title, detail = snippet(body),
                    dueMs = moment?.ms ?: 0, allDay = moment?.allDay ?: false,
                    amount = amount?.amount.orEmpty(), currency = amount?.currency.orEmpty(),
                    source = src, createdMs = nowMs, key = key
                )
            )
        }
        val interesting = !promo && (strength >= 1 || moment != null && money.isNotEmpty() || moment != null && body.length > 24)
        if (interesting) return Reading.Maybe(Candidate("c" + hash(key + nowMs), src, snippet(body), nowMs, key))
        return Reading.None
    }

    // ------------------------------------------------------------------ the book

    /** The result of handing the book one message. */
    data class Ingested(val reading: Reading, val added: Boolean)

    /**
     * Everything the radar knows: the items, the inbox of messages waiting for the agent, and the settings.
     * It holds no Android types, so the same code is tested on a computer and runs on the phone.
     */
    class Book(
        items: List<Item> = emptyList(),
        inbox: List<Candidate> = emptyList(),
        var settings: RadarSettings = RadarSettings()
    ) {
        private val _items = ArrayList(items)
        private val _inbox = ArrayList(inbox)
        val items: List<Item> get() = _items.toList()
        val inbox: List<Candidate> get() = _inbox.toList()

        @Synchronized
        fun ingest(source: String, text: String, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Ingested {
            if (!settings.enabled) return Ingested(Reading.None, false)
            val r = read(source, text, nowMs, zone)
            when (r) {
                is Reading.Found -> return Ingested(r, put(r.item))
                is Reading.Maybe -> {
                    if (_inbox.none { it.key == r.candidate.key } && _items.none { it.key == r.candidate.key }) {
                        _inbox.add(r.candidate)
                        while (_inbox.size > INBOX_MAX) _inbox.removeAt(0)
                        return Ingested(r, true)
                    }
                    return Ingested(r, false)
                }
                else -> return Ingested(r, false)
            }
        }

        /**
         * Adds an item, or refreshes the one that is already there (same key, or the same title on the same day).
         * A refreshed item keeps its state: a bill the person marked done does not come back because the bank
         * sent the same reminder again.
         */
        @Synchronized
        fun put(item: Item): Boolean {
            val i = _items.indexOfFirst { it.key.isNotEmpty() && it.key == item.key }
            if (i >= 0) {
                val old = _items[i]
                _items[i] = old.copy(createdMs = item.createdMs, detail = item.detail.ifBlank { old.detail })
                return false
            }
            _items.add(item)
            while (_items.size > ITEMS_MAX) {
                val drop = _items.indexOfFirst { it.state == ItemState.DONE || it.state == ItemState.DISMISSED }.takeIf { it >= 0 } ?: 0
                _items.removeAt(drop)
            }
            return true
        }

        /** Adds an item the agent understood from a message, and clears the inbox entry it came from. */
        @Synchronized
        fun addByAgent(
            kind: ItemKind, title: String, detail: String, dueMs: Long, allDay: Boolean, amount: String, currency: String,
            source: String, nowMs: Long, fromCandidate: String = ""
        ): Item {
            val key = listOf("agent", kind.name, RadarText.norm(title).take(48), dueMs.toString()).joinToString("|")
            val item = Item(
                id = "r" + hash(key + nowMs), kind = kind, title = title.trim().take(140), detail = detail.trim().take(SNIPPET),
                dueMs = dueMs, allDay = allDay, amount = amount, currency = currency, source = source, createdMs = nowMs, key = key, via = "agent"
            )
            put(item)
            if (fromCandidate.isNotBlank()) _inbox.removeAll { it.id == fromCandidate }
            return _items.first { it.key == key }
        }

        @Synchronized
        fun find(idOrTitle: String): Item? {
            val q = idOrTitle.trim()
            if (q.isEmpty()) return null
            _items.firstOrNull { it.id == q }?.let { return it }
            val n = RadarText.norm(q)
            return _items.firstOrNull { RadarText.norm(it.title).contains(n) }
        }

        @Synchronized
        fun setState(id: String, state: ItemState, snoozeUntilMs: Long = 0): Item? {
            val i = _items.indexOfFirst { it.id == id }
            if (i < 0) return null
            _items[i] = _items[i].copy(state = state, snoozeUntilMs = if (state == ItemState.SNOOZED) snoozeUntilMs else 0, notifiedMs = if (state == ItemState.SNOOZED) 0 else _items[i].notifiedMs)
            return _items[i]
        }

        @Synchronized
        fun remove(id: String): Boolean = _items.removeAll { it.id == id }

        @Synchronized
        fun clearInbox(ids: Collection<String>? = null) { if (ids == null) _inbox.clear() else _inbox.removeAll { it.id in ids } }

        @Synchronized
        fun markNotified(id: String, nowMs: Long) {
            val i = _items.indexOfFirst { it.id == id }
            if (i >= 0) _items[i] = _items[i].copy(notifiedMs = nowMs)
        }

        /** Drops finished items after [RadarSettings.keepDays], stale open ones after 30 days, and old inbox entries. */
        @Synchronized
        fun prune(nowMs: Long) {
            val keep = settings.keepDays.coerceIn(1, 365) * 86_400_000L
            _items.removeAll { (it.state == ItemState.DONE || it.state == ItemState.DISMISSED) && nowMs - maxOf(it.createdMs, it.dueMs) > keep }
            _items.removeAll { it.state == ItemState.OPEN && it.dueMs > 0 && nowMs - it.dueMs > 30L * 86_400_000L }
            _inbox.removeAll { nowMs - it.atMs > INBOX_TTL_MS }
        }

        // ------------------------------------------------------------ views

        private fun active(it: Item, nowMs: Long): Boolean = when (it.state) {
            ItemState.OPEN -> true
            ItemState.SNOOZED -> it.snoozeUntilMs <= nowMs
            else -> false
        }

        private fun endOfDue(it: Item, zone: TimeZone): Long =
            if (it.allDay) Calendar.getInstance(zone).also { c -> c.timeInMillis = it.dueMs; c.add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis else it.dueMs

        private fun startOfDay(ms: Long, zone: TimeZone): Long = Calendar.getInstance(zone).also {
            it.timeInMillis = ms; it.set(Calendar.HOUR_OF_DAY, 0); it.set(Calendar.MINUTE, 0); it.set(Calendar.SECOND, 0); it.set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        /** Open items whose time is already past (a day-only item is overdue only after its day ends), most overdue first. */
        @Synchronized
        fun overdue(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Item> =
            _items.filter { active(it, nowMs) && it.dueMs > 0 && endOfDue(it, zone) <= nowMs }.sortedBy { it.dueMs }

        /** Items for today: timed ones still ahead and day-only ones on today's date, in time order. */
        @Synchronized
        fun today(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Item> {
            val s = startOfDay(nowMs, zone); val e = s + 86_400_000L + 3_600_000L
            return _items.filter { active(it, nowMs) && it.dueMs >= s && it.dueMs < e && startOfDay(it.dueMs, zone) == s && endOfDue(it, zone) > nowMs }.sortedBy { it.dueMs }
        }

        /** Open items due after today, within [days], in time order. */
        @Synchronized
        fun upcoming(nowMs: Long, days: Int = 7, zone: TimeZone = TimeZone.getDefault()): List<Item> {
            val tomorrow = startOfDay(nowMs, zone) + 86_400_000L + 3_600_000L
            val tomorrowStart = startOfDay(tomorrow, zone)
            val until = tomorrowStart + days.coerceIn(1, 365) * 86_400_000L
            return _items.filter { active(it, nowMs) && it.dueMs >= tomorrowStart && it.dueMs < until }.sortedBy { it.dueMs }
        }

        /** Open items with no known time. */
        @Synchronized
        fun undated(nowMs: Long): List<Item> = _items.filter { active(it, nowMs) && it.dueMs <= 0 }.sortedByDescending { it.createdMs }

        @Synchronized
        fun all(): List<Item> = _items.sortedWith(compareBy({ it.state != ItemState.OPEN }, { if (it.dueMs > 0) it.dueMs else Long.MAX_VALUE }))

        // ------------------------------------------------------------ reminders

        /** When an item's reminder should show, or 0 when it has none. */
        fun remindAt(it: Item, zone: TimeZone = TimeZone.getDefault()): Long {
            if (it.dueMs <= 0) return 0
            if (it.allDay) {
                val c = Calendar.getInstance(zone); c.timeInMillis = it.dueMs
                c.set(Calendar.HOUR_OF_DAY, settings.morningHour.coerceIn(0, 23)); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
                return c.timeInMillis
            }
            return it.dueMs - settings.leadMinutes.coerceIn(0, 24 * 60) * 60_000L
        }

        /**
         * Items whose reminder time has come and that have not been reminded since: each shows once.
         * A snoozed item comes back at the end of its snooze.
         */
        @Synchronized
        fun dueReminders(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Item> = _items.filter { it ->
            if (!active(it, nowMs)) return@filter false
            val at = if (it.state == ItemState.SNOOZED || it.snoozeUntilMs > 0) maxOf(remindAt(it, zone), it.snoozeUntilMs) else remindAt(it, zone)
            if (at <= 0 || at > nowMs) return@filter false
            // not for something that ended long ago
            if (endOfDue(it, zone) + 6 * 3_600_000L < nowMs && it.notifiedMs == 0L && it.state == ItemState.OPEN && !it.allDay) return@filter false
            it.notifiedMs < at
        }.sortedBy { it.dueMs }

        /** The next moment a reminder is due after [nowMs], or 0 when none is waiting. Used to set the phone's alarm. */
        @Synchronized
        fun nextReminderAt(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Long {
            var best = 0L
            for (it in _items) {
                if (it.state == ItemState.DONE || it.state == ItemState.DISMISSED) continue
                var at = remindAt(it, zone)
                if (it.state == ItemState.SNOOZED) at = maxOf(at, it.snoozeUntilMs)
                if (at <= 0 || it.notifiedMs >= at) continue
                if (at <= nowMs) continue
                if (best == 0L || at < best) best = at
            }
            return best
        }

        // ------------------------------------------------------------ storage

        fun toJson(): String = MiniJson.stringify(
            mapOf(
                "v" to 1,
                "settings" to mapOf(
                    "enabled" to settings.enabled, "lead" to settings.leadMinutes, "morning" to settings.morningHour,
                    "speak" to settings.speakReminders, "keep" to settings.keepDays
                ),
                "items" to _items.map {
                    mapOf(
                        "id" to it.id, "kind" to it.kind.name, "title" to it.title, "detail" to it.detail, "due" to it.dueMs, "allDay" to it.allDay,
                        "amount" to it.amount, "currency" to it.currency, "source" to it.source, "created" to it.createdMs, "state" to it.state.name,
                        "snooze" to it.snoozeUntilMs, "notified" to it.notifiedMs, "key" to it.key, "via" to it.via
                    )
                },
                "inbox" to _inbox.map { mapOf("id" to it.id, "source" to it.source, "text" to it.text, "at" to it.atMs, "key" to it.key) }
            )
        )

        companion object {
            fun fromJson(src: String): Book {
                if (src.isBlank()) return Book()
                return try {
                    val o = MiniJson.obj(MiniJson.parse(src))
                    val s = MiniJson.obj(o["settings"])
                    val d = RadarSettings()
                    val settings = RadarSettings(
                        enabled = MiniJson.bool(s["enabled"], d.enabled), leadMinutes = MiniJson.int(s["lead"], d.leadMinutes),
                        morningHour = MiniJson.int(s["morning"], d.morningHour), speakReminders = MiniJson.bool(s["speak"], d.speakReminders),
                        keepDays = MiniJson.int(s["keep"], d.keepDays)
                    )
                    val items = MiniJson.list(o["items"]).map { e ->
                        val m = MiniJson.obj(e)
                        Item(
                            id = MiniJson.str(m["id"]), kind = ItemKind.of(MiniJson.str(m["kind"])), title = MiniJson.str(m["title"]), detail = MiniJson.str(m["detail"]),
                            dueMs = MiniJson.long(m["due"]), allDay = MiniJson.bool(m["allDay"]), amount = MiniJson.str(m["amount"]), currency = MiniJson.str(m["currency"]),
                            source = MiniJson.str(m["source"]), createdMs = MiniJson.long(m["created"]), state = ItemState.of(MiniJson.str(m["state"])),
                            snoozeUntilMs = MiniJson.long(m["snooze"]), notifiedMs = MiniJson.long(m["notified"]), key = MiniJson.str(m["key"]), via = MiniJson.str(m["via"], "auto")
                        )
                    }
                    val inbox = MiniJson.list(o["inbox"]).map { e ->
                        val m = MiniJson.obj(e)
                        Candidate(MiniJson.str(m["id"]), MiniJson.str(m["source"]), MiniJson.str(m["text"]), MiniJson.long(m["at"]), MiniJson.str(m["key"]))
                    }
                    Book(items, inbox, settings)
                } catch (_: Exception) {
                    Book()
                }
            }
        }
    }

    /** "2026-12-05" (a day) or "2026-12-05 17:30" / "2026-12-05T17:30" (a time), or epoch milliseconds → the moment. Null when not understood. */
    fun parseDue(s: String, zone: TimeZone = TimeZone.getDefault()): RadarText.Moment? {
        val t = RadarText.ascii(s.trim())
        if (t.isEmpty()) return null
        if (t.all { it.isDigit() } && t.length >= 12) return RadarText.Moment(t.toLong(), false)
        val m = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[ T](\\d{1,2}):(\\d{2}))?").find(t) ?: return null
        val c = Calendar.getInstance(zone); c.isLenient = false
        return try {
            c.clear()
            val h = m.groupValues[4]; val mi = m.groupValues[5]
            c.set(m.groupValues[1].toInt(), m.groupValues[2].toInt() - 1, m.groupValues[3].toInt(), if (h.isEmpty()) 0 else h.toInt(), if (mi.isEmpty()) 0 else mi.toInt(), 0)
            RadarText.Moment(c.timeInMillis, h.isEmpty())
        } catch (_: Exception) { null }
    }

    // ------------------------------------------------------------------ showing items

    /** One line a person (or a voice) can use: time, title, amount. The kind is a plain English tag the agent can translate. */
    fun line(it: Item, zone: TimeZone = TimeZone.getDefault()): String {
        val whenText = if (it.dueMs <= 0) "" else {
            val c = Calendar.getInstance(zone); c.timeInMillis = it.dueMs
            val date = "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
            if (it.allDay) date else date + " " + "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        }
        val money = if (it.amount.isNotBlank()) " (" + it.amount + (if (it.currency.isNotBlank()) " " + it.currency else "") + ")" else ""
        return listOf(whenText, "[" + it.kind.name.lowercase() + "]", it.title + money).filter { s -> s.isNotBlank() }.joinToString(" ")
    }
}
