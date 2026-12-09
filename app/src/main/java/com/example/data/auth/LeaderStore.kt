package com.example.data.auth

import android.util.Log
import com.example.data.firestore.safeBoolean
import com.example.data.firestore.safeLong
import com.example.data.firestore.safeNullableString
import com.example.data.firestore.safeString
import com.example.domain.auth.Leader
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.Transaction
import kotlinx.coroutines.tasks.await

interface LeaderTransaction {
    fun readLeader(uid: String): Leader?
    fun updateLeader(uid: String, fields: Map<String, Any>)
}

interface LeaderStore {
    suspend fun getLeader(uid: String, fromServer: Boolean = false): Leader?
    suspend fun getMainLeaders(fromServer: Boolean = false): List<Leader>
    suspend fun <T> runTransaction(block: (LeaderTransaction) -> T): T
}

internal object LeaderSnapshotMapper {
    fun map(doc: DocumentSnapshot, tag: String = "LeaderSnapshotMapper"): Leader? {
        return try {
            val uid = doc.safeNullableString(LeaderFields.UID) ?: doc.id
            val fullName = doc.safeNullableString(LeaderFields.FULL_NAME)
                ?: doc.safeNullableString("displayName")
                ?: doc.safeNullableString("name")
                ?: "قائد"
            val email = doc.safeString(LeaderFields.EMAIL)
            val role = doc.safeString(LeaderFields.ROLE, LeaderFields.ROLE_LEADER)
            val isMainLeader = doc.safeBoolean(LeaderFields.IS_MAIN_LEADER, false)
            val status = doc.safeString(LeaderFields.STATUS, LeaderFields.STATUS_PENDING)
            val unitId = doc.safeString(LeaderFields.UNIT_ID, LeaderFields.DEFAULT_UNIT_ID)
            val successorUid = doc.safeString(LeaderFields.SUCCESSOR_UID, "")
            val lastSeenMillis = doc.safeLong(LeaderFields.LAST_SEEN_MILLIS, 0L)
            Leader(
                uid = uid,
                fullName = fullName.trim(),
                email = email.trim(),
                role = role,
                isMainLeader = isMainLeader,
                status = status,
                unitId = unitId,
                isSuperAdmin = false,
                successorUid = successorUid,
                lastSeenMillis = lastSeenMillis
            )
        } catch (e: Exception) {
            Log.w(tag, "Failed to map leader document ${doc.id}", e)
            null
        }
    }
}

class FirestoreLeaderStore(
    private val firestore: FirebaseFirestore
) : LeaderStore {

    companion object {
        private const val TAG = "FirestoreLeaderStore"
    }

    override suspend fun getLeader(uid: String, fromServer: Boolean): Leader? {
        val docRef = firestore.collection(LeaderFields.COLLECTION_LEADERS).document(uid)
        val snap = if (fromServer) {
            docRef.get(Source.SERVER).await()
        } else {
            docRef.get().await()
        }
        return if (snap.exists()) LeaderSnapshotMapper.map(snap, TAG) else null
    }

    override suspend fun getMainLeaders(fromServer: Boolean): List<Leader> {
        val query = firestore.collection(LeaderFields.COLLECTION_LEADERS)
            .whereEqualTo(LeaderFields.IS_MAIN_LEADER, true)
        val snap = if (fromServer) {
            query.get(Source.SERVER).await()
        } else {
            query.get().await()
        }
        return snap.documents.mapNotNull { LeaderSnapshotMapper.map(it, TAG) }
    }

    override suspend fun <T> runTransaction(block: (LeaderTransaction) -> T): T {
        val leaders = firestore.collection(LeaderFields.COLLECTION_LEADERS)
        return firestore.runTransaction { tx: Transaction ->
            val adapter = object : LeaderTransaction {
                override fun readLeader(uid: String): Leader? {
                    val snap = tx.get(leaders.document(uid))
                    return if (snap.exists()) LeaderSnapshotMapper.map(snap, TAG) else null
                }

                override fun updateLeader(uid: String, fields: Map<String, Any>) {
                    tx.update(leaders.document(uid), fields)
                }
            }
            block(adapter)
        }.await()
    }
}
