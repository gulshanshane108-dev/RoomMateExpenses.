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

    // ---------- Helpers for group-level tests ----------
    private fun sampleGroup(
        simplify: Boolean = false,
        expenses: List<SplitExpense> = emptyList(),
        settlements: List<Settlement> = emptyList()
    ) = SplitGroupData(
        id = "g1",
        info = SplitGroupInfo(name = "Flat", baseCurrency = "INR", simplifyDebts = simplify),
        members = listOf(
            SplitMember(uid = "a", name = "Asha"),
            SplitMember(uid = "b", name = "Bala"),
            SplitMember(uid = "c", name = "Chitra"),
            SplitMember(uid = "d", name = "Dev")
        ),
        expenses = expenses,
        settlements = settlements
    )

    private fun List<DebtTransfer>.keyed() = map { "${it.fromUid}->${it.toUid}" to it.amountMinor }.toSet()

    // ---------- Simplify OFF: true pairwise debts ----------
    @Test fun pairwiseDebtsKeepOriginalCreditorsUnlikeSimplified() {
        val g = sampleGroup(
            simplify = false,
            expenses = listOf(
                SplitExpense(
                    id = "e1", description = "Dinner", baseAmountMinor = 900,
                    paidBy = mapOf("a" to 900L),
                    splits = mapOf("a" to 300L, "b" to 300L, "c" to 300L)
                ),
                SplitExpense(
                    id = "e2", description = "Cab", baseAmountMinor = 200,
                    paidBy = mapOf("b" to 200L),
                    splits = mapOf("b" to 100L, "c" to 100L)
                )
            )
        )
        // b owes a 300, c owes a 300, c owes b 100 — c must not be redirected to a.
        val pairwise = BalanceCalculator.debts(g)
        assertEquals(setOf("b->a" to 300L, "c->a" to 300L, "c->b" to 100L), pairwise.keyed())
        assertEquals(700L, pairwise.sumOf { it.amountMinor })

        // With simplify ON the same balances collapse to b->a 200 and c->a 400.
        val simplified = BalanceCalculator.debts(g.copy(info = g.info.copy(simplifyDebts = true)))
        assertEquals(setOf("b->a" to 200L, "c->a" to 400L), simplified.keyed())
        // Simplified settles the net balances (600); pairwise keeps the gross pair transfers (700).
        assertEquals(700L, pairwise.sumOf { it.amountMinor })
        assertEquals(600L, simplified.sumOf { it.amountMinor })
    }

    @Test fun pairwiseDebtsApplySettlementsAndFlipWhenOverpaid() {
        val expense = SplitExpense(
            id = "e1", baseAmountMinor = 1000,
            paidBy = mapOf("a" to 1000L),
            splits = mapOf("a" to 500L, "b" to 500L)
        )
        val partial = sampleGroup(
            expenses = listOf(expense),
            settlements = listOf(Settlement(id = "s1", fromUid = "b", toUid = "a", amountMinor = 200L))
        )
        // b still owes a 300.
        assertEquals(setOf("b->a" to 300L), BalanceCalculator.pairwiseDebts(partial).keyed())
        assertEquals(-300L, BalanceCalculator.balances(partial).first { it.uid == "b" }.netMinor)

        val overpaid = sampleGroup(
            expenses = listOf(expense),
            settlements = listOf(Settlement(id = "s2", fromUid = "b", toUid = "a", amountMinor = 600L))
        )
        // b overpaid by 100, so the pair flips: a now owes b 100.
        assertEquals(setOf("a->b" to 100L), BalanceCalculator.pairwiseDebts(overpaid).keyed())
        assertEquals(100L, BalanceCalculator.balances(overpaid).first { it.uid == "b" }.netMinor)
        assertEquals(0L, BalanceCalculator.balances(overpaid).sumOf { it.netMinor })
    }

    @Test fun pairwiseDebtsAllocateMultiPayerExpenseProportionally() {
        // a paid 600 and b paid 400 of a 1000 bill shared equally: b owes a 100.
        val g = sampleGroup(
            expenses = listOf(
                SplitExpense(
                    id = "e1", baseAmountMinor = 1000,
                    paidBy = mapOf("a" to 600L, "b" to 400L),
                    splits = mapOf("a" to 500L, "b" to 500L)
                )
            )
        )
        assertEquals(setOf("b->a" to 100L), BalanceCalculator.pairwiseDebts(g).keyed())
        val balances = BalanceCalculator.balances(g)
        assertEquals(100L, balances.first { it.uid == "a" }.netMinor)
        assertEquals(-100L, balances.first { it.uid == "b" }.netMinor)
    }

    @Test fun pairwiseDebtsCancelOpposingPairsAndRoundExactly() {
        // a pays 100 for a,b; b pays 100 for a,b → debts cancel completely.
        val cancel = sampleGroup(
            expenses = listOf(
                SplitExpense(id = "e1", baseAmountMinor = 100, paidBy = mapOf("a" to 100L), splits = mapOf("a" to 50L, "b" to 50L)),
                SplitExpense(id = "e2", baseAmountMinor = 100, paidBy = mapOf("b" to 100L), splits = mapOf("a" to 50L, "b" to 50L))
            )
        )
        assertTrue(BalanceCalculator.pairwiseDebts(cancel).isEmpty())
        assertTrue(BalanceCalculator.balances(cancel).all { it.netMinor == 0L })

        // 100 split three ways: 34/33/33 owed; pairwise debts must sum to the 100 paid.
        val uneven = sampleGroup(
            expenses = listOf(
                SplitExpense(
                    id = "e1", baseAmountMinor = 100, paidBy = mapOf("a" to 100L),
                    splits = mapOf("a" to 34L, "b" to 33L, "c" to 33L)
                )
            )
        )
        val debts = BalanceCalculator.pairwiseDebts(uneven)
        assertEquals(setOf("b->a" to 33L, "c->a" to 33L), debts.keyed())
        assertEquals(66L, debts.sumOf { it.amountMinor })
        assertEquals(0L, BalanceCalculator.balances(uneven).sumOf { it.netMinor })
    }

    // ---------- Multi-currency minor units ----------
    @Test fun convertMinorRespectsCurrencyMinorDigits() {
        // 500 JPY (0 digits) at 0.56 → ₹280.00 (2 digits) = 28000 paise.
        assertEquals(28000L, Money.convertMinor(500, 0.56, 0, 2))
        // $10.00 (2 digits) at 150 → ¥1500 (0 digits) = 1500.
        assertEquals(1500L, Money.convertMinor(1000, 150.0, 2, 0))
        // ₹10,000.00 → USD at 83.5 (2 → 2 digits).
        assertEquals(11976L, Money.convertMinor(1_000_000, 1.0 / 83.5, 2, 2))
        // Zero stays zero regardless of rate.
        assertEquals(0L, Money.convertMinor(0, 83.5, 0, 2))
    }

    @Test fun convertPayersToBaseHandlesDifferentMinorDigits() {
        // Rule in JPY: 5,000 JPY paid as 3,000 + 2,000 at 0.56 → base ₹2,800.00.
        val jpy = SplitCalculator.convertPayersToBase(280000, mapOf("a" to 3000L, "b" to 2000L), 0.56, 0, 2)
        assertEquals(mapOf("a" to 168000L, "b" to 112000L), jpy)
        assertEquals(280000L, jpy.values.sum())

        // Rounding remainder is fixed on the largest payer so the sum matches the total exactly.
        val rounded = SplitCalculator.convertPayersToBase(15000, mapOf("a" to 3333L, "b" to 3333L, "c" to 3334L), 1.5, 2, 2)
        assertEquals(15000L, rounded.values.sum())
        assertEquals(mapOf("a" to 5000L, "b" to 5000L, "c" to 5000L), rounded)

        var threw = false
        try {
            SplitCalculator.convertPayersToBase(1000, emptyMap(), 1.0)
        } catch (_: IllegalArgumentException) { threw = true }
        assertTrue(threw)
    }

    // ---------- UPI links ----------
    @Test fun upiLinkRejectsNonInrZeroAmountAndInvalidIds() {
        assertEquals(null, UpiLink.build("asha@okaxis", "Asha", 100, "USD", "x"))
        assertEquals(null, UpiLink.build("asha@okaxis", "Asha", 100, "JPY", "x"))
        assertEquals(null, UpiLink.build("asha@okaxis", "Asha", 0, "INR", "x"))
        assertEquals(null, UpiLink.build("", "Asha", 100, "INR", "x"))
        assertEquals(null, UpiLink.build("asha@", "Asha", 100, "INR", "x"))
        assertEquals(null, UpiLink.build("@okaxis", "Asha", 100, "INR", "x"))
        val link = UpiLink.build("  Asha.K@okaxis ", "Asha Rao", 12345, "inr", "Trip settle")
        assertTrue(link != null && link.startsWith("upi://pay?"))
        assertTrue(link!!.contains("pa=Asha.K%40okaxis"))
        assertTrue(link.contains("am=123.45"))
        assertTrue(link.contains("cu=INR"))
    }

    // ---------- Formatting / CSV ----------
    @Test fun moneyFormattingUsesPerCurrencyLocaleAndSigns() {
        assertEquals("₹1,234.56", Money.format(123456, "INR"))
        assertEquals("$1,234.56", Money.format(123456, "USD"))
        assertEquals("−$5.00", Money.format(-500, "USD"))
        assertEquals("+$5.00", Money.format(500, "USD", signed = true))
        assertEquals("¥500", Money.format(500, "JPY"))
        assertEquals("1234.56", Money.minorToText(123456, Currencies.byCode("INR")))
        assertEquals("500", Money.minorToText(500, Currencies.byCode("JPY")))
        assertEquals(12L, Money.parseToMinor("12.4", Currencies.byCode("JPY")))
    }

    @Test fun settlementsCsvAlwaysReportsBaseCurrency() {
        val g = sampleGroup(
            settlements = listOf(
                Settlement(id = "s1", fromUid = "b", toUid = "a", amountMinor = 150000L, currency = "USD", method = "Cash", note = "note, with comma")
            )
        )
        val csv = CsvExporter.settlementsCsv(g)
        assertTrue(csv.contains("Amount (INR)"))
        assertTrue(csv.contains("\"1500.00\""))
        assertTrue(!csv.contains("USD"))
        assertTrue(csv.contains("\"note, with comma\""))
        assertTrue(csv.contains("\"Bala\""))
    }

    // ---------- Membership history ----------
    @Test fun membersWhoLeftStayInHistoryWithTheirName() {
        val base = sampleGroup()
        val withLeft = base.copy(members = base.members.map { if (it.uid == "b") it.copy(leftAt = 1700000000000L) else it })
        assertEquals(3, withLeft.activeMembers.size)
        assertTrue(!withLeft.isActiveMember("b"))
        assertTrue(withLeft.isActiveMember("a"))
        assertEquals("Bala", withLeft.memberName("b"))
        assertEquals("Member", withLeft.memberName("unknown"))
    }

    @Test fun balancesIncludeLeftMembersButOnlyActiveMembersAreSeeded() {
        val base = sampleGroup(
            expenses = listOf(
                SplitExpense(id = "e1", baseAmountMinor = 100, paidBy = mapOf("a" to 100L), splits = mapOf("a" to 50L, "b" to 50L))
            )
        )
        // Both b (in an expense) and d (no activity) have left.
        val withLeft = base.copy(members = base.members.map {
            if (it.uid == "b" || it.uid == "d") it.copy(leftAt = 999L) else it
        })
        val balances = BalanceCalculator.balances(withLeft)
        // b still appears because of the expense, keeping their name.
        assertEquals("Bala", balances.first { it.uid == "b" }.name)
        // d left and has no expenses/settlements, so not seeded. Active c is seeded with zero.
        assertTrue(balances.none { it.uid == "d" })
        assertTrue(balances.any { it.uid == "c" && it.netMinor == 0L })
        assertEquals(0L, balances.sumOf { it.netMinor })
    }

    // ---------- Recurring schedule ----------
    @Test fun recurringScheduleClampsMonthEndDate() {
        val jan31 = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.JANUARY, 31, 12, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val next = RecurringSchedule.nextRunAfter(jan31, "MONTHLY", 1)
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = next }
        assertEquals(2026, cal.get(java.util.Calendar.YEAR))
        assertEquals(java.util.Calendar.FEBRUARY, cal.get(java.util.Calendar.MONTH))
        assertEquals(28, cal.get(java.util.Calendar.DAY_OF_MONTH))
        assertEquals(12, cal.get(java.util.Calendar.HOUR_OF_DAY))
    }

    private fun localNoon(year: Int, month: Int, day: Int): Long =
        java.util.Calendar.getInstance().apply {
            set(year, month, day, 12, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test fun recurringPeriodKeysGroupByFrequency() {
        val at = localNoon(2026, java.util.Calendar.JUNE, 10) // Wednesday
        val dailyA = RecurringSchedule.periodKey("r1", at, "DAILY")
        val dailyB = RecurringSchedule.periodKey("r1", at + 60 * 60 * 1000L, "DAILY")
        assertEquals(dailyA, dailyB)
        assertTrue(dailyA.startsWith("rec_r1_D"))
        assertTrue(RecurringSchedule.periodKey("r1", at, "WEEKLY").startsWith("rec_r1_W"))
        assertTrue(RecurringSchedule.periodKey("r1", at, "MONTHLY").startsWith("rec_r1_M"))
        assertEquals(
            RecurringSchedule.periodKey("r1", localNoon(2026, java.util.Calendar.JUNE, 10), "MONTHLY"),
            RecurringSchedule.periodKey("r1", localNoon(2026, java.util.Calendar.JUNE, 20), "MONTHLY")
        )
        // A day later in the same week keeps the same weekly key (Wed → Thu).
        assertEquals(
            RecurringSchedule.periodKey("r1", at, "WEEKLY"),
            RecurringSchedule.periodKey("r1", localNoon(2026, java.util.Calendar.JUNE, 11), "WEEKLY")
        )
        // A different month gets a different key.
        assertTrue(
            RecurringSchedule.periodKey("r1", at, "MONTHLY") !=
                RecurringSchedule.periodKey("r1", localNoon(2026, java.util.Calendar.JULY, 10), "MONTHLY")
        )
    }
}
