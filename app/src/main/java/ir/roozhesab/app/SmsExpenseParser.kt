package ir.roozhesab.app

import java.security.MessageDigest

/** Parser for the supplied bank alert format. Ambiguous messages are ignored, never guessed. */
object SmsExpenseParser {
    data class Candidate(val amount: Long, val timestamp: Long, val fingerprint: String)
    private val amountLine = Regex("^\\s*(-)\\s*([0-9]{1,3}(?:,[0-9]{3})+)\\s*$")
    private val transferPhrase = Regex("انتقال\\s+به")
    private val bankMarker = "10.6461472.1"

    fun normalizeDigits(s: String): String = buildString {
        s.forEach { ch -> append(when (ch) { in '۰'..'۹' -> (ch.code - '۰'.code + '0'.code).toChar(); in '٠'..'٩' -> (ch.code - '٠'.code + '0'.code).toChar(); else -> ch }) }
    }
    fun isTransferNotice(body: String): Long? {
        val text = normalizeDigits(body)
        if (!transferPhrase.containsMatchIn(text)) return null
        return text.lineSequence().mapNotNull { line ->
            val clean = line.trim().replace(" ", "")
            if (clean.matches(Regex("[0-9]{1,3}(?:,[0-9]{3})+"))) clean.replace(",", "").toLongOrNull() else null
        }.firstOrNull()
    }
    fun parseDebit(sender: String?, body: String, timestamp: Long): Candidate? {
        if (sender?.contains(bankMarker) != true) return null
        val text = normalizeDigits(body)
        if (transferPhrase.containsMatchIn(text)) return null
        if (listOf("واریز", "برگشت", "ناموفق").any { text.contains(it) }) return null
        val amount = text.lineSequence().mapNotNull { line -> amountLine.matchEntire(line)?.groupValues?.get(2)?.replace(",", "")?.toLongOrNull() }.firstOrNull() ?: return null
        if (amount <= 0) return null
        val raw = "$sender|$timestamp|$amount|${text.hashCode()}"
        val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
        return Candidate(amount, timestamp, hash)
    }
}
