package com.example

import com.example.data.common.FirestoreSeedingPolicy
import com.example.data.finance.FinanceFirestoreDataSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SnapshotMetadata
import com.google.firebase.firestore.Source
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class SettingsSeedingPolicyTest {

    @Test
    fun `shouldSeedDefaults allows seeding only when doc does not exist on server`() {
        assertTrue(FirestoreSeedingPolicy.shouldSeedDefaults(exists = false, fromCache = false))
        assertFalse(FirestoreSeedingPolicy.shouldSeedDefaults(exists = false, fromCache = true))
        assertFalse(FirestoreSeedingPolicy.shouldSeedDefaults(exists = true, fromCache = false))
        assertFalse(FirestoreSeedingPolicy.shouldSeedDefaults(exists = true, fromCache = true))
    }

    @Test
    fun `getSettings checks Source SERVER when cache reports missing and never overwrites server settings`(): Unit = runBlocking {
        val firestore = mock(FirebaseFirestore::class.java)
        val col = mock(CollectionReference::class.java)
        val docRef = mock(DocumentReference::class.java)

        val cacheMissingDoc = mock(DocumentSnapshot::class.java)
        val cacheMeta = mock(SnapshotMetadata::class.java)
        `when`(cacheMeta.isFromCache).thenReturn(true)
        `when`(cacheMissingDoc.exists()).thenReturn(false)
        `when`(cacheMissingDoc.metadata).thenReturn(cacheMeta)

        val serverExistingDoc = mock(DocumentSnapshot::class.java)
        val serverMeta = mock(SnapshotMetadata::class.java)
        `when`(serverMeta.isFromCache).thenReturn(false)
        `when`(serverExistingDoc.exists()).thenReturn(true)
        `when`(serverExistingDoc.metadata).thenReturn(serverMeta)
        `when`(serverExistingDoc.get("presentAmount")).thenReturn(50L)
        `when`(serverExistingDoc.get("lateAmount")).thenReturn(60L)
        `when`(serverExistingDoc.get("veryLateAmount")).thenReturn(70L)
        `when`(serverExistingDoc.get("absentExcusedAmount")).thenReturn(20L)
        `when`(serverExistingDoc.get("absentUnexcusedAmount")).thenReturn(90L)
        `when`(serverExistingDoc.get("openingBalance")).thenReturn(1500L)
        `when`(serverExistingDoc.get("currency")).thenReturn("دج")
        `when`(serverExistingDoc.get("updatedAt")).thenReturn(123456L)

        `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SETTINGS)).thenReturn(col)
        `when`(col.document(FinanceFirestoreDataSource.DOC_SETTINGS_DEFAULTS)).thenReturn(docRef)
        `when`(docRef.get()).thenReturn(Tasks.forResult(cacheMissingDoc))
        `when`(docRef.get(Source.SERVER)).thenReturn(Tasks.forResult(serverExistingDoc))

        val ds = FinanceFirestoreDataSource(firestore)
        val result = ds.getSettings()

        assertEquals(50, result.presentAmount)
        assertEquals(1500, result.openingBalance)
        verify(docRef, times(1)).get(Source.SERVER)
        verify(docRef, never()).set(anyMap<String, Any?>())
    }

    @Test
    fun `getSettings does not write defaults when offline server fetch fails`(): Unit = runBlocking {
        val firestore = mock(FirebaseFirestore::class.java)
        val col = mock(CollectionReference::class.java)
        val docRef = mock(DocumentReference::class.java)

        val cacheMissingDoc = mock(DocumentSnapshot::class.java)
        val cacheMeta = mock(SnapshotMetadata::class.java)
        `when`(cacheMeta.isFromCache).thenReturn(true)
        `when`(cacheMissingDoc.exists()).thenReturn(false)
        `when`(cacheMissingDoc.metadata).thenReturn(cacheMeta)

        `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SETTINGS)).thenReturn(col)
        `when`(col.document(FinanceFirestoreDataSource.DOC_SETTINGS_DEFAULTS)).thenReturn(docRef)
        `when`(docRef.get()).thenReturn(Tasks.forResult(cacheMissingDoc))
        `when`(docRef.get(Source.SERVER)).thenReturn(Tasks.forException(RuntimeException("Offline")))

        val ds = FinanceFirestoreDataSource(firestore)
        val result = ds.getSettings()

        assertEquals(20, result.presentAmount)
        verify(docRef, never()).set(anyMap<String, Any?>())
    }

    @Test
    fun `getSettings seeds defaults only when confirmed missing from server`(): Unit = runBlocking {
        val firestore = mock(FirebaseFirestore::class.java)
        val col = mock(CollectionReference::class.java)
        val docRef = mock(DocumentReference::class.java)

        val serverMissingDoc = mock(DocumentSnapshot::class.java)
        val serverMeta = mock(SnapshotMetadata::class.java)
        `when`(serverMeta.isFromCache).thenReturn(false)
        `when`(serverMissingDoc.exists()).thenReturn(false)
        `when`(serverMissingDoc.metadata).thenReturn(serverMeta)

        `when`(firestore.collection(FinanceFirestoreDataSource.COLLECTION_SETTINGS)).thenReturn(col)
        `when`(col.document(FinanceFirestoreDataSource.DOC_SETTINGS_DEFAULTS)).thenReturn(docRef)
        `when`(docRef.get()).thenReturn(Tasks.forResult(serverMissingDoc))
        `when`(docRef.set(anyMap<String, Any?>())).thenReturn(Tasks.forResult(null))

        val ds = FinanceFirestoreDataSource(firestore)
        val result = ds.getSettings()

        assertEquals(20, result.presentAmount)
        verify(docRef, times(1)).set(anyMap<String, Any?>())
    }
}
