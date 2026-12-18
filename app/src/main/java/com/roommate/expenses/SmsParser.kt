package com.roommate.expenses

import java.text.NumberFormat
import java.util.Locale

data class ParsedDebitSms(val amount: Double, val merchant: String)

object SmsParser {
    private val DEBIT_WORDS = Regex(
        "\\b(debited|debit|spent|paid|withdrawn|withdraw|purchase|payment|transferred|sent)\\b",
        RegexOption.IGNORE_CASE
    )
    private val IGNORE_WORDS = Regex(
        "\\b(otp|one[ -]?time password|verification code|declined|failed|unsuccessful|not debited|refund|reversed)\\b",
        RegexOption.IGNORE_CASE
    )
    private val CURRENCY_AMOUNT = Regex(
        "(?:₹|Rs\\.?|INR)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
        RegexOption.IGNORE_CASE
    )
    private val KEYWORD_AMOUNT = Regex(
        "(?:debited|spent|paid|withdrawn|purchase|payment|transferred|sent)\\s+(?:by|of|for|with|amount)?\\s*(?:₹|Rs\\.?|INR)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
        RegexOption.IGNORE_CASE
    )
    private val MERCHANT_AT = Regex(
        "\\b(?:at|to|towards)\\s+([A-Za-z0-9@._*&' -]{2,40}?)(?=\\s+(?:on|using|via|from|ref|upi|successful|success|completed|txn|tx|transaction|avl|available|balance|not|\\.|,|$))",
        RegexOption.IGNORE_CASE
    )
    private val MERCHANT_VPA = Regex(
        "\\bVPA\\s+([A-Za-z0-9._@-]{2,50})",
        RegexOption.IGNORE_CASE
    )
    private val BALANCE_PART = Regex(
        "(?:avl|available|closing|current)\\s*bal(?:ance)?\\b[^0-9]*(?:₹|Rs\\.?|INR)?\\s*[0-9][0-9,]*(?:\\.[0-9]{1,2})?",
        RegexOption.IGNORE_CASE
    )

    fun parseDebitSms(body: String): ParsedDebitSms? {
        if (body.isBlank()) return null
        if (!DEBIT_WORDS.containsMatchIn(body)) return null
        if (IGNORE_WORDS.containsMatchIn(body)) return null
        val cleaned = body.replace(BALANCE_PART, " ")
        val amountText = (CURRENCY_AMOUNT.find(cleaned) ?: KEYWORD_AMOUNT.find(cleaned))?.groupValues?.getOrNull(1) ?: return null
        val amount = amountText.replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0) return null
        val merchant = (MERCHANT_VPA.find(body) ?: MERCHANT_AT.find(body))?.groupValues?.getOrNull(1)
            ?.trim(' ', '.', ',', '-')
            ?.takeIf { it.isNotBlank() && !it.equals("your", true) && !it.equals("the", true) }
            .orEmpty()
        return ParsedDebitSms(amount, merchant)
    }

    fun formatAmount(value: Double): String {
        val number = NumberFormat.getNumberInstance(Locale("en", "IN")).apply {
            minimumFractionDigits = if (value % 1.0 == 0.0) 0 else 2
            maximumFractionDigits = 2
        }
        return "₹${number.format(value)}"
    }
}
