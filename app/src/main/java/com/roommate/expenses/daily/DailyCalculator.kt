package com.roommate.expenses.daily

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Date-key helpers for the Daily ledger. All keys are local-time strings: day yyyy-MM-dd, month yyyy-MM. */
object DailyDates {
    fun dayKey(at: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(at))
    fun monthKey(at: Long): String = SimpleDateFormat("yyyy-MM", Locale.US).format(Date(at))
    fun todayKey(now: Long = System.currentTimeMillis()): String = dayKey(now)
    fun currentMonthKey(now: Long = System.currentTimeMillis()): String = monthKey(now)

    fun monthKey(year: Int, month0: Int): String = String.format(Locale.US, "%04d-%02d", year, month0 + 1)

    private fun yearMonth(monthKey: String): Pair<Int, Int> {
        val parts = monthKey.split("-")
        val year = parts.getOrNull(0)?.toIntOrNull() ?: 1970
        val month = (parts.getOrNull(1)?.toIntOrNull() ?: 1).coerceIn(1, 12)
        return year to month
    }

    private fun dayParts(dayKey: String): Triple<Int, Int, Int> {
        val parts = dayKey.split("-")
        val year = parts.getOrNull(0)?.toIntOrNull() ?: 1970
        val month = (parts.getOrNull(1)?.toIntOrNull() ?: 1).coerceIn(1, 12)
        val day = (parts.getOrNull(2)?.toIntOrNull() ?: 1).coerceIn(1, 31)
        return Triple(year, month, day)
    }

    private fun calendarOf(year: Int, month1: Int, day: Int): Calendar =
        Calendar.getInstance().apply {
            clear()
            set(year, month1 - 1, day, 12, 0, 0)
        }

    private fun monthCalendar(monthKey: String): Calendar {
        val (year, month) = yearMonth(monthKey)
        return calendarOf(year, month, 1)
    }

    fun daysInMonth(monthKey: String): Int = monthCalendar(monthKey).getActualMaximum(Calendar.DAY_OF_MONTH)

    fun dayKeysInMonth(monthKey: String): List<String> {
        val (year, month) = yearMonth(monthKey)
        val days = daysInMonth(monthKey)
        return (1..days).map { d -> String.format(Locale.US, "%04d-%02d-%02d", year, month, d) }
    }

    /** Monday-first offset of the first day of the month (0 = Monday, 6 = Sunday). */
    fun firstWeekdayOffset(monthKey: String): Int {
        val dow = monthCalendar(monthKey).get(Calendar.DAY_OF_WEEK) // 1 = Sunday, 7 = Saturday
        return (dow + 5) % 7
    }

    fun dayOfMonth(dayKey: String): Int = dayKey.takeLast(2).toIntOrNull() ?: 0

    fun addDays(dayKey: String, delta: Int): String {
        val (year, month, day) = dayParts(dayKey)
        val cal = calendarOf(year, month, day).apply { add(Calendar.DAY_OF_MONTH, delta) }
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    fun shiftMonth(monthKey: String, delta: Int): String {
        val cal = monthCalendar(monthKey).apply { add(Calendar.MONTH, delta) }
        return String.format(Locale.US, "%04d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }

    /** Noon timestamp of [dayKey], used when prefilling date pickers. */
    fun startOfDayMillis(dayKey: String): Long {
        val (year, month, day) = dayParts(dayKey)
        return calendarOf(year, month, day).timeInMillis
    }

    fun monthLabel(monthKey: String): String =
        SimpleDateFormat("MMM yyyy", Locale("en", "IN")).format(monthCalendar(monthKey).time)

    fun dayLabel(dayKey: String): String {
        val (year, month, day) = dayParts(dayKey)
        return SimpleDateFormat("EEE, dd MMM yyyy", Locale("en", "IN")).format(calendarOf(year, month, day).time)
    }
}

data class ServiceMonthBill(
    val service: DailyService,
    val monthKey: String,
    val daysInMonth: Int,
    val chargedDays: Int,
    val baseMinor: Long,
    val missedDates: List<String>,
    val halfDates: List<String>,
    val unmarkedDates: List<String>,
    val deductionMinor: Long,
    val effectiveMinor: Long
) {
    val missedCount: Int get() = missedDates.size
    val halfCount: Int get() = halfDates.size
    val unmarkedCount: Int get() = unmarkedDates.size
}

data class DailyMemberBalance(
    val uid: String = "",
    val name: String = "",
    val shareMinor: Long = 0L,
    val paidMinor: Long = 0L,
    /** Net settlement effect: +amount for the payer, -amount for the receiver. */
    val settledMinor: Long = 0L,
    val netMinor: Long = 0L
)

data class DailyDebt(
    val fromUid: String = "",
    val toUid: String = "",
    val amountMinor: Long = 0L
)

data class DailyMonthBill(
    val monthKey: String = "",
    val daysInMonth: Int = 0,
    val services: List<ServiceMonthBill> = emptyList(),
    val totalMinor: Long = 0L,
    val perMemberShareMinor: Long = 0L,
    val memberCount: Int = 0,
    val balances: List<DailyMemberBalance> = emptyList(),
    val debts: List<DailyDebt> = emptyList()
)

enum class DayMark { NONE, UNMARKED, PARTIAL, DONE, HALF, MISSED }

object DailyCalculator {
    /** Rounds a non-negative fraction numerator / denominator half up. */
    private fun roundDiv(numerator: Long, denominator: Long): Long =
        if (numerator <= 0L || denominator <= 0L) 0L else (numerator + denominator / 2L) / denominator

    /**
     * Bill for one service in one month.
     *
     * - Base charge = monthly rate scaled to the days the service is active in the month
     *   (full rate for a full month, prorated when added/stopped mid-month).
     * - Each MISSED entry deducts one day's share (rate / days in month); HALF deducts half.
     *   Deductions are rounded half up and capped at the base charge.
     * - Unmarked past days are counted as delivered (no deduction) and reported separately.
     *
     * Returns null when the service is not active on any day of the month.
     */
    fun serviceBill(
        service: DailyService,
        monthKey: String,
        entriesByDay: Map<String, Map<String, DailyEntry>>,
        todayKey: String
    ): ServiceMonthBill? {
        val days = DailyDates.daysInMonth(monthKey)
        val dayKeys = DailyDates.dayKeysInMonth(monthKey)
        val activeDates = dayKeys.filter { service.isActiveOn(it) }
        if (activeDates.isEmpty()) return null
        val chargedDays = activeDates.size
        val base = roundDiv(service.monthlyRateMinor.coerceAtLeast(0L) * chargedDays, days.toLong())
        val missed = mutableListOf<String>()
        val half = mutableListOf<String>()
        val unmarked = mutableListOf<String>()
        activeDates.forEach { day ->
            when (entriesByDay[day]?.get(service.id)?.dailyStatus) {
                DailyStatus.MISSED -> missed += day
                DailyStatus.HALF -> half += day
                DailyStatus.DONE -> Unit
                null -> if (day <= todayKey) unmarked += day
            }
        }
        val halfUnits = missed.size * 2L + half.size.toLong()
        // Deduction = rate * halfUnits / (2 * days), rounded half up and capped at the base.
        val deduction = roundDiv(service.monthlyRateMinor.coerceAtLeast(0L) * halfUnits, 2L * days).coerceIn(0L, base)
        return ServiceMonthBill(
            service = service,
            monthKey = monthKey,
            daysInMonth = days,
            chargedDays = chargedDays,
            baseMinor = base,
            missedDates = missed,
            halfDates = half,
            unmarkedDates = unmarked,
            deductionMinor = deduction,
            effectiveMinor = (base - deduction).coerceAtLeast(0L)
        )
    }

    /** Equal split of [totalMinor] across [uids]. Remainder paise go to uids sorted ascending. */
    fun equalShares(totalMinor: Long, uids: List<String>): Map<String, Long> {
        val parts = uids.filter { it.isNotBlank() }.distinct().sorted()
        if (parts.isEmpty()) return emptyMap()
        val total = totalMinor.coerceAtLeast(0L)
        val base = total / parts.size
        val remainder = (total % parts.size).toInt()
        return parts.mapIndexed { i, uid -> uid to base + if (i < remainder) 1L else 0L }.toMap()
    }

    fun monthBill(
        data: DailyRoomData,
        members: List<DailyMember>,
        monthKey: String,
        todayKey: String = DailyDates.todayKey()
    ): DailyMonthBill {
        val days = DailyDates.daysInMonth(monthKey)
        val monthEntries = data.entries.filterKeys { it.startsWith("$monthKey-") }
        val orderedServices = data.services.sortedWith(
            compareBy<DailyService>({ !it.isActive }, { it.createdAt }, { it.name.lowercase(Locale.ROOT) })
        )
        val serviceBills = orderedServices.mapNotNull { serviceBill(it, monthKey, monthEntries, todayKey) }
        val total = serviceBills.sumOf { it.effectiveMinor }

        val activeMembers = members.filter { it.uid.isNotBlank() }.distinctBy { it.uid }
        val shares = equalShares(total, activeMembers.map { it.uid })
        val monthPayments = data.payments[monthKey].orEmpty()
        val monthSettlements = data.settlements[monthKey].orEmpty()

        val names = linkedMapOf<String, String>()
        activeMembers.forEach { names[it.uid] = it.name.ifBlank { "Member" } }

        val paid = linkedMapOf<String, Long>()
        monthPayments.forEach { p ->
            if (p.paidByUid.isBlank() || p.amountMinor <= 0L) return@forEach
            paid[p.paidByUid] = (paid[p.paidByUid] ?: 0L) + p.amountMinor
            if (p.paidByUid !in names) names[p.paidByUid] = "Former member"
        }
        val settled = linkedMapOf<String, Long>()
        monthSettlements.forEach { s ->
            if (s.fromUid.isBlank() || s.toUid.isBlank() || s.fromUid == s.toUid || s.amountMinor <= 0L) return@forEach
            settled[s.fromUid] = (settled[s.fromUid] ?: 0L) + s.amountMinor
            settled[s.toUid] = (settled[s.toUid] ?: 0L) - s.amountMinor
            if (s.fromUid !in names) names[s.fromUid] = "Former member"
            if (s.toUid !in names) names[s.toUid] = "Former member"
        }

        val balances = names.map { (memberUid, name) ->
            val share = shares[memberUid] ?: 0L
            val paidMinor = paid[memberUid] ?: 0L
            val settledMinor = settled[memberUid] ?: 0L
            DailyMemberBalance(
                uid = memberUid,
                name = name,
                shareMinor = share,
                paidMinor = paidMinor,
                settledMinor = settledMinor,
                netMinor = paidMinor - share + settledMinor
            )
        }.sortedWith(compareByDescending<DailyMemberBalance> { it.netMinor }.thenBy { it.name.lowercase(Locale.ROOT) })

        return DailyMonthBill(
            monthKey = monthKey,
            daysInMonth = days,
            services = serviceBills,
            totalMinor = total,
            perMemberShareMinor = if (activeMembers.isEmpty()) 0L else total / activeMembers.size,
            memberCount = activeMembers.size,
            balances = balances,
            debts = simplify(balances)
        )
    }

    /** Greedy settlement minimisation: debtors pay creditors with the largest balances first. */
    fun simplify(balances: List<DailyMemberBalance>): List<DailyDebt> {
        val creditors = balances.filter { it.netMinor > 0 }.map { it.uid to it.netMinor }.toMutableList()
        val debtors = balances.filter { it.netMinor < 0 }.map { it.uid to -it.netMinor }.toMutableList()
        creditors.sortByDescending { it.second }
        debtors.sortByDescending { it.second }
        val result = mutableListOf<DailyDebt>()
        var ci = 0
        var di = 0
        while (ci < creditors.size && di < debtors.size) {
            val (cUid, cAmt) = creditors[ci]
            val (dUid, dAmt) = debtors[di]
            val pay = minOf(cAmt, dAmt)
            if (pay > 0L) result += DailyDebt(fromUid = dUid, toUid = cUid, amountMinor = pay)
            creditors[ci] = cUid to (cAmt - pay)
            debtors[di] = dUid to (dAmt - pay)
            if (creditors[ci].second == 0L) ci++
            if (debtors[di].second == 0L) di++
        }
        return result
    }

    /**
     * Active (day, serviceId) pairs in [monthKey] up to [todayKey] that have no entry yet.
     * Used by "Mark all unmarked days done".
     */
    fun unmarkedTargets(data: DailyRoomData, monthKey: String, todayKey: String): List<Pair<String, String>> {
        val monthEntries = data.entries.filterKeys { it.startsWith("$monthKey-") }
        val services = data.services.sortedWith(
            compareBy<DailyService>({ !it.isActive }, { it.createdAt }, { it.name.lowercase(Locale.ROOT) })
        )
        val result = mutableListOf<Pair<String, String>>()
        DailyDates.dayKeysInMonth(monthKey).filter { it <= todayKey }.forEach { day ->
            services.forEach { service ->
                if (service.isActiveOn(day) && monthEntries[day]?.get(service.id) == null) {
                    result += day to service.id
                }
            }
        }
        return result
    }

    /** Aggregate mark for a calendar cell. Future days and days without services return NONE. */
    fun dayMark(data: DailyRoomData, dayKey: String, todayKey: String): DayMark {
        val services = data.services.filter { it.isActiveOn(dayKey) }
        if (services.isEmpty() || dayKey > todayKey) return DayMark.NONE
        val entries = data.entries[dayKey].orEmpty()
        val statuses = services.map { entries[it.id]?.dailyStatus }
        return when {
            statuses.any { it == DailyStatus.MISSED } -> DayMark.MISSED
            statuses.any { it == DailyStatus.HALF } -> DayMark.HALF
            statuses.all { it == DailyStatus.DONE } -> DayMark.DONE
            statuses.any { it != null } -> DayMark.PARTIAL
            else -> DayMark.UNMARKED
        }
    }
}
