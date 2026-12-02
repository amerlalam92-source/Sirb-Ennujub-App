package com.example

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.example.domain.auth.AuthRepository
import com.example.domain.update.UpdateRepository
import com.example.presentation.update.AppUpdater
import com.example.presentation.update.UpdateViewModel
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdaterCallbackTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        AppUpdater.clearCallbacks()
    }

    @After
    fun tearDown() {
        AppUpdater.clearCallbacks()
        Dispatchers.resetMain()
    }

    @Test
    fun `clearCallbacks releases callbacks only for matching owner token`() {
        val tokenA = Any()
        val tokenB = Any()
        val successCount = AtomicInteger(0)
        val failCount = AtomicInteger(0)

        AppUpdater.registerCallbacks(
            ownerToken = tokenA,
            onSuccess = { successCount.incrementAndGet() },
            onFailed = { failCount.incrementAndGet() }
        )
        assertTrue(AppUpdater.hasActiveCallbacks())

        // Unrelated owner token must not clear tokenA callbacks
        AppUpdater.clearCallbacks(tokenB)
        assertTrue(AppUpdater.hasActiveCallbacks())
        AppUpdater.notifySuccessCallback()
        assertEquals(1, successCount.get())

        // Matching owner token clears callbacks and prevents subsequent invocations
        AppUpdater.clearCallbacks(tokenA)
        assertFalse(AppUpdater.hasActiveCallbacks())
        AppUpdater.notifySuccessCallback()
        AppUpdater.notifyFailedCallback("err")
        assertEquals(1, successCount.get())
        assertEquals(0, failCount.get())
    }

    @Test
    fun `UpdateViewModel onCleared releases registered AppUpdater callbacks`() {
        val updateRepo = mock(UpdateRepository::class.java)
        val authRepo = mock(AuthRepository::class.java)
        `when`(authRepo.observeCurrentLeader()).thenReturn(flowOf(null))
        `when`(updateRepo.observeUpdateInfo()).thenReturn(flowOf(null))

        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            UpdateViewModel.Factory(updateRepo, authRepo)
        )[UpdateViewModel::class.java]

        val successCount = AtomicInteger(0)
        val failCount = AtomicInteger(0)
        AppUpdater.registerCallbacks(
            ownerToken = viewModel.callbackToken,
            onSuccess = { successCount.incrementAndGet() },
            onFailed = { failCount.incrementAndGet() }
        )
        assertTrue(AppUpdater.hasActiveCallbacks())

        // Clearing ViewModelStore triggers UpdateViewModel.onCleared()
        store.clear()

        assertFalse(AppUpdater.hasActiveCallbacks())
        AppUpdater.notifySuccessCallback()
        AppUpdater.notifyFailedCallback("err")
        assertEquals(0, successCount.get())
        assertEquals(0, failCount.get())
    }
}
