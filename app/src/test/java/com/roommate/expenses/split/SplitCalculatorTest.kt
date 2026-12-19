package com.roommate.expenses.split

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitCalculatorTest {
    @Test fun equalSplitDistributesRemainder() {
        val result = SplitCalculator.calculate(1000, SplitType.EQUAL, listOf("a", "b", "c"))
        assertEquals(334L, result["a"])
        assertEquals(333L, result["b"])
        assertEquals(333L, result["c"])
        assertEquals(1000L, result.values.sum())
    }

    @Test fun equalSplitExactDivision() {
        val result = SplitCalculator.calculate(900, SplitType.EQUAL, listOf("a", "b", "c"))
        assertEquals(mapOf("a" to 300L, "b" to 300L, "c" to 300L), result)
    }

    @Test fun exactSplitValidatesSum() {
        val ok = SplitCalculator.calculate(1000, SplitType.EXACT, listOf("a", "b"), mapOf("a" to 400L, "b" to 600L))
        assertEquals(1000L, ok.values.sum())
        var threw = false
        try {
            SplitCalculator.calculate(1000, SplitType.EXACT, listOf("a", "b"), mapOf("a" to 400L, "b" to 500L))
        } catch (_: IllegalArgumentException) { threw = true }
        assertTrue(threw)
    }

    @Test fun percentSplitSumsToTotal() {
        val result = SplitCalculator.calculate(999, SplitType.PERCENT, listOf("a", "b"), percentByUid = mapOf("a" to 33.33, "b" to 66.67))
        assertEquals(999L, result.values.sum())
        assertEquals(333L, result["a"])
        assertEquals(666L, result["b"])
    }

    @Test fun percentSplitRejectsBadTotal() {
        var threw = false
        try {
            SplitCalculator.calculate(1000, SplitType.PERCENT, listOf("a", "b"), percentByUid = mapOf("a" to 50.0, "b" to 40.0))
        } catch (_: IllegalArgumentException) { threw = true }
        assertTrue(threw)
    }

    @Test fun sharesSplitWeighted() {
        val result = SplitCalculator.calculate(800, SplitType.SHARES, listOf("a", "b", "c"), sharesByUid = mapOf("a" to 2L, "b" to 1L, "c" to 1L))
        assertEquals(mapOf("a" to 400L, "b" to 200L, "c" to 200L), result)
    }

    @Test fun sharesSplitRoundingSums() {
        val result = SplitCalculator.calculate(100, SplitType.SHARES, listOf("a", "b", "c"), sharesByUid = mapOf("a" to 1L, "b" to 1L, "c" to 1L))
        assertEquals(100L, result.values.sum())
    }

    @Test fun balancesAndSimplify() {
        val group = SplitGroupData(
            id = "g1",
            info = SplitGroupInfo(name = "Trip", baseCurrency = "INR", simplifyDebts = true),
            members = listOf(
                SplitMember(uid = "a", name = "Asha"),
                SplitMember(uid = "b", name = "Bala"),
                SplitMember(uid = "c", name = "Chitra")
            ),
            expenses = listOf(
                SplitExpense(
                    id = "e1", description = "Dinner", amountMinor = 90000, baseAmountMinor = 90000,
                    paidBy = mapOf("a" to 90000L),
                    splits = mapOf("a" to 30000L, "b" to 30000L, "c" to 30000L)
                )
            )
        )
        val balances = BalanceCalculator.balances(group)
        val a = balances.first { it.uid == "a" }
        assertEquals(60000L, a.netMinor)
        val transfers = BalanceCalculator.simplify(balances)
        assertEquals(2, transfers.size)
        assertEquals(60000L, transfers.sumOf { it.amountMinor })
        assertTrue(transfers.all { it.toUid == "a" })
    }

    @Test fun partialSettlementReducesDebt() {
        val group = SplitGroupData(
            id = "g1",
            info = SplitGroupInfo(name = "Trip", baseCurrency = "INR"),
            members = listOf(SplitMember(uid = "a", name = "Asha"), SplitMember(uid = "b", name = "Bala")),
            expenses = listOf(
                SplitExpense(id = "e1", baseAmountMinor = 10000, paidBy = mapOf("a" to 10000L), splits = mapOf("a" to 5000L, "b" to 5000L))
            ),
            settlements = listOf(Settlement(id = "s1", fromUid = "b", toUid = "a", amountMinor = 2000, currency = "INR"))
        )
        val balances = BalanceCalculator.balances(group)
        assertEquals(-3000L, balances.first { it.uid == "b" }.netMinor)
        assertEquals(3000L, balances.first { it.uid == "a" }.netMinor)
    }

    @Test fun fullSettlementZeroesBalances() {
        val group = SplitGroupData(
            id = "g1",
            info = SplitGroupInfo(name = "Trip", baseCurrency = "INR"),
            members = listOf(SplitMember(uid = "a", name = "Asha"), SplitMember(uid = "b", name = "Bala")),
            expenses = listOf(
                SplitExpense(id = "e1", baseAmountMinor = 10000, paidBy = mapOf("a" to 10000L), splits = mapOf("a" to 5000L, "b" to 5000L))
            ),
            settlements = listOf(Settlement(id = "s1", fromUid = "b", toUid = "a", amountMinor = 5000, currency = "INR"))
        )
        val balances = BalanceCalculator.balances(group)
        assertTrue(balances.all { it.netMinor == 0L })
    }

    @Test fun simplifyChainDebts() {
        // A paid for B and C; simplified should be 2 transfers, not pairwise netting mistakes.
        val balances = listOf(
            MemberBalance(uid = "a", name = "A", netMinor = 9000),
            MemberBalance(uid = "b", name = "B", netMinor = -4000),
            MemberBalance(uid = "c", name = "C", netMinor = -5000)
        )
        val transfers = BalanceCalculator.simplify(balances)
        assertEquals(2, transfers.size)
        assertEquals(9000L, transfers.sumOf { it.amountMinor })
    }

    @Test fun moneyParsingAndFormatting() {
        val inr = Currencies.byCode("INR")
        assertEquals(123456L, Money.parseToMinor("1,234.56", inr))
        assertEquals(10000L, Money.parseToMinor("100", inr))
        assertEquals(null, Money.parseToMinor("abc", inr))
        assertEquals(null, Money.parseToMinor("-5", inr))
        assertTrue(Money.format(123456, "INR").contains("1,234.56"))
        val jpy = Currencies.byCode("JPY")
        assertEquals(500L, Money.parseToMinor("500", jpy))
    }

    @Test fun currencyConversionRounds() {
        assertEquals(8350L, Money.convertMinor(100, 83.5))
        assertEquals(0L, Money.convertMinor(0, 83.5))
    }

    @Test fun convertPayersToBaseSumsToTotal() {
        val result = SplitCalculator.convertPayersToBase(10000, mapOf("a" to 3333L, "b" to 1667L), 2.0)
        assertEquals(10000L, result.values.sum())
    }

    @Test fun upiLinkBuildsAndRejectsBadId() {
        val link = UpiLink.build("asha@okaxis", "Asha", 50000, "INR", "Trip settle")
        assertTrue(link!!.startsWith("upi://pay?"))
        assertTrue(link.contains("pa=asha%40okaxis"))
        assertTrue(link.contains("am=500.00"))
        assertEquals(null, UpiLink.build("not-an-upi", "Asha", 100, "INR", "x"))
    }

    @Test fun csvEscaping() {
        assertEquals("\"a\"\"b\"", CsvExporter.escape("a\"b"))
    }

    @Test fun recurringPeriodKeyStable() {
        val at = 1797532200000L // Dec 2026
        val k1 = RecurringSchedule.periodKey("rule1", at, "MONTHLY")
        val k2 = RecurringSchedule.periodKey("rule1", at + 1000, "MONTHLY")
        assertEquals(k1, k2)
        assertTrue(k1.startsWith("rec_rule1_"))
    }

    @Test fun nextRunAdvances() {
        val from = 1797532200000L
        val weekly = RecurringSchedule.nextRunAfter(from, "WEEKLY", 1)
        assertTrue(weekly > from && weekly - from in 6L * 24 * 3600 * 1000..8L * 24 * 3600 * 1000)
        val monthly = RecurringSchedule.nextRunAfter(from, "MONTHLY", 3)
        assertTrue(monthly > weekly)
    }
}
