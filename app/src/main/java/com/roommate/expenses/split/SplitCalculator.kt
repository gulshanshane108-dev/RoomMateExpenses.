package com.roommate.expenses.split

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

object Money {
    fun parseToMinor(text: String, currency: CurrencyInfo): Long? {
        val cleaned = text.trim().replace(",", "")
        if (cleaned.isBlank()) return null
        return try {
            val bd = BigDecimal(cleaned)
            if (bd.signum() < 0) return null
            bd.setScale(currency.minorDigits, RoundingMode.HALF_UP)
                .movePointRight(currency.minorDigits)
                .longValueExact()
        } catch (_: Exception) {
            null
        }
    }

    fun minorToText(minor: Long, currency: CurrencyInfo): String {
        val bd = BigDecimal.valueOf(minor).movePointLeft(currency.minorDigits)
        return bd.setScale(currency.minorDigits).toPlainString()
    }

    fun format(minor: Long, currencyCode: String, signed: Boolean = false): String {
        val c = Currencies.byCode(currencyCode)
        val nf = NumberFormat.getNumberInstance(Locale("en", "IN"))
        nf.minimumFractionDigits = c.minorDigits
        nf.maximumFractionDigits = c.minorDigits
        val absText = nf.format(BigDecimal.valueOf(abs(minor)).movePointLeft(c.minorDigits))
        val sign = when {
            minor < 0 -> "−"
            signed && minor > 0 -> "+"
            else -> ""
        }
        return "$sign${c.symbol}$absText"
    }

    fun convertMinor(minor: Long, rateToBase: Double): Long {
        if (minor == 0L) return 0L
        val rate = if (rateToBase.isFinite() && rateToBase > 0) rateToBase else 1.0
        return (minor.toDouble() * rate).roundToLong()
    }
}

object SplitCalculator {
    /**
     * Computes owed amounts per participant. [totalMinor] is in the unit the
     * caller wants the splits expressed in (we use base-currency minor units).
     * Guarantees the returned values sum exactly to [totalMinor].
     */
    fun calculate(
        totalMinor: Long,
        splitType: SplitType,
        participants: List<String>,
        exactByUid: Map<String, Long> = emptyMap(),
        percentByUid: Map<String, Double> = emptyMap(),
        sharesByUid: Map<String, Long> = emptyMap()
    ): Map<String, Long> {
        require(totalMinor >= 0) { "Amount cannot be negative" }
        val parts = participants.distinct()
        require(parts.isNotEmpty()) { "Select at least one person" }
        return when (splitType) {
            SplitType.EQUAL -> equalSplit(totalMinor, parts)
            SplitType.EXACT -> exactSplit(totalMinor, parts, exactByUid)
            SplitType.PERCENT -> percentSplit(totalMinor, parts, percentByUid)
            SplitType.SHARES -> sharesSplit(totalMinor, parts, sharesByUid)
        }
    }

    /** Validates multiple payers sum to the total (in the same unit) and converts to base units. */
    fun convertPayersToBase(
        totalBaseMinor: Long,
        paidByMinor: Map<String, Long>,
        rateToBase: Double
    ): Map<String, Long> {
        require(paidByMinor.isNotEmpty()) { "Select who paid" }
        require(paidByMinor.values.all { it >= 0 }) { "Paid amounts cannot be negative" }
        val converted = paidByMinor.entries.associate { (uid, v) -> uid to Money.convertMinor(v, rateToBase) }
        return adjustSum(converted, totalBaseMinor)
    }

    /** Adjusts [map] so values sum to [target], fixing the discrepancy on the largest entry. */
    fun adjustSum(map: Map<String, Long>, target: Long): Map<String, Long> {
        if (map.isEmpty()) return map
        val diff = target - map.values.sum()
        if (diff == 0L) return map
        val largest = map.maxByOrNull { it.value }!!.key
        return map.mapValues { (k, v) -> if (k == largest) v + diff else v }
    }

    private fun equalSplit(total: Long, parts: List<String>): Map<String, Long> {
        val n = parts.size
        val base = total / n
        val remainder = (total % n).toInt()
        return parts.mapIndexed { i, uid -> uid to base + if (i < remainder) 1L else 0L }.toMap()
    }

    private fun exactSplit(total: Long, parts: List<String>, exact: Map<String, Long>): Map<String, Long> {
        val result = parts.associateWith { exact[it] ?: 0L }
        require(result.values.all { it >= 0 }) { "Exact amounts cannot be negative" }
        val sum = result.values.sum()
        require(sum == total) {
            val diff = total - sum
            if (diff > 0) "Exact amounts are short of the total by $diff"
            else "Exact amounts exceed the total by ${abs(diff)}"
        }
        return result
    }

    private fun percentSplit(total: Long, parts: List<String>, percent: Map<String, Double>): Map<String, Long> {
        val pct = parts.associateWith { percent[it] ?: 0.0 }
        require(pct.values.all { it >= 0.0 && it.isFinite() }) { "Percentages cannot be negative" }
        val sumPct = pct.values.sum()
        require(abs(sumPct - 100.0) < 0.005) { "Percentages must add up to 100" }
        return largestRemainder(total, parts, parts.map { pct[it]!! / 100.0 })
    }

    private fun sharesSplit(total: Long, parts: List<String>, shares: Map<String, Long>): Map<String, Long> {
        val sh = parts.associateWith { shares[it] ?: 0L }
        require(sh.values.all { it >= 0 }) { "Shares cannot be negative" }
        val totalShares = sh.values.sum()
        require(totalShares > 0) { "Give at least one person a share" }
        return largestRemainder(total, parts, parts.map { sh[it]!!.toDouble() / totalShares.toDouble() })
    }

    private fun largestRemainder(total: Long, parts: List<String>, weights: List<Double>): Map<String, Long> {
        val raw = weights.map { it * total }
        val floors = raw.map { kotlin.math.floor(it).toLong() }.toMutableList()
        var remaining = total - floors.sum()
        val order = raw.mapIndexed { i, r -> i to (r - kotlin.math.floor(r)) }
            .sortedByDescending { it.second }.map { it.first }
        var idx = 0
        while (remaining > 0 && order.isNotEmpty()) {
            floors[order[idx % order.size]] += 1
            remaining--
            idx++
        }
        return parts.mapIndexed { i, uid -> uid to floors[i] }.toMap()
    }
}

object BalanceCalculator {
    fun balances(group: SplitGroupData): List<MemberBalance> {
        val base = group.info.baseCurrency
        val byUid = linkedMapOf<String, MemberBalance>()
        fun bal(uid: String): MemberBalance = byUid.getOrPut(uid) {
            MemberBalance(uid = uid, name = group.memberName(uid))
        }
        group.members.forEach { bal(it.uid) }
        group.expenses.forEach { e ->
            e.paidBy.forEach { (uid, v) -> bal(uid).paidMinor += v }
            e.splits.forEach { (uid, v) -> bal(uid).owedMinor += v }
        }
        group.settlements.forEach { s ->
            val amtBase = Money.convertMinor(s.amountMinor, 1.0) // settlements stored already in base minor
            bal(s.fromUid).settledMinor += amtBase
            bal(s.fromUid).netMinor += amtBase
            bal(s.toUid).netMinor -= amtBase
        }
        byUid.values.forEach { b ->
            b.netMinor += (b.paidMinor - b.owedMinor)
            // net already includes settlement adjustments above; do not double count settledMinor.
        }
        return byUid.values.sortedByDescending { it.netMinor }
    }

    fun balanceFor(group: SplitGroupData, uid: String, balances: List<MemberBalance> = balances(group)): MemberBalance =
        balances.firstOrNull { it.uid == uid } ?: MemberBalance(uid = uid, name = group.memberName(uid))

    fun simplify(balances: List<MemberBalance>): List<DebtTransfer> {
        val creditors = balances.filter { it.netMinor > 0 }.map { it.uid to it.netMinor }.toMutableList()
        val debtors = balances.filter { it.netMinor < 0 }.map { it.uid to -it.netMinor }.toMutableList()
        creditors.sortByDescending { it.second }
        debtors.sortByDescending { it.second }
        val result = mutableListOf<DebtTransfer>()
        var ci = 0
        var di = 0
        while (ci < creditors.size && di < debtors.size) {
            val (cUid, cAmt) = creditors[ci]
            val (dUid, dAmt) = debtors[di]
            val pay = minOf(cAmt, dAmt)
            if (pay > 0) result += DebtTransfer(dUid, cUid, pay)
            creditors[ci] = cUid to (cAmt - pay)
            debtors[di] = dUid to (dAmt - pay)
            if (creditors[ci].second == 0L) ci++
            if (debtors[di].second == 0L) di++
        }
        return result
    }
}

object UpiLink {
    fun build(upiId: String, name: String, amountMinor: Long, currencyCode: String, note: String): String? {
        val id = upiId.trim()
        if (!id.contains("@") || id.contains(" ")) return null
        val c = Currencies.byCode(currencyCode)
        val amountText = Money.minorToText(amountMinor, c)
        val params = linkedMapOf(
            "pa" to id,
            "pn" to name,
            "am" to amountText,
            "cu" to c.code.uppercase(Locale.ROOT),
            "tn" to note.take(80)
        )
        val query = params.entries.joinToString("&") { (k, v) ->
            "$k=${java.net.URLEncoder.encode(v, "UTF-8")}"
        }
        return "upi://pay?$query"
    }
}

object RecurringSchedule {
    fun nextRunAfter(from: Long, frequency: String, interval: Int): Long {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = from }
        val step = interval.coerceIn(1, 12)
        when (frequency.uppercase(Locale.ROOT)) {
            "WEEKLY" -> cal.add(java.util.Calendar.WEEK_OF_YEAR, step)
            "DAILY" -> cal.add(java.util.Calendar.DAY_OF_YEAR, step)
            else -> cal.add(java.util.Calendar.MONTH, step)
        }
        return cal.timeInMillis
    }

    fun periodKey(ruleId: String, at: Long, frequency: String): String {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = at }
        val intervalStep = when (frequency.uppercase(Locale.ROOT)) {
            "WEEKLY" -> "W${cal.get(java.util.Calendar.YEAR)}-${cal.get(java.util.Calendar.WEEK_OF_YEAR)}"
            "DAILY" -> "D${cal.get(java.util.Calendar.YEAR)}-${cal.get(java.util.Calendar.DAY_OF_YEAR)}"
            else -> "M${cal.get(java.util.Calendar.YEAR)}-${cal.get(java.util.Calendar.MONTH) + 1}"
        }
        return "rec_${ruleId}_$intervalStep"
    }
}

object CsvExporter {
    fun escape(value: String): String =
        "\"" + value.replace("\"", "\"\"") + "\""

    fun expensesCsv(group: SplitGroupData): String {
        val sb = StringBuilder()
        sb.appendLine("Date,Description,Category,Amount (${group.info.baseCurrency}),Currency,Paid by,Owed by,Split type,Notes")
        group.expenses.sortedBy { it.date }.forEach { e ->
            val paidBy = e.paidBy.entries.joinToString("; ") { (uid, v) -> "${group.memberName(uid)}: ${Money.format(v, group.info.baseCurrency)}" }
            val owedBy = e.splits.entries.joinToString("; ") { (uid, v) -> "${group.memberName(uid)}: ${Money.format(v, group.info.baseCurrency)}" }
            val date = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(e.date))
            sb.appendLine(
                listOf(date, e.description, e.category, Money.minorToText(e.baseAmountMinor, Currencies.byCode(group.info.baseCurrency)),
                    e.currency, paidBy, owedBy, e.splitType, e.notes).joinToString(",") { escape(it) }
            )
        }
        return sb.toString()
    }

    fun settlementsCsv(group: SplitGroupData): String {
        val sb = StringBuilder()
        sb.appendLine("Date,From,To,Amount (${group.info.baseCurrency}),Method,Note")
        group.settlements.sortedBy { it.date }.forEach { s ->
            val date = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(s.date))
            sb.appendLine(
                listOf(date, group.memberName(s.fromUid), group.memberName(s.toUid),
                    Money.minorToText(s.amountMinor, Currencies.byCode(group.info.baseCurrency)), s.method, s.note)
                    .joinToString(",") { escape(it) }
            )
        }
        return sb.toString()
    }

    fun balancesCsv(group: SplitGroupData, balances: List<MemberBalance>): String {
        val sb = StringBuilder()
        sb.appendLine("Member,Paid,Owed,Settled,Net (${group.info.baseCurrency})")
        balances.forEach { b ->
            val c = group.info.baseCurrency
            sb.appendLine(listOf(b.name, Money.minorToText(b.paidMinor, Currencies.byCode(c)),
                Money.minorToText(b.owedMinor, Currencies.byCode(c)), Money.minorToText(b.settledMinor, Currencies.byCode(c)),
                Money.minorToText(b.netMinor, Currencies.byCode(c))).joinToString(",") { escape(it) })
        }
        return sb.toString()
    }
}
