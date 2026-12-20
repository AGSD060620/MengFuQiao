package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.crypto.PasswordHistoryDto
import com.ricardo.mengfuqiao.core.security.SecurityAudit
import com.ricardo.mengfuqiao.core.security.SecurityAuditContext
import com.ricardo.mengfuqiao.core.security.SecurityCheckStatus
import com.ricardo.mengfuqiao.core.security.SecurityEventSanitizer
import com.ricardo.mengfuqiao.core.security.SecurityIssueKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 安全中心单测：弱/重复/旧/空密码真实检测、评分扣分、状态检测项
 * （设备认证绑定/锁定/截屏/剪贴板/备份新鲜度）、
 * 安全事件 detail 过滤（不记秘密）。
 */
class Stage9SecurityCenterTest {

    private val now = 1_800_000_000_000L
    private val dayMs = 24L * 60 * 60 * 1000

    private fun login(
        id: Long,
        title: String,
        password: String?,
        account: String = "user$id@example.com",
        createdAt: Long = now - 10 * dayMs,
        history: List<PasswordHistoryDto> = emptyList()
    ) = PassNoteDto(
        id = id, title = title, category = "社交", account = account,
        password = password, createdAt = createdAt,
        updatedAt = createdAt, passwordHistory = history
    )

    private fun goodContext() = SecurityAuditContext(
        deviceAuthBound = true,
        deviceAuthAvailable = true,
        autoLockSeconds = 40,
        backgroundLockSeconds = 8,
        allowScreenshot = false,
        allowPasswordCopy = false,
        clipboardClearSeconds = 60,
        lastBackupAt = now - 5 * dayMs,
        nowMs = now
    )

    @Test
    fun audit_detectsWeakReusedOldAndEmpty() {
        val notes = listOf(
            login(1L, "弱密码站", "123456"),
            login(2L, "重复A", "Shared!Pass#2026"),
            login(3L, "重复B", "Shared!Pass#2026"),
            login(4L, "重复C", "Shared!Pass#2026"),
            login(
                5L, "老密码站", "OldButStr0ng!Pass#1",
                createdAt = now - 800 * dayMs
            ),
            login(6L, "空密码站", ""),
            login(7L, "健康站", "Unique!Str0ng#Pass7"),
            // 资产/TOTP 不参与密码检测
            PassNoteDto(
                id = 8L, title = "银行卡", category = "保险库", account = "",
                itemType = "bank_card", payloadJson = "{}"
            )
        )
        val report = SecurityAudit.audit(notes, goodContext())
        assertEquals(7, report.loginCount)
        assertEquals(1, report.assetCount)
        assertEquals(1, report.weakCount)
        assertEquals(3, report.reusedEntryCount)
        assertEquals(1, report.reusedGroupCount)
        assertEquals(1, report.oldCount)
        assertEquals(1, report.emptyCount)

        val kinds = report.issues.map { it.kind }.toSet()
        assertTrue(SecurityIssueKind.WEAK_PASSWORD in kinds)
        assertTrue(SecurityIssueKind.REUSED_PASSWORD in kinds)
        assertTrue(SecurityIssueKind.OLD_PASSWORD in kinds)
        assertTrue(SecurityIssueKind.EMPTY_PASSWORD in kinds)
        // 问题指向对应记录且不包含密码本身
        assertTrue(report.issues.all { !it.message.contains("Shared!Pass") })
        assertEquals(
            setOf(2L, 3L, 4L),
            report.issues.filter { it.kind == SecurityIssueKind.REUSED_PASSWORD }
                .map { it.entryId }.toSet()
        )
        // 扣分：弱5 + 重复15 + 旧2 + 空10 = 32 → 68
        assertEquals(68, report.score)
    }

    @Test
    fun audit_healthyVaultScores100() {
        val notes = listOf(
            login(1L, "微信", "Unique!Str0ng#Pass1"),
            login(2L, "GitHub", "Unique!Str0ng#Pass2")
        )
        val report = SecurityAudit.audit(notes, goodContext())
        assertEquals(100, report.score)
        assertEquals("优秀", report.gradeLabel)
        assertTrue(report.issues.isEmpty())
        assertTrue(
            report.checks.all { it.status == SecurityCheckStatus.GOOD }
        )
    }

    @Test
    fun audit_passwordAgeUsesLastHistoryChange() {
        // 创建于 800 天前，但 10 天前刚换过密码（历史留存时刻）→ 不算旧
        val note = login(
            1L, "换过密码", "Fresh!Str0ng#Pass1",
            createdAt = now - 800 * dayMs,
            history = listOf(
                PasswordHistoryDto(
                    id = 1L, password = "Previous!Pass#1",
                    changedAt = now - 10 * dayMs
                )
            )
        )
        assertEquals(now - 10 * dayMs, SecurityAudit.passwordSetAt(note))
        val report = SecurityAudit.audit(listOf(note), goodContext())
        assertEquals(0, report.oldCount)
    }

    @Test
    fun audit_weakWhenPasswordEqualsAccountOrTitle() {
        val notes = listOf(
            login(1L, "某站", "user1@example.com"),
            login(2L, "MyBankTitle", "mybanktitle")
        )
        val report = SecurityAudit.audit(notes, goodContext())
        assertEquals(2, report.weakCount)
    }

    @Test
    fun audit_statusIssuesAndChecksReflectRealSettings() {
        val ctx = goodContext().copy(
            deviceAuthBound = false,
            autoLockSeconds = 300,
            allowScreenshot = true,
            allowPasswordCopy = true,
            clipboardClearSeconds = 300,
            lastBackupAt = 0L,
        )
        val notes = listOf(login(1L, "微信", "Unique!Str0ng#Pass1"))
        val report = SecurityAudit.audit(notes, ctx)
        val kinds = report.issues.map { it.kind }.toSet()
        assertTrue(SecurityIssueKind.DEVICE_AUTH_NOT_BOUND in kinds)
        assertTrue(SecurityIssueKind.BACKUP_NEVER in kinds)
        assertTrue(SecurityIssueKind.SCREENSHOT_ALLOWED in kinds)
        assertTrue(SecurityIssueKind.PASSWORD_COPY_ALLOWED in kinds)
        assertTrue(SecurityIssueKind.CLIPBOARD_CLEAR_SLOW in kinds)
        assertTrue(SecurityIssueKind.AUTO_LOCK_SLOW in kinds)
        // 扣分：未绑定设备认证30 + 备份10 + 截屏5 + 复制3 + 剪贴板3 + 锁定5 = 56 → 44
        assertEquals(44, report.score)
        // 状态检测项只剩真实设置项（自动填充检测已随功能删除）
        assertEquals(
            setOf("device_auth", "autolock", "screenshot", "clipboard", "backup"),
            report.checks.map { it.id }.toSet()
        )
    }

    @Test
    fun audit_backupFreshnessThresholds() {
        val notes = listOf(login(1L, "微信", "Unique!Str0ng#Pass1"))
        val stale = SecurityAudit.audit(
            notes, goodContext().copy(lastBackupAt = now - 120 * dayMs)
        )
        assertTrue(
            stale.issues.any { it.kind == SecurityIssueKind.BACKUP_STALE }
        )
        assertEquals(92, stale.score)
        val fresh = SecurityAudit.audit(
            notes, goodContext().copy(lastBackupAt = now - 2 * dayMs)
        )
        assertEquals(100, fresh.score)
        assertTrue(
            fresh.checks.first { it.id == "backup" }.detail.contains("2 天前")
        )
    }

    @Test
    fun audit_deviceAuthBindingCheckReflectsRealState() {
        val notes = listOf(login(1L, "微信", "Unique!Str0ng#Pass1"))
        val bound = SecurityAudit.audit(notes, goodContext())
        val boundCheck = bound.checks.first { it.id == "device_auth" }
        assertEquals(SecurityCheckStatus.GOOD, boundCheck.status)
        assertTrue(boundCheck.detail.contains("已绑定"))
        assertEquals(100, bound.score)
        assertTrue(bound.checks.none { it.id == "master" })

        val unbound = SecurityAudit.audit(
            notes, goodContext().copy(deviceAuthBound = false)
        )
        val unboundCheck = unbound.checks.first { it.id == "device_auth" }
        assertEquals(SecurityCheckStatus.BAD, unboundCheck.status)
        assertTrue(unboundCheck.detail.contains("重新绑定"))
        // 未绑定扣 30 分，其余健康 → 70
        assertEquals(70, unbound.score)
        assertTrue(
            unbound.issues.any {
                it.kind == SecurityIssueKind.DEVICE_AUTH_NOT_BOUND
            }
        )
    }

    @Test
    fun eventDetailSanitizer_stripsSecretsAndCapsLength() {
        val cleaned = SecurityEventSanitizer.sanitizeDetail(
            "mode=merge,imported=3 密码是Str0ng!Pass#2026 银行卡6222021234567890"
        )
        assertFalse(cleaned.contains("密码"))
        assertFalse(cleaned.contains("!"))
        assertFalse(cleaned.contains("#"))
        assertTrue(cleaned.startsWith("mode=merge,imported=3"))
        assertEquals("", SecurityEventSanitizer.sanitizeDetail(null))
        assertEquals("", SecurityEventSanitizer.sanitizeDetail("   "))
        assertTrue(
            SecurityEventSanitizer.sanitizeDetail("a".repeat(500)).length <= 120
        )
    }
}
