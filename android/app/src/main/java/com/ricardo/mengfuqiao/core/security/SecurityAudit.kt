package com.ricardo.mengfuqiao.core.security

import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.ui.state.PasswordGenerator

/** 安全问题类别（阶段9：弱/重复/旧密码为任务书必检项，其余为真实状态项） */
enum class SecurityIssueKind(val label: String) {
    WEAK_PASSWORD("弱密码"),
    REUSED_PASSWORD("重复密码"),
    OLD_PASSWORD("长期未更新"),
    EMPTY_PASSWORD("未设置密码"),
    MASTER_NOT_SET("未设置主密码"),
    MASTER_WEAK("主密码较弱"),
    MASTER_OLD("主密码长期未更换"),
    BIOMETRIC_NOT_ENABLED("未启用指纹"),
    BACKUP_NEVER("从未备份"),
    BACKUP_STALE("备份已过期"),
    SCREENSHOT_ALLOWED("允许截屏"),
    PASSWORD_COPY_ALLOWED("允许复制密码"),
    CLIPBOARD_CLEAR_SLOW("剪贴板清理较慢"),
    AUTO_LOCK_SLOW("自动锁定较慢")
}

enum class SecuritySeverity { HIGH, MEDIUM, LOW }

/**
 * 单条安全问题。entryId/title 仅在解锁态内存与界面中出现（指向对应记录
 * 逐项处理），绝不写入 security_events 或日志。
 */
data class SecurityIssue(
    val kind: SecurityIssueKind,
    val severity: SecuritySeverity,
    val entryId: Long?,
    val title: String?,
    val message: String
)

enum class SecurityCheckStatus { GOOD, WARN, BAD, INFO }

/** 一项真实状态检测结果（评分与展示都来自真实数据，不虚构） */
data class SecurityCheck(
    val id: String,
    val label: String,
    val status: SecurityCheckStatus,
    val detail: String
)

/** 审计上下文：全部来自真实设置/状态，由界面层采集后传入（纯逻辑可单测） */
data class SecurityAuditContext(
    val masterPasswordSet: Boolean,
    /** 设置/修改主密码时评估的强度名（WEAK/FAIR/GOOD/STRONG）；旧用户未记录为 null */
    val masterStrengthName: String?,
    val masterPasswordUpdatedAt: Long,
    val biometricEnabled: Boolean,
    val biometricAvailable: Boolean,
    val autoLockSeconds: Int,
    val backgroundLockSeconds: Int,
    val allowScreenshot: Boolean,
    val allowPasswordCopy: Boolean,
    val clipboardClearSeconds: Int,
    val lastBackupAt: Long,
    /** 系统自动填充是否已启用本应用；null = 无法判定/系统不支持 */
    val autofillEnabled: Boolean?,
    val associationCount: Int,
    val nowMs: Long = System.currentTimeMillis()
)

data class SecurityReport(
    /** 0..100，由真实规则扣分计算（见 SecurityAudit 扣分表） */
    val score: Int,
    val gradeLabel: String,
    val issues: List<SecurityIssue>,
    val checks: List<SecurityCheck>,
    val loginCount: Int,
    val assetCount: Int,
    val totpCount: Int,
    val weakCount: Int,
    val reusedEntryCount: Int,
    val reusedGroupCount: Int,
    val oldCount: Int,
    val emptyCount: Int
) {
    fun toEventDetail(): String =
        "score=$score,issues=${issues.size},weak=$weakCount," +
            "reused=$reusedEntryCount,old=$oldCount"
}

/**
 * 阶段9 安全中心真实检测（纯逻辑，解锁态内存运行，不落盘明文）：
 * - 弱密码：PasswordGenerator 熵评估为「弱」，或长度 < 8，或与账号/标题相同
 * - 重复密码：同一密码被 >= 2 条 login 记录使用（精确匹配，不展示密码本身）
 * - 长期未更新：当前密码设置时间（最近一次历史留存时刻，无历史取创建时间）
 *   距今 > 365 天
 * - 状态项：主密码设置/强度/年龄、指纹绑定、自动锁定、截屏/复制/剪贴板
 *   设置、备份新鲜度、自动填充状态与关联数
 * 评分扣分表（每类封顶，地板 0）：弱 -5/条(≤25)、重复 -5/条(≤25)、
 * 旧 -2/条(≤10)、空密码 -10/条(≤20)、未设主密码 -30、主密码弱 -15/
 * 一般 -5、主密码超 1 年未换 -5、从未备份 -10、备份超 90 天 -8/超 30 天 -4、
 * 允许截屏 -5、允许复制 -3、剪贴板清理 >120 秒 -3、自动锁定 >120 秒 -5、
 * 指纹可用未启用 -3。
 */
object SecurityAudit {

    const val OLD_PASSWORD_DAYS = 365L
    const val BACKUP_STALE_DAYS = 90L
    const val BACKUP_WARN_DAYS = 30L
    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** 当前密码的设置时刻近似：最近一次历史留存时刻，否则条目创建时间 */
    fun passwordSetAt(note: PassNoteDto): Long {
        val lastChange = note.passwordHistory.maxOfOrNull { it.changedAt } ?: 0L
        return when {
            lastChange > 0L -> lastChange
            note.createdAt > 0L -> note.createdAt
            else -> note.updatedAt ?: 0L
        }
    }

    fun isWeakPassword(note: PassNoteDto): Boolean {
        val password = note.password.orEmpty()
        if (password.isEmpty()) return false
        if (password.length < 8) return true
        if (password.equals(note.account, ignoreCase = true) &&
            note.account.isNotBlank()
        ) return true
        if (password.equals(note.title, ignoreCase = true) &&
            note.title.isNotBlank()
        ) return true
        return PasswordGenerator.evaluate(password).strength ==
            PasswordGenerator.Strength.WEAK
    }

    fun audit(notes: List<PassNoteDto>, ctx: SecurityAuditContext): SecurityReport {
        val logins = notes.filter { it.itemType == "login" }
        val totpCount = notes.count { it.itemType == "totp" }
        val assetCount = notes.size - logins.size - totpCount
        val issues = mutableListOf<SecurityIssue>()

        // ---- 弱 / 空密码 ----
        var weakCount = 0
        var emptyCount = 0
        for (note in logins) {
            val password = note.password.orEmpty()
            when {
                password.isEmpty() -> {
                    emptyCount++
                    issues += SecurityIssue(
                        SecurityIssueKind.EMPTY_PASSWORD, SecuritySeverity.MEDIUM,
                        note.id, note.title, "「${note.title}」未保存密码"
                    )
                }
                isWeakPassword(note) -> {
                    weakCount++
                    issues += SecurityIssue(
                        SecurityIssueKind.WEAK_PASSWORD, SecuritySeverity.HIGH,
                        note.id, note.title,
                        "「${note.title}」密码较弱，建议更换为 12 位以上混合密码"
                    )
                }
            }
        }

        // ---- 重复密码（精确匹配分组，不暴露密码本身）----
        val reusedGroups = logins
            .filter { !it.password.isNullOrEmpty() }
            .groupBy { it.password.orEmpty() }
            .values.filter { it.size >= 2 }
        var reusedEntryCount = 0
        for (group in reusedGroups) {
            reusedEntryCount += group.size
            for (note in group) {
                issues += SecurityIssue(
                    SecurityIssueKind.REUSED_PASSWORD, SecuritySeverity.HIGH,
                    note.id, note.title,
                    "「${note.title}」与另外 ${group.size - 1} 条记录使用相同密码，" +
                        "一处泄露将波及其余账号"
                )
            }
        }

        // ---- 长期未更新 ----
        var oldCount = 0
        for (note in logins) {
            if (note.password.isNullOrEmpty()) continue
            val setAt = passwordSetAt(note)
            if (setAt <= 0L) continue
            val ageDays = (ctx.nowMs - setAt) / DAY_MS
            if (ageDays > OLD_PASSWORD_DAYS) {
                oldCount++
                issues += SecurityIssue(
                    SecurityIssueKind.OLD_PASSWORD, SecuritySeverity.MEDIUM,
                    note.id, note.title,
                    "「${note.title}」密码已 ${ageDays} 天未更换，建议更新"
                )
            }
        }

        // ---- 主密码 / 指纹 ----
        var deduction = 0
        deduction += minOf(weakCount * 5, 25)
        deduction += minOf(reusedEntryCount * 5, 25)
        deduction += minOf(oldCount * 2, 10)
        deduction += minOf(emptyCount * 10, 20)

        if (!ctx.masterPasswordSet) {
            deduction += 30
            issues += SecurityIssue(
                SecurityIssueKind.MASTER_NOT_SET, SecuritySeverity.HIGH, null, null,
                "尚未设置主密码，保险库缺少根验证"
            )
        } else {
            when (ctx.masterStrengthName) {
                "WEAK" -> {
                    deduction += 15
                    issues += SecurityIssue(
                        SecurityIssueKind.MASTER_WEAK, SecuritySeverity.HIGH, null, null,
                        "主密码强度较弱，建议修改为更长的口令"
                    )
                }
                "FAIR" -> {
                    deduction += 5
                    issues += SecurityIssue(
                        SecurityIssueKind.MASTER_WEAK, SecuritySeverity.MEDIUM, null, null,
                        "主密码强度一般，建议加长或混合字符类别"
                    )
                }
            }
            if (ctx.masterPasswordUpdatedAt > 0L &&
                (ctx.nowMs - ctx.masterPasswordUpdatedAt) / DAY_MS > OLD_PASSWORD_DAYS
            ) {
                deduction += 5
                issues += SecurityIssue(
                    SecurityIssueKind.MASTER_OLD, SecuritySeverity.LOW, null, null,
                    "主密码已超过 1 年未更换"
                )
            }
        }

        if (ctx.biometricAvailable && !ctx.biometricEnabled && ctx.masterPasswordSet) {
            deduction += 3
            issues += SecurityIssue(
                SecurityIssueKind.BIOMETRIC_NOT_ENABLED, SecuritySeverity.LOW, null, null,
                "设备支持指纹但尚未启用，启用后可快速解锁（主密码仍为根验证）"
            )
        }

        // ---- 备份新鲜度 ----
        val backupAgeDays = if (ctx.lastBackupAt > 0L) {
            (ctx.nowMs - ctx.lastBackupAt) / DAY_MS
        } else {
            -1L
        }
        when {
            notes.isEmpty() -> Unit
            ctx.lastBackupAt <= 0L -> {
                deduction += 10
                issues += SecurityIssue(
                    SecurityIssueKind.BACKUP_NEVER, SecuritySeverity.MEDIUM, null, null,
                    "从未创建加密备份，设备丢失或损坏将无法恢复"
                )
            }
            backupAgeDays > BACKUP_STALE_DAYS -> {
                deduction += 8
                issues += SecurityIssue(
                    SecurityIssueKind.BACKUP_STALE, SecuritySeverity.MEDIUM, null, null,
                    "最近一次备份已是 ${backupAgeDays} 天前，建议重新导出"
                )
            }
            backupAgeDays > BACKUP_WARN_DAYS -> {
                deduction += 4
                issues += SecurityIssue(
                    SecurityIssueKind.BACKUP_STALE, SecuritySeverity.LOW, null, null,
                    "最近一次备份已是 ${backupAgeDays} 天前"
                )
            }
        }

        // ---- 设置状态 ----
        if (ctx.allowScreenshot) {
            deduction += 5
            issues += SecurityIssue(
                SecurityIssueKind.SCREENSHOT_ALLOWED, SecuritySeverity.MEDIUM, null, null,
                "已允许在密码明文状态下截屏"
            )
        }
        if (ctx.allowPasswordCopy) {
            deduction += 3
            issues += SecurityIssue(
                SecurityIssueKind.PASSWORD_COPY_ALLOWED, SecuritySeverity.LOW, null, null,
                "已允许复制密码，复制后 ${ctx.clipboardClearSeconds} 秒自动清除剪贴板"
            )
        }
        if (ctx.clipboardClearSeconds > 120) {
            deduction += 3
            issues += SecurityIssue(
                SecurityIssueKind.CLIPBOARD_CLEAR_SLOW, SecuritySeverity.LOW, null, null,
                "剪贴板清理时长 ${ctx.clipboardClearSeconds} 秒较长"
            )
        }
        if (ctx.autoLockSeconds > 120) {
            deduction += 5
            issues += SecurityIssue(
                SecurityIssueKind.AUTO_LOCK_SLOW, SecuritySeverity.MEDIUM, null, null,
                "前台无操作自动锁定 ${ctx.autoLockSeconds} 秒较长"
            )
        }

        val score = (100 - deduction).coerceIn(0, 100)
        val grade = when {
            score >= 90 -> "优秀"
            score >= 75 -> "良好"
            score >= 60 -> "一般"
            score >= 40 -> "较差"
            else -> "危险"
        }

        val checks = buildChecks(
            ctx, logins.size, weakCount, reusedEntryCount, reusedGroups.size,
            oldCount, emptyCount, backupAgeDays
        )

        val sortedIssues = issues.sortedWith(
            compareBy<SecurityIssue> { it.severity.ordinal }
                .thenBy { it.kind.ordinal }
                .thenBy { it.title ?: "" }
        )

        return SecurityReport(
            score = score,
            gradeLabel = grade,
            issues = sortedIssues,
            checks = checks,
            loginCount = logins.size,
            assetCount = assetCount,
            totpCount = totpCount,
            weakCount = weakCount,
            reusedEntryCount = reusedEntryCount,
            reusedGroupCount = reusedGroups.size,
            oldCount = oldCount,
            emptyCount = emptyCount
        )
    }

    private fun buildChecks(
        ctx: SecurityAuditContext,
        loginCount: Int,
        weakCount: Int,
        reusedEntryCount: Int,
        reusedGroupCount: Int,
        oldCount: Int,
        emptyCount: Int,
        backupAgeDays: Long
    ): List<SecurityCheck> {
        val checks = mutableListOf<SecurityCheck>()
        checks += SecurityCheck(
            "weak", "弱密码",
            if (weakCount == 0) SecurityCheckStatus.GOOD else SecurityCheckStatus.BAD,
            if (loginCount == 0) "暂无账号密码记录"
            else if (weakCount == 0) "$loginCount 条账号密码均未检出弱密码"
            else "$weakCount 条弱密码待更换"
        )
        checks += SecurityCheck(
            "reused", "重复密码",
            if (reusedEntryCount == 0) SecurityCheckStatus.GOOD
            else SecurityCheckStatus.BAD,
            if (reusedEntryCount == 0) "未检出重复使用的密码"
            else "$reusedGroupCount 组重复，共 $reusedEntryCount 条记录"
        )
        checks += SecurityCheck(
            "old", "长期未更新",
            if (oldCount == 0) SecurityCheckStatus.GOOD else SecurityCheckStatus.WARN,
            if (oldCount == 0) "无超过 $OLD_PASSWORD_DAYS 天未更换的密码"
            else "$oldCount 条密码超过 $OLD_PASSWORD_DAYS 天未更换"
        )
        if (emptyCount > 0) {
            checks += SecurityCheck(
                "empty", "未设置密码", SecurityCheckStatus.WARN,
                "$emptyCount 条记录未保存密码"
            )
        }
        checks += SecurityCheck(
            "master", "主密码",
            when {
                !ctx.masterPasswordSet -> SecurityCheckStatus.BAD
                ctx.masterStrengthName == "WEAK" -> SecurityCheckStatus.BAD
                ctx.masterStrengthName == "FAIR" -> SecurityCheckStatus.WARN
                else -> SecurityCheckStatus.GOOD
            },
            when {
                !ctx.masterPasswordSet -> "尚未设置（保险库根验证缺失）"
                ctx.masterStrengthName == null ->
                    "已设置 · Argon2id 保护（强度在下次修改主密码时评估）"
                else -> "已设置 · 强度${strengthLabel(ctx.masterStrengthName)}" +
                    " · Argon2id 保护" +
                    if (ctx.masterPasswordUpdatedAt > 0L) {
                        " · ${daysAgo(ctx.nowMs, ctx.masterPasswordUpdatedAt)}"
                    } else ""
            }
        )
        checks += SecurityCheck(
            "biometric", "指纹绑定",
            when {
                ctx.biometricEnabled -> SecurityCheckStatus.GOOD
                ctx.biometricAvailable -> SecurityCheckStatus.WARN
                else -> SecurityCheckStatus.INFO
            },
            when {
                ctx.biometricEnabled -> "已启用 · 与本机安全硬件绑定"
                ctx.biometricAvailable -> "设备支持但未启用"
                else -> "设备未录入指纹或不可用"
            }
        )
        checks += SecurityCheck(
            "autolock", "自动锁定",
            if (ctx.autoLockSeconds > 120) SecurityCheckStatus.WARN
            else SecurityCheckStatus.GOOD,
            "前台无操作 ${ctx.autoLockSeconds} 秒锁定 · " +
                "切后台 ${ctx.backgroundLockSeconds} 秒锁定"
        )
        checks += SecurityCheck(
            "screenshot", "截屏保护",
            if (ctx.allowScreenshot) SecurityCheckStatus.WARN
            else SecurityCheckStatus.GOOD,
            if (ctx.allowScreenshot) "密码明文状态下允许截屏"
            else "密码明文状态下禁止截屏；锁定态始终禁止"
        )
        checks += SecurityCheck(
            "clipboard", "剪贴板",
            if (ctx.clipboardClearSeconds > 120) SecurityCheckStatus.WARN
            else SecurityCheckStatus.GOOD,
            (if (ctx.allowPasswordCopy) "允许复制密码" else "禁止复制密码") +
                " · 复制后 ${ctx.clipboardClearSeconds} 秒自动清除"
        )
        checks += SecurityCheck(
            "backup", "加密备份",
            when {
                ctx.lastBackupAt <= 0L -> SecurityCheckStatus.WARN
                backupAgeDays > BACKUP_STALE_DAYS -> SecurityCheckStatus.WARN
                backupAgeDays > BACKUP_WARN_DAYS -> SecurityCheckStatus.INFO
                else -> SecurityCheckStatus.GOOD
            },
            when {
                ctx.lastBackupAt <= 0L -> "从未导出 · 仅手动备份，无自动云备份"
                backupAgeDays <= 0L -> "今天已导出 · 手动备份，无自动云备份"
                else -> "最近导出 ${backupAgeDays} 天前 · 手动备份，无自动云备份"
            }
        )
        checks += SecurityCheck(
            "autofill", "自动填充",
            when (ctx.autofillEnabled) {
                true -> SecurityCheckStatus.GOOD
                false -> SecurityCheckStatus.INFO
                null -> SecurityCheckStatus.INFO
            },
            when (ctx.autofillEnabled) {
                true -> "系统自动填充服务已启用 · ${ctx.associationCount} 条应用/网址关联"
                false -> "系统自动填充服务未启用"
                null -> "无法判定系统自动填充状态"
            }
        )
        return checks
    }

    private fun strengthLabel(name: String): String = when (name) {
        "WEAK" -> "弱"
        "FAIR" -> "一般"
        "GOOD" -> "良好"
        "STRONG" -> "强"
        else -> name
    }

    private fun daysAgo(nowMs: Long, thenMs: Long): String {
        val days = (nowMs - thenMs) / DAY_MS
        return if (days <= 0L) "今天更新" else "${days} 天前更新"
    }
}
