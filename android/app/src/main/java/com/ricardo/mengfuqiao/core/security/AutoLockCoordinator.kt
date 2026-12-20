package com.ricardo.mengfuqiao.core.security

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 自动锁定与自动退出调度引擎 (100% 复刻 v1.1.5 规则):
 * - 切后台超过 8 秒回前台自动锁定 (系统文件选择器 Intent 期间豁免)
 * - v2.1.4：导入/编辑流程打开时后台宽限延长至 5 分钟——选完备份文件
 *   切出去找密码再回来，不再被 8 秒锁误杀丢状态；超时锁定后流程状态
 *   由 ViewModel 暂存、解锁后恢复（见 LaClaveViewModel.lockApp）
 * - 前台无操作锁定：新建密码抽屉展开时 60 秒，其余场景 40 秒
 * - 前台超时锁定后若 10 秒内无重新解锁操作，触发自动退出
 */
class AutoLockCoordinator(
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onLock: (isAutoLocked: Boolean) -> Unit,
    private val onAutoExit: () -> Unit
) {
    companion object {
        const val BACKGROUND_LOCK_TIMEOUT_MS = 8_000L
        /** 导入/编辑流程进行中的后台宽限（切出去找备份密码等） */
        const val FLOW_BACKGROUND_LOCK_TIMEOUT_MS = 5 * 60_000L
        const val INACTIVITY_DEFAULT_MS = 40_000L
        const val INACTIVITY_NEW_ENTRY_MS = 60_000L
        const val POST_LOCK_AUTO_EXIT_MS = 10_000L
        private const val ACTIVITY_DEBOUNCE_MS = 500L
    }

    private var inactivityJob: Job? = null
    private var autoExitJob: Job? = null
    private var backgroundLockJob: Job? = null
    private var backgroundTimestampMs: Long = 0L
    private var lastUserActivityMs: Long = 0L

    @Volatile
    var isSystemIntentActive: Boolean = false

    /**
     * 当前是否处于导入/编辑流程（ViewModel 注入，读 uiState）：
     * 为 true 时后台锁定宽限用 [FLOW_BACKGROUND_LOCK_TIMEOUT_MS]，
     * 否则用 [BACKGROUND_LOCK_TIMEOUT_MS]。
     */
    @Volatile
    var isFlowActiveProvider: () -> Boolean = { false }

    private fun backgroundTimeoutMs(): Long =
        if (isFlowActiveProvider()) FLOW_BACKGROUND_LOCK_TIMEOUT_MS
        else BACKGROUND_LOCK_TIMEOUT_MS

    /**
     * 阶段9 前台无操作自动锁定秒数（用户设置，默认 40 秒）；
     * 新建条目抽屉展开时取 max(60 秒, 本值)，避免编辑中途被锁。
     * 切后台锁定固定 8 秒不变。
     */
    @Volatile
    var inactivityTimeoutSeconds: Int = 40
        set(value) {
            field = value.coerceIn(15, 1800)
        }

    fun onUnlocked(isNewEntryDrawerOpen: Boolean) {
        autoExitJob?.cancel()
        autoExitJob = null
        lastUserActivityMs = clock()
        scheduleInactivityLock(isNewEntryDrawerOpen)
    }

    fun onUserActivity(isAuthenticated: Boolean, isNewEntryDrawerOpen: Boolean) {
        // 自动锁屏后 10s 自动退出倒计时期间，用户一旦触屏唤醒即刻取消退出
        autoExitJob?.cancel()
        autoExitJob = null
        if (!isAuthenticated) return
        val now = clock()
        if (now - lastUserActivityMs < ACTIVITY_DEBOUNCE_MS && inactivityJob?.isActive == true) {
            return
        }
        lastUserActivityMs = now
        scheduleInactivityLock(isNewEntryDrawerOpen)
    }

    fun onSceneChanged(isAuthenticated: Boolean, isNewEntryDrawerOpen: Boolean) {
        if (!isAuthenticated) return
        autoExitJob?.cancel()
        autoExitJob = null
        scheduleInactivityLock(isNewEntryDrawerOpen)
    }

    fun onAppBackground() {
        backgroundTimestampMs = clock()
        inactivityJob?.cancel()
        autoExitJob?.cancel()
        backgroundLockJob?.cancel()
        backgroundLockJob = if (!isSystemIntentActive) {
            scope.launch {
                delay(backgroundTimeoutMs())
                if (!isSystemIntentActive && backgroundTimestampMs > 0L) {
                    backgroundTimestampMs = 0L
                    onLockedCleanup()
                    onLock(false)
                }
            }
        } else {
            null
        }
    }

    /**
     * 回前台：后台超过 8 秒（且非系统 Intent 豁免）立即锁定；
     * 未超时则必须重排前台无操作计时——onAppBackground 已取消旧计时，
     * 若不重排，短暂切后台回来后将永远不再自动锁定（阶段3 复核补齐）。
     */
    fun onAppForeground(
        isAuthenticated: Boolean = false,
        isNewEntryDrawerOpen: Boolean = false
    ) {
        backgroundLockJob?.cancel()
        backgroundLockJob = null
        val elapsed = if (backgroundTimestampMs > 0L) clock() - backgroundTimestampMs else 0L
        val shouldLock = backgroundTimestampMs > 0L &&
            elapsed > backgroundTimeoutMs() &&
            !isSystemIntentActive

        backgroundTimestampMs = 0L
        isSystemIntentActive = false

        if (shouldLock) {
            onLockedCleanup()
            onLock(false)
        } else if (isAuthenticated) {
            lastUserActivityMs = clock()
            scheduleInactivityLock(isNewEntryDrawerOpen)
        }
    }

    fun onLockedCleanup() {
        inactivityJob?.cancel()
        inactivityJob = null
        autoExitJob?.cancel()
        autoExitJob = null
        backgroundLockJob?.cancel()
        backgroundLockJob = null
    }

    private fun scheduleInactivityLock(isNewEntryDrawerOpen: Boolean) {
        inactivityJob?.cancel()
        val timeoutMs = if (isNewEntryDrawerOpen) {
            maxOf(INACTIVITY_NEW_ENTRY_MS, inactivityTimeoutSeconds * 1000L)
        } else {
            inactivityTimeoutSeconds * 1000L
        }
        inactivityJob = scope.launch {
            delay(timeoutMs)
            onLock(true)
            autoExitJob?.cancel()
            autoExitJob = scope.launch {
                delay(POST_LOCK_AUTO_EXIT_MS)
                onAutoExit()
            }
        }
    }
}

