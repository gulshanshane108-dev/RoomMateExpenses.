package com.roommate.expenses.daily

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.roommate.expenses.AppNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Evening reminder to mark today's Milk, Maid, Water / custom services.
 * Runs once a day around 20:00 local time and posts a notification only when
 * the signed-in user's room has active services that are still unmarked today.
 */
class DailyReminderWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val user = DailyRepository.auth.currentUser ?: return@withContext Result.success()
        val uid = user.uid
        val prefs = applicationContext.getSharedPreferences("room_session", Context.MODE_PRIVATE)
        var roomId = prefs.getString("active_room_$uid", "").orEmpty()
            .ifBlank { prefs.getString("roomId_$uid", "").orEmpty() }
        if (roomId.isBlank()) {
            roomId = try {
                Tasks.await(
                    DailyRepository.db.child("users").child(uid).child("activeRoom").get(),
                    15, TimeUnit.SECONDS
                ).getValue(String::class.java).orEmpty()
            } catch (_: Exception) {
                ""
            }
        }
        if (roomId.isBlank()) return@withContext Result.success()

        val todayKey = DailyDates.todayKey()
        try {
            val snap = Tasks.await(DailyRepository.dailyRef(roomId).get(), 15, TimeUnit.SECONDS)
            if (!snap.exists()) return@withContext Result.success()
            val data = DailyRepository.parseDaily(snap)
            val todaysEntries = data.entries[todayKey].orEmpty()
            val missing = data.services.filter { it.isActiveOn(todayKey) && todaysEntries[it.id] == null }
            if (missing.isEmpty()) return@withContext Result.success()

            val names = missing.map { it.name.ifBlank { "Service" } }
            val shown = names.take(4).joinToString(", ") + if (names.size > 4) ", …" else ""
            val title = "Mark today's daily services"
            val body = "$shown ${if (missing.size == 1) "is" else "are"} not marked yet. Open the Daily tab to log today."
            val id = "daily-reminder-$roomId-$todayKey"
            if (AppNotifications.record(applicationContext, id, title, body, "daily")) {
                AppNotifications.show(applicationContext, id, title, body, "daily")
                AppNotifications.broadcast(applicationContext)
            }
        } catch (_: Exception) {
            // Offline, signed out of the room membership or rules denial: try again tomorrow.
        }
        Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val now = Calendar.getInstance()
            val next = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 20)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= now.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
            }
            val delay = (next.timeInMillis - now.timeInMillis).coerceAtLeast(60_000L)
            val request = PeriodicWorkRequestBuilder<DailyReminderWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "daily-reminders", ExistingPeriodicWorkPolicy.UPDATE, request
            )
        }
    }
}
