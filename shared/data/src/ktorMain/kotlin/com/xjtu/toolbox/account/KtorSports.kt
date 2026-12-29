// l10n-ignore-file
package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.fitnessScoreBody
import com.xjtu.toolbox.auth.sportsCall
import com.xjtu.toolbox.auth.sportsModule
import com.xjtu.toolbox.auth.sportsRunEntry
import com.xjtu.toolbox.fitness.CampusSportsService
import com.xjtu.toolbox.fitness.CampusSportsSource
import com.xjtu.toolbox.fitness.CampusSportsTransport
import com.xjtu.toolbox.fitness.FitnessScoreSource
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.SportsFitnessModule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class KtorSports(private val accounts: KtorAccounts, private val epoch: Long) {
    suspend fun runEntry(accountId: String): Result<String> = try {
        if (!accounts.ownsSession(epoch, accountId)) throw CancellationException("账号已切换")
        val entry = accounts.withAccount(epoch) { it.sportsRunEntry() }
        currentCoroutineContext().ensureActive()
        if (!accounts.ownsSession(epoch, accountId)) throw CancellationException("账号已切换")
        Result.success(entry)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        Result.failure(IllegalStateException("校园体育登录未完成，请返回后重试。"))
    }

    val sports: CampusSportsSource = CampusSportsService(object : CampusSportsTransport {
        override suspend fun moduleUrl(module: SportsFitnessModule) =
            accounts.withAccount(epoch) { it.sportsModule(module) }

        override suspend fun request(path: String, fields: Map<String, Any>, legacy: Boolean, write: Boolean) =
            accounts.withAccount(epoch) { it.sportsCall(path, fields, legacy, write) }
    })

    val fitness: FitnessSource = ktorFitnessSource(accounts, epoch)
}

internal fun ktorFitnessSource(accounts: KtorAccounts, epoch: Long, interactive: Boolean = true): FitnessSource =
    FitnessScoreSource { path, fields, legacy ->
        accounts.withAccount(epoch) { it.fitnessScoreBody(path, fields, legacy, interactive) }
    }
