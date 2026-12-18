package com.roommate.expenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SmsParserTest {
    @Test
    fun parsesUpiDebitWithVpa() {
        val parsed = SmsParser.parseDebitSms("Rs.500.00 debited from A/c XX1234 on 18-12-26 to VPA swiggy@okaxis. Avl Bal Rs.10,000")
        assertNotNull(parsed)
        assertEquals(500.0, parsed!!.amount, 0.001)
        assertEquals("swiggy@okaxis", parsed.merchant)
    }

    @Test
    fun parsesKeywordAmountWithMerchant() {
        val parsed = SmsParser.parseDebitSms("Dear UPI user A/C X1234 debited by 250.00 on 18Dec26 trf to Swiggy Ref 123")
        assertNotNull(parsed)
        assertEquals(250.0, parsed!!.amount, 0.001)
        assertEquals("Swiggy", parsed.merchant)
    }

    @Test
    fun parsesIndianFormatCurrencyWithCommas() {
        val parsed = SmsParser.parseDebitSms("INR 1,234.50 spent on HDFC Bank Card ending 1234 at Amazon on 2026-12-18")
        assertNotNull(parsed)
        assertEquals(1234.50, parsed!!.amount, 0.001)
        assertEquals("Amazon", parsed.merchant)
    }

    @Test
    fun parsesPaymentSms() {
        val parsed = SmsParser.parseDebitSms("Payment of Rs 99.00 to Zomato successful")
        assertNotNull(parsed)
        assertEquals(99.0, parsed!!.amount, 0.001)
        assertEquals("Zomato", parsed.merchant)
    }

    @Test
    fun picksDebitAmountNotAvailableBalance() {
        val parsed = SmsParser.parseDebitSms("Avl Bal Rs.10,000.00. Rs.500.00 debited from A/c XX1234 to VPA swiggy@okaxis")
        assertNotNull(parsed)
        assertEquals(500.0, parsed!!.amount, 0.001)
    }

    @Test
    fun ignoresCreditSms() {
        assertNull(SmsParser.parseDebitSms("Rs 500 credited to your account XX1234"))
    }

    @Test
    fun ignoresOtpSms() {
        assertNull(SmsParser.parseDebitSms("123456 is your OTP for transaction of Rs 500 debited"))
    }

    @Test
    fun ignoresFailedAndNonDebitSms() {
        assertNull(SmsParser.parseDebitSms("Transaction failed. Rs 500 not debited from your account"))
        assertNull(SmsParser.parseDebitSms("Promo: Get 10% cashback on shopping"))
    }

    @Test
    fun formatsAmounts() {
        assertEquals("₹500", SmsParser.formatAmount(500.0))
        assertEquals("₹1,234.50", SmsParser.formatAmount(1234.5))
    }
}
