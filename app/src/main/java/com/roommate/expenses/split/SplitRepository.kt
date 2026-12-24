package com.roommate.expenses.split

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.storage.FirebaseStorage
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object SplitRepository {
    val db: DatabaseReference get() = FirebaseDatabase.getInstance().reference
    val auth: FirebaseAuth get() = FirebaseAuth.getInstance()
    fun groupRef(groupId: String) = db.child("splitGroups").child(groupId)
    fun userGroupsRef(uid: String) = db.child("users").child(uid).child("splitGroups")

    fun newInviteCode(): String = (100000..999999).random().toString()

    /**
     * RTDB write Tasks only complete on server acknowledgement, which never
     * arrives while offline (the write sits in the disk queue). Treat the
     * write as done after a short grace period so the UI stays responsive
     * offline; the queued write still syncs on reconnect and the local
     * listener immediately reflects the cached value.
     */
    private fun awaitOptimistic(task: Task<Void>, onDone: (String?) -> Unit) {
        val finished = AtomicBoolean(false)
        fun done(err: String?) {
            if (finished.compareAndSet(false, true)) onDone(err)
        }
        task.addOnCompleteListener { t ->
            if (t.isSuccessful) done(null) else done(t.exception?.message ?: "Permission denied")
        }
        Handler(Looper.getMainLooper()).postDelayed({ done(null) }, 1500L)
    }

    /** Blocking await with a bounded timeout so offline workers never hang forever. */
    private fun <T> awaitBlocking(task: Task<T>, timeoutMs: Long = 12_000L): T =
        Tasks.await(task, timeoutMs, TimeUnit.MILLISECONDS)

    // ---------- Parsing ----------
    private fun parseMember(uid: String, m: DataSnapshot): SplitMember = SplitMember(
        uid = uid,
        name = m.child("name").value as? String ?: "",
        upiId = m.child("upiId").value as? String ?: "",
        role = m.child("role").value as? String ?: "member",
        joinedAt = (m.child("joinedAt").value as? Number)?.toLong() ?: 0L,
        leftAt = (m.child("leftAt").value as? Number)?.toLong() ?: 0L
    )

    fun parseGroup(id: String, s: DataSnapshot): SplitGroupData {
        val infoSnap = s.child("info")
        val info = SplitGroupInfo(
            name = infoSnap.child("name").value as? String ?: "",
            createdBy = infoSnap.child("createdBy").value as? String ?: "",
            createdAt = (infoSnap.child("createdAt").value as? Number)?.toLong() ?: 0L,
            baseCurrency = infoSnap.child("baseCurrency").value as? String ?: "INR",
            simplifyDebts = infoSnap.child("simplifyDebts").value as? Boolean ?: true,
            inviteCode = infoSnap.child("inviteCode").value as? String ?: "",
            archived = infoSnap.child("archived").value as? Boolean ?: false
        )
        val members = s.child("members").children.mapNotNull { m ->
            val uid = m.key ?: return@mapNotNull null
            parseMember(uid, m)
        }.sortedBy { it.joinedAt }
        val expenses = s.child("expenses").children.mapNotNull { e ->
            val eid = e.key ?: return@mapNotNull null
            SplitExpense(
                id = eid,
                description = e.child("description").value as? String ?: "",
                category = e.child("category").value as? String ?: "Other",
                date = (e.child("date").value as? Number)?.toLong() ?: 0L,
                notes = e.child("notes").value as? String ?: "",
                currency = (e.child("currency").value as? String ?: info.baseCurrency).uppercase(Locale.ROOT),
                exchangeRateToBase = (e.child("exchangeRateToBase").value as? Number)?.toDouble() ?: 1.0,
                amountMinor = (e.child("amountMinor").value as? Number)?.toLong() ?: 0L,
                baseAmountMinor = (e.child("baseAmountMinor").value as? Number)?.toLong() ?: 0L,
                splitType = e.child("splitType").value as? String ?: "EQUAL",
                paidBy = longMap(e.child("paidBy")),
                splits = longMap(e.child("splits")),
                paidByInput = longMap(e.child("paidByInput")),
                exactInput = longMap(e.child("exactInput")),
                percentInput = doubleMap(e.child("percentInput")),
                sharesInput = longMap(e.child("sharesInput")),
                createdBy = e.child("createdBy").value as? String ?: "",
                createdAt = (e.child("createdAt").value as? Number)?.toLong() ?: 0L,
                updatedAt = (e.child("updatedAt").value as? Number)?.toLong() ?: 0L,
                receiptUrl = e.child("receiptUrl").value as? String ?: "",
                receiptPath = e.child("receiptPath").value as? String ?: "",
                recurringId = e.child("recurringId").value as? String ?: ""
            )
        }.sortedByDescending { it.date }
        val settlements = s.child("settlements").children.mapNotNull { st ->
            val sid = st.key ?: return@mapNotNull null
            Settlement(
                id = sid,
                fromUid = st.child("fromUid").value as? String ?: "",
                toUid = st.child("toUid").value as? String ?: "",
                amountMinor = (st.child("amountMinor").value as? Number)?.toLong() ?: 0L,
                currency = st.child("currency").value as? String ?: info.baseCurrency,
                date = (st.child("date").value as? Number)?.toLong() ?: 0L,
                method = st.child("method").value as? String ?: "Cash",
                note = st.child("note").value as? String ?: "",
                createdBy = st.child("createdBy").value as? String ?: "",
                createdAt = (st.child("createdAt").value as? Number)?.toLong() ?: 0L
            )
        }.sortedByDescending { it.date }
        val recurring = s.child("recurring").children.mapNotNull { r ->
            val rid = r.key ?: return@mapNotNull null
            RecurringRule(
                id = rid,
                title = r.child("title").value as? String ?: "",
                amountMinor = (r.child("amountMinor").value as? Number)?.toLong() ?: 0L,
                currency = (r.child("currency").value as? String ?: info.baseCurrency).uppercase(Locale.ROOT),
                exchangeRateToBase = (r.child("exchangeRateToBase").value as? Number)?.toDouble() ?: 1.0,
                paidByUid = r.child("paidByUid").value as? String ?: "",
                splitType = r.child("splitType").value as? String ?: "EQUAL",
                participants = r.child("participants").children.mapNotNull { it.value as? String },
                exactByUid = longMap(r.child("exactByUid")),
                percentByUid = doubleMap(r.child("percentByUid")),
                sharesByUid = longMap(r.child("sharesByUid")),
                category = r.child("category").value as? String ?: "Bills",
                frequency = r.child("frequency").value as? String ?: "MONTHLY",
                interval = (r.child("interval").value as? Number)?.toInt() ?: 1,
                nextRunAt = (r.child("nextRunAt").value as? Number)?.toLong() ?: System.currentTimeMillis(),
                lastRunAt = (r.child("lastRunAt").value as? Number)?.toLong() ?: 0L,
                active = r.child("active").value as? Boolean ?: true,
                createdBy = r.child("createdBy").value as? String ?: "",
                createdAt = (r.child("createdAt").value as? Number)?.toLong() ?: 0L
            )
        }.sortedBy { it.nextRunAt }
        val activity = s.child("activity").children.mapNotNull { a ->
            val aid = a.key ?: return@mapNotNull null
            GroupActivity(
                id = aid,
                type = a.child("type").value as? String ?: "",
                actorUid = a.child("actorUid").value as? String ?: "",
                actorName = a.child("actorName").value as? String ?: "",
                at = (a.child("at").value as? Number)?.toLong() ?: 0L,
                refId = a.child("refId").value as? String ?: "",
                summary = a.child("summary").value as? String ?: ""
            )
        }.sortedByDescending { it.at }
        return SplitGroupData(id, info, members, expenses, settlements, recurring, activity)
    }

    private fun longMap(s: DataSnapshot): Map<String, Long> =
        s.children.mapNotNull { c -> val k = c.key ?: return@mapNotNull null; k to ((c.value as? Number)?.toLong() ?: 0L) }.toMap()

    private fun doubleMap(s: DataSnapshot): Map<String, Double> =
        s.children.mapNotNull { c -> val k = c.key ?: return@mapNotNull null; k to ((c.value as? Number)?.toDouble() ?: 0.0) }.toMap()

    private fun memberActivity(type: String, actorUid: String, actorName: String, refId: String, summary: String) = mapOf(
        "type" to type, "actorUid" to actorUid, "actorName" to actorName,
        "at" to ServerValue.TIMESTAMP, "refId" to refId, "summary" to summary
    )

    private fun newActivityKey(groupId: String): String =
        groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"

    // ---------- Writes ----------
    fun createGroup(name: String, baseCurrency: String, uid: String, displayName: String, onDone: (String?) -> Unit) {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return onDone("Enter a group name")
        val gid = groupRef("").push().key ?: return onDone("Could not create group")
        val code = newInviteCode()
        val now = System.currentTimeMillis()
        val safeName = displayName.ifBlank { "Member" }
        val info = mapOf(
            "name" to cleanName, "createdBy" to uid, "createdAt" to ServerValue.TIMESTAMP,
            "baseCurrency" to baseCurrency.uppercase(Locale.ROOT), "simplifyDebts" to true,
            "inviteCode" to code, "archived" to false
        )
        // Sequential writes (queued in order even offline) so security rules can
        // verify the group's creator when the member, invite code and activity are written.
        groupRef(gid).child("info").setValue(info)
        val member = SplitMember(uid = uid, name = safeName, role = "admin", joinedAt = now, leftAt = 0L)
        val updates = mutableMapOf<String, Any?>(
            "splitGroups/$gid/members/$uid" to member.toMap(),
            "splitInviteCodes/$code" to gid,
            "users/$uid/splitGroups/$gid" to true
        )
        val memberTask = db.updateChildren(updates)
        db.updateChildren(
            mapOf(
                "splitGroups/$gid/activity/${newActivityKey(gid)}" to
                    memberActivity("group_created", uid, safeName, gid, "$safeName created the group")
            )
        )
        awaitOptimistic(memberTask, onDone)
    }

    fun joinGroupByCode(code: String, uid: String, displayName: String, onDone: (String?) -> Unit) {
        val clean = code.trim()
        if (clean.length != 6 || !clean.all { it.isDigit() }) return onDone("Enter the 6-digit invite code")
        db.child("splitInviteCodes").child(clean).get()
            .addOnSuccessListener { snap ->
                val gid = snap.getValue(String::class.java)
                if (gid.isNullOrBlank()) { onDone("That invite code was not found"); return@addOnSuccessListener }
                val safeName = displayName.ifBlank { "Member" }

                fun finishJoin(existing: SplitMember?) {
                    val now = System.currentTimeMillis()
                    val member = SplitMember(
                        uid = uid,
                        name = existing?.name?.takeIf { it.isNotBlank() } ?: safeName,
                        upiId = existing?.upiId.orEmpty(),
                        role = existing?.role?.takeIf { it == "admin" } ?: "member",
                        joinedAt = existing?.joinedAt?.takeIf { it > 0 } ?: now,
                        leftAt = 0L
                    )
                    val memberMap = member.toMap() + mapOf("joinCode" to clean)
                    groupRef(gid).child("members").child(uid).setValue(memberMap)
                        .addOnCompleteListener { task ->
                            if (!task.isSuccessful) {
                                onDone(task.exception?.message ?: "Could not join group")
                                return@addOnCompleteListener
                            }
                            val updates = mapOf(
                                "users/$uid/splitGroups/$gid" to true,
                                "splitGroups/$gid/activity/${newActivityKey(gid)}" to
                                    memberActivity("member_joined", uid, member.name, gid, "${member.name} joined the group")
                            )
                            awaitOptimistic(db.updateChildren(updates), onDone)
                        }
                }

                // Members can read their own record. If the read is denied the user is not a
                // member yet, so proceed straight to joining with the invite code.
                groupRef(gid).child("members").child(uid).get()
                    .addOnSuccessListener { memberSnap ->
                        val existing = if (memberSnap.exists()) parseMember(uid, memberSnap) else null
                        if (existing != null && existing.isActive) {
                            userGroupsRef(uid).child(gid).setValue(true)
                            onDone("You are already a member of this group")
                        } else {
                            finishJoin(existing)
                        }
                    }
                    .addOnFailureListener { finishJoin(null) }
            }
            .addOnFailureListener { onDone(it.message ?: "Could not look up invite code") }
    }

    fun rotateInviteCode(groupId: String, oldCode: String, onDone: (String?) -> Unit) {
        var code = newInviteCode()
        while (code == oldCode) code = newInviteCode()
        val updates = mutableMapOf<String, Any?>(
            "splitGroups/$groupId/info/inviteCode" to code,
            "splitInviteCodes/$code" to groupId
        )
        if (oldCode.isNotBlank()) updates["splitInviteCodes/$oldCode"] = null
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun setArchived(groupId: String, archived: Boolean, onDone: (String?) -> Unit) {
        awaitOptimistic(groupRef(groupId).child("info/archived").setValue(archived), onDone)
    }

    fun setSimplifyDebts(groupId: String, simplify: Boolean, onDone: (String?) -> Unit) {
        awaitOptimistic(groupRef(groupId).child("info/simplifyDebts").setValue(simplify), onDone)
    }

    fun updateMemberUpi(groupId: String, member: SplitMember, upiId: String, onDone: (String?) -> Unit) {
        val updated = member.copy(upiId = upiId.trim())
        awaitOptimistic(groupRef(groupId).child("members").child(member.uid).setValue(updated.toMap()), onDone)
    }

    fun leaveGroup(groupId: String, member: SplitMember, actorName: String, onDone: (String?) -> Unit) {
        val now = System.currentTimeMillis()
        // Keep the member record (with leftAt) so historical expenses and settlements keep their name.
        // The activity row + pointer cleanup are written first while the member is still active so the
        // security rules can verify membership; the member record is marked as left last.
        val updated = member.copy(leftAt = now)
        val pre = mapOf(
            "users/${member.uid}/splitGroups/$groupId" to null,
            "splitGroups/$groupId/activity/${newActivityKey(groupId)}" to
                memberActivity("member_left", member.uid, actorName, groupId, "$actorName left the group")
        )
        db.updateChildren(pre)
        val memberTask = groupRef(groupId).child("members").child(member.uid).setValue(updated.toMap())
        awaitOptimistic(memberTask, onDone)
    }

    fun removeMember(groupId: String, target: SplitMember, actorUid: String, actorName: String, onDone: (String?) -> Unit) {
        val now = System.currentTimeMillis()
        val updated = target.copy(leftAt = now, role = "member")
        val updates = mutableMapOf<String, Any?>(
            "splitGroups/$groupId/members/${target.uid}" to updated.toMap(),
            "users/${target.uid}/splitGroups/$groupId" to null,
            "splitGroups/$groupId/activity/${newActivityKey(groupId)}" to
                memberActivity("member_removed", actorUid, actorName, target.uid, "$actorName removed ${target.name} from the group")
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun deleteGroup(groupId: String, group: SplitGroupData, actorName: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>()
        group.members.forEach { m -> updates["users/${m.uid}/splitGroups/$groupId"] = null }
        if (group.info.inviteCode.isNotBlank()) updates["splitInviteCodes/${group.info.inviteCode}"] = null
        updates["splitGroups/$groupId"] = null
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun expenseToMap(e: SplitExpense): Map<String, Any?> = mapOf(
        "description" to e.description, "category" to e.category, "date" to e.date, "notes" to e.notes,
        "currency" to e.currency, "exchangeRateToBase" to e.exchangeRateToBase,
        "amountMinor" to e.amountMinor, "baseAmountMinor" to e.baseAmountMinor,
        "splitType" to e.splitType, "paidBy" to e.paidBy, "splits" to e.splits,
        "paidByInput" to e.paidByInput, "exactInput" to e.exactInput,
        "percentInput" to e.percentInput, "sharesInput" to e.sharesInput,
        "createdBy" to e.createdBy, "createdAt" to e.createdAt, "updatedAt" to ServerValue.TIMESTAMP,
        "receiptUrl" to e.receiptUrl, "receiptPath" to e.receiptPath, "recurringId" to e.recurringId
    )

    fun saveExpense(
        groupId: String, expense: SplitExpense, baseCurrencyCode: String,
        actorUid: String, actorName: String, isNew: Boolean, onDone: (String?) -> Unit
    ) {
        val id = expense.id.ifBlank { groupRef(groupId).child("expenses").push().key ?: return onDone("Could not save expense") }
        expense.id = id
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/expenses/$id"] = expenseToMap(expense)
        val summary = if (isNew)
            "$actorName added \"${expense.description}\" (${Money.format(expense.baseAmountMinor, baseCurrencyCode)})"
        else "$actorName edited \"${expense.description}\""
        updates["splitGroups/$groupId/activity/${newActivityKey(groupId)}"] =
            memberActivity(if (isNew) "expense_added" else "expense_edited", actorUid, actorName, id, summary)
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun deleteExpense(groupId: String, expense: SplitExpense, actorUid: String, actorName: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>(
            "splitGroups/$groupId/expenses/${expense.id}" to null,
            "splitGroups/$groupId/activity/${newActivityKey(groupId)}" to
                memberActivity("expense_deleted", actorUid, actorName, expense.id, "$actorName deleted \"${expense.description}\"")
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun saveSettlement(groupId: String, s: Settlement, actorUid: String, actorName: String, group: SplitGroupData, onDone: (String?) -> Unit) {
        val id = groupRef(groupId).child("settlements").push().key ?: return onDone("Could not record settlement")
        s.id = id
        val updates = mutableMapOf<String, Any?>(
            "splitGroups/$groupId/settlements/$id" to mapOf(
                "fromUid" to s.fromUid, "toUid" to s.toUid, "amountMinor" to s.amountMinor, "currency" to s.currency,
                "date" to s.date, "method" to s.method, "note" to s.note, "createdBy" to s.createdBy,
                "createdAt" to ServerValue.TIMESTAMP
            ),
            "splitGroups/$groupId/activity/${newActivityKey(groupId)}" to mapOf(
                "type" to "settlement", "actorUid" to actorUid, "actorName" to actorName,
                "at" to ServerValue.TIMESTAMP, "refId" to id,
                "summary" to "${group.memberName(s.fromUid)} settled ${Money.format(s.amountMinor, group.info.baseCurrency)} with ${group.memberName(s.toUid)}"
            )
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun deleteSettlement(groupId: String, s: Settlement, actorUid: String, actorName: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>(
            "splitGroups/$groupId/settlements/${s.id}" to null,
            "splitGroups/$groupId/activity/${newActivityKey(groupId)}" to
                memberActivity("settlement_deleted", actorUid, actorName, s.id, "$actorName removed a settlement record")
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun saveRecurring(groupId: String, rule: RecurringRule, actorUid: String, actorName: String, onDone: (String?) -> Unit) {
        val id = rule.id.ifBlank { groupRef(groupId).child("recurring").push().key ?: return onDone("Could not save recurring bill") }
        rule.id = id
        val map = mapOf<String, Any?>(
            "title" to rule.title, "amountMinor" to rule.amountMinor, "currency" to rule.currency,
            "exchangeRateToBase" to rule.exchangeRateToBase, "paidByUid" to rule.paidByUid, "splitType" to rule.splitType,
            "participants" to rule.participants, "exactByUid" to rule.exactByUid, "percentByUid" to rule.percentByUid,
            "sharesByUid" to rule.sharesByUid, "category" to rule.category, "frequency" to rule.frequency,
            "interval" to rule.interval, "nextRunAt" to rule.nextRunAt, "lastRunAt" to rule.lastRunAt,
            "active" to rule.active, "createdBy" to rule.createdBy, "createdAt" to if (rule.createdAt == 0L) ServerValue.TIMESTAMP else rule.createdAt
        )
        val updates = mutableMapOf<String, Any?>(
            "splitGroups/$groupId/recurring/$id" to map,
            "splitGroups/$groupId/activity/${newActivityKey(groupId)}" to
                memberActivity("recurring_saved", actorUid, actorName, id, "$actorName set up recurring bill \"${rule.title}\"")
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    /** Pauses/resumes a recurring rule without rewriting its schedule or logging a duplicate activity row. */
    fun setRecurringActive(groupId: String, ruleId: String, active: Boolean, onDone: (String?) -> Unit) {
        awaitOptimistic(groupRef(groupId).child("recurring").child(ruleId).child("active").setValue(active), onDone)
    }

    fun deleteRecurring(groupId: String, ruleId: String, actorUid: String, actorName: String, title: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>(
            "splitGroups/$groupId/recurring/$ruleId" to null,
            "splitGroups/$groupId/activity/${newActivityKey(groupId)}" to
                memberActivity("recurring_deleted", actorUid, actorName, ruleId, "$actorName removed recurring bill \"$title\"")
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    // ---------- Recurring generation ----------
    private fun recurringParticipantUids(group: SplitGroupData, rule: RecurringRule): List<String> {
        val active = group.activeMembers.map { it.uid }.toSet()
        val chosen = rule.participants.filter { it in active }.distinct()
        return if (chosen.isNotEmpty()) chosen else group.activeMembers.map { it.uid }
    }

    private fun recurringPayerUid(group: SplitGroupData, rule: RecurringRule, participants: List<String>): String {
        val active = group.activeMembers.map { it.uid }.toSet()
        return rule.paidByUid.takeIf { it in active }
            ?: rule.createdBy.takeIf { it in active }
            ?: participants.firstOrNull { it in active }
            ?: group.activeMembers.firstOrNull()?.uid
            ?: ""
    }

    /**
     * Creates one recurring occurrence. Returns true when a new expense was
     * written, false when that period was already recorded, and null when the
     * rule cannot be calculated right now (caller should leave nextRunAt put).
     */
    private fun createRecurringExpenseBlocking(
        groupId: String, group: SplitGroupData, rule: RecurringRule,
        occurrenceAt: Long, now: Long, actorUid: String, actorName: String, dateAsNow: Boolean = false
    ): Boolean? {
        val participants = recurringParticipantUids(group, rule)
        if (participants.isEmpty()) return null
        val payer = recurringPayerUid(group, rule, participants)
        if (payer.isBlank()) return null
        val fromC = Currencies.byCode(rule.currency)
        val toC = Currencies.byCode(group.info.baseCurrency)
        val rate = if (rule.exchangeRateToBase.isFinite() && rule.exchangeRateToBase > 0) rule.exchangeRateToBase else 1.0
        val baseMinor = Money.convertMinor(rule.amountMinor, rate, fromC.minorDigits, toC.minorDigits)
        if (baseMinor <= 0) return null
        val splitType = try { SplitType.valueOf(rule.splitType) } catch (_: Exception) { return null }
        val splitsRuleCurrency = try {
            SplitCalculator.calculate(
                rule.amountMinor, splitType, participants,
                rule.exactByUid, rule.percentByUid, rule.sharesByUid
            )
        } catch (_: Exception) { return null }
        val splitsBase = SplitCalculator.adjustSum(
            splitsRuleCurrency.mapValues { (_, v) -> Money.convertMinor(v, rate, fromC.minorDigits, toC.minorDigits) },
            baseMinor
        )
        val expenseId = RecurringSchedule.periodKey(rule.id, occurrenceAt, rule.frequency)
        val expenseRef = groupRef(groupId).child("expenses").child(expenseId)
        val existing = awaitBlocking(expenseRef.get(), 8_000L)
        if (existing.exists()) return false
        val expense = SplitExpense(
            id = expenseId, description = rule.title, category = rule.category,
            date = if (dateAsNow) now else occurrenceAt,
            notes = "Recurring bill", currency = rule.currency.uppercase(Locale.ROOT),
            exchangeRateToBase = rate, amountMinor = rule.amountMinor, baseAmountMinor = baseMinor,
            splitType = rule.splitType, paidBy = mapOf(payer to baseMinor), splits = splitsBase,
            paidByInput = mapOf(payer to rule.amountMinor),
            exactInput = if (splitType == SplitType.EXACT) participants.associateWith { rule.exactByUid[it] ?: 0L } else emptyMap(),
            percentInput = if (splitType == SplitType.PERCENT) participants.associateWith { rule.percentByUid[it] ?: 0.0 } else emptyMap(),
            sharesInput = if (splitType == SplitType.SHARES) participants.associateWith { rule.sharesByUid[it] ?: 0L } else emptyMap(),
            createdBy = rule.createdBy, createdAt = now, updatedAt = now, recurringId = rule.id
        )
        val updates = mapOf(
            "splitGroups/$groupId/expenses/$expenseId" to expenseToMap(expense),
            "splitGroups/$groupId/activity/act_$expenseId" to mapOf(
                "type" to "recurring_generated", "actorUid" to actorUid, "actorName" to actorName,
                "at" to ServerValue.TIMESTAMP, "refId" to expenseId,
                "summary" to "Recurring bill \"${rule.title}\" was added automatically"
            )
        )
        awaitBlocking(db.updateChildren(updates), 15_000L)
        return true
    }

    /**
     * Generates every due occurrence for the group's active recurring rules.
     * Idempotent: each period has a deterministic expense id. The schedule only
     * advances across periods whose generation succeeded (or already existed),
     * never past a failing one. Any active member may run this: the security
     * rules only let non-admins update `nextRunAt` / `lastRunAt`.
     */
    fun generateDueRecurringBlocking(groupId: String, group: SplitGroupData, actorUid: String, actorName: String): Int {
        if (group.info.archived) return 0
        if (actorUid.isBlank() || !group.isActiveMember(actorUid)) return 0
        var generated = 0
        val now = System.currentTimeMillis()
        for (rule in group.recurring.filter { it.active && it.nextRunAt > 0 && it.nextRunAt <= now }) {
            try {
                var next = rule.nextRunAt
                var processed = 0
                var blocked = false
                while (next <= now && processed < 366) {
                    val result = createRecurringExpenseBlocking(groupId, group, rule, next, now, actorUid, actorName)
                    if (result == null) { blocked = true; break }
                    if (result) generated++
                    next = RecurringSchedule.nextRunAfter(next, rule.frequency, rule.interval)
                    processed++
                }
                // If the very first period failed there is nothing to advance; on a later
                // failure `next` still points at the failed period so it is retried later.
                if (processed == 0 && blocked) continue
                val updates = mutableMapOf<String, Any?>(
                    "splitGroups/$groupId/recurring/${rule.id}/nextRunAt" to next
                )
                if (processed > 0) updates["splitGroups/$groupId/recurring/${rule.id}/lastRunAt"] = now
                awaitBlocking(db.updateChildren(updates), 15_000L)
            } catch (_: Exception) {
                // Offline, deleted rule or permission denied: leave this rule for next time.
            }
        }
        return generated
    }

    /**
     * "Run now": records the rule's next occurrence immediately (dated today)
     * and advances the schedule by one period. If the period is already
     * recorded, only the schedule is advanced.
     */
    fun generateRuleNowBlocking(groupId: String, group: SplitGroupData, rule: RecurringRule, actorUid: String, actorName: String): Int {
        if (group.info.archived) throw IllegalStateException("Group is archived")
        if (!group.isActiveMember(actorUid)) throw IllegalStateException("You are no longer a member of this group")
        if (!rule.active) throw IllegalStateException("Turn the recurring bill on first")
        val now = System.currentTimeMillis()
        val occurrence = if (rule.nextRunAt > 0L) rule.nextRunAt else now
        val inserted = createRecurringExpenseBlocking(groupId, group, rule, occurrence, now, actorUid, actorName, dateAsNow = true)
            ?: throw IllegalStateException("Could not calculate this recurring bill")
        val updates = mapOf(
            "splitGroups/$groupId/recurring/${rule.id}/nextRunAt" to
                RecurringSchedule.nextRunAfter(occurrence, rule.frequency, rule.interval),
            "splitGroups/$groupId/recurring/${rule.id}/lastRunAt" to now
        )
        awaitBlocking(db.updateChildren(updates), 15_000L)
        return if (inserted) 1 else 0
    }

    /**
     * Reads, downscales and compresses a picked receipt image off the main
     * thread, then uploads it as a JPEG. Caps the long edge at 1280px so
     * receipts stay small (upload rules enforce under 5 MB and image content type).
     */
    fun uploadReceipt(
        context: Context, groupId: String, expenseId: String, uri: Uri,
        onDone: (url: String?, path: String?, error: String?) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        val settled = AtomicBoolean(false)
        fun finish(url: String?, path: String?, error: String?) {
            if (settled.compareAndSet(false, true)) main.post { onDone(url, path, error) }
        }
        main.postDelayed({ finish(null, null, "Receipt upload timed out. Check your connection.") }, 45_000L)
        Thread {
            try {
                val resolver = context.contentResolver
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    finish(null, null, "Could not read that image")
                    return@Thread
                }
                var sample = 1
                while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                if (decoded == null) {
                    finish(null, null, "Could not read that image")
                    return@Thread
                }
                val maxEdge = 1280
                val scaled = if (decoded.width > maxEdge || decoded.height > maxEdge) {
                    val ratio = maxEdge.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                    Bitmap.createScaledBitmap(
                        decoded,
                        (decoded.width * ratio).toInt().coerceAtLeast(1),
                        (decoded.height * ratio).toInt().coerceAtLeast(1),
                        true
                    )
                } else decoded
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
                var bytes = out.toByteArray()
                if (bytes.size > 2 * 1024 * 1024) {
                    out.reset()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 62, out)
                    bytes = out.toByteArray()
                }
                if (scaled !== decoded) scaled.recycle()
                decoded.recycle()
                val path = "splitReceipts/$groupId/$expenseId/${System.currentTimeMillis()}.jpg"
                val ref = FirebaseStorage.getInstance().reference.child(path)
                val metadata = com.google.firebase.storage.StorageMetadata.Builder()
                    .setContentType("image/jpeg")
                    .build()
                ref.putBytes(bytes, metadata)
                    .continueWithTask { task ->
                        if (task.isSuccessful) ref.downloadUrl
                        else throw task.exception ?: IllegalStateException("Upload failed")
                    }
                    .addOnSuccessListener { url -> finish(url.toString(), path, null) }
                    .addOnFailureListener { finish(null, null, it.message ?: "Receipt upload failed") }
            } catch (e: Exception) {
                finish(null, null, e.message ?: "Receipt upload failed")
            } catch (_: OutOfMemoryError) {
                finish(null, null, "That image is too large to process")
            }
        }.start()
    }

    fun deleteReceiptFile(path: String) {
        if (path.isBlank()) return
        FirebaseStorage.getInstance().reference.child(path).delete()
            .addOnFailureListener { /* Best-effort cleanup; the record may already be gone. */ }
    }

    fun startOfDayMillis(at: Long): Long = Calendar.getInstance().apply {
        timeInMillis = at
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
