package com.example

import com.example.data.log.ActivityLogDataSource
import com.example.data.scout.ScoutFirestoreDataSource
import com.example.data.scout.ScoutRepositoryImpl
import com.example.domain.auth.AuthRepository
import com.example.domain.scout.Scout
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

class BatchAP3BugsTest {

    private fun oldScout(
        id: String = "scout_1",
        notes: String = "ملاحظة قديمة",
        address: String = "الجزائر",
        academicStage: String = "PRIMARY",
        academicLevelCode: String = "P4",
        creditBalance: Int = 100,
        createdAt: Long = 111L,
        createdBy: String = "uid-1"
    ) = Scout(
        id = id,
        name = "أحمد",
        surname = "بن علي",
        birthDate = 1_400_000_000_000L,
        guardianName = "محمد بن علي",
        guardianPhone = "0555123456",
        guardianRelation = Scout.RELATION_FATHER,
        address = address,
        school = "مدرسة النور",
        academicStage = academicStage,
        academicLevelCode = academicLevelCode,
        joinYear = 2024,
        status = Scout.STATUS_ACTIVE,
        notes = notes,
        creditBalance = creditBalance,
        createdAt = createdAt,
        createdBy = createdBy,
        unitId = "u1"
    )

    private fun createRepo(
        dataSource: ScoutFirestoreDataSource,
        activityLogDataSource: ActivityLogDataSource = mock(ActivityLogDataSource::class.java)
    ): ScoutRepositoryImpl {
        val authRepo = mock(AuthRepository::class.java)
        val user = mock(FirebaseUser::class.java)
        `when`(user.uid).thenReturn("leader_editor")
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
        return oldScout()
    }

    private fun anyId(): String {
        anyString()
        return ""
    }

    private fun anyFieldsMap(): Map<String, Any?> {
        anyMap<String, Any?>()
        return emptyMap()
    }

    @Suppress("UNCHECKED_CAST")
    private fun fieldsCaptor(): ArgumentCaptor<Map<String, Any?>> =
        ArgumentCaptor.forClass(Map::class.java as Class<Map<String, Any?>>)

    private fun assertProtectedFieldsExcluded(fields: Map<String, Any?>) {
        assertFalse(fields.containsKey("creditBalance"))
        assertFalse(fields.containsKey("createdAt"))
        assertFalse(fields.containsKey("createdBy"))
        assertFalse(fields.containsKey("id"))
    }

    @Test
    fun `updateScout omits protected fields when only notes change`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = oldScout()
        val formUpdate = existing.copy(
            notes = "ملاحظة جديدة",
            creditBalance = 0,
            createdAt = System.currentTimeMillis(),
            createdBy = ""
        )

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(formUpdate)

        assertTrue(result.isSuccess)
        val mapCaptor = fieldsCaptor()
        val scoutCaptor = ArgumentCaptor.forClass(Scout::class.java)
        verify(dataSource, times(1)).updateScoutFields(
            anyId(),
            mapCaptor.capture() ?: emptyMap(),
            scoutCaptor.capture() ?: oldScout()
        )
        assertProtectedFieldsExcluded(mapCaptor.value)
        assertEquals("ملاحظة جديدة", mapCaptor.value["notes"])
        assertEquals(100, scoutCaptor.value.creditBalance)
        assertEquals(111L, scoutCaptor.value.createdAt)
        assertEquals("uid-1", scoutCaptor.value.createdBy)
    }

    @Test
    fun `updateScout omits protected fields when only academicStage changes`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = oldScout(academicStage = "PRIMARY", academicLevelCode = "P4")
        val formUpdate = existing.copy(
            academicStage = "MIDDLE",
            creditBalance = 0,
            createdAt = 999_999L,
            createdBy = ""
        )

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(formUpdate)

        assertTrue(result.isSuccess)
        val mapCaptor = fieldsCaptor()
        val scoutCaptor = ArgumentCaptor.forClass(Scout::class.java)
        verify(dataSource, times(1)).updateScoutFields(
            anyId(),
            mapCaptor.capture() ?: emptyMap(),
            scoutCaptor.capture() ?: oldScout()
        )
        assertProtectedFieldsExcluded(mapCaptor.value)
        assertEquals("MIDDLE", mapCaptor.value["academicStage"])
        assertEquals(100, scoutCaptor.value.creditBalance)
        assertEquals(111L, scoutCaptor.value.createdAt)
        assertEquals("uid-1", scoutCaptor.value.createdBy)
    }

    @Test
    fun `updateScout omits protected fields when only academicLevelCode changes`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = oldScout(academicStage = "PRIMARY", academicLevelCode = "P3")
        val formUpdate = existing.copy(
            academicLevelCode = "P4",
            creditBalance = 0,
            createdAt = 999_999L,
            createdBy = ""
        )

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(formUpdate)

        assertTrue(result.isSuccess)
        val mapCaptor = fieldsCaptor()
        val scoutCaptor = ArgumentCaptor.forClass(Scout::class.java)
        verify(dataSource, times(1)).updateScoutFields(
            anyId(),
            mapCaptor.capture() ?: emptyMap(),
            scoutCaptor.capture() ?: oldScout()
        )
        assertProtectedFieldsExcluded(mapCaptor.value)
        assertEquals("P4", mapCaptor.value["academicLevelCode"])
        assertEquals(100, scoutCaptor.value.creditBalance)
        assertEquals(111L, scoutCaptor.value.createdAt)
        assertEquals("uid-1", scoutCaptor.value.createdBy)
    }

    @Test
    fun `updateScout omits protected fields when address changes`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = oldScout(address = "الجزائر")
        val formUpdate = existing.copy(
            address = "وهران",
            creditBalance = 0,
            createdAt = 999_999L,
            createdBy = ""
        )

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(formUpdate)

        assertTrue(result.isSuccess)
        val mapCaptor = fieldsCaptor()
        val scoutCaptor = ArgumentCaptor.forClass(Scout::class.java)
        verify(dataSource, times(1)).updateScoutFields(
            anyId(),
            mapCaptor.capture() ?: emptyMap(),
            scoutCaptor.capture() ?: oldScout()
        )
        assertProtectedFieldsExcluded(mapCaptor.value)
        assertEquals("وهران", mapCaptor.value["address"])
        assertEquals(100, scoutCaptor.value.creditBalance)
        assertEquals(111L, scoutCaptor.value.createdAt)
        assertEquals("uid-1", scoutCaptor.value.createdBy)
    }

    @Test
    fun `updateScout still invokes dataSource updateScoutFields when at least one field changed`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = oldScout(academicStage = "PRIMARY", academicLevelCode = "P4")
        val formUpdate = existing.copy(academicLevelCode = "P5")

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(formUpdate)

        assertTrue(result.isSuccess)
        verify(dataSource, times(1)).updateScoutFields(anyId(), anyFieldsMap(), anyScout())
    }

    @Test
    fun `updateScout does NOT invoke dataSource updateScoutFields when nothing changed`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = oldScout()
        val unchanged = existing.copy()

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)

        val repo = createRepo(dataSource)
        val result = repo.updateScout(unchanged)

        assertTrue(result.isSuccess)
        verify(dataSource, never()).updateScoutFields(anyId(), anyFieldsMap(), anyScout())
    }

    @Test
    fun `updateScout omits untouched form fields and unitId when only notes change`() = runTest {
        val dataSource = mock(ScoutFirestoreDataSource::class.java)
        val existing = oldScout()
        val formUpdate = existing.copy(notes = "ملاحظة محدثة")

        `when`(dataSource.getScoutById("scout_1")).thenReturn(existing)
        `when`(dataSource.updateScoutFields(anyId(), anyFieldsMap(), anyScout())).thenReturn(Result.success(Unit))

        val repo = createRepo(dataSource)
        val result = repo.updateScout(formUpdate)

        assertTrue(result.isSuccess)
        val mapCaptor = fieldsCaptor()
        verify(dataSource, times(1)).updateScoutFields(
            anyId(),
            mapCaptor.capture() ?: emptyMap(),
            anyScout()
        )
        val keys = mapCaptor.value.keys
        assertEquals(setOf("notes", "updatedAt", "updatedBy"), keys)
        assertFalse(keys.contains("name"))
        assertFalse(keys.contains("surname"))
        assertFalse(keys.contains("fullName"))
        assertFalse(keys.contains("guardianName"))
        assertFalse(keys.contains("address"))
        assertFalse(keys.contains("unitId"))
        assertProtectedFieldsExcluded(mapCaptor.value)
    }
}
