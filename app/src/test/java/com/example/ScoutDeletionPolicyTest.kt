package com.example

import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.data.scout.ScoutRepositoryImpl
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.common.UserFacingException
import com.example.domain.scout.Scout
import com.example.domain.scout.ScoutDeletionPolicy
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Source
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class ScoutDeletionPolicyTest {

    @Test
    fun `validateCanDelete rejects every linked record category and allows clean record`() {
        assertTrue(ScoutDeletionPolicy.validateCanDelete(ScoutDeletionPolicy.LinkedRecordsSummary()).isSuccess)

        val blockedCases = listOf(
            ScoutDeletionPolicy.LinkedRecordsSummary(hasSubscriptions = true),
            ScoutDeletionPolicy.LinkedRecordsSummary(hasTransactions = true),
            ScoutDeletionPolicy.LinkedRecordsSummary(hasEvaluations = true),
            ScoutDeletionPolicy.LinkedRecordsSummary(hasQuranEnrollment = true),
            ScoutDeletionPolicy.LinkedRecordsSummary(hasAttendance = true),
            ScoutDeletionPolicy.LinkedRecordsSummary(hasAcademicResults = true)
        )
        blockedCases.forEach { summary ->
            val res = ScoutDeletionPolicy.validateCanDelete(summary)
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull() is UserFacingException)
            assertEquals(ScoutDeletionPolicy.MESSAGE_BLOCKED_BY_LINKED_RECORDS, res.exceptionOrNull()?.message)
        }
    }

    private fun mockScoutServerQueries(
        firestore: FirebaseFirestore,
        nonEmptyCollection: String? = null,
        nonEmptyGroup: Boolean = false,
        failingCollection: String? = null
    ) {
        val emptySnapshot = mock(QuerySnapshot::class.java).apply {
            `when`(isEmpty).thenReturn(true)
        }
        val nonEmptySnapshot = mock(QuerySnapshot::class.java).apply {
            `when`(isEmpty).thenReturn(false)
        }

        val collections = listOf(
            "finance_subscriptions",
            "finance_transactions",
            "evaluations",
            "scout_quran_enrollment",
            "academic_results"
        )
        collections.forEach { name ->
            val col = mock(CollectionReference::class.java)
            val filtered = mock(Query::class.java)
            val limited = mock(Query::class.java)
            `when`(firestore.collection(name)).thenReturn(col)
            `when`(col.whereEqualTo(anyString(), anyString())).thenReturn(filtered)
            `when`(filtered.limit(1L)).thenReturn(limited)
            when (name) {
                failingCollection -> `when`(limited.get(Source.SERVER)).thenReturn(
                    Tasks.forException(
                        FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)
                    )
                )
                nonEmptyCollection -> `when`(limited.get(Source.SERVER)).thenReturn(Tasks.forResult(nonEmptySnapshot))
                else -> `when`(limited.get(Source.SERVER)).thenReturn(Tasks.forResult(emptySnapshot))
            }
        }

        val groupQuery = mock(Query::class.java)
        val groupFiltered = mock(Query::class.java)
        val groupLimited = mock(Query::class.java)
        `when`(firestore.collectionGroup("attendance")).thenReturn(groupQuery)
        `when`(groupQuery.whereEqualTo(anyString(), anyString())).thenReturn(groupFiltered)
        `when`(groupFiltered.limit(1L)).thenReturn(groupLimited)
        `when`(groupLimited.get(Source.SERVER)).thenReturn(
            Tasks.forResult(if (nonEmptyGroup) nonEmptySnapshot else emptySnapshot)
        )
    }

    private fun createRepo(
        dataSource: ScoutFirestoreDataSource,
        firestore: FirebaseFirestore
    ): ScoutRepositoryImpl {
        val authRepo = mock(AuthRepository::class.java)
        val user = mock(FirebaseUser::class.java)
        `when`(user.uid).thenReturn("leader_1")
        `when`(user.displayName).thenReturn("قائد")
        `when`(authRepo.currentUser).thenReturn(user)
        return ScoutRepositoryImpl(
            dataSource = dataSource,
            activityLogDataSource = mock(ActivityLogDataSource::class.java),
            authRepository = authRepo,
            firestore = firestore
        )
    }

    @Test
    fun `deleteScout fails closed when any server query detects linked records`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val firestore = mock(FirebaseFirestore::class.java)
        mockScoutServerQueries(firestore, nonEmptyGroup = true)

        val repo = createRepo(dataSource, firestore)
        val result = repo.deleteScout("scout_1")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is UserFacingException)
        assertEquals(ScoutDeletionPolicy.MESSAGE_BLOCKED_BY_LINKED_RECORDS, result.exceptionOrNull()?.message)
        verify(dataSource, never()).deleteScout(anyString())
    }

    @Test
    fun `deleteScout fails closed when server check throws`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val firestore = mock(FirebaseFirestore::class.java)
        mockScoutServerQueries(firestore, failingCollection = "evaluations")

        val repo = createRepo(dataSource, firestore)
        val result = repo.deleteScout("scout_1")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is UserFacingException)
        assertEquals(ScoutDeletionPolicy.MESSAGE_SERVER_CHECK_FAILED, result.exceptionOrNull()?.message)
        verify(dataSource, never()).deleteScout(anyString())
    }

    @Test
    fun `deleteScout proceeds only when all 6 server checks are empty`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val firestore = mock(FirebaseFirestore::class.java)
        mockScoutServerQueries(firestore)
        `when`(dataSource.getScoutById("scout_1")).thenReturn(
            Scout(id = "scout_1", name = "أحمد", surname = "بن علي", unitId = "u1")
        )
        `when`(dataSource.deleteScout("scout_1")).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource, firestore)
        val result = repo.deleteScout("scout_1")

        assertTrue(result.isSuccess)
        verify(dataSource).deleteScout("scout_1")
    }
}
