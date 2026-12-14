package com.example

import com.example.data.evaluation.EvaluationFirestoreDataSource
import com.example.domain.evaluation.ScoutEvaluation
import com.example.presentation.home.HomeViewModel
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.WriteBatch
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

    @Test
    fun `mapEvaluationToMap produces exact 11 keys permitted by evaluations create rule`() {
        val rules = listOf(java.io.File("firestore.rules"), java.io.File("../firestore.rules"))
            .firstOrNull { it.exists() }
            ?.readText()
            ?: error("Could not locate firestore.rules")

        val evalBlockStart = rules.indexOf("match /evaluations/{docId}")
        assertTrue("match /evaluations/{docId} not found", evalBlockStart >= 0)
        val createStart = rules.indexOf("allow create:", evalBlockStart)
        val createEnd = rules.indexOf(";", createStart)
        val createStatement = rules.substring(createStart, createEnd)

        val keysMatch = Regex("""keys\(\)\.hasOnly\(\[(.*?)\]\)""", RegexOption.DOT_MATCHES_ALL).find(createStatement)
            ?: error("Could not find keys().hasOnly([...]) in evaluations create rule")
        val ruleCreateKeys = Regex("'([^']+)'").findAll(keysMatch.groupValues[1]).map { it.groupValues[1] }.toSet()

        assertEquals(11, ruleCreateKeys.size)

        val payloadKeys = dataSource.mapEvaluationToMap(
            ScoutEvaluation(
                id = "s1_a1_l1",
                scoutId = "s1",
                activityId = "a1",
                leaderId = "l1",
                leaderName = "قائد",
                criteriaScores = mapOf("c1" to 15),
                penaltyAmount = 0,
                penaltyReason = null,
                testedAmount = "جزء عم",
                unitId = "default",
                createdAt = 1_750_000_000_000L
            )
        ).keys

        assertEquals(ruleCreateKeys, payloadKeys)
    }

    @Test
    fun `deleteAllActivityEvaluations fails when unauthenticated without querying`() = runTest {
        `when`(mockAuth.currentUser).thenReturn(null)

        val result = dataSource.deleteAllActivityEvaluations()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        verify(evaluationsCollection, never()).get()
        verify(evaluationsCollection, never()).whereEqualTo(anyString(), anyString())
    }

    @Test
    fun `deleteAllActivityEvaluations queries only current leaderId and skips TERM_ and other leaders`() = runTest {
        val currentUid = "leader_1"
        `when`(mockAuth.currentUser).thenReturn(mockUser)
        `when`(mockUser.uid).thenReturn(currentUid)

        val ownLegacyDoc = mock(DocumentSnapshot::class.java)
        val ownLegacyRef = mock(DocumentReference::class.java)
        `when`(ownLegacyDoc.getString("leaderId")).thenReturn(currentUid)
        `when`(ownLegacyDoc.getString("activityId")).thenReturn("act_old_1")
        `when`(ownLegacyDoc.reference).thenReturn(ownLegacyRef)

        val ownTermDoc = mock(DocumentSnapshot::class.java)
        val ownTermRef = mock(DocumentReference::class.java)
        `when`(ownTermDoc.getString("leaderId")).thenReturn(currentUid)
        `when`(ownTermDoc.getString("activityId")).thenReturn("TERM_2025_1")
        `when`(ownTermDoc.reference).thenReturn(ownTermRef)

        val otherLeaderDoc = mock(DocumentSnapshot::class.java)
        val otherLeaderRef = mock(DocumentReference::class.java)
        `when`(otherLeaderDoc.getString("leaderId")).thenReturn("leader_2")
        `when`(otherLeaderDoc.getString("activityId")).thenReturn("act_old_2")
        `when`(otherLeaderDoc.reference).thenReturn(otherLeaderRef)

        val filteredQuery = mock(Query::class.java)
        val querySnapshot = mock(QuerySnapshot::class.java)
        `when`(evaluationsCollection.whereEqualTo("leaderId", currentUid)).thenReturn(filteredQuery)
        `when`(filteredQuery.get()).thenReturn(Tasks.forResult(querySnapshot))
        `when`(querySnapshot.documents).thenReturn(listOf(ownLegacyDoc, ownTermDoc, otherLeaderDoc))

        val batch = mock(WriteBatch::class.java)
        `when`(mockFirestore.batch()).thenReturn(batch)
        `when`(batch.delete(ownLegacyRef)).thenReturn(batch)
        `when`(batch.commit()).thenReturn(Tasks.forResult(null))

        val result = dataSource.deleteAllActivityEvaluations()

        assertTrue(result.isSuccess)
        verify(evaluationsCollection, never()).get()
        verify(evaluationsCollection).whereEqualTo("leaderId", currentUid)
        verify(batch).delete(ownLegacyRef)
        verify(batch, never()).delete(ownTermRef)
        verify(batch, never()).delete(otherLeaderRef)
        verify(batch).commit()
    }

    @Test
    fun `legacy evaluations cleanup flag key includes account uid`() {
        val keyA = HomeViewModel.legacyEvaluationsCleanupKey("uid_alpha")
        val keyB = HomeViewModel.legacyEvaluationsCleanupKey("uid_beta")

        assertEquals("${HomeViewModel.KEY_HAS_DELETED_LEGACY_EVALS}:uid_alpha", keyA)
        assertEquals("${HomeViewModel.KEY_HAS_DELETED_LEGACY_EVALS}:uid_beta", keyB)
        assertTrue(keyA != keyB)
    }
}
