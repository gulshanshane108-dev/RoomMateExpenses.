package com.roommate.expenses.split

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
import java.util.concurrent.TimeUnit

class SplitReminderWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val uid = SplitRepository.auth.currentUser?.uid ?: return@withContext Result.success()
            val groupsSnap = Tasks.await(SplitRepository.userGroupsRef(uid).get())
            val groupIds = groupsSnap.children.mapNotNull { it.key }
            for (gid in groupIds) {
                val snap = Tasks.await(SplitRepository.groupRef(gid).get())
                if (!snap.exists()) continue
                val group = SplitRepository.parseGroup(gid, snap)
                // Generate any due recurring bills even if the app hasn't been opened.
                SplitRepository.generateDueRecurringBlocking(gid, group, "RoomMate Expenses")
                val refreshed = SplitRepository.parseGroup(gid, Tasks.await(SplitRepository.groupRef(gid).get()))
                val now = System.currentTimeMillis()
                refreshed.recurring.filter { it.active && it.nextRunAt in now..(now + 2L * 24 * 3600 * 1000) }.forEach { rule ->
                    AppNotifications.record(applicationContext, "split-recurring-${gid}-${rule.id}-${rule.nextRunAt}",
                        "Recurring bill due soon", "\"${rule.title}\" in ${refreshed.info.name} is due on ${java.text.SimpleDateFormat("dd MMM", java.util.Locale("en", "IN")).format(java.util.Date(rule.nextRunAt))}", "split")
                    AppNotifications.show(applicationContext, "split-recurring-${gid}-${rule.id}-${rule.nextRunAt}",
                        "Recurring bill due soon", "\"${rule.title}\" in ${refreshed.info.name} is due soon.", "split")
                }
                val balances = BalanceCalculator.balances(refreshed)
                val mine = balances.firstOrNull { it.uid == uid }
                if (mine != null && mine.netMinor < 0) {
                    val dayKey = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date(now))
                    AppNotifications.record(applicationContext, "split-owe-$gid-$dayKey",
                        "You owe in ${refreshed.info.name}", "You owe ${Money.format(-mine.netMinor, refreshed.info.baseCurrency)}. Open Split to settle up.", "split")
                }
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SplitReminderWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "split-reminders", ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }
}
