package com.roommate.expenses.daily

import android.app.DatePickerDialog
import android.content.Context
import android.widget.DatePicker
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import com.roommate.expenses.split.Currencies
import com.roommate.expenses.split.Money
import java.util.Calendar
import kotlin.math.abs

private val DailyPurple = Color(0xFF6C4AB0)
private val DailyPale = Color(0xFFF1EBFA)
private val DoneGreen = Color(0xFF1B7A43)
private val DonePale = Color(0xFFE7F4EC)
private val HalfAmber = Color(0xFF9A6400)
private val HalfPale = Color(0xFFFFF3DF)
private val MissedRed = Color(0xFFB3261E)
private val MissedPale = Color(0xFFFBE9E7)
private val UnmarkedGrey = Color(0xFF6B6B6B)
private val UnmarkedPale = Color(0xFFEFEFEF)
private val Inr = "INR"

private fun inr(minor: Long): String = Money.format(minor, Inr)

private fun statusLabel(status: DailyStatus?): String = when (status) {
    DailyStatus.DONE -> "Done"
    DailyStatus.HALF -> "Half"
    DailyStatus.MISSED -> "Missed"
    null -> "Unmarked"
}

private fun statusColor(status: DailyStatus?): Color = when (status) {
    DailyStatus.DONE -> DoneGreen
    DailyStatus.HALF -> HalfAmber
    DailyStatus.MISSED -> MissedRed
    null -> UnmarkedGrey
}

private fun memberName(members: List<DailyMember>, uid: String): String =
    members.firstOrNull { it.uid == uid }?.name?.takeIf { it.isNotBlank() }
        ?: if (uid.isBlank()) "Member" else "Former member"

private fun openDailyDatePicker(context: Context, initialMillis: Long, onPicked: (Long) -> Unit) {
    val cal = Calendar.getInstance().apply {
        timeInMillis = if (initialMillis > 0L) initialMillis else System.currentTimeMillis()
    }
    DatePickerDialog(
        context,
        { _: DatePicker, y: Int, m: Int, d: Int ->
            val picked = Calendar.getInstance().apply {
                set(y, m, d, 12, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            onPicked(picked)
        },
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH),
        cal.get(Calendar.DAY_OF_MONTH)
    ).show()
}

/**
 * Daily milk / maid / water (and custom service) tracker for the active room.
 * Fixed monthly rate per service, daily Done/Half/Missed attendance, equal split
 * of the monthly total among room members, payment records and standalone
 * settlement tracking (not connected to Split groups).
 */
@Composable
fun DailyScreen(
    uid: String,
    roomId: String,
    isAdmin: Boolean,
    members: List<DailyMember>,
    modifier: Modifier = Modifier,
    onMessage: (String) -> Unit
) {
    if (uid.isBlank() || roomId.isBlank()) {
        DailyEmptyRoom(modifier)
        return
    }

    val now = remember { System.currentTimeMillis() }
    val todayKey = remember { DailyDates.todayKey(now) }
    val currentMonthKey = remember { DailyDates.currentMonthKey(now) }
    var monthKey by remember(roomId) { mutableStateOf(currentMonthKey) }
    var section by remember(roomId) { mutableStateOf("Today") }
    var data by remember(roomId) { mutableStateOf<DailyRoomData?>(null) }
    var loadError by remember(roomId) { mutableStateOf("") }
    var seedAttempted by remember(roomId) { mutableStateOf(false) }
    var editingDay by remember(roomId) { mutableStateOf<String?>(null) }
    var showPaymentDialog by remember(roomId) { mutableStateOf(false) }
    var paymentPrefillServiceId by remember(roomId) { mutableStateOf("") }
    var settleTarget by remember(roomId) { mutableStateOf<DailyDebt?>(null) }
    var settleMonth by remember(roomId) { mutableStateOf(currentMonthKey) }
    var showServiceEditor by remember(roomId) { mutableStateOf(false) }
    var editingService by remember(roomId) { mutableStateOf<DailyService?>(null) }
    var stopTarget by remember(roomId) { mutableStateOf<DailyService?>(null) }
    var deleteServiceTarget by remember(roomId) { mutableStateOf<DailyService?>(null) }
    var deletePaymentTarget by remember(roomId) { mutableStateOf<DailyPayment?>(null) }
    var deleteSettlementTarget by remember(roomId) { mutableStateOf<DailySettlement?>(null) }

    DisposableEffect(roomId, uid) {
        val ref = DailyRepository.dailyRef(roomId)
        ref.keepSynced(true)
        val listener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                data = DailyRepository.parseDaily(s)
                loadError = ""
            }

            override fun onCancelled(e: DatabaseError) {
                loadError = e.message.ifBlank { "Could not read the daily log" }
            }
        }
        ref.addValueEventListener(listener)
        onDispose { ref.removeEventListener(listener) }
    }

    val loaded = data

    // First run in a room: the admin seeds Milk, Maid and Water with zero rates.
    LaunchedEffect(roomId, loaded?.seeded, loaded?.services?.isEmpty(), isAdmin) {
        if (loaded != null && !loaded.seeded && loaded.services.isEmpty() && isAdmin && !seedAttempted) {
            seedAttempted = true
            DailyRepository.seedDefaultServices(roomId, uid, todayKey) { err ->
                if (err != null) onMessage(err)
            }
        }
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Today", "Calendar", "Bill", "Services").forEach { s ->
                FilterChip(selected = section == s, onClick = { section = s }, label = { Text(s) })
            }
        }
        when {
            loaded == null && loadError.isNotBlank() -> Box(
                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                contentAlignment = Alignment.Center
            ) { Text(loadError, color = MissedRed) }
            loaded == null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = DailyPurple)
            }
            else -> when (section) {
                "Calendar" -> DailyCalendarSection(
                    modifier = Modifier.weight(1f), data = loaded, monthKey = monthKey, todayKey = todayKey,
                    onMonth = { monthKey = it }, onDay = { editingDay = it },
                    onMarkUnmarked = { targets ->
                        DailyRepository.markEntriesDone(roomId, targets, uid) { err ->
                            onMessage(err ?: "Marked ${targets.size} entries as done")
                        }
                    }
                )
                "Bill" -> DailyBillSection(
                    modifier = Modifier.weight(1f), data = loaded, members = members, uid = uid,
                    monthKey = monthKey, todayKey = todayKey,
                    onMonth = { monthKey = it },
                    onRecordPayment = { serviceId ->
                        paymentPrefillServiceId = serviceId
                        showPaymentDialog = true
                    },
                    onSettle = { debt ->
                        settleTarget = debt
                        settleMonth = monthKey
                    },
                    onDeletePayment = { deletePaymentTarget = it },
                    onDeleteSettlement = { deleteSettlementTarget = it }
                )
                "Services" -> DailyServicesSection(
                    modifier = Modifier.weight(1f), services = loaded.services, isAdmin = isAdmin,
                    onAdd = { editingService = null; showServiceEditor = true },
                    onEdit = { editingService = it; showServiceEditor = true },
                    onStop = { stopTarget = it },
                    onDelete = { deleteServiceTarget = it }
                )
                else -> DailyTodaySection(
                    modifier = Modifier.weight(1f), data = loaded, members = members, uid = uid,
                    monthKey = currentMonthKey, todayKey = todayKey, roomId = roomId, isAdmin = isAdmin,
                    onOpenBill = { monthKey = currentMonthKey; section = "Bill" },
                    onMessage = onMessage
                )
            }
        }
    }

    if (loaded != null) {
        editingDay?.let { day ->
            DailyDayDialog(
                dayKey = day, data = loaded, roomId = roomId, uid = uid,
                onMessage = onMessage, onDismiss = { editingDay = null }
            )
        }
        if (showPaymentDialog) {
            DailyPaymentDialog(
                data = loaded, members = members, uid = uid, roomId = roomId, monthKey = monthKey,
                prefillServiceId = paymentPrefillServiceId, todayKey = todayKey,
                onMessage = onMessage,
                onDismiss = { showPaymentDialog = false; paymentPrefillServiceId = "" }
            )
        }
        settleTarget?.let { debt ->
            DailyConfirmDialog(
                title = "Record settlement?",
                text = "${memberName(members, debt.fromUid)} pays ${memberName(members, debt.toUid)} ${inr(debt.amountMinor)} for ${DailyDates.monthLabel(settleMonth)}. This only updates the Daily ledger.",
                confirmLabel = "Record settlement",
                onDismiss = { settleTarget = null },
                onConfirm = {
                    val target = debt
                    val month = settleMonth
                    settleTarget = null
                    DailyRepository.saveSettlement(
                        roomId, month, target.fromUid, target.toUid, target.amountMinor,
                        System.currentTimeMillis(), "Daily ${DailyDates.monthLabel(month)}", uid
                    ) { err -> onMessage(err ?: "Settlement recorded") }
                }
            )
        }
        if (showServiceEditor) {
            DailyServiceEditorDialog(
                roomId = roomId, uid = uid, existing = editingService, todayKey = todayKey,
                onMessage = onMessage,
                onDismiss = { showServiceEditor = false; editingService = null }
            )
        }
        stopTarget?.let { service ->
            DailyConfirmDialog(
                title = "Stop ${service.name.ifBlank { "service" }}?",
                text = "Charges for ${service.name.ifBlank { "this service" }} stop from today (${DailyDates.dayLabel(todayKey)}). Past days stay in history. If it resumes later, add it again as a new service.",
                confirmLabel = "Stop service",
                onDismiss = { stopTarget = null },
                onConfirm = {
                    val target = service
                    stopTarget = null
                    DailyRepository.stopService(roomId, target, uid, todayKey) { err ->
                        onMessage(err ?: "${target.name.ifBlank { "Service" }} stopped")
                    }
                }
            )
        }
        deleteServiceTarget?.let { service ->
            DailyConfirmDialog(
                title = "Delete ${service.name.ifBlank { "service" }}?",
                text = "Removes this stopped service from the list and from every month's bill. To keep its past charges, leave it under Stopped services instead.",
                confirmLabel = "Delete",
                destructive = true,
                onDismiss = { deleteServiceTarget = null },
                onConfirm = {
                    val target = service
                    deleteServiceTarget = null
                    DailyRepository.deleteService(roomId, target.id) { err ->
                        onMessage(err ?: "${target.name.ifBlank { "Service" }} deleted")
                    }
                }
            )
        }
        deletePaymentTarget?.let { payment ->
            DailyConfirmDialog(
                title = "Delete payment?",
                text = "Remove ${memberName(members, payment.paidByUid)}'s ${inr(payment.amountMinor)} payment from ${DailyDates.monthLabel(monthKey)}?",
                confirmLabel = "Delete",
                destructive = true,
                onDismiss = { deletePaymentTarget = null },
                onConfirm = {
                    val target = payment
                    deletePaymentTarget = null
                    DailyRepository.deletePayment(roomId, monthKey, target.id) { err ->
                        onMessage(err ?: "Payment deleted")
                    }
                }
            )
        }
        deleteSettlementTarget?.let { st ->
            DailyConfirmDialog(
                title = "Delete settlement?",
                text = "Remove the ${inr(st.amountMinor)} settlement between ${memberName(members, st.fromUid)} and ${memberName(members, st.toUid)}?",
                confirmLabel = "Delete",
                destructive = true,
                onDismiss = { deleteSettlementTarget = null },
                onConfirm = {
                    val target = st
                    deleteSettlementTarget = null
                    DailyRepository.deleteSettlement(roomId, monthKey, target.id) { err ->
                        onMessage(err ?: "Settlement deleted")
                    }
                }
            )
        }
    }
}

@Composable
private fun DailyEmptyRoom(modifier: Modifier) {
    LazyColumn(
        modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = DailyPale), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("DAILY MAINTENANCE", color = DailyPurple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text("Milk, maid, water & more", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = DailyPurple)
                    Text("Track daily services on fixed monthly rates, flag missed days, split the bill equally and see who owes whom.", color = Color.DarkGray)
                }
            }
        }
        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No room selected", fontWeight = FontWeight.Bold)
                    Text("Open Profile from the top-left avatar to create or join a room. Daily maintenance uses your room's members.", color = Color.Gray)
                }
            }
        }
    }
}

@Composable
private fun MonthSwitcher(monthKey: String, onMonth: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onMonth(DailyDates.shiftMonth(monthKey, -1)) }) { Text("‹ Prev") }
        Text(
            DailyDates.monthLabel(monthKey), modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium
        )
        TextButton(onClick = { onMonth(DailyDates.shiftMonth(monthKey, 1)) }) { Text("Next ›") }
    }
}

@Composable
private fun DailyTodaySection(
    modifier: Modifier, data: DailyRoomData, members: List<DailyMember>, uid: String,
    monthKey: String, todayKey: String, roomId: String, isAdmin: Boolean,
    onOpenBill: () -> Unit, onMessage: (String) -> Unit
) {
    val bill = remember(data, members, monthKey, todayKey) { DailyCalculator.monthBill(data, members, monthKey, todayKey) }
    val activeToday = data.services.filter { it.isActiveOn(todayKey) }
    val targets = remember(data, monthKey, todayKey) { DailyCalculator.unmarkedTargets(data, monthKey, todayKey) }
    LazyColumn(
        modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = DailyPale), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(DailyDates.dayLabel(todayKey), color = DailyPurple, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text("Mark today's services", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "${DailyDates.monthLabel(monthKey)} bill so far: ${inr(bill.totalMinor)} · ${inr(bill.perMemberShareMinor)} each among ${bill.memberCount} member${if (bill.memberCount == 1) "" else "s"}",
                        color = Color.DarkGray, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        if (targets.isNotEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${targets.size} unmarked entr${if (targets.size == 1) "y" else "ies"} this month", fontWeight = FontWeight.Bold)
                        Text("Unmarked days still count as delivered. Mark them done to keep the attendance log accurate.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                        Button(
                            onClick = {
                                DailyRepository.markEntriesDone(roomId, targets, uid) { err ->
                                    onMessage(err ?: "Marked ${targets.size} entries as done")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Mark all unmarked days done") }
                    }
                }
            }
        }
        if (activeToday.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No services active today", fontWeight = FontWeight.Bold)
                        Text(
                            when {
                                data.services.isEmpty() && isAdmin -> "Tap Services to add Milk, Maid, Water or a custom service."
                                data.services.isEmpty() -> "Ask the room admin to open the Daily tab and set up the services."
                                else -> "Add a service or check stopped services in the Services section."
                            },
                            color = Color.Gray
                        )
                    }
                }
            }
        }
        items(activeToday, key = { it.id }) { service ->
            val entry = data.entries[todayKey]?.get(service.id)
            val status = entry?.dailyStatus
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(service.name.ifBlank { "Service" }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (service.monthlyRateMinor > 0) {
                                    "${inr(service.monthlyRateMinor)} / month" +
                                        if (service.unitLabel.isNotBlank() && service.unitLabel != "day") " · ${service.unitLabel}" else ""
                                } else "Monthly rate not set",
                                color = if (service.monthlyRateMinor > 0) Color.Gray else HalfAmber,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        AssistChip(onClick = {}, label = { Text(statusLabel(status)) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        DailyStatus.values().forEach { s ->
                            FilterChip(
                                selected = status == s,
                                onClick = {
                                    DailyRepository.saveEntry(roomId, todayKey, service.id, s, uid) { err ->
                                        if (err != null) onMessage(err)
                                    }
                                },
                                label = { Text(statusLabel(s)) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                entry == null -> "Not marked yet"
                                entry.updatedBy == uid -> "Marked by you"
                                else -> "Marked by ${memberName(members, entry.updatedBy)}"
                            },
                            color = Color.Gray, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                        )
                        if (entry != null && entry.updatedBy == uid) {
                            TextButton(onClick = {
                                DailyRepository.clearEntry(roomId, todayKey, service.id) { err ->
                                    if (err != null) onMessage(err)
                                }
                            }) { Text("Clear") }
                        }
                    }
                }
            }
        }
        item {
            OutlinedButton(onClick = onOpenBill, modifier = Modifier.fillMaxWidth()) {
                Text("View ${DailyDates.monthLabel(monthKey)} bill & settle up")
            }
        }
    }
}

@Composable
private fun DailyCalendarSection(
    modifier: Modifier, data: DailyRoomData, monthKey: String, todayKey: String,
    onMonth: (String) -> Unit, onDay: (String) -> Unit,
    onMarkUnmarked: (List<Pair<String, String>>) -> Unit
) {
    val targets = remember(data, monthKey, todayKey) { DailyCalculator.unmarkedTargets(data, monthKey, todayKey) }
    LazyColumn(
        modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { MonthSwitcher(monthKey, onMonth) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LegendDot(DoneGreen, "Done", Modifier.weight(1f))
                LegendDot(HalfAmber, "Half", Modifier.weight(1f))
                LegendDot(MissedRed, "Missed", Modifier.weight(1f))
                LegendDot(UnmarkedGrey, "Unmarked", Modifier.weight(1f))
            }
        }
        if (targets.isNotEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${targets.size} unmarked entr${if (targets.size == 1) "y" else "ies"} up to today", fontWeight = FontWeight.Bold)
                        Button(onClick = { onMarkUnmarked(targets) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Mark all unmarked days done")
                        }
                    }
                }
            }
        }
        item { CalendarGrid(data, monthKey, todayKey, onDay) }
        item {
            Text(
                "Tap any day up to today to view or change its entries. Days after today stay locked.",
                color = Color.Gray, style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.DarkGray)
    }
}

@Composable
private fun CalendarGrid(data: DailyRoomData, monthKey: String, todayKey: String, onDay: (String) -> Unit) {
    val days = DailyDates.dayKeysInMonth(monthKey)
    val offset = DailyDates.firstWeekdayOffset(monthKey)
    val padded = (List(offset) { null } + days.map { it as String? }).toMutableList()
    while (padded.size % 7 != 0) padded += null
    val weeks = padded.chunked(7)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { label ->
                Text(
                    label, modifier = Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall, color = Color.Gray
                )
            }
        }
        weeks.forEach { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                week.forEach { day ->
                    if (day == null) {
                        Box(Modifier.weight(1f).aspectRatio(1f))
                    } else {
                        val mark = DailyCalculator.dayMark(data, day, todayKey)
                        val (bg, fg) = when (mark) {
                            DayMark.DONE -> DonePale to DoneGreen
                            DayMark.HALF -> HalfPale to HalfAmber
                            DayMark.MISSED -> MissedPale to MissedRed
                            DayMark.UNMARKED -> UnmarkedPale to UnmarkedGrey
                            DayMark.PARTIAL -> DailyPale to DailyPurple
                            DayMark.NONE -> Color(0xFFF7F7F7) to Color.LightGray
                        }
                        val clickable = mark != DayMark.NONE
                        Box(
                            modifier = Modifier.weight(1f).aspectRatio(1f)
                                .clip(RoundedCornerShape(8.dp)).background(bg)
                                .then(if (clickable) Modifier.clickable { onDay(day) } else Modifier),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                DailyDates.dayOfMonth(day).toString(), color = fg,
                                fontWeight = if (day == todayKey) FontWeight.ExtraBold else FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyDayDialog(
    dayKey: String, data: DailyRoomData, roomId: String, uid: String,
    onMessage: (String) -> Unit, onDismiss: () -> Unit
) {
    val services = data.services.filter { it.isActiveOn(dayKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(DailyDates.dayLabel(dayKey)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (services.isEmpty()) {
                    Text("No services are active on this day.", color = Color.Gray)
                }
                services.forEach { service ->
                    val entry = data.entries[dayKey]?.get(service.id)
                    val status = entry?.dailyStatus
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(service.name.ifBlank { "Service" }, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(statusLabel(status), color = statusColor(status), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            DailyStatus.values().forEach { s ->
                                FilterChip(
                                    selected = status == s,
                                    onClick = {
                                        DailyRepository.saveEntry(roomId, dayKey, service.id, s, uid) { err ->
                                            if (err != null) onMessage(err)
                                        }
                                    },
                                    label = { Text(statusLabel(s), style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        if (entry != null && entry.updatedBy == uid) {
                            TextButton(onClick = {
                                DailyRepository.clearEntry(roomId, dayKey, service.id) { err ->
                                    if (err != null) onMessage(err)
                                }
                            }) { Text("Clear mark", color = Color.Gray) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
private fun DailyBillSection(
    modifier: Modifier, data: DailyRoomData, members: List<DailyMember>, uid: String,
    monthKey: String, todayKey: String,
    onMonth: (String) -> Unit, onRecordPayment: (String) -> Unit,
    onSettle: (DailyDebt) -> Unit,
    onDeletePayment: (DailyPayment) -> Unit, onDeleteSettlement: (DailySettlement) -> Unit
) {
    val bill = remember(data, members, monthKey, todayKey) { DailyCalculator.monthBill(data, members, monthKey, todayKey) }
    val payments = data.payments[monthKey].orEmpty()
    val settlements = data.settlements[monthKey].orEmpty()
    val currentMonth = monthKey == DailyDates.currentMonthKey()
    fun serviceName(id: String): String = data.services.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() } ?: "Service"

    LazyColumn(
        modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { MonthSwitcher(monthKey, onMonth) }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = DailyPale), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("TOTAL FOR ${DailyDates.monthLabel(monthKey).uppercase()}", color = DailyPurple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(inr(bill.totalMinor), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold, color = DailyPurple)
                    Text(
                        "${inr(bill.perMemberShareMinor)} each among ${bill.memberCount} member${if (bill.memberCount == 1) "" else "s"}" +
                            if (bill.memberCount > 0 && bill.totalMinor % bill.memberCount != 0L) " (some members pay 1 paise more)" else "",
                        color = Color.DarkGray, style = MaterialTheme.typography.bodySmall
                    )
                    if (currentMonth) Text("Projected — updates as days are marked.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { Text("Service breakdown", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        if (bill.services.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("No charges for ${DailyDates.monthLabel(monthKey)}", fontWeight = FontWeight.Bold)
                        Text(
                            if (data.services.isEmpty()) "No services set up yet. Add them in the Services section."
                            else "Services in this list either start later or were stopped before this month.",
                            color = Color.Gray
                        )
                    }
                }
            }
        }
        items(bill.services, key = { it.service.id }) { sb ->
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(sb.service.name.ifBlank { "Service" }, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(inr(sb.effectiveMinor), fontWeight = FontWeight.Bold, color = DailyPurple)
                    }
                    Text(
                        "${inr(sb.service.monthlyRateMinor)} / month" +
                            if (sb.chargedDays != sb.daysInMonth) " · ${sb.chargedDays} of ${sb.daysInMonth} days charged" else " · ${sb.daysInMonth} days",
                        color = Color.Gray, style = MaterialTheme.typography.bodySmall
                    )
                    if (sb.missedCount > 0 || sb.halfCount > 0) {
                        Text("Missed ${sb.missedCount} · Half ${sb.halfCount} · Deduction −${inr(sb.deductionMinor)}", color = MissedRed, style = MaterialTheme.typography.bodySmall)
                    }
                    if (!sb.service.isActive) {
                        Text("Stopped after ${sb.service.activeUntilDay}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    }
                    if (sb.unmarkedCount > 0) {
                        Text("${sb.unmarkedCount} unmarked day${if (sb.unmarkedCount == 1) "" else "s"} counted as delivered", color = HalfAmber, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item { Text("Who owes whom", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        if (bill.balances.isEmpty()) {
            item { Text("No room members to split with yet.", color = Color.Gray) }
        }
        items(bill.balances, key = { "bal-${it.uid}" }) { b ->
            Card(shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(b.name + if (b.uid == uid) " (You)" else "", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Share ${inr(b.shareMinor)} · Paid ${inr(b.paidMinor)}" +
                                if (b.settledMinor != 0L) " · Settled ${if (b.settledMinor > 0) "+" else "−"}${inr(abs(b.settledMinor))}" else "",
                            color = Color.Gray, style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        when {
                            b.netMinor > 0 -> "Gets back ${inr(b.netMinor)}"
                            b.netMinor < 0 -> "Owes ${inr(-b.netMinor)}"
                            else -> "Settled"
                        },
                        color = when {
                            b.netMinor > 0 -> DoneGreen
                            b.netMinor < 0 -> MissedRed
                            else -> Color.Gray
                        },
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.End
                    )
                }
            }
        }
        item { Text("Suggested transfers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        if (bill.debts.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Text(
                        "All settled for ${DailyDates.monthLabel(monthKey)}",
                        modifier = Modifier.padding(14.dp), color = DoneGreen, fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else {
            items(bill.debts, key = { "debt-${it.fromUid}-${it.toUid}" }) { d ->
                Card(shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${memberName(members, d.fromUid)} → ${memberName(members, d.toUid)}", fontWeight = FontWeight.SemiBold)
                            Text(inr(d.amountMinor), color = DailyPurple, fontWeight = FontWeight.Bold)
                        }
                        Button(onClick = { onSettle(d) }) { Text("Settle") }
                    }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Payments", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Button(onClick = { onRecordPayment("") }) { Text("Record payment") }
            }
        }
        if (payments.isEmpty()) {
            item {
                Text(
                    "No payments recorded for ${DailyDates.monthLabel(monthKey)} yet. Record who paid the milkman, maid or water bill.",
                    color = Color.Gray, style = MaterialTheme.typography.bodySmall
                )
            }
        }
        items(payments, key = { "pay-${it.id}" }) { p ->
            Card(shape = RoundedCornerShape(14.dp)) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${memberName(members, p.paidByUid)} paid ${inr(p.amountMinor)}", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${serviceName(p.serviceId)} · " +
                                (if (p.paidAt > 0) DailyDates.dayLabel(DailyDates.dayKey(p.paidAt)) else "No date") +
                                (if (p.note.isNotBlank()) " · ${p.note}" else ""),
                            color = Color.Gray, style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (p.createdBy == uid) {
                        TextButton(onClick = { onDeletePayment(p) }) { Text("Delete", color = MissedRed) }
                    }
                }
            }
        }
        if (settlements.isNotEmpty()) {
            item { Text("Settlement records", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(settlements, key = { "set-${it.id}" }) { st ->
                Card(shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${memberName(members, st.fromUid)} settled ${inr(st.amountMinor)} with ${memberName(members, st.toUid)}",
                                fontWeight = FontWeight.SemiBold
                            )
                            if (st.date > 0) {
                                Text(DailyDates.dayLabel(DailyDates.dayKey(st.date)), color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (st.createdBy == uid) {
                            TextButton(onClick = { onDeleteSettlement(st) }) { Text("Delete", color = MissedRed) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyPaymentDialog(
    data: DailyRoomData, members: List<DailyMember>, uid: String, roomId: String, monthKey: String,
    prefillServiceId: String, todayKey: String, onMessage: (String) -> Unit, onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val currency = Currencies.byCode(Inr)
    val bill = remember(data, members, monthKey, todayKey) { DailyCalculator.monthBill(data, members, monthKey, todayKey) }
    val services = data.services
    val initial = services.firstOrNull { it.id == prefillServiceId }
        ?: services.firstOrNull { it.isActive }
        ?: services.firstOrNull()

    fun suggestedAmount(id: String): String {
        val amount = bill.services.firstOrNull { it.service.id == id }?.effectiveMinor ?: 0L
        return if (amount > 0L) Money.minorToText(amount, currency) else ""
    }

    var serviceId by remember { mutableStateOf(initial?.id.orEmpty()) }
    var amountText by remember { mutableStateOf(suggestedAmount(initial?.id.orEmpty())) }
    var paidAt by remember { mutableStateOf(DailyDates.startOfDayMillis(todayKey)) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val payerName = memberName(members, uid)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Record payment · ${DailyDates.monthLabel(monthKey)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Paid by: $payerName (you)", color = Color.DarkGray, style = MaterialTheme.typography.bodySmall)
                if (services.isEmpty()) {
                    Text("Add a service first from the Services section.", color = MissedRed)
                } else {
                    Text("Service", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        services.forEach { s ->
                            FilterChip(
                                selected = serviceId == s.id,
                                onClick = {
                                    serviceId = s.id
                                    amountText = suggestedAmount(s.id)
                                    error = ""
                                },
                                label = { Text(s.name.ifBlank { "Service" }) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    amountText,
                    { v -> amountText = v.filter { c -> c.isDigit() || c == '.' }.take(12); error = "" },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy
                )
                OutlinedButton(
                    onClick = {
                        openDailyDatePicker(context, paidAt) { picked ->
                            paidAt = DailyDates.startOfDayMillis(DailyDates.dayKey(picked))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy
                ) { Text("Paid on ${DailyDates.dayLabel(DailyDates.dayKey(paidAt))}") }
                OutlinedTextField(
                    note, { note = it.take(80) }, label = { Text("Note (optional)") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy
                )
                if (error.isNotBlank()) Text(error, color = MissedRed, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && services.isNotEmpty(),
                onClick = {
                    if (serviceId.isBlank()) { error = "Choose a service"; return@TextButton }
                    val parsed = Money.parseToMinor(amountText, currency)
                    if (parsed == null || parsed <= 0L) { error = "Enter a valid amount"; return@TextButton }
                    busy = true
                    DailyRepository.savePayment(roomId, monthKey, serviceId, parsed, paidAt, note, uid) { err ->
                        busy = false
                        if (err != null) {
                            error = err
                        } else {
                            onMessage("Payment recorded")
                            onDismiss()
                        }
                    }
                }
            ) { Text(if (busy) "Saving..." else "Save payment") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun DailyServicesSection(
    modifier: Modifier, services: List<DailyService>, isAdmin: Boolean,
    onAdd: () -> Unit, onEdit: (DailyService) -> Unit, onStop: (DailyService) -> Unit, onDelete: (DailyService) -> Unit
) {
    val active = services.filter { it.isActive }
    val stopped = services.filter { !it.isActive }
    val missingRates = active.filter { it.monthlyRateMinor <= 0L }
    LazyColumn(
        modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = DailyPale), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("FIXED MONTHLY RATES + DAILY ATTENDANCE", color = DailyPurple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text("Services", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "Each month charges the monthly rate. Every day marked Missed deducts one day's share (monthly rate ÷ days in month); Half deducts half. A service starting mid-month is prorated from its start date.",
                        color = Color.DarkGray, style = MaterialTheme.typography.bodySmall
                    )
                    if (!isAdmin) {
                        Text("Only the room admin can add, edit, stop or delete services.", color = DailyPurple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (isAdmin) {
            item { Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Add service") } }
            if (missingRates.isNotEmpty()) {
                item {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Set monthly rates", fontWeight = FontWeight.Bold, color = HalfAmber)
                            Text(
                                "${missingRates.joinToString { it.name.ifBlank { "Service" } }} still ${if (missingRates.size == 1) "has" else "have"} no monthly rate, so ${if (missingRates.size == 1) "it adds" else "they add"} ₹0 to the bill. Tap Edit to set the amount.",
                                color = Color.Gray, style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
        if (services.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Text(
                        if (isAdmin) "No services yet. Tap Add service to create Milk, Maid, Water or any custom service."
                        else "No services set up yet. Ask the room admin to add them.",
                        modifier = Modifier.padding(16.dp), color = Color.Gray
                    )
                }
            }
        }
        if (active.isNotEmpty()) {
            item { Text("Active services", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(active, key = { "active-${it.id}" }) { s -> ServiceCard(s, isAdmin, onEdit, onStop, onDelete) }
        }
        if (stopped.isNotEmpty()) {
            item { Text("Stopped services", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(stopped, key = { "stopped-${it.id}" }) { s -> ServiceCard(s, isAdmin, onEdit, onStop, onDelete) }
        }
    }
}

@Composable
private fun ServiceCard(
    service: DailyService, isAdmin: Boolean,
    onEdit: (DailyService) -> Unit, onStop: (DailyService) -> Unit, onDelete: (DailyService) -> Unit
) {
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(service.name.ifBlank { "Service" }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                AssistChip(onClick = {}, label = { Text(if (service.isActive) "Active" else "Stopped") })
            }
            Text(
                (if (service.monthlyRateMinor > 0L) "${inr(service.monthlyRateMinor)} / month" else "Rate not set") +
                    if (service.unitLabel.isNotBlank() && service.unitLabel != "day") " · ${service.unitLabel}" else "",
                color = if (service.monthlyRateMinor > 0L) Color.DarkGray else HalfAmber, fontWeight = FontWeight.SemiBold
            )
            Text(
                "From ${service.activeFromDay.ifBlank { "start" }}" +
                    if (!service.isActive) " · stopped after ${service.activeUntilDay.ifBlank { "—" }}" else "",
                color = Color.Gray, style = MaterialTheme.typography.bodySmall
            )
            if (isAdmin) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onEdit(service) }) { Text("Edit") }
                    if (service.isActive) TextButton(onClick = { onStop(service) }) { Text("Stop", color = MissedRed) }
                    if (!service.isActive) TextButton(onClick = { onDelete(service) }) { Text("Delete", color = MissedRed) }
                }
            }
        }
    }
}

@Composable
private fun DailyServiceEditorDialog(
    roomId: String, uid: String, existing: DailyService?, todayKey: String,
    onMessage: (String) -> Unit, onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val currency = Currencies.byCode(Inr)
    val isNew = existing == null || existing.id.isBlank()
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var rateText by remember {
        mutableStateOf(
            existing?.let { if (it.monthlyRateMinor > 0L) Money.minorToText(it.monthlyRateMinor, currency) else "" }.orEmpty()
        )
    }
    var unitLabel by remember { mutableStateOf(existing?.unitLabel ?: "day") }
    var fromDay by remember {
        mutableStateOf(existing?.activeFromDay?.takeIf { it.isNotBlank() } ?: todayKey)
    }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (isNew) "Add service" else "Edit service") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    name, { name = it.take(30); error = "" }, label = { Text("Service name") },
                    placeholder = { Text("e.g. Milk, Maid, Water, Newspaper") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy
                )
                OutlinedTextField(
                    rateText,
                    { v -> rateText = v.filter { c -> c.isDigit() || c == '.' }.take(12); error = "" },
                    label = { Text("Monthly rate (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy
                )
                OutlinedTextField(
                    unitLabel, { unitLabel = it.take(20) }, label = { Text("Daily note (optional)") },
                    placeholder = { Text("e.g. 1 litre, 1 visit") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy
                )
                Text("Charged from", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                OutlinedButton(
                    onClick = {
                        openDailyDatePicker(context, DailyDates.startOfDayMillis(fromDay)) { picked ->
                            fromDay = DailyDates.dayKey(picked)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(), enabled = !busy
                ) { Text(DailyDates.dayLabel(fromDay)) }
                Text(
                    "The bill is prorated from this date when a service starts mid-month. Rate edits apply to every month of this service.",
                    color = Color.Gray, style = MaterialTheme.typography.bodySmall
                )
                if (existing != null && !existing.isActive) {
                    Text("This service was stopped on ${existing.activeUntilDay}.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                }
                if (error.isNotBlank()) Text(error, color = MissedRed, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    val cleanName = name.trim()
                    if (cleanName.isBlank()) { error = "Enter a service name"; return@TextButton }
                    val rate = if (rateText.isBlank()) 0L else Money.parseToMinor(rateText, currency)
                    if (rate == null) { error = "Enter a valid monthly rate"; return@TextButton }
                    val cleanUnit = unitLabel.trim().ifBlank { "day" }
                    if (existing != null && existing.name == cleanName && existing.monthlyRateMinor == rate &&
                        existing.unitLabel == cleanUnit && existing.activeFromDay == fromDay
                    ) {
                        onDismiss()
                        return@TextButton
                    }
                    busy = true
                    val edited = (existing ?: DailyService()).copy(
                        name = cleanName, monthlyRateMinor = rate, unitLabel = cleanUnit, activeFromDay = fromDay
                    )
                    // Moving the start date past the old stop date reactivates the service from the new start.
                    val prepared = if (!isNew && !edited.isActive && edited.activeUntilDay < fromDay) {
                        edited.copy(activeUntilDay = "")
                    } else edited
                    DailyRepository.saveService(roomId, prepared, isNew, uid) { err ->
                        busy = false
                        if (err != null) {
                            error = err
                        } else {
                            onMessage(if (isNew) "Service added" else "Service updated")
                            onDismiss()
                        }
                    }
                }
            ) { Text(if (busy) "Saving..." else if (isNew) "Add service" else "Save changes") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun DailyConfirmDialog(
    title: String, text: String, confirmLabel: String, destructive: Boolean = false,
    onConfirm: () -> Unit, onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = if (destructive) MissedRed else DailyPurple)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
