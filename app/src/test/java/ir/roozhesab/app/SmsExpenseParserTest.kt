package ir.roozhesab.app

import org.junit.Assert.*
import org.junit.Test

class SmsExpenseParserTest {
    @Test fun normalizesPersianAndArabicDigits() {
        assertEquals("0123456789", SmsExpenseParser.normalizeDigits("۰۱۲۳۴۵۶۷۸۹"))
        assertEquals("0123456789", SmsExpenseParser.normalizeDigits("٠١٢٣٤٥٦٧٨٩"))
    }

    @Test fun parsesNegativeAmountWhenBankMarkerIsInBodyNotSender() {
        val body = "10.6461472.1\n-500,000,000 \n09/08_12:09\nمانده: *****"
        val result = SmsExpenseParser.parseDebit("10001234", body, 1_700_000_000_000)
        assertNotNull(result)
        assertEquals(500_000_000L, result!!.amount)
        assertEquals(9, result.persianDate!!.month)
        assertEquals(8, result.persianDate.day)
        assertEquals(12, result.persianDate.hour)
        assertEquals(9, result.persianDate.minute)
    }


    @Test fun parsesTheThirdNegativeDebitOfFortyMillionRials() {
        val body = "10.6461472.1\n-40,000,000 \n09/08_14:35\n*****"
        val result = SmsExpenseParser.parseDebit("10001234", body, 1_700_000_000_000)
        assertNotNull(result)
        assertEquals(40_000_000L, result!!.amount)
        assertEquals(14, result.persianDate!!.hour)
        assertEquals(35, result.persianDate.minute)
    }

    @Test fun acceptsUnicodeMinusAndPersianDigits() {
        val body = "10.6461472.1\n−۴۰٬۰۰۰٬۰۰۰\n09/08_14:35\n*****"
        val result = SmsExpenseParser.parseDebit("10001234", body, 1_700_000_000_000)
        assertNotNull(result)
        assertEquals(40_000_000L, result!!.amount)
    }

    @Test fun parsesPositiveAmountOnlyWhenSameLineContainsDebitWord() {
        val body = "بانک سامان\nبرداشت مبلغ 559,000 پرداخت قبض\nاز 9002-888-1780635-1\nمانده 91,009,732\n1405/9/8\n19:28:45"
        val result = SmsExpenseParser.parseDebit("Saman", body, 1_700_000_000_000)
        assertNotNull(result)
        assertEquals(559_000L, result!!.amount)
        assertEquals(1405, result.persianDate!!.year)
        assertEquals(9, result.persianDate.month)
        assertEquals(8, result.persianDate.day)
        assertEquals(19, result.persianDate.hour)
        assertEquals(28, result.persianDate.minute)
        assertEquals(45, result.persianDate.second)
    }

    @Test fun parsesBothSameFormatDebitsAtSameMinute() {
        val first = "10.6461472.1\n-40,000,000 \n09/08_14:35\nمانده: 508,255,695"
        val second = "10.6461472.1\n-21,500 \n09/08_14:35\nمانده: 548,255,695"
        val a = SmsExpenseParser.parseDebit("10.6461472.1", first, 1_700_000_000_000L)
        val b = SmsExpenseParser.parseDebit("10.6461472.1", second, 1_700_000_000_000L)
        assertNotNull(a)
        assertNotNull(b)
        assertEquals(40_000_000L, a!!.amount)
        assertEquals(21_500L, b!!.amount)
    }

    @Test fun recognizesConfiguredBankSenderForNegativeDebit() {
        val body = "-40,000,000\n09/08_14:35\nمانده: 508,255,695"
        val result = SmsExpenseParser.parseDebit("10001234", body, 1_700_000_000_000L, setOf("10001234"))
        assertNotNull(result)
        assertEquals(40_000_000L, result!!.amount)
    }

    @Test fun rejectsOtpAndBalanceOnly() {
        assertNull(SmsExpenseParser.parseDebit("10.6461472.1", "رمز: 61021", 1L))
        assertNull(SmsExpenseParser.parseDebit("10.6461472.1", "مانده: 572,669,195", 1L))
    }

    @Test fun rejectsPositiveAmountWithoutDebitWord() {
        assertNull(SmsExpenseParser.parseDebit("Saman", "پرداخت مبلغ 559,000\nمانده 91,009,732", 1L))
    }

    @Test fun identifiesTransferNoticeSeparately() {
        assertEquals(15_000_000L, SmsExpenseParser.isTransferNotice("محرمانه\nانتقال به\n606373*1536\n15,000,000\nرمز:61021"))
    }
}
