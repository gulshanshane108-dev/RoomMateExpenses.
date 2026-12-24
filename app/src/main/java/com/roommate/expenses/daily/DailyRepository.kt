package com.roommate.expenses.daily

import android.os.Handler
import android.os.Looper
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Realtime Database access for the Daily ledger, stored under
 * `rooms/{roomId}/daily/{services, entries, payments, settlements, meta}`.
 * Membership and roles come from the existing room (`rooms/{roomId}/members`).
 */
object DailyRepository {
    val db: DatabaseReference get() = FirebaseDatabase.getInstance().reference
    val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    fun dailyRef(roomId: String): DatabaseReference = db.child("rooms").child(roomId).child("daily")
    fun servicesRef(roomId: String): DatabaseReference = dailyRef(roomId).child("services")
    fun entriesRef(roomId: String): DatabaseReference = dailyRef(roomId).child("entries")
    fun metaRef(roomId: String): DatabaseReference = dailyRef(roomId).child("meta")
    fun paymentsRef(roomId: String, monthKey: String): DatabaseReference = dailyRef(roomId).child("payments").child(monthKey)
    fun settlementsRef(roomId: String, monthKey: String): DatabaseReference = dailyRef(roomId).child("settlements").child(monthKey)

    fun defaultServiceNames(): List<String> = listOf("Milk", "Maid", "Water")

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

    // ---------- Parsing ----------
    fun parseDaily(s: DataSnapshot): DailyRoomData {
        val services = s.child("services").children.mapNotNull { c ->
            val id = c.key ?: return@mapNotNull null
            DailyService(
                id = id,
                name = c.child("name").value as? String ?: "",
                monthlyRateMinor = (c.child("monthlyRateMinor").value as? Number)?.toLong() ?: 0L,
                unitLabel = c.child("unitLabel").value as? String ?: "day",
                activeFromDay = c.child("activeFromDay").value as? String ?: "",
                activeUntilDay = c.child("activeUntilDay").value as? String ?: "",
                createdBy = c.child("createdBy").value as? String ?: "",
                createdAt = (c.child("createdAt").value as? Number)?.toLong() ?: 0L,
                updatedBy = c.child("updatedBy").value as? String ?: "",
                updatedAt = (c.child("updatedAt").value as? Number)?.toLong() ?: 0L
            )
        }.sortedWith(compareBy<DailyService>({ !it.isActive }, { it.createdAt }, { it.name.lowercase(Locale.ROOT) }))

        val entries = s.child("entries").children.mapNotNull { daySnap ->
            val day = daySnap.key ?: return@mapNotNull null
            val perService = daySnap.children.mapNotNull { e ->
                val sid = e.key ?: return@mapNotNull null
                sid to DailyEntry(
                    status = e.child("status").value as? String ?: DailyStatus.DONE.name,
                    note = e.child("note").value as? String ?: "",
                    updatedBy = e.child("updatedBy").value as? String ?: "",
                    updatedAt = (e.child("updatedAt").value as? Number)?.toLong() ?: 0L
                )
            }.toMap()
            if (perService.isEmpty()) null else day to perService
        }.toMap()

        val payments = s.child("payments").children.mapNotNull { monthSnap ->
            val month = monthSnap.key ?: return@mapNotNull null
            val list = monthSnap.children.mapNotNull { p ->
                val id = p.key ?: return@mapNotNull null
                DailyPayment(
                    id = id,
                    serviceId = p.child("serviceId").value as? String ?: "",
                    amountMinor = (p.child("amountMinor").value as? Number)?.toLong() ?: 0L,
                    paidByUid = p.child("paidByUid").value as? String ?: "",
                    paidAt = (p.child("paidAt").value as? Number)?.toLong() ?: 0L,
                    note = p.child("note").value as? String ?: "",
                    createdBy = p.child("createdBy").value as? String ?: "",
                    createdAt = (p.child("createdAt").value as? Number)?.toLong() ?: 0L
                )
            }.sortedByDescending { it.paidAt }
            if (list.isEmpty()) null else month to list
        }.toMap()

        val settlements = s.child("settlements").children.mapNotNull { monthSnap ->
            val month = monthSnap.key ?: return@mapNotNull null
            val list = monthSnap.children.mapNotNull { st ->
                val id = st.key ?: return@mapNotNull null
                DailySettlement(
                    id = id,
                    fromUid = st.child("fromUid").value as? String ?: "",
                    toUid = st.child("toUid").value as? String ?: "",
                    amountMinor = (st.child("amountMinor").value as? Number)?.toLong() ?: 0L,
                    date = (st.child("date").value as? Number)?.toLong() ?: 0L,
                    note = st.child("note").value as? String ?: "",
                    createdBy = st.child("createdBy").value as? String ?: "",
                    createdAt = (st.child("createdAt").value as? Number)?.toLong() ?: 0L
                )
            }.sortedByDescending { it.date }
            if (list.isEmpty()) null else month to list
        }.toMap()

        return DailyRoomData(
            services = services,
            entries = entries,
            payments = payments,
            settlements = settlements,
            seeded = s.child("meta").child("seeded").value as? Boolean ?: false
        )
    }

    // ---------- Services ----------
    private fun serviceMap(service: DailyService, isNew: Boolean, uid: String): Map<String, Any?> = mapOf(
        "name" to service.name.trim(),
        "monthlyRateMinor" to service.monthlyRateMinor.coerceAtLeast(0L),
        "unitLabel" to service.unitLabel.trim().ifBlank { "day" },
        "activeFromDay" to service.activeFromDay,
        "activeUntilDay" to service.activeUntilDay,
        "createdBy" to if (isNew) uid else service.createdBy.ifBlank { uid },
        "createdAt" to if (isNew || service.createdAt == 0L) ServerValue.TIMESTAMP else service.createdAt,
        "updatedBy" to uid,
        "updatedAt" to ServerValue.TIMESTAMP
    )

    /** Seeds Milk, Maid and Water once per room with a zero rate so the admin can set real amounts. */
    fun seedDefaultServices(roomId: String, uid: String, todayKey: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>()
        defaultServiceNames().forEach { name ->
            val id = servicesRef(roomId).push().key ?: return@forEach
            updates["services/$id"] = serviceMap(
                DailyService(
                    id = id, name = name, monthlyRateMinor = 0L, unitLabel = "day",
                    activeFromDay = todayKey, activeUntilDay = "", createdBy = uid
                ),
                isNew = true,
                uid = uid
            )
        }
        if (updates.isEmpty()) return onDone("Could not create default services")
        updates["meta/seeded"] = true
        awaitOptimistic(dailyRef(roomId).updateChildren(updates), onDone)
    }

    fun saveService(roomId: String, service: DailyService, isNew: Boolean, uid: String, onDone: (String?) -> Unit) {
        if (service.name.isBlank()) return onDone("Enter a service name")
        val id = if (isNew) servicesRef(roomId).push().key ?: return onDone("Could not add service") else service.id
        val saved = service.copy(id = id)
        awaitOptimistic(servicesRef(roomId).child(id).setValue(serviceMap(saved, isNew, uid)), onDone)
    }

    /** Ends the service after yesterday (or before its start date if that is later). */
    fun stopService(roomId: String, service: DailyService, uid: String, todayKey: String, onDone: (String?) -> Unit) {
        var until = DailyDates.addDays(todayKey, -1)
        if (service.activeFromDay.isNotBlank() && until < service.activeFromDay) {
            until = DailyDates.addDays(service.activeFromDay, -1)
        }
        val stopped = service.copy(activeUntilDay = until)
        // Write the whole service node so the updatedBy check in the rules sees this user.
        awaitOptimistic(
            servicesRef(roomId).child(service.id).setValue(serviceMap(stopped, isNew = false, uid)),
            onDone
        )
    }

    fun deleteService(roomId: String, serviceId: String, onDone: (String?) -> Unit) {
        awaitOptimistic(servicesRef(roomId).child(serviceId).removeValue(), onDone)
    }

    // ---------- Daily entries ----------
    private fun entryMap(status: DailyStatus, uid: String): Map<String, Any?> = mapOf(
        "status" to status.name,
        "note" to "",
        "updatedBy" to uid,
        "updatedAt" to ServerValue.TIMESTAMP
    )

    fun saveEntry(roomId: String, dayKey: String, serviceId: String, status: DailyStatus, uid: String, onDone: (String?) -> Unit) {
        awaitOptimistic(entriesRef(roomId).child(dayKey).child(serviceId).setValue(entryMap(status, uid)), onDone)
    }

    fun clearEntry(roomId: String, dayKey: String, serviceId: String, onDone: (String?) -> Unit) {
        awaitOptimistic(entriesRef(roomId).child(dayKey).child(serviceId).removeValue(), onDone)
    }

    fun markEntriesDone(roomId: String, targets: List<Pair<String, String>>, uid: String, onDone: (String?) -> Unit) {
        if (targets.isEmpty()) return onDone(null)
        val updates = targets.distinct().associate { (day, serviceId) ->
            "entries/$day/$serviceId" to entryMap(DailyStatus.DONE, uid)
        }
        awaitOptimistic(dailyRef(roomId).updateChildren(updates), onDone)
    }

    // ---------- Payments ----------
    fun savePayment(
        roomId: String, monthKey: String, serviceId: String, amountMinor: Long,
        paidAt: Long, note: String, uid: String, onDone: (String?) -> Unit
    ) {
        if (amountMinor <= 0L) return onDone("Enter a valid amount")
        val id = paymentsRef(roomId, monthKey).push().key ?: return onDone("Could not record payment")
        val map = mapOf<String, Any?>(
            "serviceId" to serviceId,
            "amountMinor" to amountMinor,
            "paidByUid" to uid,
            "paidAt" to paidAt,
            "note" to note.trim(),
            "createdBy" to uid,
            "createdAt" to ServerValue.TIMESTAMP
        )
        awaitOptimistic(paymentsRef(roomId, monthKey).child(id).setValue(map), onDone)
    }

    fun deletePayment(roomId: String, monthKey: String, paymentId: String, onDone: (String?) -> Unit) {
        awaitOptimistic(paymentsRef(roomId, monthKey).child(paymentId).removeValue(), onDone)
    }

    // ---------- Settlements ----------
    fun saveSettlement(
        roomId: String, monthKey: String, fromUid: String, toUid: String, amountMinor: Long,
        date: Long, note: String, uid: String, onDone: (String?) -> Unit
    ) {
        if (fromUid.isBlank() || toUid.isBlank() || fromUid == toUid) return onDone("Choose two different members")
        if (amountMinor <= 0L) return onDone("Enter a valid amount")
        val id = settlementsRef(roomId, monthKey).push().key ?: return onDone("Could not record settlement")
        val map = mapOf<String, Any?>(
            "fromUid" to fromUid,
            "toUid" to toUid,
            "amountMinor" to amountMinor,
            "date" to date,
            "note" to note.trim(),
            "createdBy" to uid,
            "createdAt" to ServerValue.TIMESTAMP
        )
        awaitOptimistic(settlementsRef(roomId, monthKey).child(id).setValue(map), onDone)
    }

    fun deleteSettlement(roomId: String, monthKey: String, settlementId: String, onDone: (String?) -> Unit) {
        awaitOptimistic(settlementsRef(roomId, monthKey).child(settlementId).removeValue(), onDone)
    }
}
