package com.example.support

import com.example.data.auth.LeaderFields
import com.example.data.auth.LeaderStore
import com.example.data.auth.LeaderTransaction
import com.example.domain.auth.Leader

/**
 * Pure JVM in-memory [LeaderStore] with optimistic concurrency version checking,
 * rollback on exception, retry up to [maxRetries] on commit conflict, and a [beforeCommitHook]
 * for simulating race conditions deterministically without Robolectric or Firebase emulators.
 */
class InMemoryLeaderStore(
    private val maxRetries: Int = 5
) : LeaderStore {

    private data class VersionedLeader(
        val leader: Leader,
        val version: Int
    )

    private val docs = mutableMapOf<String, VersionedLeader>()
    val commitLog = mutableListOf<Map<String, Map<String, Any>>>()
    val extraFields = mutableMapOf<String, MutableMap<String, Any>>()

    var beforeCommitHook: ((InMemoryLeaderStore) -> Unit)? = null

    fun seedLeader(leader: Leader) {
        val prevVersion = docs[leader.uid]?.version ?: 0
        docs[leader.uid] = VersionedLeader(leader, prevVersion + 1)
    }

    fun getSnapshot(uid: String): Leader? = docs[uid]?.leader

    fun getAllSnapshots(): List<Leader> = docs.values.map { it.leader }

    fun getExtraField(uid: String, key: String): Any? = extraFields[uid]?.get(key)

    override suspend fun getLeader(uid: String, fromServer: Boolean): Leader? {
        return docs[uid]?.leader
    }

    override suspend fun getMainLeaders(fromServer: Boolean): List<Leader> {
        return docs.values.map { it.leader }.filter { it.isMainLeader }
    }

    override suspend fun <T> runTransaction(block: (LeaderTransaction) -> T): T {
        var attempt = 0
        while (true) {
            attempt++
            val readVersions = mutableMapOf<String, Int>()
            val pendingUpdates = linkedMapOf<String, MutableMap<String, Any>>()

            val tx = object : LeaderTransaction {
                override fun readLeader(uid: String): Leader? {
                    if (!readVersions.containsKey(uid)) {
                        readVersions[uid] = docs[uid]?.version ?: -1
                    }
                    return docs[uid]?.leader
                }

                override fun updateLeader(uid: String, fields: Map<String, Any>) {
                    val existing = pendingUpdates.getOrPut(uid) { linkedMapOf() }
                    existing.putAll(fields)
                }
            }

            val result = block(tx)

            if (pendingUpdates.isEmpty()) {
                return result
            }

            beforeCommitHook?.invoke(this)

            val conflict = readVersions.any { (uid, readVer) ->
                (docs[uid]?.version ?: -1) != readVer
            }
            if (conflict) {
                if (attempt >= maxRetries) {
                    throw IllegalStateException("Transaction conflict after $maxRetries retries")
                }
                continue
            }

            for ((uid, fields) in pendingUpdates) {
                val current = docs[uid]
                    ?: throw IllegalStateException("Document $uid does not exist for update")
                val updatedLeader = applyFields(current.leader, fields)
                docs[uid] = VersionedLeader(updatedLeader, current.version + 1)
                val extras = extraFields.getOrPut(uid) { mutableMapOf() }
                extras.putAll(fields)
            }
            commitLog.add(pendingUpdates.mapValues { it.value.toMap() })
            return result
        }
    }

    private fun applyFields(leader: Leader, fields: Map<String, Any>): Leader {
        var updated = leader
        for ((key, value) in fields) {
            updated = when (key) {
                LeaderFields.FULL_NAME -> updated.copy(fullName = value as String)
                LeaderFields.EMAIL -> updated.copy(email = value as String)
                LeaderFields.ROLE -> updated.copy(role = value as String)
                LeaderFields.IS_MAIN_LEADER -> updated.copy(isMainLeader = value as Boolean)
                LeaderFields.STATUS -> updated.copy(status = value as String)
                LeaderFields.UNIT_ID -> updated.copy(unitId = value as String)
                LeaderFields.SUCCESSOR_UID -> updated.copy(successorUid = value as String)
                LeaderFields.LAST_SEEN_MILLIS -> updated.copy(lastSeenMillis = (value as Number).toLong())
                else -> updated
            }
        }
        return updated
    }
}
