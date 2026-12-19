package com.roommate.expenses.split

enum class SplitType { EQUAL, EXACT, PERCENT, SHARES }

data class CurrencyInfo(val code: String, val symbol: String, val minorDigits: Int)

object Currencies {
    val ALL = listOf(
        CurrencyInfo("INR", "₹", 2),
        CurrencyInfo("USD", "$", 2),
        CurrencyInfo("EUR", "€", 2),
        CurrencyInfo("GBP", "£", 2),
        CurrencyInfo("AED", "د.إ", 2),
        CurrencyInfo("JPY", "¥", 0),
        CurrencyInfo("AUD", "A$", 2),
        CurrencyInfo("CAD", "C$", 2),
        CurrencyInfo("SGD", "S$", 2)
    )
    fun byCode(code: String): CurrencyInfo = ALL.firstOrNull { it.code.equals(code, true) } ?: ALL[0]
}

data class SplitGroupInfo(
    var name: String = "",
    var createdBy: String = "",
    var createdAt: Long = 0L,
    var baseCurrency: String = "INR",
    var simplifyDebts: Boolean = true,
    var inviteCode: String = "",
    var archived: Boolean = false
)

data class SplitMember(
    var uid: String = "",
    var name: String = "",
    var upiId: String = "",
    var role: String = "member",
    var joinedAt: Long = 0L
)

data class SplitExpense(
    var id: String = "",
    var description: String = "",
    var category: String = "Other",
    var date: Long = System.currentTimeMillis(),
    var notes: String = "",
    var currency: String = "INR",
    var exchangeRateToBase: Double = 1.0,
    var amountMinor: Long = 0L,
    var baseAmountMinor: Long = 0L,
    var splitType: String = SplitType.EQUAL.name,
    var paidBy: Map<String, Long> = emptyMap(),
    var splits: Map<String, Long> = emptyMap(),
    var createdBy: String = "",
    var createdAt: Long = 0L,
    var updatedAt: Long = 0L,
    var receiptUrl: String = "",
    var receiptPath: String = "",
    var recurringId: String = ""
)

data class Settlement(
    var id: String = "",
    var fromUid: String = "",
    var toUid: String = "",
    var amountMinor: Long = 0L,
    var currency: String = "INR",
    var date: Long = System.currentTimeMillis(),
    var method: String = "Cash",
    var note: String = "",
    var createdBy: String = "",
    var createdAt: Long = 0L
)

data class RecurringRule(
    var id: String = "",
    var title: String = "",
    var amountMinor: Long = 0L,
    var currency: String = "INR",
    var exchangeRateToBase: Double = 1.0,
    var paidByUid: String = "",
    var splitType: String = SplitType.EQUAL.name,
    var participants: List<String> = emptyList(),
    var exactByUid: Map<String, Long> = emptyMap(),
    var percentByUid: Map<String, Double> = emptyMap(),
    var sharesByUid: Map<String, Long> = emptyMap(),
    var category: String = "Bills",
    var frequency: String = "MONTHLY",
    var interval: Int = 1,
    var nextRunAt: Long = System.currentTimeMillis(),
    var lastRunAt: Long = 0L,
    var active: Boolean = true,
    var createdBy: String = "",
    var createdAt: Long = 0L
)

data class GroupActivity(
    var id: String = "",
    var type: String = "",
    var actorUid: String = "",
    var actorName: String = "",
    var at: Long = 0L,
    var refId: String = "",
    var summary: String = ""
)

data class SplitGroupData(
    var id: String = "",
    var info: SplitGroupInfo = SplitGroupInfo(),
    var members: List<SplitMember> = emptyList(),
    var expenses: List<SplitExpense> = emptyList(),
    var settlements: List<Settlement> = emptyList(),
    var recurring: List<RecurringRule> = emptyList(),
    var activity: List<GroupActivity> = emptyList()
) {
    fun memberName(uid: String): String = members.firstOrNull { it.uid == uid }?.name?.takeIf { it.isNotBlank() } ?: "Member"
    fun member(uid: String): SplitMember? = members.firstOrNull { it.uid == uid }
}

data class MemberBalance(
    var uid: String = "",
    var name: String = "",
    var paidMinor: Long = 0L,
    var owedMinor: Long = 0L,
    var settledMinor: Long = 0L,
    var netMinor: Long = 0L
)

data class DebtTransfer(
    var fromUid: String = "",
    var toUid: String = "",
    var amountMinor: Long = 0L
)
