package com.example

import com.example.data.activity.ActivityFirestoreDataSource
import com.example.data.auth.LeaderFields
import com.example.domain.activity.Activity
import com.example.domain.activity.ActivityRepository
import com.example.domain.activity.ActivityStatus
import com.example.domain.activity.ActivityType
import com.example.domain.activity.MaintenanceReport
import com.example.domain.activity.usecases.AddActivityUseCase
import com.example.domain.activity.usecases.CancelActivityUseCase
import com.example.domain.activity.usecases.DeleteActivityUseCase
import com.example.domain.activity.usecases.GetActivityByIdUseCase
import com.example.domain.activity.usecases.MarkActivityDoneUseCase
import com.example.domain.activity.usecases.MarkActivityDoneWithReportUseCase
import com.example.domain.activity.usecases.ObserveActivitiesUseCase
import com.example.domain.activity.usecases.UpdateActivityReportUseCase
import com.example.domain.activity.usecases.UpdateActivityUseCase
import com.example.domain.auth.AuthRepository
import com.example.domain.auth.Leader
import com.example.domain.common.ScoutSorter
import com.example.domain.scout.Scout
import com.example.presentation.activity.ActivityListUiState
import com.example.presentation.activity.ActivityViewModel
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class BatchXFeaturesTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // TASK 1: ScoutSorter Arabic Collator sorting
    // -------------------------------------------------------------------------

    @Test
    fun `ScoutSorter sorts scouts alphabetically using Arabic ar-DZ collator`() {
        val scouts = listOf(
            Scout(id = "4", name = "ياسين", surname = "بن علي"),
            Scout(id = "2", name = "بدر", surname = "سالم"),
            Scout(id = "3", name = "أحمد", surname = "نور"),
            Scout(id = "1", name = "أَحْمَد", surname = "أمين")
        )

        val sorted = ScoutSorter.sortScouts(scouts)

        assertEquals(listOf("1", "3", "2", "4"), sorted.map { it.id })
        assertTrue(ScoutSorter.compareNames("أحمد", "ياسين") < 0)
        assertEquals(0, ScoutSorter.compareNames("أحمد", "أَحْمَد"))
    }

    // -------------------------------------------------------------------------
    // TASK 2: ActivityFirestoreDataSource backward compatibility & List serialization
    // -------------------------------------------------------------------------

    @Test
    fun `mapDocumentToActivity safely reads legacy String fields as single-item lists and List fields as lists`() {
        val firestore = mock(FirebaseFirestore::class.java)
        val dataSource = ActivityFirestoreDataSource(firestore)

        // Legacy Firestore document storing String values for the 4 migrated fields
        val legacyDoc = mock(DocumentSnapshot::class.java)
        `when`(legacyDoc.id).thenReturn("act_legacy")
        `when`(legacyDoc.get("title")).thenReturn("اجتماع قديم")
        `when`(legacyDoc.get("type")).thenReturn(ActivityType.TRAINING_MEETING.key)
        `when`(legacyDoc.get("status")).thenReturn(ActivityStatus.PLANNED.key)
        `when`(legacyDoc.get("startDate")).thenReturn(1_760_000_000_000L)
        `when`(legacyDoc.get("endDate")).thenReturn(1_760_000_000_000L)
        `when`(legacyDoc.get("objectives")).thenReturn("  تنمية مهارات التخييم  ")
        `when`(legacyDoc.get("tools")).thenReturn("حبال")
        `when`(legacyDoc.get("responsibleName")).thenReturn("القائد كريم")
        `when`(legacyDoc.get("notes")).thenReturn("   ") // blank legacy string -> emptyList()

        val legacyActivity = dataSource.mapDocumentToActivity(legacyDoc)
        assertNotNull(legacyActivity)
        assertEquals(listOf("تنمية مهارات التخييم"), legacyActivity!!.objectivesList)
        assertEquals(listOf("حبال"), legacyActivity.toolsList)
        assertEquals(listOf("القائد كريم"), legacyActivity.responsibleNamesList)
        assertEquals(emptyList<String>(), legacyActivity.notesList)

        // New Firestore document storing List<String> values
        val modernDoc = mock(DocumentSnapshot::class.java)
        `when`(modernDoc.id).thenReturn("act_modern")
        `when`(modernDoc.get("title")).thenReturn("خرجـة كشفية")
        `when`(modernDoc.get("type")).thenReturn(ActivityType.NATURE_TRIP.key)
        `when`(modernDoc.get("status")).thenReturn(ActivityStatus.PLANNED.key)
        `when`(modernDoc.get("startDate")).thenReturn(1_760_000_000_000L)
        `when`(modernDoc.get("endDate")).thenReturn(1_760_000_000_000L)
        `when`(modernDoc.get("objectives")).thenReturn(listOf("هدف 1", "  هدف 2  ", " "))
        `when`(modernDoc.get("tools")).thenReturn(listOf("خيمة", "بوصلة"))
        `when`(modernDoc.get("responsibleName")).thenReturn(listOf("القائد أمين", "الضيف سعيد"))
        `when`(modernDoc.get("notes")).thenReturn(emptyList<String>())

        val modernActivity = dataSource.mapDocumentToActivity(modernDoc)
        assertNotNull(modernActivity)
        assertEquals(listOf("هدف 1", "هدف 2"), modernActivity!!.objectivesList)
        assertEquals(listOf("خيمة", "بوصلة"), modernActivity.toolsList)
        assertEquals(listOf("القائد أمين", "الضيف سعيد"), modernActivity.responsibleNamesList)
        assertEquals(emptyList<String>(), modernActivity.notesList)
    }

    @Test
    fun `mapActivityToMap writes trimmed non-blank lists for objectives tools responsibleName and notes`() {
        val firestore = mock(FirebaseFirestore::class.java)
        val dataSource = ActivityFirestoreDataSource(firestore)

        val activity = Activity(
            id = "act_1",
            title = "مخيم الربيع",
            type = ActivityType.SUMMER_CAMP.key,
            objectivesList = listOf("  هدف أول ", "", "هدف ثان"),
            toolsList = listOf(" حبال ", "  "),
            responsibleNamesList = listOf(" القائد محمد ", "ولي أمر"),
            notesList = listOf("  ملاحظة 1 ", "   ")
        )

        val map = dataSource.mapActivityToMap(activity)

        assertEquals(listOf("هدف أول", "هدف ثان"), map["objectives"])
        assertEquals(listOf("حبال"), map["tools"])
        assertEquals(listOf("القائد محمد", "ولي أمر"), map["responsibleName"])
        assertEquals(listOf("ملاحظة 1"), map["notes"])
    }

    // -------------------------------------------------------------------------
    // TASK 3: AuthRepository approved leaders & ActivityViewModel multi-field state
    // -------------------------------------------------------------------------

    @Test
    fun `AuthRepository observeApprovedLeaders excludes pending and rejected leaders and sorts alphabetically`() =
        runTest(testDispatcher) {
            val allLeaders = listOf(
                Leader(uid = "u3", fullName = "يوسف", status = LeaderFields.STATUS_APPROVED),
                Leader(uid = "u1", fullName = "قائد قيد المراجعة", status = LeaderFields.STATUS_PENDING),
                Leader(uid = "u4", fullName = "مرفوض", status = "rejected"),
                Leader(uid = "", fullName = "فارغ", status = LeaderFields.STATUS_APPROVED),
                Leader(uid = "u2", fullName = "أمين", status = LeaderFields.STATUS_APPROVED)
            )
            val authRepo = fakeAuthRepository(allLeaders)

            val approved = authRepo.observeApprovedLeaders().first()
            assertEquals(listOf("أمين", "يوسف"), approved.map { it.fullName })
        }

    @Test
    fun `ActivityViewModel splits approved leaders and other names on edit merges multi-fields and filters search`() =
        runTest(testDispatcher) {
            val existingActivity = Activity(
                id = "act_edit",
                title = "نشاط التخييم",
                type = ActivityType.NATURE_TRIP.key,
                startDate = 1_760_000_000_000L,
                endDate = 1_760_000_000_000L,
                objectivesList = listOf("هدف قديم"),
                toolsList = listOf("خيمة"),
                responsibleNamesList = listOf("أمين", "الوالد كريم"),
                notesList = listOf("ملاحظة أولى")
            )
            val savedActivities = mutableListOf<Activity>()
            val activityRepo = fakeActivityRepository(
                initialActivities = listOf(existingActivity),
                onUpdate = { savedActivities.add(it) }
            )
            val leadersFlow = MutableStateFlow(
                listOf(
                    Leader(uid = "l1", fullName = "أمين", status = LeaderFields.STATUS_APPROVED),
                    Leader(uid = "l2", fullName = "يوسف", status = LeaderFields.STATUS_APPROVED),
                    Leader(uid = "l3", fullName = "معلق", status = LeaderFields.STATUS_PENDING)
                )
            )
            val authRepo = fakeAuthRepository(leadersFlow)
            val vm = createActivityViewModel(activityRepo, authRepo)

            // Collect StateFlows with active subscribers (WhileSubscribed(5000))
            val job1 = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.approvedLeaders.collect()
            }
            val job2 = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.listUiState.collect()
            }
            advanceUntilIdle()

            // Verify approvedLeaders only contains approved leaders sorted
            assertEquals(listOf("أمين", "يوسف"), vm.approvedLeaders.value.map { it.fullName })

            // Verify search matches responsibleNamesList
            vm.onSearchQueryChanged("كريم")
            advanceUntilIdle()
            val filtered = (vm.listUiState.value as ActivityListUiState.Success).filteredActivities
            assertEquals(listOf("act_edit"), filtered.map { it.id })

            // Edit existing activity -> splits approved leader vs free-text other
            vm.initForm("act_edit")
            advanceUntilIdle()

            var form = vm.formUiState.value
            assertEquals(listOf("أمين"), form.selectedLeaderNames)
            assertEquals(listOf("الوالد كريم"), form.otherResponsibleNames)
            assertEquals(listOf("أمين", "الوالد كريم"), form.responsibleNamesList)

            // Add approved leader + update/add multi-text fields
            vm.onToggleResponsibleLeader("يوسف")
            vm.onAddOtherResponsible()
            vm.onUpdateOtherResponsible(1, "  ضيف شرف  ")
            vm.onAddObjective()
            vm.onUpdateObjective(1, "  هدف جديد  ")
            vm.onAddTool()
            vm.onRemoveTool(0)
            vm.onAddNote()
            vm.onUpdateNote(1, "   ") // blank entry filtered on save

            form = vm.formUiState.value
            assertEquals(listOf("أمين", "يوسف"), form.selectedLeaderNames)
            assertEquals(listOf("الوالد كريم", "  ضيف شرف  "), form.otherResponsibleNames)
            assertEquals(listOf("أمين", "يوسف", "الوالد كريم", "ضيف شرف"), form.responsibleNamesList)

            vm.saveActivity()
            advanceUntilIdle()

            assertEquals(1, savedActivities.size)
            val saved = savedActivities.first()
            assertEquals(listOf("هدف قديم", "هدف جديد"), saved.objectivesList)
            assertEquals(emptyList<String>(), saved.toolsList)
            assertEquals(listOf("أمين", "يوسف", "الوالد كريم", "ضيف شرف"), saved.responsibleNamesList)
            assertEquals(listOf("ملاحظة أولى"), saved.notesList)

            job1.cancel()
            job2.cancel()
        }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun createActivityViewModel(
        activityRepo: ActivityRepository,
        authRepo: AuthRepository
    ): ActivityViewModel {
        return ActivityViewModel(
            repository = activityRepo,
            observeActivitiesUseCase = ObserveActivitiesUseCase(activityRepo),
            getActivityByIdUseCase = GetActivityByIdUseCase(activityRepo),
            addActivityUseCase = AddActivityUseCase(activityRepo),
            updateActivityUseCase = UpdateActivityUseCase(activityRepo),
            markActivityDoneUseCase = MarkActivityDoneUseCase(activityRepo),
            markActivityDoneWithReportUseCase = MarkActivityDoneWithReportUseCase(activityRepo),
            updateActivityReportUseCase = UpdateActivityReportUseCase(activityRepo),
            cancelActivityUseCase = CancelActivityUseCase(activityRepo),
            deleteActivityUseCase = DeleteActivityUseCase(activityRepo),
            authRepository = authRepo
        )
    }

    private fun fakeAuthRepository(leaders: List<Leader>): AuthRepository =
        fakeAuthRepository(MutableStateFlow(leaders))

    private fun fakeAuthRepository(leadersFlow: Flow<List<Leader>>): AuthRepository =
        object : AuthRepository {
            override val currentUser: FirebaseUser? = null
            override val isEmailVerified: Boolean = true
            override fun observeAuthState(): Flow<FirebaseUser?> = flowOf(null)
            override suspend fun login(email: String, password: String): Result<FirebaseUser> =
                Result.failure(UnsupportedOperationException())
            override suspend fun signInWithGoogle(idToken: String): Result<FirebaseUser> =
                Result.failure(UnsupportedOperationException())
            override suspend fun signUp(fullName: String, email: String, password: String): Result<Unit> =
                Result.success(Unit)
            override suspend fun sendEmailVerification(): Result<Unit> = Result.success(Unit)
            override suspend fun reloadUser(): Result<Boolean> = Result.success(true)
            override fun logout() = Unit
            override fun observeAllLeaders(): Flow<List<Leader>> = leadersFlow
            override fun observeCurrentLeader(): Flow<Leader?> = flowOf(null)
            override suspend fun getAllLeaders(excludeUid: String): Result<List<Leader>> =
                Result.success(emptyList())
            override suspend fun getCurrentLeader(): Leader? = null
            override suspend fun updateLeaderStatus(uid: String, status: String): Result<Unit> =
                Result.success(Unit)
            override suspend fun deleteLeader(uid: String): Result<Unit> = Result.success(Unit)
            override suspend fun toggleMainLeader(uid: String, isMainLeader: Boolean): Result<Unit> =
                Result.success(Unit)
            override suspend fun updateMainLeader(newLeaderId: String): Result<Unit> = Result.success(Unit)
            override suspend fun deleteAccount(user: FirebaseUser): Result<Unit> = Result.success(Unit)
        }

    private fun fakeActivityRepository(
        initialActivities: List<Activity>,
        onAdd: (Activity) -> Unit = {},
        onUpdate: (Activity) -> Unit = {}
    ): ActivityRepository = object : ActivityRepository {
        private val flow = MutableStateFlow(initialActivities)
        override fun observeActivities(): Flow<List<Activity>> = flow
        override fun observeUpcomingActivities(limit: Int): Flow<List<Activity>> = flow
        override suspend fun getActivityById(id: String): Activity? =
            flow.value.firstOrNull { it.id == id }
        override suspend fun addActivity(activity: Activity): Result<String> {
            onAdd(activity)
            return Result.success(activity.id.ifBlank { "new_id" })
        }
        override suspend fun updateActivity(activity: Activity): Result<Unit> {
            onUpdate(activity)
            return Result.success(Unit)
        }
        override suspend fun markAsDone(id: String): Result<Unit> = Result.success(Unit)
        override suspend fun markAsDoneWithReport(id: String, report: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateReport(id: String, report: String): Result<Unit> = Result.success(Unit)
        override suspend fun cancelActivity(id: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteActivity(id: String): Result<Unit> = Result.success(Unit)
        override suspend fun updateSubscriptionOverride(activityId: String, override: Map<String, Int>?): Result<Unit> =
            Result.success(Unit)
        override suspend fun recalculateAllAttendanceFlags(): Result<MaintenanceReport> =
            Result.success(MaintenanceReport(0, 0, 0))
    }
}
