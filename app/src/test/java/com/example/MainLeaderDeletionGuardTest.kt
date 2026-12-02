package com.example

import com.example.data.activity.ActivityFirestoreDataSource
import com.example.data.activity.ActivityRepositoryImpl
import com.example.data.attendance.AttendanceFirestoreDataSource
import com.example.data.finance.FinanceFirestoreDataSource
import com.example.data.finance.FinanceRepositoryImpl
import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.domain.activity.Activity
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.common.UserFacingException
import com.example.domain.finance.FinanceRepository
import com.example.domain.scout.ScoutRepository
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

class MainLeaderDeletionGuardTest {

    private fun createActivityRepository(
        dataSource: ActivityFirestoreDataSource,
        authRepository: AuthRepository,
        firestore: FirebaseFirestore
    ): ActivityRepositoryImpl {
        return ActivityRepositoryImpl(
            dataSource = dataSource,
            attendanceFirestoreDataSource = mock(AttendanceFirestoreDataSource::class.java),
            activityLogDataSource = mock(ActivityLogDataSource::class.java),
            authRepository = authRepository,
            financeRepository = mock(FinanceRepository::class.java),
            scoutRepository = mock(ScoutRepository::class.java),
            firestore = firestore
        )
    }

    private fun createFinanceRepository(
        authRepository: AuthRepository,
        firestore: FirebaseFirestore
    ): FinanceRepositoryImpl {
        return FinanceRepositoryImpl(
            dataSource = mock(FinanceFirestoreDataSource::class.java),
            scoutDataSource = mock(ScoutFirestoreDataSource::class.java),
            activityLogDataSource = mock(ActivityLogDataSource::class.java),
            authRepository = authRepository,
            firestore = firestore
        )
    }

    private fun mockEmptyCollectionQueries(firestore: FirebaseFirestore) {
        val emptySnapshot = mock(QuerySnapshot::class.java)
        `when`(emptySnapshot.isEmpty).thenReturn(true)
        `when`(emptySnapshot.size()).thenReturn(0)
        `when`(emptySnapshot.documents).thenReturn(emptyList())

        val query = mock(Query::class.java)
        `when`(query.get()).thenReturn(Tasks.forResult(emptySnapshot))

        val collection = mock(CollectionReference::class.java)
        `when`(collection.whereEqualTo(anyString(), anyString())).thenReturn(query)

        val docRef = mock(com.google.firebase.firestore.DocumentReference::class.java)
        `when`(docRef.collection(anyString())).thenReturn(collection)
        `when`(collection.document(anyString())).thenReturn(docRef)
        `when`(collection.get()).thenReturn(Tasks.forResult(emptySnapshot))

        `when`(firestore.collection(anyString())).thenReturn(collection)
    }

    @Test
    fun `deleteActivity blocks non-main leader and null leader with UserFacingException`() = runTest {
        val dataSource = mock(ActivityFirestoreDataSource::class.java)
        val firestore = mock(FirebaseFirestore::class.java)
        val authRepository = mock(AuthRepository::class.java)

        `when`(authRepository.getCurrentLeader()).thenReturn(
            Leader(uid = "l1", fullName = "قائد", status = "approved", isMainLeader = false)
        )
        val repo = createActivityRepository(dataSource, authRepository, firestore)

        val regularResult = repo.deleteActivity("act_1")
        assertTrue(regularResult.isFailure)
        assertTrue(regularResult.exceptionOrNull() is UserFacingException)
        assertEquals("حذف النشاط متاح للقائد الرئيسي فقط", regularResult.exceptionOrNull()?.message)

        `when`(authRepository.getCurrentLeader()).thenReturn(null)
        val nullLeaderResult = repo.deleteActivity("act_1")
        assertTrue(nullLeaderResult.isFailure)
        assertTrue(nullLeaderResult.exceptionOrNull() is UserFacingException)

        verify(dataSource, never()).deleteActivity(anyString())
        verifyNoInteractions(firestore)
    }

    @Test
    fun `deleteActivity allows main leader and invokes dataSource delete`() = runTest {
        val dataSource = mock(ActivityFirestoreDataSource::class.java)
        val firestore = mock(FirebaseFirestore::class.java)
        val authRepository = mock(AuthRepository::class.java)

        `when`(authRepository.getCurrentLeader()).thenReturn(
            Leader(uid = "main_1", fullName = "قائد رئيسي", status = "approved", isMainLeader = true)
        )
        val recentActivity = Activity(
            id = "act_1",
            title = "نشاط",
            createdAt = Activity.LEGACY_CUTOFF_TIMESTAMP + 1_000_000L
        )
        `when`(dataSource.getActivityById("act_1")).thenReturn(recentActivity)
        `when`(dataSource.deleteActivity("act_1")).thenReturn(Result.success(Unit))
        mockEmptyCollectionQueries(firestore)

        val repo = createActivityRepository(dataSource, authRepository, firestore)
        val result = repo.deleteActivity("act_1")

        assertTrue(result.isSuccess)
        verify(dataSource).deleteActivity("act_1")
    }

    @Test
    fun `deleteCollectionsForActivity blocks non-main leader and allows main leader`() = runTest {
        val firestore = mock(FirebaseFirestore::class.java)
        val authRepository = mock(AuthRepository::class.java)

        `when`(authRepository.getCurrentLeader()).thenReturn(
            Leader(uid = "l1", fullName = "قائد", status = "approved", isMainLeader = false)
        )
        val repo = createFinanceRepository(authRepository, firestore)

        val blockedResult = repo.deleteCollectionsForActivity("act_1")
        assertTrue(blockedResult.isFailure)
        assertTrue(blockedResult.exceptionOrNull() is UserFacingException)
        assertEquals("حذف تحصيلات النشاط متاح للقائد الرئيسي فقط", blockedResult.exceptionOrNull()?.message)
        verifyNoInteractions(firestore)

        `when`(authRepository.getCurrentLeader()).thenReturn(
            Leader(uid = "main_1", fullName = "قائد رئيسي", status = "approved", isMainLeader = true)
        )
        mockEmptyCollectionQueries(firestore)

        val allowedResult = repo.deleteCollectionsForActivity("act_1")
        assertTrue(allowedResult.isSuccess)
    }
}
