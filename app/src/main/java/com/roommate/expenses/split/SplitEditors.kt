package com.roommate.expenses.split

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.roommate.expenses.ui.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs

private val EdPurple = AppColors.Violet

@Composable
private fun MemberChipsRow(members: List<SplitMember>, selected: Set<String>, onToggle: (String, Boolean) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        members.forEach { m ->
            val label = if (m.isActive) m.name else "${m.name.ifBlank { "Member" }} (left)"
            PillChip(selected = m.uid in selected, onClick = { onToggle(m.uid, m.uid !in selected) }, label = label, colors = SplitGradient)
        }
    }
}

/** Shared participant + split-input state used by both editors. */
private class SplitInputsState(
    initialType: SplitType,
    participants: Set<String>,
    exactText: Map<String, String>,
    percentText: Map<String, String>,
    sharesText: Map<String, String>
) {
    var splitType by mutableStateOf(initialType)
    var participants by mutableStateOf(participants)
    val exactText = mutableStateMapOf<String, String>().apply { putAll(exactText) }
    val percentText = mutableStateMapOf<String, String>().apply { putAll(percentText) }
    val sharesText = mutableStateMapOf<String, String>().apply { putAll(sharesText) }

    fun maps(currency: CurrencyInfo): Triple<Map<String, Long>, Map<String, Double>, Map<String, Long>> {
        val exact = participants.associateWith { Money.parseToMinor(exactText[it] ?: "", currency) ?: 0L }
        val percent = participants.associateWith { percentText[it]?.trim()?.toDoubleOrNull() ?: 0.0 }
        val shares = participants.associateWith { sharesText[it]?.trim()?.toLongOrNull() ?: 0L }
        return Triple(exact, percent, shares)
    }
}

@Composable
private fun SplitInputsSection(state: SplitInputsState, group: SplitGroupData, currency: CurrencyInfo, totalMinorText: String) {
    val activeIds = group.activeMembers.map { it.uid }.toSet()
    // Active members can be picked; members who left stay visible only if already part of this split
    // (so editing an older expense keeps its history intact).
    val shownMembers = (group.activeMembers + group.members.filter { it.uid in state.participants }).distinctBy { it.uid }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Split type", fontWeight = FontWeight.Bold, color = AppColors.Ink)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SplitType.entries.forEach { t ->
                val label = when (t) {
                    SplitType.EQUAL -> "Equal"
                    SplitType.EXACT -> "Exact"
                    SplitType.PERCENT -> "Percent %"
                    SplitType.SHARES -> "Shares"
                }
                PillChip(selected = state.splitType == t, onClick = { state.splitType = t }, label = label, colors = SplitGradient)
            }
        }
        Text("Split between", fontWeight = FontWeight.Bold, color = AppColors.Ink)
        MemberChipsRow(shownMembers, state.participants) { uid, on ->
            state.participants = if (on) state.participants + uid else state.participants - uid
        }
        TextButton(onClick = { state.participants = activeIds }) { Text("Select all active members", fontWeight = FontWeight.SemiBold) }

        if (state.splitType != SplitType.EQUAL) {
            val hint = when (state.splitType) {
                SplitType.EXACT -> "Amount each person owes (${currency.code})"
                SplitType.PERCENT -> "Percent for each person (must add to 100)"
                SplitType.SHARES -> "Shares for each person (e.g. 2, 1, 1)"
                else -> ""
            }
            Text(hint, color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
            state.participants.sortedBy { group.memberName(it) }.forEach { muid ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(group.memberName(muid), Modifier.weight(1f))
                    val (value, onValue) = when (state.splitType) {
                        SplitType.EXACT -> (state.exactText[muid] ?: "") to { v: String -> state.exactText[muid] = v }
                        SplitType.PERCENT -> (state.percentText[muid] ?: "") to { v: String -> state.percentText[muid] = v }
                        SplitType.SHARES -> (state.sharesText[muid] ?: "") to { v: String -> state.sharesText[muid] = v }
                        else -> "" to { _: String -> }
                    }
                    OutlinedTextField(
                        value = value, onValueChange = { onValue(it.filter { c -> c.isDigit() || c == '.' }.take(10)) },
                        singleLine = true, modifier = Modifier.width(130.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                }
            }
            if (state.splitType == SplitType.PERCENT) {
                val sumPct = state.participants.sumOf { state.percentText[it]?.toDoubleOrNull() ?: 0.0 }
                Text("Total: ${"%.2f".format(sumPct)}% ${if (abs(sumPct - 100.0) < 0.005) "✓" else "(must be 100%)"}",
                    color = if (abs(sumPct - 100.0) < 0.005) AppColors.Success else AppColors.Danger,
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
        }
        // Live preview (in the expense currency).
        val totalMinor = Money.parseToMinor(totalMinorText, currency)
        if (totalMinor != null && totalMinor > 0 && state.participants.isNotEmpty()) {
            val (exact, percent, shares) = state.maps(currency)
            val preview = try {
                SplitCalculator.calculate(totalMinor, state.splitType, state.participants.toList(), exact, percent, shares)
            } catch (e: Exception) { null }
            if (preview != null) {
                Text("Preview — who owes what:", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                preview.entries.sortedByDescending { it.value }.forEach { (muid, v) ->
                    Text("• ${group.memberName(muid)}: ${Money.format(v, currency.code)}", style = MaterialTheme.typography.bodySmall, color = AppColors.Muted)
                }
            } else {
                Text("Fix the split amounts above to see a preview.", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun baseToExpenseMinor(baseMinor: Long, rate: Double, baseDigits: Int, expenseDigits: Int): Long {
    val r = if (rate.isFinite() && rate > 0) rate else 1.0
    return Money.convertMinor(baseMinor, 1.0 / r, baseDigits, expenseDigits)
}

private fun percentText(v: Double): String =
    BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

/** Derives percentages summing to exactly 100 (within rounding) from saved base-currency splits. */
private fun derivePercents(splits: Map<String, Long>): Map<String, Double> {
    val sum = splits.values.sum()
    if (sum <= 0L) return splits.mapValues { 0.0 }
    val raw = splits.mapValues { (_, v) ->
        BigDecimal.valueOf(v).multiply(BigDecimal(100))
            .divide(BigDecimal.valueOf(sum), 4, RoundingMode.HALF_UP).toDouble()
    }.toMutableMap()
    val diff = 100.0 - raw.values.sum()
    if (raw.isNotEmpty() && abs(diff) > 1e-9) {
        val key = raw.maxByOrNull { it.value }!!.key
        raw[key] = BigDecimal.valueOf((raw[key] ?: 0.0) + diff)
            .setScale(4, RoundingMode.HALF_UP).toDouble()
    }
    return raw
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseEditorDialog(
    group: SplitGroupData, uid: String, displayName: String, existing: SplitExpense?,
    onDismiss: () -> Unit, onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val isNew = existing == null
    val baseInfo = Currencies.byCode(group.info.baseCurrency)
    var description by remember { mutableStateOf(existing?.description ?: "") }
    var amountText by remember { mutableStateOf(existing?.let { Money.minorToText(it.amountMinor, Currencies.byCode(it.currency)) } ?: "") }
    var currencyCode by remember { mutableStateOf(existing?.currency ?: group.info.baseCurrency) }
    var rateText by remember { mutableStateOf(existing?.let { if (it.exchangeRateToBase == 1.0) "" else it.exchangeRateToBase.toString() } ?: "") }
    var date by remember { mutableStateOf(existing?.date ?: System.currentTimeMillis()) }
    var category by remember { mutableStateOf(existing?.category ?: "Other") }
    var notes by remember { mutableStateOf(existing?.notes ?: "") }
    var errorText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var receiptUri by remember { mutableStateOf<Uri?>(null) }
    var removeReceipt by remember { mutableStateOf(false) }

    val receiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> receiptUri = uri }

    val currency = Currencies.byCode(currencyCode)

    val splitState = remember(existing?.id) {
        val initialType = runCatching { SplitType.valueOf(existing?.splitType ?: "EQUAL") }.getOrDefault(SplitType.EQUAL)
        val activeIds = group.activeMembers.map { it.uid }.toSet()
        if (existing == null) {
            SplitInputsState(initialType, activeIds, emptyMap(), emptyMap(), emptyMap())
        } else {
            val eInfo = Currencies.byCode(existing.currency)
            val rate = if (existing.exchangeRateToBase.isFinite() && existing.exchangeRateToBase > 0) existing.exchangeRateToBase else 1.0
            val participants = existing.splits.keys.toSet().takeIf { it.isNotEmpty() } ?: activeIds
            val splitsExpense = if (existing.splits.isNotEmpty()) {
                SplitCalculator.adjustSum(
                    existing.splits.mapValues { (_, v) -> baseToExpenseMinor(v, rate, baseInfo.minorDigits, eInfo.minorDigits) },
                    existing.amountMinor
                )
            } else emptyMap()
            val exactText = when {
                initialType != SplitType.EXACT -> emptyMap()
                existing.exactInput.isNotEmpty() -> existing.exactInput.mapValues { (_, v) -> Money.minorToText(v, eInfo) }
                else -> splitsExpense.mapValues { (_, v) -> Money.minorToText(v, eInfo) }
            }
            val percentTextMap = when {
                initialType != SplitType.PERCENT -> emptyMap()
                existing.percentInput.isNotEmpty() -> existing.percentInput.mapValues { (_, v) -> percentText(v) }
                else -> derivePercents(existing.splits).mapValues { (_, v) -> percentText(v) }
            }
            val sharesTextMap = when {
                initialType != SplitType.SHARES -> emptyMap()
                existing.sharesInput.isNotEmpty() -> existing.sharesInput.mapValues { (_, v) -> v.toString() }
                else -> existing.splits.mapValues { (_, v) -> v.toString() }
            }
            SplitInputsState(initialType, participants, exactText, percentTextMap, sharesTextMap)
        }
    }
    // Paid-by inputs are kept in the expense currency.
    val paidByText = remember(existing?.id) {
        mutableStateMapOf<String, String>().apply {
            if (existing != null) {
                val eInfo = Currencies.byCode(existing.currency)
                val rate = if (existing.exchangeRateToBase.isFinite() && existing.exchangeRateToBase > 0) existing.exchangeRateToBase else 1.0
                val source = existing.paidByInput.takeIf { it.isNotEmpty() } ?: SplitCalculator.adjustSum(
                    existing.paidBy.mapValues { (_, v) -> baseToExpenseMinor(v, rate, baseInfo.minorDigits, eInfo.minorDigits) },
                    existing.amountMinor
                )
                source.forEach { (k, v) -> put(k, Money.minorToText(v, eInfo)) }
            } else put(uid, "")
        }
    }
    var paidBySelected by remember(existing?.id) {
        mutableStateOf(existing?.paidBy?.keys?.toSet()?.takeIf { it.isNotEmpty() } ?: setOf(uid))
    }

    fun paidByMinorMap(): Map<String, Long> = paidBySelected.associateWith { Money.parseToMinor(paidByText[it] ?: "", currency) ?: 0L }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = AppColors.Background) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(Brush.horizontalGradient(SplitGradient))) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onDismiss) { Text("Cancel", color = Color.White, fontWeight = FontWeight.SemiBold) }
                        Text(if (isNew) "Add expense" else "Edit expense", fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge, color = Color.White, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                        Button(enabled = !busy, shape = RoundedCornerShape(50), colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = EdPurple, disabledContainerColor = Color.White.copy(alpha = 0.6f), disabledContentColor = EdPurple), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), onClick = {
                        errorText = ""
                        val amountMinor = Money.parseToMinor(amountText, currency)
                        if (description.isBlank()) { errorText = "Enter what this expense is for"; return@Button }
                        if (amountMinor == null || amountMinor <= 0) { errorText = "Enter a valid amount"; return@Button }
                        val rateInput = rateText.trim()
                        val rate = when {
                            currencyCode.equals(group.info.baseCurrency, ignoreCase = true) -> 1.0
                            rateInput.isBlank() -> 1.0
                            else -> rateInput.toDoubleOrNull() ?: -1.0
                        }
                        if (!rate.isFinite() || rate <= 0) { errorText = "Enter a valid exchange rate to ${group.info.baseCurrency}"; return@Button }
                        val paidMap = paidByMinorMap()
                        if (paidMap.isEmpty()) { errorText = "Select who paid"; return@Button }
                        if (paidMap.values.sum() != amountMinor) { errorText = "Paid-by amounts must add up to the total amount"; return@Button }
                        val (exact, percent, shares) = splitState.maps(currency)
                        val splitsExpenseCurrency = try {
                            SplitCalculator.calculate(amountMinor, splitState.splitType, splitState.participants.toList(), exact, percent, shares)
                        } catch (e: Exception) { errorText = e.message ?: "Check the split amounts"; return@Button }
                        val baseMinor = Money.convertMinor(amountMinor, rate, currency.minorDigits, baseInfo.minorDigits)
                        if (baseMinor <= 0) { errorText = "Amount is too small after conversion"; return@Button }
                        val paidBase = try {
                            SplitCalculator.convertPayersToBase(baseMinor, paidMap, rate, currency.minorDigits, baseInfo.minorDigits)
                        } catch (e: Exception) { errorText = e.message ?: "Check who paid"; return@Button }
                        val splitsBase = SplitCalculator.adjustSum(
                            splitsExpenseCurrency.mapValues { (_, v) -> Money.convertMinor(v, rate, currency.minorDigits, baseInfo.minorDigits) },
                            baseMinor
                        )
                        busy = true
                        val expenseId = existing?.id?.takeIf { it.isNotBlank() }
                            ?: SplitRepository.groupRef(group.id).child("expenses").push().key ?: run { busy = false; errorText = "Could not save"; return@Button }
                        val now = System.currentTimeMillis()
                        val oldPath = existing?.receiptPath.orEmpty()
                        val actorName = displayName.ifBlank { group.memberName(uid) }
                        fun finish(receiptUrl: String, receiptPath: String, newUpload: Boolean) {
                            val record = SplitExpense(
                                id = expenseId, description = description.trim(), category = category, date = date, notes = notes.trim(),
                                currency = currencyCode.uppercase(Locale.ROOT), exchangeRateToBase = rate,
                                amountMinor = amountMinor, baseAmountMinor = baseMinor, splitType = splitState.splitType.name,
                                paidBy = paidBase, splits = splitsBase,
                                paidByInput = paidMap,
                                exactInput = if (splitState.splitType == SplitType.EXACT) exact else emptyMap(),
                                percentInput = if (splitState.splitType == SplitType.PERCENT) percent else emptyMap(),
                                sharesInput = if (splitState.splitType == SplitType.SHARES) shares else emptyMap(),
                                createdBy = existing?.createdBy?.takeIf { it.isNotBlank() } ?: uid,
                                createdAt = existing?.createdAt?.takeIf { it > 0 } ?: now, updatedAt = now,
                                receiptUrl = receiptUrl, receiptPath = receiptPath,
                                recurringId = existing?.recurringId ?: ""
                            )
                            SplitRepository.saveExpense(group.id, record, group.info.baseCurrency, uid, actorName, isNew) { err ->
                                busy = false
                                if (err == null) {
                                    if (oldPath.isNotBlank() && oldPath != receiptPath) SplitRepository.deleteReceiptFile(oldPath)
                                    onSaved(if (isNew) "Expense added" else "Expense updated")
                                } else {
                                    if (newUpload && receiptPath.isNotBlank()) SplitRepository.deleteReceiptFile(receiptPath)
                                    errorText = err
                                }
                            }
                        }
                        val uri = receiptUri
                        if (uri != null) {
                            SplitRepository.uploadReceipt(context, group.id, expenseId, uri) { url, path, err ->
                                if (url != null && path != null) finish(url, path, newUpload = true)
                                else { busy = false; errorText = err ?: "Receipt upload failed" }
                            }
                        } else if (removeReceipt) {
                            finish("", "", newUpload = false)
                        } else {
                            finish(existing?.receiptUrl ?: "", oldPath, newUpload = false)
                        }
                    }) { Text(if (busy) "Saving…" else "Save", fontWeight = FontWeight.Bold) }
                    }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (errorText.isNotBlank()) Text(errorText, color = AppColors.Danger, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(description, { description = it }, label = { Text("What is this expense for?") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(amountText, { amountText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                        label = { Text("Amount") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Text("Currency", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Currencies.ALL.forEach { c ->
                            PillChip(selected = currencyCode == c.code, onClick = { currencyCode = c.code }, label = "${c.symbol} ${c.code}", colors = SplitGradient)
                        }
                    }
                    if (!currencyCode.equals(group.info.baseCurrency, ignoreCase = true)) {
                        OutlinedTextField(rateText, { rateText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                            label = { Text("Exchange rate: 1 ${currency.code} = ? ${group.info.baseCurrency}") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            supportingText = { Text("Enter the rate in major units, e.g. 1 USD = 83.5 INR. Leave blank for 1:1. Balances are tracked in ${group.info.baseCurrency}.") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { openDatePicker(context, date) { picked -> date = picked } }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                            Text(java.text.SimpleDateFormat("dd MMM yyyy", Locale("en", "IN")).format(java.util.Date(date)))
                        }
                        TextButton(onClick = { date = System.currentTimeMillis() }) { Text("Today", fontWeight = FontWeight.SemiBold) }
                    }
                    Text("Category", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Food", "Rent", "Bills", "Travel", "Shopping", "Groceries", "Entertainment", "Health", "Other").forEach { c ->
                            val accent = categoryColor(c)
                            PillChip(selected = category == c, onClick = { category = c }, label = c, colors = listOf(accent, accent))
                        }
                    }
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes (optional)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)

                    Text("Receipt photo (optional)", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        when {
                            receiptUri != null -> ReceiptThumb("", receiptUri, Modifier.size(72.dp))
                            existing?.receiptUrl?.isNotBlank() == true && !removeReceipt -> ReceiptThumb(existing.receiptUrl, null, Modifier.size(72.dp))
                            else -> Box(Modifier.size(72.dp)) { Text("No receipt", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall) }
                        }
                        Column {
                            OutlinedButton(onClick = { receiptPicker.launch("image/*") }, shape = RoundedCornerShape(14.dp)) { Text(if (receiptUri != null || existing?.receiptUrl?.isNotBlank() == true) "Change receipt" else "Attach receipt") }
                            if (receiptUri != null || existing?.receiptUrl?.isNotBlank() == true) {
                                TextButton(onClick = { receiptUri = null; removeReceipt = true }) { Text("Remove receipt", color = AppColors.Danger, fontWeight = FontWeight.SemiBold) }
                            }
                        }
                    }

                    Text("Who paid?", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    val payerChoices = (group.activeMembers + group.members.filter { it.uid in paidBySelected }).distinctBy { it.uid }
                    MemberChipsRow(payerChoices, paidBySelected) { muid, on ->
                        paidBySelected = if (on) paidBySelected + muid else paidBySelected - muid
                        if (!on) paidByText.remove(muid)
                    }
                    TextButton(onClick = {
                        paidBySelected = setOf(uid)
                        paidByText.clear()
                        paidByText[uid] = amountText
                    }) { Text("I paid the full amount") }
                    paidBySelected.sortedBy { group.memberName(it) }.forEach { muid ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(group.memberName(muid), Modifier.weight(1f))
                            OutlinedTextField(
                                value = paidByText[muid] ?: "",
                                onValueChange = { paidByText[muid] = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                                label = { Text("Paid (${currency.code})") }, singleLine = true, modifier = Modifier.width(150.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                            )
                        }
                    }
                    val paidSum = paidByMinorMap().values.sum()
                    val amtMinor = Money.parseToMinor(amountText, currency) ?: 0L
                    if (amtMinor > 0) {
                        Text("Paid total: ${Money.format(paidSum, currency.code)} of ${Money.format(amtMinor, currency.code)}",
                            color = if (paidSum == amtMinor) AppColors.Success else AppColors.Danger,
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }

                    SplitInputsSection(splitState, group, currency, amountText)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurringEditorDialog(
    group: SplitGroupData, uid: String, displayName: String, existing: RecurringRule?,
    onDismiss: () -> Unit, onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val isNew = existing == null
    val baseInfo = Currencies.byCode(group.info.baseCurrency)
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var amountText by remember { mutableStateOf(existing?.let { Money.minorToText(it.amountMinor, Currencies.byCode(it.currency)) } ?: "") }
    var currencyCode by remember { mutableStateOf(existing?.currency ?: group.info.baseCurrency) }
    var rateText by remember { mutableStateOf(existing?.let { if (it.exchangeRateToBase == 1.0) "" else it.exchangeRateToBase.toString() } ?: "") }
    var paidByUid by remember {
        val existingPayer = existing?.paidByUid?.takeIf { it.isNotBlank() && group.members.any { m -> m.uid == it && m.isActive } }
        mutableStateOf(existingPayer ?: group.activeMembers.firstOrNull { it.uid == uid }?.uid ?: group.activeMembers.firstOrNull()?.uid ?: uid)
    }
    var category by remember { mutableStateOf(existing?.category ?: "Bills") }
    var frequency by remember { mutableStateOf(existing?.frequency ?: "MONTHLY") }
    var intervalText by remember { mutableStateOf((existing?.interval ?: 1).toString()) }
    var nextRunAt by remember { mutableStateOf(existing?.nextRunAt ?: System.currentTimeMillis()) }
    var active by remember { mutableStateOf(existing?.active ?: true) }
    var errorText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val currency = Currencies.byCode(currencyCode)
    val splitState = remember(existing?.id) {
        val initialType = runCatching { SplitType.valueOf(existing?.splitType ?: "EQUAL") }.getOrDefault(SplitType.EQUAL)
        val activeIds = group.activeMembers.map { it.uid }.toSet()
        if (existing == null) {
            SplitInputsState(initialType, activeIds, emptyMap(), emptyMap(), emptyMap())
        } else {
            val rInfo = Currencies.byCode(existing.currency)
            val participants = existing.participants.toSet().takeIf { it.isNotEmpty() } ?: activeIds
            SplitInputsState(
                initialType = initialType,
                participants = participants,
                exactText = if (initialType == SplitType.EXACT) existing.exactByUid.mapValues { (_, v) -> Money.minorToText(v, rInfo) } else emptyMap(),
                percentText = if (initialType == SplitType.PERCENT) existing.percentByUid.mapValues { (_, v) -> percentText(v) } else emptyMap(),
                sharesText = if (initialType == SplitType.SHARES) existing.sharesByUid.mapValues { (_, v) -> v.toString() } else emptyMap()
            )
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = AppColors.Background) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(Brush.horizontalGradient(SplitGradient))) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onDismiss) { Text("Cancel", color = Color.White, fontWeight = FontWeight.SemiBold) }
                        Text(if (isNew) "Add recurring bill" else "Edit recurring bill", fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge, color = Color.White, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                        Button(enabled = !busy, shape = RoundedCornerShape(50), colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = EdPurple, disabledContainerColor = Color.White.copy(alpha = 0.6f), disabledContentColor = EdPurple), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), onClick = {
                        errorText = ""
                        val amountMinor = Money.parseToMinor(amountText, currency)
                        if (title.isBlank()) { errorText = "Enter a title (e.g. Rent, WiFi)"; return@Button }
                        if (amountMinor == null || amountMinor <= 0) { errorText = "Enter a valid amount"; return@Button }
                        val rateInput = rateText.trim()
                        val rate = when {
                            currencyCode.equals(group.info.baseCurrency, ignoreCase = true) -> 1.0
                            rateInput.isBlank() -> 1.0
                            else -> rateInput.toDoubleOrNull() ?: -1.0
                        }
                        if (!rate.isFinite() || rate <= 0) { errorText = "Enter a valid exchange rate"; return@Button }
                        if (splitState.participants.isEmpty()) { errorText = "Select at least one person to split between"; return@Button }
                        if (paidByUid.isBlank()) { errorText = "Select who pays this bill"; return@Button }
                        // Validate the split once with the entered amounts so bad templates are rejected early.
                        val (exact, percent, shares) = splitState.maps(currency)
                        try {
                            SplitCalculator.calculate(amountMinor, splitState.splitType, splitState.participants.toList(), exact, percent, shares)
                        } catch (e: Exception) { errorText = e.message ?: "Check the split amounts"; return@Button }
                        val interval = intervalText.trim().toIntOrNull()?.coerceIn(1, 12) ?: 1
                        busy = true
                        val rule = RecurringRule(
                            id = existing?.id ?: "",
                            title = title.trim(), amountMinor = amountMinor, currency = currencyCode.uppercase(Locale.ROOT),
                            exchangeRateToBase = rate, paidByUid = paidByUid, splitType = splitState.splitType.name,
                            participants = splitState.participants.toList(),
                            exactByUid = if (splitState.splitType == SplitType.EXACT) exact else emptyMap(),
                            percentByUid = if (splitState.splitType == SplitType.PERCENT) percent else emptyMap(),
                            sharesByUid = if (splitState.splitType == SplitType.SHARES) shares else emptyMap(),
                            category = category, frequency = frequency, interval = interval,
                            nextRunAt = nextRunAt, lastRunAt = existing?.lastRunAt ?: 0L, active = active,
                            createdBy = existing?.createdBy?.takeIf { it.isNotBlank() } ?: uid,
                            createdAt = existing?.createdAt ?: 0L
                        )
                        SplitRepository.saveRecurring(group.id, rule, uid, displayName.ifBlank { group.memberName(uid) }) { err ->
                            busy = false
                            if (err == null) onSaved(if (isNew) "Recurring bill added" else "Recurring bill updated") else errorText = err
                        }
                    }) { Text(if (busy) "Saving…" else "Save", fontWeight = FontWeight.Bold) }
                    }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (errorText.isNotBlank()) Text(errorText, color = AppColors.Danger, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(title, { title = it }, label = { Text("Bill title") }, placeholder = { Text("Rent, WiFi, Cook, Maid…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(amountText, { amountText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                        label = { Text("Amount") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Text("Currency", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Currencies.ALL.forEach { c ->
                            PillChip(selected = currencyCode == c.code, onClick = { currencyCode = c.code }, label = "${c.symbol} ${c.code}", colors = SplitGradient)
                        }
                    }
                    if (!currencyCode.equals(group.info.baseCurrency, ignoreCase = true)) {
                        OutlinedTextField(rateText, { rateText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                            label = { Text("Exchange rate: 1 ${currency.code} = ? ${group.info.baseCurrency}") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            supportingText = { Text("Enter the rate in major units, e.g. 1 USD = 83.5 INR. Leave blank for 1:1. Balances are tracked in ${group.info.baseCurrency}.") })
                    }
                    Text("Paid by (same person each time)", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    val payerChoices = (group.activeMembers + group.members.filter { it.uid == paidByUid }).distinctBy { it.uid }
                    MemberChipsRow(payerChoices, setOf(paidByUid)) { muid, _ -> paidByUid = muid }
                    Text("Category", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Rent", "Bills", "Food", "Groceries", "Travel", "Other").forEach { c ->
                            val accent = categoryColor(c)
                            PillChip(selected = category == c, onClick = { category = c }, label = c, colors = listOf(accent, accent))
                        }
                    }
                    Text("Repeats", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("DAILY", "WEEKLY", "MONTHLY").forEach { f ->
                            PillChip(selected = frequency == f, onClick = { frequency = f }, label = f.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }, colors = SplitGradient)
                        }
                    }
                    OutlinedTextField(intervalText, { intervalText = it.filter { c -> c.isDigit() }.take(2) },
                        label = { Text("Every N periods (1 = every time)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("First / next run:", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                        OutlinedButton(onClick = { openDatePicker(context, nextRunAt) { picked -> nextRunAt = picked } }, shape = RoundedCornerShape(14.dp)) {
                            Text(java.text.SimpleDateFormat("dd MMM yyyy", Locale("en", "IN")).format(java.util.Date(nextRunAt)))
                        }
                        TextButton(onClick = { nextRunAt = System.currentTimeMillis() }) { Text("Today", fontWeight = FontWeight.SemiBold) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Active", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = AppColors.Ink)
                        Switch(checked = active, onCheckedChange = { active = it })
                    }
                    SplitInputsSection(splitState, group, currency, amountText)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettleDialog(
    group: SplitGroupData, uid: String, displayName: String, prefill: DebtTransfer?,
    onDismiss: () -> Unit, onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val baseCurrency = Currencies.byCode(group.info.baseCurrency)
    val isInr = group.info.baseCurrency.equals("INR", ignoreCase = true)
    val methods = if (isInr) listOf("UPI", "Cash", "Bank transfer", "Other") else listOf("Cash", "Bank transfer", "Other")
    val selectableMembers = (group.activeMembers + group.members.filter { it.uid == prefill?.fromUid || it.uid == prefill?.toUid }).distinctBy { it.uid }
    var fromUid by remember { mutableStateOf(prefill?.fromUid ?: uid) }
    var toUid by remember {
        mutableStateOf(
            prefill?.toUid
                ?: group.activeMembers.firstOrNull { it.uid != uid }?.uid
                ?: uid
        )
    }
    var amountText by remember { mutableStateOf(prefill?.let { Money.minorToText(it.amountMinor, baseCurrency) } ?: "") }
    var method by remember { mutableStateOf(methods.first()) }
    var note by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(System.currentTimeMillis()) }
    var errorText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val amountMinor = Money.parseToMinor(amountText, baseCurrency)
    val toMember = group.members.firstOrNull { it.uid == toUid }
    val upiLink = if (amountMinor != null && amountMinor > 0 && toMember != null)
        UpiLink.build(toMember.upiId, toMember.name, amountMinor, group.info.baseCurrency, "Settle up for ${group.info.name}")
    else null
    val suggested = remember(group.expenses, group.settlements, group.info.simplifyDebts, fromUid, toUid) {
        BalanceCalculator.debts(group).firstOrNull { it.fromUid == fromUid && it.toUid == toUid }?.amountMinor
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = Color.White,
        title = { Text("Settle up", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (errorText.isNotBlank()) Text(errorText, color = AppColors.Danger, fontWeight = FontWeight.SemiBold)
                Text("From (who pays)", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                MemberChipsRow(selectableMembers, setOf(fromUid)) { m, _ -> fromUid = m }
                Text("To (who receives)", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                MemberChipsRow(selectableMembers, setOf(toUid)) { m, _ -> toUid = m }
                OutlinedTextField(amountText, { amountText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                    label = { Text("Amount (${group.info.baseCurrency})") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                val amt = amountMinor
                if (amt != null && amt > 0 && fromUid != toUid) {
                    if (suggested != null && amt > suggested) {
                        Text(
                            "This is more than the ${fmtMinor(suggested, group.info.baseCurrency)} currently outstanding from ${group.memberName(fromUid)} to ${group.memberName(toUid)}. The extra will flip the balance.",
                            color = AppColors.Warning, style = MaterialTheme.typography.bodySmall
                        )
                    } else if (suggested == null) {
                        Text(
                            "No outstanding amount from ${group.memberName(fromUid)} to ${group.memberName(toUid)} in this direction. It will be recorded as an advance.",
                            color = AppColors.Warning, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Text("Method", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    methods.forEach { m ->
                        PillChip(selected = method == m, onClick = { method = m }, label = m, colors = SplitGradient)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { openDatePicker(context, date) { picked -> date = picked } }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                        Text(java.text.SimpleDateFormat("dd MMM yyyy", Locale("en", "IN")).format(java.util.Date(date)))
                    }
                    TextButton(onClick = { date = System.currentTimeMillis() }) { Text("Today", fontWeight = FontWeight.SemiBold) }
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (toMember != null && toMember.upiId.isBlank() && group.info.baseCurrency.equals("INR", true)) {
                    Text("${toMember.name} has no UPI ID in this group (Members tab).", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (upiLink != null) {
                    OutlinedButton(onClick = {
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(upiLink))) }
                        catch (_: Exception) { errorText = "No UPI app found on this device" }
                    }, shape = RoundedCornerShape(50)) { Text("Pay via UPI", fontWeight = FontWeight.SemiBold) }
                }
                GradientButton(enabled = !busy, colors = SplitGradient, onClick = {
                    errorText = ""
                    if (fromUid == toUid) { errorText = "From and To must be different people"; return@GradientButton }
                    val amt = amountMinor
                    if (amt == null || amt <= 0) { errorText = "Enter a valid amount"; return@GradientButton }
                    busy = true
                    val settlement = Settlement(
                        fromUid = fromUid, toUid = toUid, amountMinor = amt, currency = group.info.baseCurrency.uppercase(Locale.ROOT),
                        date = date, method = method, note = note.trim(), createdBy = uid, createdAt = System.currentTimeMillis()
                    )
                    SplitRepository.saveSettlement(group.id, settlement, uid, displayName.ifBlank { group.memberName(uid) }, group) { err ->
                        busy = false
                        if (err == null) onSaved("Settlement recorded") else errorText = err
                    }
                }) { Text(if (busy) "Saving…" else "Mark as settled", fontWeight = FontWeight.Bold) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = AppColors.Muted) } }
    )
}
