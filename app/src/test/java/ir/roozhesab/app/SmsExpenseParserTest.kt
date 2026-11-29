package ir.roozhesab.app

import org.junit.Assert.*
import org.junit.Test

class SmsExpenseParserTest {
    @Test fun normalizesPersianAndArabicDigits() {
        assertEquals("0123456789", SmsExpenseParser.normalizeDigits("۰۱۲۳۴۵۶۷۸۹"))
        assertEquals("0123456789", SmsExpenseParser.normalizeDigits("٠١٢٣٤٥٦٧٨٩"))
    }
    @Test fun parsesBankDebitWithThousandsSeparator() {
        val result = SmsExpenseParser.parseDebit("10.6461472.1", "10.6461472.1\n-170,000,000\n09/06_22:30\nمانده: 572,669,195", 1_700_000_000_000)
        assertNotNull(result)
        assertEquals(170_000_000L, result!!.amount)
    }
    @Test fun rejectsOtpAndBalanceOnly() {
        assertNull(SmsExpenseParser.parseDebit("10.6461472.1", "رمز: 61021", 1L))
        assertNull(SmsExpenseParser.parseDebit("10.6461472.1", "مانده: 572,669,195", 1L))
    }
    @Test fun rejectsUnrecognizedSender() {
        assertNull(SmsExpenseParser.parseDebit("OTHER", "-15,000\nخرید با کارت", 1L))
    }
    @Test fun identifiesTransferNoticeSeparately() {
        assertEquals(15_000_000L, SmsExpenseParser.isTransferNotice("محرمانه\nانتقال به\n606373*1536\n15,000,000\nرمز:61021"))
    }
}
