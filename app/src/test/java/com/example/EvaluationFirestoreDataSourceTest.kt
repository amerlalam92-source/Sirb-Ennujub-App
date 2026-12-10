package com.example

import com.example.data.evaluation.EvaluationFirestoreDataSource
import com.example.domain.evaluation.ScoutEvaluation
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class EvaluationFirestoreDataSourceTest {

    private lateinit var mockFirestore: FirebaseFirestore
    private lateinit var mockAuth: FirebaseAuth
    private lateinit var mockUser: FirebaseUser
    private lateinit var criteriaCollection: CollectionReference
    private lateinit var evaluationsCollection: CollectionReference
    private lateinit var dataSource: EvaluationFirestoreDataSource

    @Before
    fun setUp() {
        mockFirestore = mock(FirebaseFirestore::class.java)
        mockAuth = mock(FirebaseAuth::class.java)
        mockUser = mock(FirebaseUser::class.java)
        criteriaCollection = mock(CollectionReference::class.java)
        evaluationsCollection = mock(CollectionReference::class.java)

        `when`(mockFirestore.collection("evaluation_criteria")).thenReturn(criteriaCollection)
        `when`(mockFirestore.collection("evaluations")).thenReturn(evaluationsCollection)

        val emptyCriteriaSnapshot = mock(QuerySnapshot::class.java)
        `when`(emptyCriteriaSnapshot.documents).thenReturn(emptyList())
        `when`(criteriaCollection.get()).thenReturn(Tasks.forResult(emptyCriteriaSnapshot))

        dataSource = EvaluationFirestoreDataSource(
            firestore = mockFirestore,
            firebaseAuth = mockAuth
        )
    }

    @Test
    fun `saveEvaluation ignores passed leaderId and overrides it with authenticated user uid`() = runTest {
        val authenticatedUid = "real_auth_leader_uid"
        val spoofedLeaderId = "impersonated_other_leader"
        val expectedDocId = "scout_42_TERM_1_$authenticatedUid"

        `when`(mockAuth.currentUser).thenReturn(mockUser)
        `when`(mockUser.uid).thenReturn(authenticatedUid)

        val expectedDocRef = mock(DocumentReference::class.java)
        `when`(evaluationsCollection.document(expectedDocId)).thenReturn(expectedDocRef)
        `when`(expectedDocRef.set(anyMap<String, Any?>())).thenReturn(Tasks.forResult(null))

        val inputEvaluation = ScoutEvaluation(
            id = "scout_42_TERM_1_$spoofedLeaderId",
            scoutId = "scout_42",
            activityId = "TERM_1",
            leaderId = spoofedLeaderId,
            leaderName = "قائد",
            criteriaScores = mapOf("default_akhlaq" to 18),
            penaltyAmount = 0,
            penaltyReason = null,
            testedAmount = "جزء عم",
            unitId = "default",
            createdAt = 1_750_000_000_000L
        )

        val result = dataSource.saveEvaluation(inputEvaluation)

        assertTrue("Expected saveEvaluation to succeed", result.isSuccess)
        verify(evaluationsCollection).document(expectedDocId)
        verify(evaluationsCollection, never()).document("scout_42_TERM_1_$spoofedLeaderId")

        @Suppress("UNCHECKED_CAST")
        val payloadCaptor = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any?>>
        verify(expectedDocRef).set(payloadCaptor.capture())

        val savedMap = payloadCaptor.value
        assertEquals(authenticatedUid, savedMap["leaderId"])
        assertEquals(expectedDocId, savedMap["id"])
        assertEquals("scout_42", savedMap["scoutId"])
        assertEquals("TERM_1", savedMap["activityId"])
    }

    @Test
    fun `saveEvaluation fails cleanly when no user is logged in`() = runTest {
        `when`(mockAuth.currentUser).thenReturn(null)

        val inputEvaluation = ScoutEvaluation(
            id = "",
            scoutId = "scout_42",
            activityId = "TERM_1",
            leaderId = "spoofed_uid",
            leaderName = "قائد",
            criteriaScores = mapOf("default_akhlaq" to 15)
        )

        val result = dataSource.saveEvaluation(inputEvaluation)

        assertTrue("Expected saveEvaluation to fail when user is not logged in", result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        verify(evaluationsCollection, never()).document(anyString())
    }
}
