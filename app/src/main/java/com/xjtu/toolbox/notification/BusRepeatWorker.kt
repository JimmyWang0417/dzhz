package com.xjtu.toolbox.notification

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.bus.BusTrips
import com.xjtu.toolbox.bus.appBusApi
import com.xjtu.toolbox.dev.DemoOptions
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/** 每周重复的校车，每天拿时刻表核对一次（规则在 [BusTrips]）：停开、放假的那天撤掉提醒，往后几天的提醒接着排。 */
class BusRepeatWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val account = AccountStore().activeAccountId()
        if (account == null || DemoOptions.isActive()) return Result.success()
        return try {
            BusTrips.checkNearDays(account, appBusApi)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("BusRepeat", "校车时刻表没查到", e) // l10n-ignore
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val UNIQUE = "bus_repeat"

        /** 这次运行里上回是替哪个账号排的。 */
        @Volatile
        private var arrangedFor: String? = null

        /** 有重复的班次才每天查，没有就撤掉。换了账号从头排，不等上一个账号的周期走完。 */
        fun sync(context: Context, account: String?) {
            val work = WorkManager.getInstance(context)
            if (account == null || BusTrips.repeats(account).isEmpty()) {
                work.cancelUniqueWork(UNIQUE)
                return
            }
            val switched = arrangedFor.let { it != null && it != account }
            arrangedFor = account
            work.enqueueUniquePeriodicWork(
                UNIQUE, if (switched) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<BusRepeatWorker>(12, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
            )
        }
    }
}
