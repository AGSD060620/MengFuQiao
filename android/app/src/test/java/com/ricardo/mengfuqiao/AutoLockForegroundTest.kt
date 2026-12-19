package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.security.AutoLockCoordinator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 阶段3 锁定复核补齐的回归测试：短暂切后台（<=8s）回前台后，
 * 前台无操作计时必须重排，否则回来后永远不再自动锁定。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutoLockForegroundTest {

    @Test
    fun shortBackgroundTrip_reschedulesInactivityLock() = runTest {
        var now = 100_000L
        var lockCount = 0
        val coordinator = AutoLockCoordinator(
            scope = this,
            clock = { now },
            onLock = { lockCount++ },
            onAutoExit = {}
        )

        coordinator.onUnlocked(isNewEntryDrawerOpen = false)
        advanceTimeBy(10_000L)
        runCurrent()

        // 切后台 5 秒回前台：不锁定，但无操作计时从回前台起重排 40s
        coordinator.onAppBackground()
        now += 5_000L
        coordinator.onAppForeground(isAuthenticated = true, isNewEntryDrawerOpen = false)
        assertEquals(0, lockCount)

        advanceTimeBy(39_999L)
        runCurrent()
        assertEquals(0, lockCount)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, lockCount)
    }

    @Test
    fun longBackgroundTrip_locksOnForegroundAndDoesNotReschedule() = runTest {
        var now = 200_000L
        var lockCount = 0
        val coordinator = AutoLockCoordinator(
            scope = this,
            clock = { now },
            onLock = { lockCount++ },
            onAutoExit = {}
        )

        coordinator.onUnlocked(isNewEntryDrawerOpen = false)
        coordinator.onAppBackground()
        now += 8_001L
        coordinator.onAppForeground(isAuthenticated = true, isNewEntryDrawerOpen = false)
        assertEquals(1, lockCount)

        // 已锁定后不应再有无操作计时触发第二次锁定
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, lockCount)
    }

    @Test
    fun foregroundWhileLocked_doesNotScheduleInactivityLock() = runTest {
        var now = 300_000L
        var lockCount = 0
        val coordinator = AutoLockCoordinator(
            scope = this,
            clock = { now },
            onLock = { lockCount++ },
            onAutoExit = {}
        )

        coordinator.onAppBackground()
        now += 3_000L
        coordinator.onAppForeground(isAuthenticated = false, isNewEntryDrawerOpen = false)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(0, lockCount)
    }
}
