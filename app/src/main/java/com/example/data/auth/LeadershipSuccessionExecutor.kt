package com.example.data.auth

import com.example.domain.auth.LeadershipSuccessionPolicy
import kotlinx.coroutines.CancellationException

/**
 * Pure Kotlin executor for automatic 7-day dead-man's-switch leadership succession.
 * Uses [LeaderStore] so transaction/race behavior can be verified in JVM tests without Robolectric.
 */
class LeadershipSuccessionExecutor(
    private val leaderStore: LeaderStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val logger: (String, Throwable?) -> Unit = { _, _ -> }
) {
    suspend fun checkAndExecute(currentUid: String): Result<Boolean> {
        return try {
            val currentLeader = leaderStore.getLeader(currentUid, fromServer = true)
                ?: return Result.success(false)
            if (currentLeader.status != LeaderFields.STATUS_APPROVED || currentLeader.isMainLeader) {
                return Result.success(false)
            }

            val mainLeaders = leaderStore.getMainLeaders(fromServer = true)
            val preCheck = LeadershipSuccessionPolicy.evaluate(
                currentLeader = currentLeader,
                mainLeaders = mainLeaders,
                nowMillis = clock()
            )
            if (preCheck !is LeadershipSuccessionPolicy.Decision.TransferToCurrentLeader) {
                return Result.success(false)
            }

            val oldMainLeaderUid = preCheck.oldMainLeaderUid
            val transferred = leaderStore.runTransaction { tx ->
                val txOld = tx.readLeader(oldMainLeaderUid)
                val txCurrent = tx.readLeader(currentUid)
                val txDecision = LeadershipSuccessionPolicy.evaluate(
                    currentLeader = txCurrent,
                    mainLeaders = listOfNotNull(txOld),
                    nowMillis = clock()
                )
                if (txDecision !is LeadershipSuccessionPolicy.Decision.TransferToCurrentLeader) {
                    false
                } else {
                    tx.updateLeader(
                        oldMainLeaderUid,
                        mapOf(
                            LeaderFields.IS_MAIN_LEADER to false,
                            LeaderFields.SUCCESSOR_UID to ""
                        )
                    )
                    tx.updateLeader(
                        currentUid,
                        mapOf(
                            LeaderFields.IS_MAIN_LEADER to true,
                            LeaderFields.SUCCESSOR_UID to "",
                            LeaderFields.SUCCEEDED_FROM_UID to txDecision.oldMainLeaderUid
                        )
                    )
                    true
                }
            }

            Result.success(transferred)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("Auto-succession check skipped or failed for $currentUid", e)
            Result.failure(e)
        }
    }
}
