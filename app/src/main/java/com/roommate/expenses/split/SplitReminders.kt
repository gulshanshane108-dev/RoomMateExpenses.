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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class SplitReminderWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val user = SplitRepository.auth.currentUser ?: return@withContext Result.success()
        val uid = user.uid
        val groupsSnap = try {
            Tasks.await(SplitRepository.userGroupsRef(uid).get(), 15, TimeUnit.SECONDS)
        } catch (_: Exception) {
            return@withContext Result.retry()
        }
        val groupIds = groupsSnap.children.mapNotNull { it.key }
        for (gid in groupIds) {
            try {
                val snap = Tasks.await(SplitRepository.groupRef(gid).get(), 15, TimeUnit.SECONDS)
                if (!snap.exists()) continue
                val group = SplitRepository.parseGroup(gid, snap)
                val me = group.members.firstOrNull { it.uid == uid }
                if (me == null || !me.isActive) continue
                val actorName = me.name.ifBlank { user.displayName ?: "Member" }

                // Generate any due recurring bills even if the app hasn't been opened.
                if (!group.info.archived) {
                    try {
                        SplitRepository.generateDueRecurringBlocking(gid, group, uid, actorName)
                    } catch (_: Exception) {
                        // Rules or network may reject the generated expense; keep going with reminders.
                    }
                }
                val refreshed = SplitRepository.parseGroup(gid, Tasks.await(SplitRepository.groupRef(gid).get(), 15, TimeUnit.SECONDS))
                val now = System.currentTimeMillis()
                val dueFormat = SimpleDateFormat("dd MMM", Locale("en", "IN"))

                if (!refreshed.info.archived) {
                    refreshed.recurring
                        .filter { it.active && it.nextRunAt in now..(now + 2L * 24 * 3600 * 1000) }
                        .forEach { rule ->
                            val id = "split-recurring-${gid}-${rule.id}-${rule.nextRunAt}"
                            val title = "Recurring bill due soon"
                            val body = "\"${rule.title}\" in ${refreshed.info.name} is due on ${dueFormat.format(Date(rule.nextRunAt))}"
                            if (AppNotifications.record(applicationContext, id, title, body, "split")) {
                                AppNotifications.show(applicationContext, id, title, body, "split")
                                AppNotifications.broadcast(applicationContext)
                            }
                        }
                }

                val balances = BalanceCalculator.balances(refreshed)
                val mine = balances.firstOrNull { it.uid == uid }
                if (mine != null && mine.netMinor < 0 && !refreshed.info.archived) {
                    val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
                    val id = "split-owe-$gid-$dayKey"
                    val title = "You owe in ${refreshed.info.name}"
                    val body = "You owe ${Money.format(-mine.netMinor, refreshed.info.baseCurrency)}. Open Split to settle up."
                    if (AppNotifications.record(applicationContext, id, title, body, "split")) {
                        AppNotifications.show(applicationContext, id, title, body, "split")
                        AppNotifications.broadcast(applicationContext)
                    }
                }
            } catch (_: Exception) {
                // One group failing (e.g. removed membership) should not block reminders for the others.
            }
        }
        Result.success()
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
