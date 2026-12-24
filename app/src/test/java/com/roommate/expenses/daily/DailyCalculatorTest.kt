package com.roommate.expenses.daily

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale

class DailyCalculatorTest {
    private fun service(
        id: String,
        name: String,
        rate: Long,
        from: String = "",
        until: String = ""
    ) = DailyService(
        id = id,
        name = name,
        monthlyRateMinor = rate,
        activeFromDay = from,
        activeUntilDay = until
    )

    private fun entriesOf(vararg marks: Triple<String, String, DailyStatus>): Map<String, Map<String, DailyEntry>> =
        marks.groupBy({ it.first }, { it.second to DailyEntry(status = it.third.name, updatedBy = "a") })
            .mapValues { (_, list) -> list.toMap() }

    private fun day(dayOfMonth: Int, month: String = "2026-04"): String =
        String.format(Locale.US, "%s-%02d", month, dayOfMonth)

    private val members = listOf(
        DailyMember(uid = "a", name = "Asha", role = "admin"),
        DailyMember(uid = "b", name = "Bala"),
        DailyMember(uid = "c", name = "Chitra")
    )

    /** Milk ₹3,000 + Maid ₹12,000 + free Water; one missed Milk day in April 2026 (30 days). */
    private fun sampleData(settlements: List<DailySettlement> = emptyList()): DailyRoomData {
        val milk = service("milk", "Milk", 300000, from = "2026-04-01")
        val maid = service("maid", "Maid", 1200000, from = "2026-04-01")
        val water = service("water", "Water", 0, from = "2026-04-01")
        val old = service("old", "Old", 5000, from = "2026-03-01", until = "2026-03-31")
        return DailyRoomData(
            services = listOf(old, milk, maid, water),
            entries = entriesOf(Triple("2026-04-10", "milk", DailyStatus.MISSED)),
            payments = mapOf(
                "2026-04" to listOf(
                    DailyPayment(id = "p1", serviceId = "maid", amountMinor = 1200000, paidByUid = "a"),
                    DailyPayment(id = "p2", serviceId = "milk", amountMinor = 290000, paidByUid = "b")
                )
            ),
            settlements = if (settlements.isEmpty()) emptyMap() else mapOf("2026-04" to settlements)
        )
    }

    // ---------- Dates ----------

    @Test fun daysInMonthHandlesLeapAndCommonYears() {
        assertEquals(31, DailyDates.daysInMonth("2026-01"))
        assertEquals(28, DailyDates.daysInMonth("2026-02"))
        assertEquals(30, DailyDates.daysInMonth("2026-04"))
        assertEquals(28, DailyDates.daysInMonth("2100-02")) // century, not a leap year
        assertEquals(29, DailyDates.daysInMonth("2024-02"))
        assertEquals(29, DailyDates.daysInMonth("2000-02")) // divisible by 400, leap year
    }

    @Test fun dateKeyHelpersCrossMonthAndYearBoundaries() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.APRIL, 15, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals("2026-04-15", DailyDates.dayKey(cal.timeInMillis))
        assertEquals("2026-04", DailyDates.monthKey(cal.timeInMillis))
        assertEquals("2026-03-31", DailyDates.addDays("2026-04-01", -1))
        assertEquals("2026-05-01", DailyDates.addDays("2026-04-30", 1))
        assertEquals("2026-02-28", DailyDates.addDays("2026-03-01", -1))
        assertEquals("2024-02-29", DailyDates.addDays("2024-03-01", -1))
        assertEquals("2026-01-01", DailyDates.addDays("2025-12-31", 1))
        assertEquals("2025-12", DailyDates.shiftMonth("2026-01", -1))
        assertEquals("2026-01", DailyDates.shiftMonth("2025-12", 1))
        assertEquals(2, DailyDates.firstWeekdayOffset("2026-04")) // 1 Apr 2026 is a Wednesday
        assertEquals(30, DailyDates.dayKeysInMonth("2026-04").size)
        assertEquals("2026-04-30", DailyDates.dayKeysInMonth("2026-04").last())
        assertEquals(5, DailyDates.dayOfMonth("2026-04-05"))
    }

    @Test fun serviceActivityRangeIsInclusive() {
        val limited = service("milk", "Milk", 30000, from = "2026-04-10", until = "2026-04-20")
        assertFalse(limited.isActive)
        assertFalse(limited.isActiveOn("2026-04-09"))
        assertTrue(limited.isActiveOn("2026-04-10"))
        assertTrue(limited.isActiveOn("2026-04-20"))
        assertFalse(limited.isActiveOn("2026-04-21"))
        val open = service("water", "Water", 1000, from = "2026-04-10")
        assertTrue(open.isActive)
        assertFalse(open.isActiveOn("2026-04-09"))
        assertTrue(open.isActiveOn("2026-04-10"))
        assertTrue(open.isActiveOn("2027-01-01"))
        assertFalse(open.isActiveOn(""))
    }

    // ---------- Service bills ----------

    @Test fun fullMonthDeductsMissedAndHalfDays() {
        val milk = service("milk", "Milk", 31000, from = "2026-01-01")
        val entries = entriesOf(
            Triple("2026-01-05", "milk", DailyStatus.MISSED),
            Triple("2026-01-06", "milk", DailyStatus.HALF)
        )
        val bill = DailyCalculator.serviceBill(milk, "2026-01", entries, todayKey = "2026-02-01")!!
        assertEquals(31, bill.daysInMonth)
        assertEquals(31, bill.chargedDays)
        assertEquals(31000L, bill.baseMinor)
        assertEquals(listOf("2026-01-05"), bill.missedDates)
        assertEquals(listOf("2026-01-06"), bill.halfDates)
        assertEquals(29, bill.unmarkedCount)
        // One day's share = 31000 / 31 = 1000; missed = 1000, half = 500.
        assertEquals(1500L, bill.deductionMinor)
        assertEquals(29500L, bill.effectiveMinor)
    }

    @Test fun halfDayAndMissedDayRoundHalfUp() {
        val milk = service("milk", "Milk", 30000, from = "2025-02-01")
        val half = DailyCalculator.serviceBill(
            milk, "2025-02",
            entriesOf(Triple("2025-02-10", "milk", DailyStatus.HALF)),
            todayKey = "2025-03-01"
        )!!
        assertEquals(28, half.daysInMonth)
        // 30000 * 1 / 56 = 535.71 -> 536
        assertEquals(536L, half.deductionMinor)
        assertEquals(29464L, half.effectiveMinor)

        val missed = DailyCalculator.serviceBill(
            milk, "2025-02",
            entriesOf(Triple("2025-02-10", "milk", DailyStatus.MISSED)),
            todayKey = "2025-03-01"
        )!!
        // 30000 * 2 / 56 = 1071.43 -> 1071
        assertEquals(1071L, missed.deductionMinor)
        assertEquals(28929L, missed.effectiveMinor)
    }

    @Test fun deductionsAreClampedAtBaseCharge() {
        val marks = (1..30).map { d -> Triple(day(d), "milk", DailyStatus.MISSED) }.toTypedArray()
        val bill = DailyCalculator.serviceBill(
            service("milk", "Milk", 30000, from = "2026-04-01"), "2026-04",
            entriesOf(*marks), todayKey = "2026-05-01"
        )!!
        assertEquals(30000L, bill.baseMinor)
        assertEquals(30000L, bill.deductionMinor)
        assertEquals(0L, bill.effectiveMinor)

        val halfMarks = (1..30).map { d -> Triple(day(d), "milk", DailyStatus.HALF) }.toTypedArray()
        val halfBill = DailyCalculator.serviceBill(
            service("milk", "Milk", 30000, from = "2026-04-01"), "2026-04",
            entriesOf(*halfMarks), todayKey = "2026-05-01"
        )!!
        assertEquals(15000L, halfBill.deductionMinor)
        assertEquals(15000L, halfBill.effectiveMinor)
    }

    @Test fun zeroRateServiceBillsZero() {
        val free = service("water", "Water", 0, from = "2026-04-01")
        val bill = DailyCalculator.serviceBill(
            free, "2026-04",
            entriesOf(Triple("2026-04-02", "water", DailyStatus.MISSED)),
            todayKey = "2026-05-01"
        )!!
        assertEquals(0L, bill.baseMinor)
        assertEquals(0L, bill.deductionMinor)
        assertEquals(0L, bill.effectiveMinor)
        assertEquals(1, bill.missedCount)
    }

    @Test fun unmarkedDaysAreCountedAsDeliveredAndFutureDaysAreNotFlagged() {
        val milk = service("milk", "Milk", 30000, from = "2026-04-01")
        val midMonth = DailyCalculator.serviceBill(milk, "2026-04", emptyMap(), todayKey = "2026-04-10")!!
        assertEquals(30, midMonth.chargedDays)
        assertEquals(30000L, midMonth.baseMinor)
        assertEquals(0L, midMonth.deductionMinor)
        assertEquals(30000L, midMonth.effectiveMinor)
        assertEquals(10, midMonth.unmarkedCount)
        assertEquals((1..10).map { day(it) }, midMonth.unmarkedDates)

        val futureMonth = DailyCalculator.serviceBill(milk, "2026-04", emptyMap(), todayKey = "2026-03-31")!!
        assertEquals(0, futureMonth.unmarkedCount)
        assertEquals(30000L, futureMonth.effectiveMinor)

        val finishedMonth = DailyCalculator.serviceBill(milk, "2026-04", emptyMap(), todayKey = "2026-05-02")!!
        assertEquals(30, finishedMonth.unmarkedCount)
        assertEquals(30000L, finishedMonth.effectiveMinor)
    }

    @Test fun midMonthStartProratesBaseAndCountsOnlyActiveDays() {
        val milk = service("milk", "Milk", 30000, from = "2026-04-11")
        val entries = entriesOf(
            Triple("2026-04-10", "milk", DailyStatus.MISSED), // before the service started: ignored
            Triple("2026-04-15", "milk", DailyStatus.MISSED)
        )
        val bill = DailyCalculator.serviceBill(milk, "2026-04", entries, todayKey = "2026-05-01")!!
        assertEquals(30, bill.daysInMonth)
        assertEquals(20, bill.chargedDays)
        assertEquals(20000L, bill.baseMinor) // 20 of 30 days
        assertEquals(listOf("2026-04-15"), bill.missedDates)
        assertEquals(1000L, bill.deductionMinor) // one day's share = 30000 / 30
        assertEquals(19000L, bill.effectiveMinor)
        assertEquals(19, bill.unmarkedCount)
        assertTrue(bill.unmarkedDates.all { it >= "2026-04-11" })
    }

    @Test fun prorationRoundsHalfUp() {
        // February 2026 has 28 days. 15..28 = 14 active days = half the month.
        val halfMonth = service("small", "Small", 1, from = "2026-02-15")
        val halfBill = DailyCalculator.serviceBill(halfMonth, "2026-02", emptyMap(), todayKey = "2026-03-01")!!
        assertEquals(14, halfBill.chargedDays)
        assertEquals(1L, halfBill.baseMinor) // 0.5 paise rounds up

        // 10 of 30 days: 10000 * 10 / 30 = 3333.33 -> 3333
        val third = service("third", "Third", 10000, from = "2026-04-21")
        assertEquals(10, DailyCalculator.serviceBill(third, "2026-04", emptyMap(), "2026-05-01")!!.chargedDays)
        assertEquals(3333L, DailyCalculator.serviceBill(third, "2026-04", emptyMap(), "2026-05-01")!!.baseMinor)

        // 20 of 30 days: 10000 * 20 / 30 = 6666.67 -> 6667
        val twoThirds = service("twothirds", "Two thirds", 10000, from = "2026-04-11")
        assertEquals(6667L, DailyCalculator.serviceBill(twoThirds, "2026-04", emptyMap(), "2026-05-01")!!.baseMinor)
    }

    @Test fun stoppedMidMonthProratesAndInactiveMonthsAreExcluded() {
        val maid = service("maid", "Maid", 31000, from = "2026-03-01", until = "2026-04-10")
        val entries = entriesOf(Triple("2026-04-10", "maid", DailyStatus.MISSED))
        val bill = DailyCalculator.serviceBill(maid, "2026-04", entries, todayKey = "2026-05-01")!!
        assertEquals(10, bill.chargedDays)
        assertEquals(10333L, bill.baseMinor) // 31000 * 10 / 30 = 10333.33
        assertEquals(1033L, bill.deductionMinor) // 31000 * 2 / 60 = 1033.33
        assertEquals(9300L, bill.effectiveMinor)
        assertNull(DailyCalculator.serviceBill(maid, "2026-05", emptyMap(), "2026-06-01"))

        // Service active through the whole previous month was not prorated.
        val march = DailyCalculator.serviceBill(maid, "2026-03", emptyMap(), todayKey = "2026-05-01")!!
        assertEquals(31, march.chargedDays)
        assertEquals(31000L, march.baseMinor)
    }

    @Test fun serviceNotStartedYetIsExcludedFromEarlierMonths() {
        val water = service("water", "Water", 5000, from = "2026-05-01")
        assertNull(DailyCalculator.serviceBill(water, "2026-04", emptyMap(), todayKey = "2026-05-02"))
        val may = DailyCalculator.serviceBill(water, "2026-05", emptyMap(), todayKey = "2026-05-02")!!
        assertEquals(31, may.chargedDays)
        assertEquals(5000L, may.baseMinor)
    }

    // ---------- Shares & debts ----------

    @Test fun equalSharesDistributeRemainderDeterministically() {
        assertEquals(
            mapOf("a" to 34L, "b" to 33L, "c" to 33L),
            DailyCalculator.equalShares(100, listOf("c", "a", "b"))
        )
        val shares = DailyCalculator.equalShares(1490000, listOf("c", "a", "b"))
        assertEquals(496667L, shares["a"])
        assertEquals(496667L, shares["b"])
        assertEquals(496666L, shares["c"])
        assertEquals(1490000L, shares.values.sum())
        assertEquals(emptyMap<String, Long>(), DailyCalculator.equalShares(100, emptyList()))
        assertEquals(5L, DailyCalculator.equalShares(5, listOf("a", "b")).values.sum())
        assertEquals(0L, DailyCalculator.equalShares(-50, listOf("a", "b")).values.sum())
    }

    @Test fun monthBillSplitsTotalAndShowsWhoOwesWhom() {
        val bill = DailyCalculator.monthBill(sampleData(), members, "2026-04", todayKey = "2026-05-01")
        assertEquals(30, bill.daysInMonth)
        assertEquals(3, bill.memberCount)
        // Stopped "Old" service is excluded; active services sort by name: Maid, Milk, Water.
        assertEquals(listOf("maid", "milk", "water"), bill.services.map { it.service.id })
        val milkBill = bill.services.first { it.service.id == "milk" }
        assertEquals(290000L, milkBill.effectiveMinor)
        assertEquals(10000L, milkBill.deductionMinor)
        assertEquals(1200000L, bill.services.first { it.service.id == "maid" }.effectiveMinor)
        assertEquals(1490000L, bill.totalMinor)
        assertEquals(496666L, bill.perMemberShareMinor)

        val byUid = bill.balances.associateBy { it.uid }
        assertEquals(496667L, byUid.getValue("a").shareMinor)
        assertEquals(1200000L, byUid.getValue("a").paidMinor)
        assertEquals(703333L, byUid.getValue("a").netMinor)
        assertEquals(-206667L, byUid.getValue("b").netMinor)
        assertEquals(496666L, byUid.getValue("c").shareMinor)
        assertEquals(-496666L, byUid.getValue("c").netMinor)
        // Balances sorted by net descending.
        assertEquals(listOf("a", "b", "c"), bill.balances.map { it.uid })

        assertEquals(
            listOf(
                DailyDebt(fromUid = "c", toUid = "a", amountMinor = 496666),
                DailyDebt(fromUid = "b", toUid = "a", amountMinor = 206667)
            ),
            bill.debts
        )
    }

    @Test fun partialAndFullSettlementsReduceDebts() {
        val partial = DailyCalculator.monthBill(
            sampleData(listOf(DailySettlement(id = "s1", fromUid = "c", toUid = "a", amountMinor = 496666))),
            members, "2026-04", todayKey = "2026-05-01"
        )
        val partialByUid = partial.balances.associateBy { it.uid }
        assertEquals(206667L, partialByUid.getValue("a").netMinor)
        assertEquals(-206667L, partialByUid.getValue("b").netMinor)
        assertEquals(0L, partialByUid.getValue("c").netMinor)
        assertEquals(listOf(DailyDebt(fromUid = "b", toUid = "a", amountMinor = 206667)), partial.debts)

        val full = DailyCalculator.monthBill(
            sampleData(
                listOf(
                    DailySettlement(id = "s1", fromUid = "c", toUid = "a", amountMinor = 496666),
                    DailySettlement(id = "s2", fromUid = "b", toUid = "a", amountMinor = 206667)
                )
            ),
            members, "2026-04", todayKey = "2026-05-01"
        )
        assertTrue(full.balances.all { it.netMinor == 0L })
        assertTrue(full.debts.isEmpty())
    }

    @Test fun simplifyMinimisesTransfersAcrossMultipleCreditorsAndDebtors() {
        val debts = DailyCalculator.simplify(
            listOf(
                DailyMemberBalance(uid = "a", name = "A", netMinor = 700),
                DailyMemberBalance(uid = "b", name = "B", netMinor = 300),
                DailyMemberBalance(uid = "c", name = "C", netMinor = -600),
                DailyMemberBalance(uid = "d", name = "D", netMinor = -400),
                DailyMemberBalance(uid = "e", name = "E", netMinor = 0)
            )
        )
        assertEquals(
            setOf(
                DailyDebt(fromUid = "c", toUid = "a", amountMinor = 600),
                DailyDebt(fromUid = "d", toUid = "a", amountMinor = 100),
                DailyDebt(fromUid = "d", toUid = "b", amountMinor = 300)
            ),
            debts.toSet()
        )
        assertEquals(1000L, debts.sumOf { it.amountMinor })
        assertTrue(DailyCalculator.simplify(emptyList()).isEmpty())
    }

    @Test fun paymentByFormerMemberIsStillCounted() {
        val base = sampleData()
        val data = base.copy(
            payments = mapOf(
                "2026-04" to base.payments.getValue("2026-04") + DailyPayment(
                    id = "p3", serviceId = "milk", amountMinor = 100000, paidByUid = "d"
                )
            )
        )
        val bill = DailyCalculator.monthBill(data, members, "2026-04", todayKey = "2026-05-01")
        val former = bill.balances.first { it.uid == "d" }
        assertEquals("Former member", former.name)
        assertEquals(0L, former.shareMinor)
        assertEquals(100000L, former.paidMinor)
        assertEquals(100000L, former.netMinor)
        // Balances still sum to payments minus the total bill.
        assertEquals(100000L, bill.balances.sumOf { it.netMinor })
    }

    @Test fun invalidPaymentsAndSettlementsAreIgnored() {
        val data = DailyRoomData(
            services = listOf(service("milk", "Milk", 3000, from = "2026-04-01")),
            payments = mapOf(
                "2026-04" to listOf(
                    DailyPayment(id = "bad-amount", amountMinor = 0, paidByUid = "a"),
                    DailyPayment(id = "bad-payer", amountMinor = 500, paidByUid = "")
                )
            ),
            settlements = mapOf(
                "2026-04" to listOf(
                    DailySettlement(id = "self", fromUid = "b", toUid = "b", amountMinor = 100),
                    DailySettlement(id = "blank", fromUid = "", toUid = "a", amountMinor = 100),
                    DailySettlement(id = "zero", fromUid = "b", toUid = "a", amountMinor = 0)
                )
            )
        )
        val bill = DailyCalculator.monthBill(data, members, "2026-04", todayKey = "2026-05-01")
        assertEquals(3000L, bill.totalMinor)
        assertTrue(bill.balances.all { it.paidMinor == 0L && it.settledMinor == 0L })
    }

    // ---------- Unmarked helpers & calendar marks ----------

    @Test fun unmarkedTargetsFindOnlyMissingPastActiveEntries() {
        val milk = service("milk", "Milk", 30000, from = "2026-04-10")
        val maid = service("maid", "Maid", 60000, from = "2026-04-01")
        val data = DailyRoomData(
            services = listOf(milk, maid),
            entries = entriesOf(
                Triple("2026-04-11", "milk", DailyStatus.DONE),
                Triple("2026-04-12", "milk", DailyStatus.MISSED),
                Triple("2026-04-12", "maid", DailyStatus.HALF),
                Triple("2026-04-13", "maid", DailyStatus.DONE),
                Triple("2026-04-13", "milk", DailyStatus.DONE)
            )
        )
        val targets = DailyCalculator.unmarkedTargets(data, "2026-04", todayKey = "2026-04-13")
        // Maid is missing 1..11, Milk is missing only day 10 (active from the 10th; 11-13 marked).
        assertEquals(12, targets.size)
        assertEquals("2026-04-01" to "maid", targets.first())
        assertEquals("2026-04-10" to "maid", targets[9])
        assertEquals("2026-04-10" to "milk", targets[10])
        assertEquals("2026-04-11" to "maid", targets.last())
        assertTrue(targets.none { it.first >= "2026-04-12" })
        assertTrue(targets.none { it.second == "milk" && it.first != "2026-04-10" })

        // Future month has no past days to fill in.
        assertEquals(emptyList<Pair<String, String>>(), DailyCalculator.unmarkedTargets(data, "2026-05", "2026-04-13"))
    }

    @Test fun unmarkedTargetsSkipStoppedAndInactiveServices() {
        val stopped = service("old", "Old", 5000, from = "2026-04-01", until = "2026-04-05")
        val future = service("new", "New", 5000, from = "2026-04-20")
        val data = DailyRoomData(services = listOf(stopped, future))
        assertEquals(
            listOf("2026-04-01" to "old", "2026-04-02" to "old", "2026-04-03" to "old", "2026-04-04" to "old", "2026-04-05" to "old"),
            DailyCalculator.unmarkedTargets(data, "2026-04", todayKey = "2026-04-10")
        )
    }

    @Test fun dayMarkAggregatesAllActiveServices() {
        val milk = service("milk", "Milk", 30000, from = "2026-04-01")
        val maid = service("maid", "Maid", 60000, from = "2026-04-01")
        val data = DailyRoomData(
            services = listOf(milk, maid),
            entries = entriesOf(
                Triple("2026-04-01", "milk", DailyStatus.DONE),
                Triple("2026-04-01", "maid", DailyStatus.DONE),
                Triple("2026-04-02", "milk", DailyStatus.DONE),
                Triple("2026-04-02", "maid", DailyStatus.HALF),
                Triple("2026-04-03", "milk", DailyStatus.DONE),
                Triple("2026-04-03", "maid", DailyStatus.MISSED),
                Triple("2026-04-04", "milk", DailyStatus.DONE)
            )
        )
        val today = "2026-04-06"
        assertEquals(DayMark.DONE, DailyCalculator.dayMark(data, "2026-04-01", today))
        assertEquals(DayMark.HALF, DailyCalculator.dayMark(data, "2026-04-02", today))
        assertEquals(DayMark.MISSED, DailyCalculator.dayMark(data, "2026-04-03", today))
        assertEquals(DayMark.PARTIAL, DailyCalculator.dayMark(data, "2026-04-04", today))
        assertEquals(DayMark.UNMARKED, DailyCalculator.dayMark(data, "2026-04-05", today))
        assertEquals(DayMark.NONE, DailyCalculator.dayMark(data, "2026-04-07", today)) // future day stays locked

        // A day with no active services shows as empty (disabled) even when it has old entries.
        val lateStart = data.copy(services = listOf(milk.copy(activeFromDay = "2026-04-05"), maid.copy(activeFromDay = "2026-04-05")))
        assertEquals(DayMark.NONE, DailyCalculator.dayMark(lateStart, "2026-04-02", today))
    }
}
