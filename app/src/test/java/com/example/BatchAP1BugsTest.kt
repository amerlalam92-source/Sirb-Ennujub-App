package com.example

import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.data.scout.ScoutRepositoryImpl
import com.example.domain.auth.AuthRepository
import com.example.domain.scout.Scout
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.anyMap
import org.mockito.Mockito.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class BatchAP1BugsTest {

    private fun baseScout(
        id: String = "scout_1",
        academicStage: String = "",
        academicLevelCode: String = ""
    ) = Scout(
        id = id,
        name = "أحمد",
        surname = "بن علي",
        birthDate = 1_400_000_000_000L,
        guardianName = "محمد بن علي",
        guardianPhone = "0555123456",
        guardianRelation = Scout.RELATION_FATHER,
        address = "الجزائر",
        school = "مدرسة النور",
        academicStage = academicStage,
        academicLevelCode = academicLevelCode,
        joinYear = 2024,
        status = Scout.STATUS_ACTIVE,
        notes = "",
        unitId = "u1"
    )

    private fun createRepo(
        dataSource: ScoutFirestoreDataSource,
        activityLogDataSource: ActivityLogDataSource = mock(ActivityLogDataSource::class.java)
    ): ScoutRepositoryImpl {
        val authRepo = mock(AuthRepository::class.java)
        val user = mock(FirebaseUser::class.java)
        `when`(user.uid).thenReturn("leader_1")
        `when`(user.displayName).thenReturn("قائد")
        `when`(authRepo.currentUser).thenReturn(user)
        return ScoutRepositoryImpl(
            dataSource = dataSource,
            activityLogDataSource = activityLogDataSource,
            authRepository = authRepo,
            firestore = null
        )
    }

    private fun anyScout(): Scout {
        org.mockito.Mockito.any(Scout::class.java)
        return baseScout()
    }

    private fun anyId(): String {
        anyString()
        return ""
    }

    @Suppress("UNCHECKED_CAST")
    private fun anyFieldsMap(): Map<String, Any?> {
        anyMap<String, Any?>()
        return emptyMap()
    }

    @Suppress("UNCHECKED_CAST")
    private fun fieldsCaptor(): ArgumentCaptor<Map<String, Any?>> =
        ArgumentCaptor.forClass(Map::class.java as Class<Map<String, Any?>>)

    @Test
    fun `updateScout persists when only academicStage and academicLevelCode change`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = baseScout(academicStage = "", academicLevelCode = "")
        val updated = existing.copy(academicStage = "MIDDLE", academicLevelCode = "M1")

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(updated)

        assertTrue(result.isSuccess)
        val captor = fieldsCaptor()
        verify(dataSource, times(1)).updateScoutFields(
            anyId(),
            captor.capture() ?: emptyMap(),
            anyScout()
        )
        assertEquals("MIDDLE", captor.value["academicStage"])
        assertEquals("M1", captor.value["academicLevelCode"])
    }

    @Test
    fun `updateScout persists when only academicStage changes`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = baseScout(academicStage = "PRIMARY", academicLevelCode = "P4")
        val updated = existing.copy(academicStage = "MIDDLE")

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(updated)

        assertTrue(result.isSuccess)
        val captor = fieldsCaptor()
        verify(dataSource, times(1)).updateScoutFields(
            anyId(),
            captor.capture() ?: emptyMap(),
            anyScout()
        )
        assertEquals("MIDDLE", captor.value["academicStage"])
    }

    @Test
    fun `updateScout persists when only academicLevelCode changes`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = baseScout(academicStage = "PRIMARY", academicLevelCode = "P3")
        val updated = existing.copy(academicLevelCode = "P4")

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(updated)

        assertTrue(result.isSuccess)
        val captor = fieldsCaptor()
        verify(dataSource, times(1)).updateScoutFields(
            anyId(),
            captor.capture() ?: emptyMap(),
            anyScout()
        )
        assertEquals("P4", captor.value["academicLevelCode"])
    }

    @Test
    fun `updateScout skips firestore write when nothing changes`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = baseScout(academicStage = "PRIMARY", academicLevelCode = "P3")
        val unchanged = existing.copy()

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)

        val repo = createRepo(dataSource)
        val result = repo.updateScout(unchanged)

        assertTrue(result.isSuccess)
        verify(dataSource, never()).updateScoutFields(anyId(), anyFieldsMap(), anyScout())
    }
}
