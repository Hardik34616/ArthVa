package com.example.arthva

import java.time.*



internal object NotificationFields {
    private fun rx(s: String) = Regex(s, RegexOption.IGNORE_CASE)
    private val bank = rx("""\b(State Bank of India|Union Bank of India|Bank of India|Bank of Baroda|Punjab National Bank|IDFC First Bank|Paytm(?: Payments)? Bank|(?:HDFC|Axis|ICICI|Kotak(?: Mahindra)?|Federal|Yes|Canara|Indian|IndusInd|Karnataka|AU Small Finance)(?: Bank)?|SBI|PNB|BOI)\b""")
    private val masked = rx("""(?:\b(?:a/c|acct|account|bank|ending(?: in)?|card)\s*(?:no\.?)?\s*[:#-]?\s*(?:[x*•]+\s*)?|[x*•]{2,}\s*| - )(\d{4})\b""")
    private val calendar = rx("""\b(\d{1,2})\s+(January|February|March|April|May|June|July|August|September|October|November|December|Jan|Feb|Mar|Apr|Jun|Jul|Aug|Sep|Oct|Nov|Dec)(?:,?\s+(\d{4}))?\b""")
    private val clock = rx("""\b(\d{1,2}):(\d\d)(?::(\d\d))?\s*(am|pm)?\b""")
    private val ignore = rx("""\b(?:advertisement|sponsored|collect request|collect money|payment link|approve|pay to|asking you|requested|sent you a request|not sent|wasn't paid|(?<!if )not paid(?!\s+by\s+you)|not transferred|in transit|incomplete|processing|queued|waiting|earn|voucher|cash back|failed|pay now|otp|one time|authentication\s+(?:code|required|failed|pending)|declined)\b""")
    fun isIgnored(text: String) = ignore.containsMatchIn(text.replace(Regex("""[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]"""), ""))

    fun enrich(p: Payment, text: String, bankFallback: String? = null): Payment {
        val zone = ZoneId.systemDefault()
        val arrival = Instant.ofEpochMilli(p.receivedAt).atZone(zone)
        val explicit = calendar.find(text)?.groupValues
        val day = explicit?.let {
            val month = Month.entries.indexOfFirst { m -> m.name.take(3).equals(it[2].take(3), true) } + 1
            runCatching { LocalDate.of(it[3].toIntOrNull() ?: arrival.year, month, it[1].toInt()) }
                .getOrNull()?.let { d ->
                    if (it[3].isEmpty() && d > arrival.toLocalDate().plusDays(1)) d.minusYears(1) else d
                }
        } ?: p.date
        val time = clock.find(text)?.groupValues?.let {
            val h = it[1].toInt()
            val hour = if (it[4].isEmpty()) h else h % 12 + if (it[4].equals("pm",true)) 12 else 0
            runCatching { LocalTime.of(hour, it[2].toInt(), it[3].toIntOrNull() ?: 0) }.getOrNull()
        } ?: arrival.toLocalTime()
        val phone = rx("""\b(?:to|from|by)\s+(?:VPA\s+)?(?:\+?91[ -]?)?([6-9]\d{9})(?=@|\b)""").find(text)?.groupValues?.get(1)
        return p.copy(date = day, lookupPhone = phone,
            parsedTime = if (explicit == null && clock.find(text) == null && day == arrival.toLocalDate()) null
                else day.atTime(time).atZone(zone).toInstant().toEpochMilli(),
            bankName = bank.find(text)?.value ?: bankFallback,
            account = masked.find(text)?.groupValues?.get(1))
    }

    // Normalize provider-specific success messages before the shared strict amount parser.
    fun normalize(pkg: String, raw: String): String? {
        val visible = raw.replace(Regex("""[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]"""), "")
            .replace(Regex("""[\s\p{Zs}]+"""), " ").trim()
        if (ignore.containsMatchIn(visible) || rx("""(?:₹|INR|Rs\.?)\s*[\d,.]*\s*(?:…|\.{3})""").containsMatchIn(visible)) return null
        val text = visible
            .replace(rx("""(?:\b(?:inr|rs\.?|rupees)\s*|₨\s*|₹\s*)(?=\d)"""), "₹")
            .replace(rx("""\b([\d,]+(?:\.\d{1,2})?)\s+(?:INR|rupees)\b"""), "₹$1")
            .replace(rx("""^(?:Google Pay|GPay|PhonePe|Paytm(?: UPI)?|BHIM(?: UPI)?|iMobile|YONO SBI|HDFC(?: Bank)?|Axis Mobile|Kotak(?: Bank)?)\s*[:•|·\-–—]?\s+"""), "")
            .replace(rx("""^(?:UPI )?(?:payment|transaction) (?:successful|completed|done)[!:.•|·,\-–— ]+(?:(?:you )?(?:have )?|money )?received\b"""), "Received")
            .replace(rx("""^(?:UPI )?(?:payment|transaction) (?:successful|completed|done)[!:.•|·,\-–— ]+(₹[\d,.]+) (?:received |credited |deposited )?from """), "Received $1 from ")
            .replace(rx("""^(?:UPI )?(?:payment|transaction) (?:successful|completed|done)[!:.•|·,\-–— ]+(₹[\d,.]+) (?:paid |sent |transferred )?to """), "Paid $1 to ")
            .replace(rx("""^(?:UPI )?(?:payment|transaction) (?:successful|completed|done)[!:.•|·,\-–— ]+(?:you )?(?:successfully )?(?:paid|sent)\s+"""), "Paid ")
            .replace(rx("""^money (?:sent|paid)[!:.•|·,\-–— ]+(?=(?:you\b|₹[\d,.]+\s+(?:paid|sent|debited|transferred)\b))"""), "")
            .replace(rx("""^money received[!:.•|·,\-–— ]+(?=you\b)"""), "")
            .replace(rx("""^money received[!:.•|·,\-–— ]+(?=(?:₹|from\b))"""), "Received ")
            .replace(rx("""^(₹[\d,.]+) (from|to) (.{2,65}?) (?:payment|transaction) (?:successful|completed|done)\b""")) {
                val verb = if (it.groupValues[2].equals("from", true)) "Received" else "Paid"
                "$verb ${it.groupValues[1]} ${it.groupValues[2]} ${it.groupValues[3]}"
            }
            .replace(rx("""^(?:money |payment )?(?:received|credited) from (.{2,60}?)\s*[:\-–—]?\s*(₹[\d,]+(?:\.\d{1,2})?)"""), "Received $2 from $1")
            .replace(rx("""^(?:payment )?(?:made |sent |paid )?to (.{2,60}?)\s*[:\-–—]?\s*(₹[\d,]+(?:\.\d{1,2})?) (?:payment )?(?:successful|completed|done)\b"""), "Paid $2 to $1")
            .replace(rx("""^(?:you )?(?:successfully )?(?:paid|sent) (?:to )?([^₹]{2,60}?) (₹[\d,]+(?:\.\d{1,2})?)"""), "Paid $2 to $1")
            .replace(rx("""^([^₹]{2,60}?) (?:has )?(?:sent|paid) (?:to )?you (₹[\d,]+(?:\.\d{1,2})?)"""), "Received $2 from $1")
            .replace(rx("""^(₹[\d,]+(?:\.\d{1,2})?) (?:successfully )?(?:received|credited|deposited) (?:from|by) """), "Received $1 from ")
            .replace(rx("""^(₹[\d,]+(?:\.\d{1,2})?) (?:successfully )?(?:sent|paid) (?:to )?you by """), "Received $1 from ")
            .replace(rx("""^(?:₹[\d,.]+\s+(?:has been\s+)?added|added\s+₹[\d,.]+)\s+(?:to|in|into)\s+your\s+(?:[a-z0-9 ]{0,35}\s+)?(?:bank|a/?c|acct|account|savings)\b""")) {
                it.value.replace(rx("""\badded\b"""), "deposited")
            }
            .replace(rx("""^([^₹]{2,60}?)\s+sent\s+(₹[\d,]+(?:\.\d{1,2})?)(?=\s+(?:deposited|credited|added)\s+(?:in|into|to)\s+your\b)"""), "Received $2 from $1")
            .replace(rx("""^(₹[\d,]+(?:\.\d{1,2})?) (?:successfully )?(?:paid|sent|transferred) to """), "Paid $1 to ")
        val canonical = when (pkg) {
            "net.one97.paytm" -> text.replace(rx("""\s+Deposited (?:in|into) your\b"""), ". Deposited in your")
                .replace(rx("""^Money received from (.+?) (₹[\d,.]+)"""), "Received $2 from $1")
            "com.phonepe.app" -> text.replace(rx("""^Payment (?:successful|completed|done)\s*[:•|·\-–—]?\s*(₹[\d,.]+) to """), "Paid $1 to ")
                .replace(rx("""^Money received\s*[:•|·\-–—]?\s*"""), "Received ")
            "com.google.android.apps.nbu.paisa.user" -> text.replace(rx("""^(.+?) sent you (₹[\d,.]+)"""), "Received $2 from $1")
                .replace(rx("""^You paid (.+?) (₹[\d,.]+)"""), "Paid $2 to $1")
            "in.org.npci.upiapp" -> text.replace(rx("""^UPI (?:payment|transaction) (?:successful|completed|done)[:•|·\-–— ]+"""), "")
                .replace(rx("""^(₹[\d,.]+) transferred to """), "Paid $1 to ")
            else -> text
        }
        return canonical.replace(rx("""^(?:Payment|Transaction) (?:successful|completed|done)\s*[:•|·\-–—]?\s*(?=(?:You )?(?:received|paid|sent|credited|deposited))"""), "")
            .replace(rx("""\s+(?=(?:Deposited in|Credited to|Debited from|UPI ref|UTR|Ref no)\b)"""), ". ")
            .replace(".. ", ". ")
    }
}
