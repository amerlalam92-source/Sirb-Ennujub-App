package com.example.domain.auth

import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * واجهة مستودع المصادقة (Domain Layer)
 * تحدد العمليات المتاحة دون الاعتماد على طريقة التنفيذ.
 */
interface AuthRepository {
    val currentUser: FirebaseUser?
    val isEmailVerified: Boolean
    fun observeAuthState(): Flow<FirebaseUser?>
    suspend fun login(email: String, password: String): Result<FirebaseUser>
    suspend fun signInWithGoogle(idToken: String): Result<FirebaseUser>
    suspend fun signUp(fullName: String, email: String, password: String): Result<Unit>
    suspend fun sendEmailVerification(): Result<Unit>
    suspend fun reloadUser(): Result<Boolean>
    fun logout()
    fun observeAllLeaders(): Flow<List<Leader>>
    fun observeApprovedLeaders(): Flow<List<Leader>> =
        observeAllLeaders().map { list ->
            list.filter { it.uid.isNotBlank() && it.status == "approved" }
                .sortedWith { a, b ->
                    com.example.domain.common.ScoutSorter.compareNames(a.fullName, b.fullName)
                }
        }
    fun observeCurrentLeader(): Flow<Leader?>
    suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>>
    suspend fun getCurrentLeader(): Leader?
    suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit>
    suspend fun deleteLeader(uid: String): Result<Unit>
    suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit>

    /**
     * Atomically transfers the main-leader role from the current main leader to [newLeaderId]
     * (promotes the target and demotes the caller in one transaction).
     */
    suspend fun updateMainLeader(newLeaderId: String): Result<Unit>
    suspend fun deleteAccount(user: FirebaseUser): Result<Unit>

    /**
     * Silently updates the current leader's lastSeenMillis heartbeat in Firestore.
     */
    suspend fun updateLastSeen(): Result<Unit> = Result.success(Unit)

    /**
     * Updates the current main leader's designated successor UID in Firestore.
     */
    suspend fun updateSuccessor(successorUid: String): Result<Unit> = Result.success(Unit)

    /**
     * Evaluates the 7-day dead man's switch and atomically transfers main leadership
     * to the current leader if they are the designated successor and the main leader
     * has been inactive for over 7 days.
     */
    suspend fun checkAndExecuteAutoSuccession(): Result<Boolean> = Result.success(false)

    /**
     * Verifies that the device wall clock is consistent with Firestore server time rules
     * before enforcing time-sensitive financial locks.
     */
    suspend fun verifyDeviceClock(): Result<Unit> = Result.success(Unit)
}
