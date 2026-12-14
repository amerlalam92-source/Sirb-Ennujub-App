package com.example.data.auth

import android.util.Log
import com.example.data.common.DataLoadErrorReporter
import com.example.data.common.ListenerFallbackState
import com.example.data.firestore.safeString
import com.example.domain.auth.AccountDeletionPlan
import com.example.domain.auth.AccountDeletionPolicy
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.ClockVerificationPolicy
import com.example.domain.auth.HeartbeatPolicy
import com.example.domain.auth.Leader
import com.example.domain.auth.RecentLoginPolicy
import com.example.domain.common.UserFacingException
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * تنفيذ مستودع المصادقة (Data Layer Implementation)
 * يربط بين Firebase Auth ومجموعة "leaders" في Cloud Firestore
 * مع إدارة حالة القادة (قيد المراجعة / معتمد) والرئاسة الكشفية.
 */
class AuthRepositoryImpl(
    private val dataSource: FirebaseAuthDataSource,
    private val firestore: FirebaseFirestore,
    private val errorReporter: DataLoadErrorReporter? = null,
    private val onLogout: (() -> Unit)? = null,
    private val onLoginSuccess: (() -> Unit)? = null,
    private val leaderStore: LeaderStore = FirestoreLeaderStore(firestore),
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsedClock: () -> Long = { android.os.SystemClock.elapsedRealtime() }
) : AuthRepository {

    companion object {
        private const val TAG = "AuthRepository"
        private const val HEARTBEAT_TIMEOUT_MILLIS = 10_000L
    }

    @Volatile
    private var cachedLeader: Leader? = null

    @Volatile
    private var lastHeartbeatUid: String? = null

    @Volatile
    private var lastHeartbeatAtMillis: Long = 0L

    @Volatile
    private var lastVerifiedElapsedMillis: Long = -1L

    @Volatile
    private var lastHeartbeatAttemptAtMillis: Long = 0L

    @Volatile
    private var lastHeartbeatAttemptFailed: Boolean = false

    private val heartbeatInFlight = AtomicBoolean(false)

    private val successionExecutor by lazy {
        LeadershipSuccessionExecutor(
            leaderStore = leaderStore,
            clock = clock,
            logger = { message, error ->
                if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
            }
        )
    }

    private val transferExecutor by lazy {
        LeadershipTransferExecutor(
            leaderStore = leaderStore,
            logger = { message, error ->
                when {
                    error is UserFacingException -> Log.w(TAG, message, error)
                    error != null -> Log.e(TAG, message, error)
                    else -> Log.w(TAG, message)
                }
            }
        )
    }

    override val currentUser: FirebaseUser?
        get() = dataSource.currentUser

    override val isEmailVerified: Boolean
        get() = dataSource.currentUser?.isEmailVerified == true

    override fun observeAuthState(): Flow<FirebaseUser?> = dataSource.observeAuthState()

    override suspend fun login(email: String, password: String): Result<FirebaseUser> {
        val result = dataSource.signInWithEmail(email, password)
        return result.map { user ->
            ensureLeaderDocument(user)
            updateLastSeenInternal(force = true)
            onLoginSuccess?.invoke()
            user
        }
    }

    override suspend fun signInWithGoogle(idToken: String): Result<FirebaseUser> {
        val result = dataSource.signInWithGoogle(idToken)
        return result.map { user ->
            ensureLeaderDocument(user)
            updateLastSeenInternal(force = true)
            onLoginSuccess?.invoke()
            user
        }
    }

    override suspend fun signUp(fullName: String, email: String, password: String): Result<Unit> {
        val authResult = dataSource.createUserWithEmail(email, password)
        val user = authResult.getOrElse { exception ->
            Log.e(TAG, "Failed to create Firebase Auth user", exception)
            return Result.failure(exception)
        }

        try {
            val profileUpdate = UserProfileChangeRequest.Builder()
                .setDisplayName(fullName.trim())
                .build()
            user.updateProfile(profileUpdate).await()
            Log.d(TAG, "Successfully updated display name for user ${user.uid}")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update profile display name for ${user.uid}, continuing anyway", e)
        }

        try {
            user.sendEmailVerification().await()
            Log.d(TAG, "Verification email sent for user ${user.uid}")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to send verification email for ${user.uid}", e)
        }

        val leaderData = hashMapOf(
            LeaderFields.UID to user.uid,
            LeaderFields.FULL_NAME to fullName.trim().take(LeaderFields.MAX_FULL_NAME_LENGTH),
            LeaderFields.EMAIL to email.trim().take(LeaderFields.MAX_EMAIL_LENGTH),
            LeaderFields.CREATED_AT to Timestamp.now(),
            LeaderFields.ROLE to LeaderFields.ROLE_LEADER,
            LeaderFields.IS_MAIN_LEADER to false,
            LeaderFields.STATUS to LeaderFields.STATUS_PENDING,
            LeaderFields.UNIT_ID to LeaderFields.DEFAULT_UNIT_ID,
            LeaderFields.SUCCESSOR_UID to "",
            LeaderFields.LAST_SEEN_MILLIS to 0L
        )

        try {
            firestore.collection(LeaderFields.COLLECTION_LEADERS)
                .document(user.uid)
                .set(leaderData)
                .await()
            Log.d(TAG, "Leader document written to Firestore for ${user.uid}")
        } catch (firstError: Exception) {
            Log.w(TAG, "First attempt to write leader doc failed for ${user.uid}, retrying after 1.5s", firstError)
            try {
                delay(1500)
                firestore.collection(LeaderFields.COLLECTION_LEADERS)
                    .document(user.uid)
                    .set(leaderData)
                    .await()
                Log.d(TAG, "Leader document written successfully on retry for ${user.uid}")
            } catch (retryError: Exception) {
                Log.e(TAG, "Retry write leader doc also failed for ${user.uid}. Document will be auto-created on next login.", retryError)
            }
        }

        return Result.success(Unit)
    }

    override suspend fun sendEmailVerification(): Result<Unit> {
        val user = currentUser ?: return Result.failure(IllegalStateException("لا يوجد مستخدم مسجل حالياً"))
        return try {
            user.sendEmailVerification().await()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send verification email for ${user.uid}", e)
            Result.failure(e)
        }
    }

    override suspend fun reloadUser(): Result<Boolean> {
        val user = currentUser ?: return Result.failure(IllegalStateException("لا يوجد مستخدم مسجل حالياً"))
        return try {
            user.reload().await()
            Result.success(currentUser?.isEmailVerified == true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to reload Firebase user ${user.uid}", e)
            Result.failure(e)
        }
    }

    /**
     * دالة مساعدة للتأكد من وجود وثيقة القائد في Firestore واستكمالها تلقائياً إن كانت مفقودة.
     * يتم إنشاء أي حساب جديد بصلاحيات قائد عادي وبحالة انتظار الاعتماد من الخادم فقط.
     */
    private suspend fun ensureLeaderDocument(user: FirebaseUser) {
        try {
            val docRef = firestore.collection(LeaderFields.COLLECTION_LEADERS).document(user.uid)
            val snapshot = docRef.get().await()
            val userPhotoUrl = user.photoUrl?.toString() ?: ""

            if (!snapshot.exists()) {
                Log.d(TAG, "Leader document missing for ${user.uid}, auto-creating now.")
                val leaderData = hashMapOf(
                    LeaderFields.UID to user.uid,
                    LeaderFields.FULL_NAME to (user.displayName ?: LeaderFields.DEFAULT_FULL_NAME).trim().take(LeaderFields.MAX_FULL_NAME_LENGTH),
                    LeaderFields.EMAIL to (user.email ?: "").trim().take(LeaderFields.MAX_EMAIL_LENGTH),
                    LeaderFields.PHOTO_URL to userPhotoUrl,
                    LeaderFields.CREATED_AT to Timestamp.now(),
                    LeaderFields.ROLE to LeaderFields.ROLE_LEADER,
                    LeaderFields.IS_MAIN_LEADER to false,
                    LeaderFields.STATUS to LeaderFields.STATUS_PENDING,
                    LeaderFields.UNIT_ID to LeaderFields.DEFAULT_UNIT_ID,
                    LeaderFields.SUCCESSOR_UID to "",
                    LeaderFields.LAST_SEEN_MILLIS to clock()
                )
                docRef.set(leaderData).await()
                Log.d(TAG, "Leader document created successfully for ${user.uid}")
            } else {
                val updates = mutableMapOf<String, Any>()
                val storedPhotoUrl = snapshot.safeString(LeaderFields.PHOTO_URL)
                if (storedPhotoUrl.isEmpty() && userPhotoUrl.isNotEmpty()) {
                    updates[LeaderFields.PHOTO_URL] = userPhotoUrl
                }
                if (updates.isNotEmpty()) {
                    docRef.update(updates).await()
                    Log.d(TAG, "Updated leader profile photo for ${user.uid}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to ensure leader document for ${user.uid}", e)
        }
    }

    private fun resetHeartbeatState() {
        lastHeartbeatUid = null
        lastHeartbeatAtMillis = 0L
        lastVerifiedElapsedMillis = -1L
        lastHeartbeatAttemptAtMillis = 0L
        lastHeartbeatAttemptFailed = false
        heartbeatInFlight.set(false)
    }

    override fun logout() {
        cachedLeader = null
        resetHeartbeatState()
        onLogout?.invoke()
        dataSource.signOut()
    }

    override fun observeAllLeaders(): Flow<List<Leader>> = callbackFlow {
        val fallbackState = ListenerFallbackState<Leader>(LeaderFields.COLLECTION_LEADERS, errorReporter)
        val listener = firestore.collection(LeaderFields.COLLECTION_LEADERS)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e(TAG, "Error observing all leaders: ${error.message}", error)
                    trySend(fallbackState.onError(error))
                    return@addSnapshotListener
                }
                val leaders = snapshot?.documents?.mapNotNull { doc ->
                    LeaderSnapshotMapper.map(doc, TAG)
                }.orEmpty()
                trySend(fallbackState.onSnapshot(leaders))
            }
        awaitClose {
            listener.remove()
            fallbackState.clear()
        }
    }

    override fun observeApprovedLeaders(): Flow<List<Leader>> {
        return observeAllLeaders().map { leaders ->
            leaders
                .filter { it.uid.isNotBlank() && it.status == LeaderFields.STATUS_APPROVED }
                .sortedWith { a, b ->
                    com.example.domain.common.ScoutSorter.compareNames(a.fullName, b.fullName)
                }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun observeCurrentLeader(): Flow<Leader?> {
        return dataSource.observeAuthState().flatMapLatest { user ->
            if (user == null) {
                flowOf(null)
            } else {
                callbackFlow {
                    val listener = firestore.collection(LeaderFields.COLLECTION_LEADERS).document(user.uid)
                        .addSnapshotListener { snapshot, error ->
                            if (error != null) {
                                Log.w(TAG, "Error observing current leader ${user.uid}", error)
                                trySend(null)
                                return@addSnapshotListener
                            }
                            if (snapshot != null && snapshot.exists()) {
                                val leader = LeaderSnapshotMapper.map(snapshot, TAG)
                                cachedLeader = leader
                                trySend(leader)
                            } else {
                                trySend(null)
                            }
                        }
                    awaitClose { listener.remove() }
                }
            }
        }
    }

    override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> {
        return try {
            val snapshot = firestore.collection(LeaderFields.COLLECTION_LEADERS).get().await()
            val leaders = snapshot.documents.mapNotNull { doc ->
                LeaderSnapshotMapper.map(doc, TAG)
            }.filter { it.uid != excludeUid }
            Result.success(leaders)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get all leaders", e)
            Result.failure(e)
        }
    }

    override suspend fun getCurrentLeader(): Leader? {
        val user = currentUser ?: return null
        cachedLeader?.takeIf { it.uid == user.uid }?.let { return it }
        return try {
            val docRef = firestore.collection(LeaderFields.COLLECTION_LEADERS).document(user.uid)
            val cachedDoc = try {
                docRef.get(com.google.firebase.firestore.Source.CACHE).await()
            } catch (_: Exception) {
                null
            }
            val doc = if (cachedDoc != null && cachedDoc.exists()) {
                cachedDoc
            } else {
                docRef.get().await()
            }
            if (doc.exists()) {
                LeaderSnapshotMapper.map(doc, TAG)?.also { cachedLeader = it }
            } else {
                Leader(
                    uid = user.uid,
                    fullName = user.displayName ?: "قائد",
                    email = user.email ?: "",
                    role = "leader",
                    isMainLeader = false,
                    status = "pending",
                    unitId = "default"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get current leader profile for ${user.uid}", e)
            null
        }
    }

    private suspend fun clearSuccessorIfMatching(affectedUid: String) {
        if (affectedUid.isBlank()) return
        try {
            val matchingDocs = firestore.collection(LeaderFields.COLLECTION_LEADERS)
                .whereEqualTo(LeaderFields.SUCCESSOR_UID, affectedUid)
                .get()
                .await()
            for (doc in matchingDocs.documents) {
                doc.reference.update(LeaderFields.SUCCESSOR_UID, "").await()
            }
            cachedLeader = cachedLeader?.let { cached ->
                if (cached.successorUid == affectedUid) cached.copy(successorUid = "") else cached
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Best-effort clearSuccessorIfMatching skipped for $affectedUid", e)
        }
    }

    override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> {
        return try {
            firestore.collection(LeaderFields.COLLECTION_LEADERS)
                .document(uid)
                .update(LeaderFields.STATUS, status)
                .await()
            if (status != LeaderFields.STATUS_APPROVED) {
                clearSuccessorIfMatching(uid)
            }
            Log.d(TAG, "Updated leader $uid status to $status")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update leader status for $uid", e)
            Result.failure(e)
        }
    }

    override suspend fun deleteLeader(uid: String): Result<Unit> {
        return try {
            firestore.collection(LeaderFields.COLLECTION_LEADERS)
                .document(uid)
                .delete()
                .await()
            clearSuccessorIfMatching(uid)
            Log.d(TAG, "Deleted leader document $uid")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete leader $uid", e)
            Result.failure(e)
        }
    }

    override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> {
        return try {
            firestore.collection(LeaderFields.COLLECTION_LEADERS)
                .document(uid)
                .update(LeaderFields.IS_MAIN_LEADER, isMainLeader)
                .await()
            Log.d(TAG, "Toggled main leader for $uid to $isMainLeader")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to toggle main leader for $uid", e)
            Result.failure(e)
        }
    }

    override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> {
        val currentUid = dataSource.currentUser?.uid
            ?: return Result.failure(UserFacingException("المستخدم غير مسجل"))
        return transferExecutor.transfer(currentUid, newLeaderId).onSuccess {
            cachedLeader = null
            Log.d(TAG, "Transferred main leader from $currentUid to $newLeaderId")
        }
    }

    /** تحذف حساب القائد وفق [AccountDeletionPlan.ORDERED_STEPS] مع حفظ سجلات activity_log عمداً لأغراض التدقيق. */
    override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> {
        val uid = user.uid

        val leader = getCurrentLeader()
        if (AccountDeletionPolicy.decide(leader?.isMainLeader == true) is AccountDeletionPolicy.Decision.RequireTransfer) {
            return Result.failure(UserFacingException(AccountDeletionPolicy.REQUIRE_TRANSFER_MESSAGE))
        }

        val tokenResult = try {
            user.getIdToken(false).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read ID token auth timestamp for $uid", e)
            return Result.failure(e)
        }

        val authTimestampMillis = tokenResult.authTimestamp * 1000L
        if (!RecentLoginPolicy.isRecentEnough(authTimestampMillis, clock())) {
            return Result.failure(UserFacingException("يرجى تسجيل الخروج والدخول مرة أخرى قبل الحذف."))
        }

        return try {
            for (step in AccountDeletionPlan.ORDERED_STEPS) {
                when (step) {
                    AccountDeletionPlan.Step.CLEAN_EVALUATIONS -> {
                        for (collectionName in AccountDeletionPlan.COLLECTIONS_TO_CLEAN) {
                            try {
                                val docs = firestore.collection(collectionName)
                                    .whereEqualTo("leaderId", uid)
                                    .get()
                                    .await()
                                docs.documents.map { it.reference }.chunked(400).forEach { chunk ->
                                    val batch = firestore.batch()
                                    chunk.forEach { docRef -> batch.delete(docRef) }
                                    batch.commit().await()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(TAG, "Best-effort cleanup skipped for $collectionName uid=$uid", e)
                            }
                        }
                    }

                    AccountDeletionPlan.Step.DELETE_LEADER_DOCUMENT -> {
                        firestore.collection(LeaderFields.COLLECTION_LEADERS)
                            .document(uid)
                            .delete()
                            .await()
                    }

                    AccountDeletionPlan.Step.DELETE_AUTH_USER -> {
                        user.delete().await()
                    }
                }
            }

            cachedLeader = null
            resetHeartbeatState()
            onLogout?.invoke()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthRecentLoginRequiredException) {
            Log.w(TAG, "Recent login required to delete account for $uid", e)
            Result.failure(UserFacingException("يرجى تسجيل الخروج والدخول مرة أخرى قبل الحذف.", e))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete account for $uid", e)
            Result.failure(e)
        }
    }

    override suspend fun updateLastSeen(): Result<Unit> = updateLastSeenInternal(force = false)

    override suspend fun verifyDeviceClock(): Result<Unit> {
        // Firestore rules bound lastSeenMillis writes to [server - 24h, server + 5m] and monotonic
        // non-decreasing, so small (<24h) setbacks are additionally caught against elapsedRealtime.
        val uid = dataSource.currentUser?.uid
            ?: return Result.failure(UserFacingException("يجب تسجيل الدخول أولاً للتحقق من توقيت الجهاز"))

        val waited = withTimeoutOrNull(HEARTBEAT_TIMEOUT_MILLIS) {
            while (heartbeatInFlight.get()) {
                delay(50L)
            }
            true
        }
        if (waited == null) {
            return Result.failure(UserFacingException("تعذر التحقق من توقيت الجهاز، يرجى المحاولة لاحقاً"))
        }

        if (uid == lastHeartbeatUid &&
            ClockVerificationPolicy.isStillValid(
                verifiedAtWallMillis = lastHeartbeatAtMillis,
                verifiedAtElapsedMillis = lastVerifiedElapsedMillis,
                nowWallMillis = clock(),
                nowElapsedMillis = elapsedClock()
            )
        ) {
            return Result.success(Unit)
        }

        if (!heartbeatInFlight.compareAndSet(false, true)) {
            val waitedAgain = withTimeoutOrNull(HEARTBEAT_TIMEOUT_MILLIS) {
                while (heartbeatInFlight.get()) {
                    delay(50L)
                }
                true
            }
            if (waitedAgain == null) {
                return Result.failure(UserFacingException("تعذر التحقق من توقيت الجهاز، يرجى المحاولة لاحقاً"))
            }
            if (uid == lastHeartbeatUid &&
                ClockVerificationPolicy.isStillValid(
                    verifiedAtWallMillis = lastHeartbeatAtMillis,
                    verifiedAtElapsedMillis = lastVerifiedElapsedMillis,
                    nowWallMillis = clock(),
                    nowElapsedMillis = elapsedClock()
                )
            ) {
                return Result.success(Unit)
            }
            if (!heartbeatInFlight.compareAndSet(false, true)) {
                return Result.failure(UserFacingException("تعذر التحقق من توقيت الجهاز، يرجى المحاولة لاحقاً"))
            }
        }

        return try {
            val writeResult = writeHeartbeat(uid)
            if (writeResult.isSuccess) {
                Result.success(Unit)
            } else {
                val err = writeResult.exceptionOrNull()
                val arabicMessage = if (err is FirebaseFirestoreException &&
                    err.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                ) {
                    "توقيت الجهاز غير صحيح، يرجى ضبط التاريخ والوقت تلقائياً والمحاولة مجدداً"
                } else {
                    "تعذر التحقق من توقيت الجهاز عبر الخادم، يرجى التأكد من الاتصال بالإنترنت والمحاولة لاحقاً"
                }
                Result.failure(UserFacingException(arabicMessage, err))
            }
        } finally {
            heartbeatInFlight.set(false)
        }
    }

    private suspend fun updateLastSeenInternal(force: Boolean): Result<Unit> {
        val uid = dataSource.currentUser?.uid ?: return Result.success(Unit)
        val initialNow = clock()
        if (!HeartbeatPolicy.shouldSend(
                uid = uid,
                lastSuccessUid = lastHeartbeatUid,
                lastSuccessAtMillis = lastHeartbeatAtMillis,
                lastAttemptAtMillis = lastHeartbeatAttemptAtMillis,
                lastAttemptFailed = lastHeartbeatAttemptFailed,
                nowMillis = initialNow,
                force = force,
                inFlight = heartbeatInFlight.get()
            )
        ) {
            return Result.success(Unit)
        }
        if (!heartbeatInFlight.compareAndSet(false, true)) {
            return Result.success(Unit)
        }

        return try {
            writeHeartbeat(uid)
        } finally {
            heartbeatInFlight.set(false)
        }
    }

    private suspend fun writeHeartbeat(uid: String): Result<Unit> {
        return try {
            val writeTime = clock()
            val completed = withTimeoutOrNull(HEARTBEAT_TIMEOUT_MILLIS) {
                firestore.collection(LeaderFields.COLLECTION_LEADERS)
                    .document(uid)
                    .update(LeaderFields.LAST_SEEN_MILLIS, writeTime)
                    .await()
                true
            }
            if (completed == null) {
                lastHeartbeatAttemptAtMillis = clock()
                lastHeartbeatAttemptFailed = true
                Log.w(TAG, "Silent lastSeenMillis update timed out for $uid")
                Result.failure(TimeoutException("lastSeenMillis update timed out"))
            } else {
                lastHeartbeatUid = uid
                lastHeartbeatAtMillis = writeTime
                lastVerifiedElapsedMillis = elapsedClock()
                lastHeartbeatAttemptAtMillis = writeTime
                lastHeartbeatAttemptFailed = false
                cachedLeader = cachedLeader?.takeIf { it.uid == uid }?.copy(lastSeenMillis = writeTime)
                Result.success(Unit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            lastHeartbeatAttemptAtMillis = clock()
            lastHeartbeatAttemptFailed = true
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                Log.w(TAG, "Silent lastSeenMillis update PERMISSION_DENIED (check clock skew) for $uid", e)
            } else {
                Log.w(TAG, "Silent lastSeenMillis update skipped for $uid", e)
            }
            Result.failure(e)
        } catch (e: Exception) {
            lastHeartbeatAttemptAtMillis = clock()
            lastHeartbeatAttemptFailed = true
            Log.w(TAG, "Silent lastSeenMillis update skipped for $uid", e)
            Result.failure(e)
        }
    }

    override suspend fun updateSuccessor(successorUid: String): Result<Unit> {
        val currentUid = dataSource.currentUser?.uid
            ?: return Result.failure(UserFacingException("المستخدم غير مسجل"))
        val trimmedSuccessor = successorUid.trim()
        if (trimmedSuccessor == currentUid) {
            return Result.failure(UserFacingException("لا يمكن اختيار نفسك كخليفة"))
        }

        return try {
            val currentRef = firestore.collection(LeaderFields.COLLECTION_LEADERS).document(currentUid)
            val currentSnap = currentRef.get().await()
            val currentLeader = if (currentSnap.exists()) LeaderSnapshotMapper.map(currentSnap, TAG) else null
            if (currentLeader == null ||
                currentLeader.status != LeaderFields.STATUS_APPROVED ||
                !currentLeader.isMainLeader
            ) {
                return Result.failure(UserFacingException("هذا الإجراء متاح للقائد الرئيسي فقط"))
            }

            if (trimmedSuccessor.isNotEmpty()) {
                val targetSnap = firestore.collection(LeaderFields.COLLECTION_LEADERS)
                    .document(trimmedSuccessor)
                    .get()
                    .await()
                val targetLeader = if (targetSnap.exists()) LeaderSnapshotMapper.map(targetSnap, TAG) else null
                if (targetLeader == null || targetLeader.status != LeaderFields.STATUS_APPROVED) {
                    return Result.failure(UserFacingException("يجب اختيار قائد معتمد كخليفة"))
                }
            }

            currentRef.update(LeaderFields.SUCCESSOR_UID, trimmedSuccessor).await()
            cachedLeader = currentLeader.copy(successorUid = trimmedSuccessor)
            Log.d(TAG, "Updated successorUid for $currentUid")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UserFacingException) {
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update successorUid for $currentUid", e)
            Result.failure(e)
        }
    }

    override suspend fun checkAndExecuteAutoSuccession(): Result<Boolean> {
        val currentUid = dataSource.currentUser?.uid ?: return Result.success(false)
        return successionExecutor.checkAndExecute(currentUid).onSuccess { transferred ->
            if (transferred) {
                cachedLeader = null
                Log.i(TAG, "Auto-succession transferred main leadership to $currentUid")
            }
        }
    }
}
