package ir.roozhesab.app

import java.security.MessageDigest

/** Conservative parser for bank debit alerts. Only explicit negative amounts or a debit phrase qualify. */
object SmsExpenseParser {
    data class PersianDateParts(
        val year: Int?, val month: Int, val day: Int,
        val hour: Int = 0, val minute: Int = 0, val second: Int = 0
    )
    data class Candidate(
        val amount: Long,
        val timestamp: Long,
        val fingerprint: String,
        val persianDate: PersianDateParts? = null
    )

    private val negativeAmountLine = Regex("^\\s*-\\s*([0-9][0-9, ]*)\\s*$")
    private val amountToken = Regex("(?<![0-9])([0-9][0-9,٬،]{2,})")
    private val datePattern = Regex("(?<![0-9])(?:(\\d{4})/)?(\\d{1,2})/(\\d{1,2})(?:[_ T\\r\\n]+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?")
    private val transferPhrase = Regex("انتقال\\s+به|کارت\\s+به\\s+کارت")
    private val bankMarker = "10.6461472.1"
    private val debitWord = Regex("برداشت")

    fun normalizeDigits(s: String): String = buildString {
        s.forEach { ch -> append(when (ch) {
            in '۰'..'۹' -> (ch.code - '۰'.code + '0'.code).toChar()
            in '٠'..'٩' -> (ch.code - '٠'.code + '0'.code).toChar()
            '٬', '،' -> ','
            '−', '﹣', '－' -> '-'
            else -> ch
        }) }
    }

    fun isTransferNotice(body: String): Long? {
        val text = normalizeDigits(body)
        if (!transferPhrase.containsMatchIn(text)) return null
        return text.lineSequence().mapNotNull { line ->
            val clean = line.trim().replace(" ", "")
            if (clean.matches(Regex("[0-9]{1,3}(?:,[0-9]{3})+"))) clean.replace(",", "").toLongOrNull() else null
        }.firstOrNull()
    }

    fun parseDebit(sender: String?, body: String, timestamp: Long, knownBankSenders: Set<String> = emptySet()): Candidate? {
        val text = normalizeDigits(body).replace('\u200c', ' ')
        if (transferPhrase.containsMatchIn(text)) return null
        if (listOf("واریز", "برگشت", "ناموفق", "رمز", "رمز پویا", "رمز یکبار مصرف").any { text.contains(it) }) return null

        // The first format puts the bank's service identifier in the message body, not necessarily in sender.
        val normalizedSender = sender?.trim().orEmpty()
        val hasBankContext = normalizedSender.contains(bankMarker) || normalizedSender in knownBankSenders || text.contains(bankMarker) ||
            text.contains("مانده") || text.lineSequence().any { debitWord.containsMatchIn(it) }
        if (!hasBankContext) return null

        var amount: Long? = null
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.contains("مانده")) continue
            val negative = negativeAmountLine.matchEntire(trimmed)
            if (negative != null) {
                amount = negative.groupValues[1].replace(",", "").replace(" ", "").toLongOrNull()
                if (amount != null) break
            }
            // Positive amounts are accepted only when the same line explicitly says برداشت.
            if (debitWord.containsMatchIn(trimmed)) {
                val afterDebit = trimmed.substringAfter("برداشت")
                val amountText = amountToken.find(afterDebit)?.groupValues?.get(1)
                amount = amountText?.replace(",", "")?.replace(" ", "")?.toLongOrNull()
                if (amount != null) break
            }
        }
        val parsedAmount = amount ?: return null
        if (parsedAmount <= 0) return null

        val persianDate = parsePersianDate(text)
        val raw = "$sender|$timestamp|$parsedAmount|${text.hashCode()}"
        val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
        return Candidate(parsedAmount, timestamp, hash, persianDate)
    }

    private fun parsePersianDate(text: String): PersianDateParts? {
        val match = datePattern.find(text) ?: return null
        val year = match.groupValues[1].takeIf { it.isNotBlank() }?.toIntOrNull()
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        val hour = match.groupValues[4].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        val minute = match.groupValues[5].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        val second = match.groupValues[6].takeIf { it.isNotBlank() }?.toIntOrNull() ?: 0
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        return PersianDateParts(year, month, day, hour, minute, second)
    }
}
