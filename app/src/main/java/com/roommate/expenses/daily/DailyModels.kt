package com.roommate.expenses.daily

enum class DailyStatus { DONE, HALF, MISSED }

data class DailyService(
    var id: String = "",
    var name: String = "",
    /** Monthly charge in paise when the service runs for the whole month. */
    var monthlyRateMinor: Long = 0L,
    /** Free-form hint shown with the service, e.g. "1 litre" or "1 visit". */
    var unitLabel: String = "day",
    /** First day charged (inclusive, yyyy-MM-dd). Blank means always. */
    var activeFromDay: String = "",
    /** Last day charged (inclusive, yyyy-MM-dd). Blank while the service is active. */
    var activeUntilDay: String = "",
    var createdBy: String = "",
    var createdAt: Long = 0L,
    var updatedBy: String = "",
    var updatedAt: Long = 0L
) {
    val isActive: Boolean get() = activeUntilDay.isBlank()

    fun isActiveOn(dayKey: String): Boolean =
        dayKey.isNotBlank() &&
            (activeFromDay.isBlank() || dayKey >= activeFromDay) &&
            (activeUntilDay.isBlank() || dayKey <= activeUntilDay)
}

data class DailyEntry(
    var status: String = DailyStatus.DONE.name,
    var note: String = "",
    var updatedBy: String = "",
    var updatedAt: Long = 0L
) {
    val dailyStatus: DailyStatus? get() = try { DailyStatus.valueOf(status) } catch (_: Exception) { null }
}

data class DailyPayment(
    var id: String = "",
    var serviceId: String = "",
    var amountMinor: Long = 0L,
    var paidByUid: String = "",
    var paidAt: Long = 0L,
    var note: String = "",
    var createdBy: String = "",
    var createdAt: Long = 0L
)

data class DailySettlement(
    var id: String = "",
    var fromUid: String = "",
    var toUid: String = "",
    var amountMinor: Long = 0L,
    var date: Long = 0L,
    var note: String = "",
    var createdBy: String = "",
    var createdAt: Long = 0L
)

/** Room member as needed by the Daily ledger (role admin = room creator). */
data class DailyMember(
    var uid: String = "",
    var name: String = "",
    var role: String = "member"
) {
    val isAdmin: Boolean get() = role == "admin"
}

data class DailyRoomData(
    var services: List<DailyService> = emptyList(),
    /** dayKey (yyyy-MM-dd) -> serviceId -> entry */
    var entries: Map<String, Map<String, DailyEntry>> = emptyMap(),
    /** monthKey (yyyy-MM) -> payments */
    var payments: Map<String, List<DailyPayment>> = emptyMap(),
    /** monthKey (yyyy-MM) -> settlements */
    var settlements: Map<String, List<DailySettlement>> = emptyMap(),
    var seeded: Boolean = false
)
