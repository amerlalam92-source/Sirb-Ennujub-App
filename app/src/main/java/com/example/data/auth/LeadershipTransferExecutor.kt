package com.example.data.auth

import com.example.domain.auth.LeadershipTransferPolicy
import com.example.domain.common.UserFacingException
import kotlinx.coroutines.CancellationException

/**
 * Pure Kotlin executor for atomic manual leadership transfer that also clears stale successorUid
 * on both the old and new main leader documents.
 */
class LeadershipTransferExecutor(
    private val leaderStore: LeaderStore,
    private val logger: (String, Throwable?) -> Unit = { _, _ -> }
) {
    suspend fun transfer(currentUid: String, newLeaderId: String): Result<Unit> {
        return try {
            leaderStore.runTransaction { tx ->
                val currentSnap = tx.readLeader(currentUid)
                val targetSnap = tx.readLeader(newLeaderId)

                val currentIsApproved = currentSnap != null &&
                    currentSnap.status == LeaderFields.STATUS_APPROVED
                val currentIsMain = currentSnap != null && currentSnap.isMainLeader
                val targetExists = targetSnap != null
                val targetStatus = targetSnap?.status

                val validation = LeadershipTransferPolicy.validate(
                    currentUid = currentUid,
                    currentIsApproved = currentIsApproved,
                    currentIsMain = currentIsMain,
                    targetUid = newLeaderId,
                    targetExists = targetExists,
                    targetStatus = targetStatus
                )
                validation.exceptionOrNull()?.let { throw it }

                tx.updateLeader(
                    newLeaderId,
                    mapOf(
                        LeaderFields.IS_MAIN_LEADER to true,
                        LeaderFields.SUCCESSOR_UID to ""
                    )
                )
                tx.updateLeader(
                    currentUid,
                    mapOf(
                        LeaderFields.IS_MAIN_LEADER to false,
                        LeaderFields.SUCCESSOR_UID to ""
                    )
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UserFacingException) {
            logger("Leadership transfer rejected for $currentUid -> $newLeaderId", e)
            Result.failure(e)
        } catch (e: Exception) {
            val userFacing = e.cause as? UserFacingException
            if (userFacing != null) {
                logger("Leadership transfer rejected for $currentUid -> $newLeaderId", userFacing)
                Result.failure(userFacing)
            } else {
                logger("Failed to transfer main leader from $currentUid to $newLeaderId", e)
                Result.failure(e)
            }
        }
    }
}
