package com.example

import com.example.data.auth.AuthRepositoryImpl
import com.example.data.auth.FirebaseAuthDataSource
import com.example.data.auth.LeaderStore
import com.example.domain.auth.ClockVerificationPolicy
import com.example.domain.common.UserFacingException
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class ClockVerificationPolicyTest {

    @Test
    fun `isStillValid returns false before first verification or negative elapsed time`() {
        assertFalse(ClockVerificationPolicy.isStillValid(0L, -1L, 1_000_000L, 10_000L))
        assertFalse(ClockVerificationPolicy.isStillValid(1_000_000L, -1L, 1_001_000L, 11_000L))
        assertFalse(ClockVerificationPolicy.isStillValid(1_000_000L, 50_000L, 990_000L, 40_000L))
    }

    @Test
    fun `isStillValid enforces maxAge and catches forward or backward wall clock jumps`() {
        val verifiedWall = 1_765_000_000_000L
        val verifiedElapsed = 100_000L

        // Within max age and zero drift -> valid
        assertTrue(
            ClockVerificationPolicy.isStillValid(
                verifiedAtWallMillis = verifiedWall,
                verifiedAtElapsedMillis = verifiedElapsed,
                nowWallMillis = verifiedWall + 60_000L,
                nowElapsedMillis = verifiedElapsed + 60_000L
            )
        )

        // Small drift within tolerance (60s) -> valid
        assertTrue(
            ClockVerificationPolicy.isStillValid(
                verifiedAtWallMillis = verifiedWall,
                verifiedAtElapsedMillis = verifiedElapsed,
                nowWallMillis = verifiedWall + 120_000L,
                nowElapsedMillis = verifiedElapsed + 65_000L
            )
        )

        // Wall clock shifted backward by 2 minutes -> invalid
        assertFalse(
            ClockVerificationPolicy.isStillValid(
                verifiedAtWallMillis = verifiedWall,
                verifiedAtElapsedMillis = verifiedElapsed,
                nowWallMillis = verifiedWall - 60_000L,
                nowElapsedMillis = verifiedElapsed + 60_000L
            )
        )

        // Wall clock shifted forward by 5 minutes -> invalid
        assertFalse(
            ClockVerificationPolicy.isStillValid(
                verifiedAtWallMillis = verifiedWall,
                verifiedAtElapsedMillis = verifiedElapsed,
                nowWallMillis = verifiedWall + 360_000L,
                nowElapsedMillis = verifiedElapsed + 60_000L
            )
        )

        // Elapsed exceeded 15 min maxAge -> invalid
        assertFalse(
            ClockVerificationPolicy.isStillValid(
                verifiedAtWallMillis = verifiedWall,
                verifiedAtElapsedMillis = verifiedElapsed,
                nowWallMillis = verifiedWall + ClockVerificationPolicy.DEFAULT_MAX_AGE_MILLIS + 1L,
                nowElapsedMillis = verifiedElapsed + ClockVerificationPolicy.DEFAULT_MAX_AGE_MILLIS + 1L
            )
        )
    }

    @Test
    fun `verifyDeviceClock caches valid heartbeat and forces re-check on clock drift or server error`() = runTest {
        val dataSource = mock(FirebaseAuthDataSource::class.java)
        val user = mock(FirebaseUser::class.java)
        `when`(user.uid).thenReturn("leader_1")
        `when`(dataSource.currentUser).thenReturn(user)

        val firestore = mock(FirebaseFirestore::class.java)
        val leadersCol = mock(CollectionReference::class.java)
        val leaderDoc = mock(DocumentReference::class.java)
        `when`(firestore.collection("leaders")).thenReturn(leadersCol)
        `when`(leadersCol.document("leader_1")).thenReturn(leaderDoc)
        `when`(leaderDoc.update(eq("lastSeenMillis"), anyLong()))
            .thenReturn(Tasks.forResult(null))
            .thenReturn(Tasks.forException(FirebaseFirestoreException("clock skew", Code.PERMISSION_DENIED)))

        var currentWall = 1_765_000_000_000L
        var currentElapsed = 10_000L

        val repo = AuthRepositoryImpl(
            dataSource = dataSource,
            firestore = firestore,
            leaderStore = mock(LeaderStore::class.java),
            clock = { currentWall },
            elapsedClock = { currentElapsed }
        )

        // First verification writes heartbeat and succeeds
        val first = repo.verifyDeviceClock()
        assertTrue(first.isSuccess)
        verify(leaderDoc, times(1)).update(eq("lastSeenMillis"), anyLong())

        // Normal progression within 15m reuses verified clock without another write
        currentWall += 30_000L
        currentElapsed += 30_000L
        val cached = repo.verifyDeviceClock()
        assertTrue(cached.isSuccess)
        verify(leaderDoc, times(1)).update(eq("lastSeenMillis"), anyLong())

        // User rewinds wall clock by 2 hours while elapsed increases -> triggers fresh server write,
        // and PERMISSION_DENIED from server fails closed with UserFacingException
        currentWall -= 7_200_000L
        currentElapsed += 10_000L
        val skewed = repo.verifyDeviceClock()
        assertTrue(skewed.isFailure)
        assertTrue(skewed.exceptionOrNull() is UserFacingException)
        verify(leaderDoc, times(2)).update(eq("lastSeenMillis"), anyLong())
    }

    @Test
    fun `verifyDeviceClock fails closed when unauthenticated or offline`() = runTest {
        val dataSource = mock(FirebaseAuthDataSource::class.java)
        `when`(dataSource.currentUser).thenReturn(null)
        val firestore = mock(FirebaseFirestore::class.java)
        val repoNoUser = AuthRepositoryImpl(
            dataSource = dataSource,
            firestore = firestore,
            leaderStore = mock(LeaderStore::class.java),
            clock = { 1_765_000_000_000L },
            elapsedClock = { 10_000L }
        )
        val noUserResult = repoNoUser.verifyDeviceClock()
        assertTrue(noUserResult.isFailure)
        assertTrue(noUserResult.exceptionOrNull() is UserFacingException)

        val user = mock(FirebaseUser::class.java)
        `when`(user.uid).thenReturn("leader_1")
        `when`(dataSource.currentUser).thenReturn(user)
        val leadersCol = mock(CollectionReference::class.java)
        val leaderDoc = mock(DocumentReference::class.java)
        `when`(firestore.collection("leaders")).thenReturn(leadersCol)
        `when`(leadersCol.document("leader_1")).thenReturn(leaderDoc)
        `when`(leaderDoc.update(eq("lastSeenMillis"), anyLong()))
            .thenReturn(Tasks.forException(FirebaseFirestoreException("offline", Code.UNAVAILABLE)))

        val offlineResult = repoNoUser.verifyDeviceClock()
        assertTrue(offlineResult.isFailure)
        assertTrue(offlineResult.exceptionOrNull() is UserFacingException)
    }
}
