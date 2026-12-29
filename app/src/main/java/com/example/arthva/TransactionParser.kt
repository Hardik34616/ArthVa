package com.example.arthva

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.Locale
import kotlin.math.abs

/** Only allowlisted origin identifiers reach the text parser. A sender ID is not proof of settlement. */
object TransactionParser {
    private val banks = mapOf(
        "HDFCBK" to "HDFC", "HDFCBN" to "HDFC", "HDFCCC" to "HDFC",
        "SBIINB" to "SBI", "SBIUPI" to "SBI", "SBIPSG" to "SBI", "SBICRD" to "SBI",
        "ATMSBI" to "SBI", "SBIBNK" to "SBI", "SBIATM" to "SBI", "SBICAR" to "SBI",
        "ICICIB" to "ICICI", "ICICIT" to "ICICI", "ICICBK" to "ICICI",
        "AXISBK" to "Axis", "AXISMR" to "Axis", "KOTAKB" to "Kotak", "KOTAKT" to "Kotak",
        "PNBSMS" to "PNB", "PNBTXN" to "PNB", "BOBTXN" to "Bank of Baroda",
        "BOBIBK" to "Bank of Baroda", "CANBNK" to "Canara", "YESBNK" to "Yes Bank",
        "IDFCFB" to "IDFC FIRST", "UNIONB" to "Union Bank", "FEDBNK" to "Federal Bank",
        "INDUSB" to "IndusInd", "PAYTMB" to "Paytm Bank", "INDIAN" to "Indian Bank"
    )
    val apps = mapOf(
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.phonepe.app" to "PhonePe", "net.one97.paytm" to "Paytm",
        "in.org.npci.upiapp" to "BHIM", "com.csam.icici.bank.imobile" to "iMobile",
        "com.sbi.lotusintouch" to "YONO SBI", "com.snapwork.hdfc" to "HDFC",
        "com.axis.mobile" to "Axis Mobile", "com.msf.kbank.mobile" to "Kotak"
    )
    private val header = Regex("""^(?:[A-Z]{2}-)?([A-Z]{6})(?:-[STPGR])?$""")
    fun bank(sender: String) = header.matchEntire(sender.trim().uppercase(Locale.ROOT))?.groupValues?.get(1)?.let(banks::get)
    fun rejected(text: String) = reject.containsMatchIn(text)
    fun rejectionReason(text: String): String = when {
        pattern("""\b(?:o[\s.-]?t[\s.-]?p|one[- ]?time|passcode|password|verification code|auth(?:entication)? code|(?:upi|atm|login)\s*pin|mpin|cvv|do not share this code)\b""").containsMatchIn(text) ->
            "Excluded (security/OTP keyword)"
        pattern("""\b(?:pending|processing|in progress|in process|on hold|timed out|reverted|expired|awaited|incomplete|unsuccessful|aborted|not yet|initiated|scheduled|awaiting|failed|failure|declined|rejected|cancelled|canceled|denied|revers(?:ed|al)|not (?:been )?(?:successful|completed|processed|debited|credited|received)|could not|couldn.t|unable|will (?:be|get)|to be (?:debited|credited)|about to|is being|has not|haven.t|did not|never received)\b""").containsMatchIn(text) ->
            "Excluded (pending/failed/future status)"
        pattern("""\b(?:request(?:s|ed)?|mandate|reminder|due date|overdue|collect request|collect money|payment link|pay now|asking you)\b""").containsMatchIn(text) ->
            "Excluded (request/mandate/reminder)"
        else -> "Excluded (promo/offer/other rule)"
    }
    fun supported(packageName: String) = packageName in apps
    private fun pattern(rule: String) = Regex(rule, RegexOption.IGNORE_CASE)
    private val reject = pattern("""\b(?:o[\s.-]?t[\s.-]?p|one[- ]?time|passcode|password|verification code|auth(?:entication)? code|(?:upi|atm|login)\s*pin|mpin|cvv|do not share this code|pending|processing|in progress|in process|on hold|timed out|reverted|expired|awaited|incomplete|unsuccessful|aborted|not yet|initiated|scheduled|awaiting|failed|failure|declined|rejected|cancelled|canceled|denied|revers(?:ed|al)|not (?:been )?(?:successful|completed|processed|debited|credited|received)|could not|couldn.t|unable|will (?:be|get)|to be (?:debited|credited)|about to|is being|has not|haven.t|did not|never received|request(?:s|ed)?|mandate|reminder|due date|overdue|offer|cash ?back|rewards?|coupon|promo\w*|discount|eligible|pre[- ]?approved|win|limited time|up to|upto|congratulations|sale|deal|bonus|gift voucher|apply now|pay now|tap to pay|would receive)\b""")
    private val money = pattern("""(?:₹|\b(?:INR\.?|Rs\.?|Rupees))\s*([0-9][0-9,]*(?:\.\d{1,2})?)(?!\d|[.,]\d)""")
    private val bankValue = pattern("""\b(?:credited|debited)\s+(?:by|for|with)\s+([0-9][0-9,]*(?:\.\d{1,2})?)(?=\s+(?:on|at|towards|to|from|via)\b)""")
    private val action = pattern("""\b((?:sent|paid) (?:you|to you)|paid by|credited|received|deposited|refund(?:ed)? (?:successful|processed|completed|received|credited|deposited)|refund(?:ed)? of|debited from|debited|spent|paid|sent|withdrawn|transferred|deducted|purchase (?:of|successful)|payment (?:of|successful|completed|complete|made|success|done))\b""")
    private val genericAction = pattern("""^(?:purchase (?:of|successful)|payment (?:of|successful|completed|complete|made|success|done)|refund(?:ed)? of)$""")
    private val confirmAction = pattern("""\b(?:success(?:ful|fully)?|completed|complete|made|paid|debited|credited|deposited|received|processed|done)\b""")
    private val credit = pattern("""^(?:(?:sent|paid) (?:you|to you)|paid by|credited|received|deposited|refund)""")
    private val genericTitle = pattern("""^(?:google pay|gpay|phonepe|paytm(?: upi)?|bhim(?: upi)?|imobile|yono(?: sbi)?|hdfc(?: bank)?|axis mobile|kotak(?: bank)?|payment(?:s| successful| completed| done| received| sent| alert| update)?|transaction(?: successful| completed| done| alert)?|money(?: received| sent)?|upi(?: payment| alert| transaction)?|alert|notification|debit(?: alert)?|credit(?: alert)?|paid|sent|received|refund|autopay|auto-pay|success(?:ful)?|completed|done|new message|new notification)$""")
    private val reference = pattern("""\b(?:UPI\s*(?:ref(?:erence)?|txn|transaction|id\s*no)|ref(?:erence)?|UTR|RRN|txn|transaction|IMPS|NEFT)[. :#/-]*(?:number|no|id)?[. :#/-]*([a-z0-9]{6,40})\b""")
    private val upiLine = pattern("""\bUPI/(?:DR/|CR/)?(\d{8,24})/([^/]{2,60})""")
    private val date = pattern("""\b(?:\d{4}-\d{1,2}-\d{1,2}|\d{1,2}[-/ .](?:\d{1,2}|[a-z]{3})[-/ .](?:\d{4}|\d{2}))\b""")
    private val formats = listOf("uuuu-M-d", "d-M-uuuu", "d-M-uu", "d-MMM-uuuu", "d-MMM-uu").map {
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH)
            .withResolverStyle(ResolverStyle.STRICT)
    }
    private val stop = pattern("""(?:\s+(?:on|at|via|using|through|towards|for|in|dated|by|with|from|ref\w*|upi|IMPS|UTR|txn|transaction|avl|available|balance|bal|not|if|is|has|was|credited|debited|successfully|successful|completed|processed|done|received|paid|sent|rs|inr|call|a/c|account|card|bank)\b|[,;|!()·•–—\n₹]|\.\s|@|/|\s+-\s+)""")
    private val blockedLabel = pattern("""^(?:your|you|our|a/?c|acct|account|bank|UPI|INR|Rs|card|XX|ending|linked|banking|debit|credit|transaction|payment|the|me|VPA|wallet|savings|mobile|available|balance)\b""")
    private fun clean(raw: String): String? {
        val value = stop.split(raw, limit = 2).first().trim(' ', '.', ':', '-', '*')
            .replace(Regex("""\d{4,}"""), "").trim()
        return value.takeIf { it.length in 2..65 && it.count(Char::isLetter) >= 2 &&
            !blockedLabel.containsMatchIn(it) && !it.startsWith("XX", true) &&
            it.all { c -> c.isLetterOrDigit() || c in " .&'_-’" } }
    }

    fun cleanCounterparty(raw: String): String? {
        val trimmed = raw.trim(' ', '.', ':', '-', '*', '•', '|')
        if (trimmed.isBlank() || genericTitle.containsMatchIn(trimmed) ||
            money.containsMatchIn(trimmed) || action.containsMatchIn(trimmed)) return null
        return clean(trimmed)
    }

    fun sms(sender: String, text: String, timestamp: Long): Payment? {
        val name = bank(sender) ?: return null
        return parse("$name SMS", text, timestamp, sender)?.let { NotificationFields.enrich(it, text, name) }
    }

    fun notification(pkg: String, text: String, posted: Long, key: String, fullContext: String? = null, approvedHandler: Boolean = false): Payment? {
        val name = apps[pkg] ?: if (approvedHandler) "UPI ($pkg)" else return null
        val context = fullContext ?: text
        if (NotificationFields.isIgnored(context)) return null
        val normalized = NotificationFields.normalize(pkg, text) ?: return null
        val parsed = parse(name, normalized, posted, key, context)
        val p = if (parsed == null || (parsed.genericLabel && UpiClassifier.directional(normalized))) {
            UpiClassifier.canonical(normalized)?.let { parse(name, it, posted, key, context) } ?: parsed
        } else parsed
        if (p == null) return null
        val identity = MessageDigest.getInstance("SHA-256").digest("$pkg|$key".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return NotificationFields.enrich(p, context).copy(notificationIds = setOf(identity))
    }

    private fun parse(source: String, body: String, timestamp: Long, key: String, fullContext: String? = null): Payment? {
        val rawContext = fullContext ?: body
        if (timestamp <= 0 || body.length !in 5..4096 || reject.containsMatchIn(rawContext) || reject.containsMatchIn(body)) return null
        val text = body.replace(Regex("""[\s\p{Zs}]+"""), " ").trim()
        val contextText = rawContext.replace(Regex("""[\s\p{Zs}]+"""), " ").trim()
        val currencies = money.findAll(text).filter { candidate ->
            !pattern("""(?:bal(?:ance)?|limit|due|cashback|reward|fee|charges)[. :\-]*(?:is|of)?\s*$""")
                .containsMatchIn(text.take(candidate.range.first).takeLast(35))
        }.toList().ifEmpty {
            if (source.endsWith(" SMS")) listOfNotNull(bankValue.find(text)) else emptyList()
        }
        if (currencies.isEmpty()) return null
        val verbs = action.findAll(text).filter { candidate ->
            candidate.value.lowercase(Locale.ROOT) !in listOf("payment of", "purchase of", "refund of", "refunded of") ||
                confirmAction.containsMatchIn(contextText)
        }.toList()
        if (verbs.isEmpty()) return null
        val validPairs = verbs.flatMap { v ->
            currencies.mapNotNull { c ->
                val dist = abs(c.range.first - v.range.first)
                if (dist <= 100) Triple(v, c, dist) else null
            }
        }
        if (validPairs.isEmpty()) return null
        // Prefer specific credit/debit verbs over generic "payment successful" so credits aren't flipped to debits.
        val best = validPairs.minWith(
            compareBy<Triple<MatchResult, MatchResult, Int>> { genericAction.matches(it.first.value) }
                .thenBy { it.third }
                .thenBy { it.first.range.first }
        )
        val verb = best.first
        val currency = best.second
        val number = currency.groupValues[1]
        if (!number.matches(Regex("""(?:\d+|\d{1,3}(?:,\d{3})+|\d{1,2}(?:,\d{2})*,\d{3})(?:\.\d{1,2})?"""))) return null
        val value = parsePaise(number.replace(",", ""))?.takeIf { it in 1..99_999_999_999L } ?: return null
        val incoming = credit.containsMatchIn(verb.value)
        val eventDay = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate()
        val day = date.findAll(contextText).mapNotNull { match ->
            val token = match.value.replace(Regex("""[/ .]"""), "-")
            formats.firstNotNullOfOrNull { runCatching { LocalDate.parse(token, it) }.getOrNull() }
        }.firstOrNull { it <= eventDay.plusDays(1) && it >= eventDay.minusDays(365) } ?: eventDay
        val line = upiLine.find(contextText)
        val ref = line?.groupValues?.get(1) ?: reference.findAll(contextText).map { it.groupValues[1].uppercase() }
            .firstOrNull { part -> part.count { it.isDigit() } >= 4 }
        val target = if (incoming) "from|by" else "to|at|towards|trf to"
        val payee = pattern("""\b(?:$target)\s+(?:UPI\s+)?(?:VPA\s*[:\-]?\s*)?""").findAll(text)
            .mapNotNull { clean(text.substring(it.range.last + 1)) }.firstOrNull()
        val sender = if (incoming && "you" in verb.value.lowercase()) clean(text.take(verb.range.first)) else null
        val creditedMerchant = if (incoming) null else pattern("""[;:]\s*([^;:\n]{2,65})\s+credited\b""")
            .find(text)?.groupValues?.get(1)?.let(::clean)
        val label = line?.groupValues?.get(2)?.let(::clean) ?: sender ?: payee ?: creditedMerchant ?:
            if (incoming) "Money received" else "Payment"
        val replayKey = if (source.endsWith(" SMS")) "$key|$timestamp" else key
        val identity = MessageDigest.getInstance("SHA-256")
            .digest("$source|$replayKey|$contextText".toByteArray()).joinToString("") { "%02x".format(it) }
        return Payment(day, label, if (incoming) value else -value, reference = ref,
            evidence = mapOf(source to identity), receivedAt = timestamp)
    }
}


internal val Payment.genericLabel get() = label == "Payment" || label == "Money received"

internal data class Match(val row: Payment? = null, val review: Set<String> = emptySet())

internal fun findDuplicate(rows: List<Payment>, event: Payment) = matchAlert(rows, event).row

internal fun matchAlert(rows: List<Payment>, event: Payment): Match {
    val same = rows.filter { !it.manual && it.amount == event.amount }
    if (event.reference != null) same.firstOrNull {
        it.reference == event.reference && abs(it.date.toEpochDay() - event.date.toEpochDay()) <= 7
    }?.let { return Match(it) }
    val compatible = same.filter {
        (it.reference == null || event.reference == null) &&
            (it.account == null || event.account == null || it.account == event.account)
    }
    compatible.firstOrNull {
        val elapsed = abs(it.receivedAt - event.receivedAt)
        (it.evidence.values.any(event.evidence.values::contains) && elapsed <= 10000) ||
            (it.notificationIds.any(event.notificationIds::contains) && elapsed <= 120000 &&
                (it.label == event.label || it.genericLabel || event.genericLabel))
    }?.let { return Match(it) }
    val candidates = compatible.filter { prior ->
        prior.review.isEmpty() && prior.evidence.keys.none { it in event.evidence } &&
            abs(prior.eventTime - event.eventTime) <= 120000
    }
    val accountMatches = candidates.filter { event.account != null && it.account == event.account }
    val options = accountMatches.ifEmpty { candidates }
    fun token(label: String) = label.lowercase().filter(Char::isLetter)
    val exact = options.filter {
        val a = token(it.label)
        val b = token(event.label)
        a == b || (minOf(a.length, b.length) >= 4 && (a.startsWith(b) || b.startsWith(a)))
    }
    if (exact.size == 1) return Match(exact.single())
    if (options.size == 1 && (options.single().genericLabel || event.genericLabel)) return Match(options.single())
    return Match(review = options.map { it.id }.toSet())
}
