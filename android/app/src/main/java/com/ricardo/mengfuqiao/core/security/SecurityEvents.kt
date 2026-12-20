package com.ricardo.mengfuqiao.core.security

/**
 * 阶段9 安全事件类型：只记录事件本身，绝不记录密码/TOTP 密钥/验证码/
 * 银行卡号/证件号/主密钥/DEK/解密后的记录内容（任务书日志与事件要求）。
 */
enum class SecurityEventType(val label: String) {
    // 历史事件类型保留以便旧记录如实展示；主密码已下线，不再产生新记录
    // （存量过渡那一次旧主密码验证除外）
    UNLOCK_SUCCESS_MASTER("主密码解锁成功"),
    UNLOCK_SUCCESS_BIOMETRIC("指纹解锁成功"),
    UNLOCK_SUCCESS_DEVICE("指纹/锁屏密码解锁成功"),
    DEVICE_AUTH_BOUND("绑定指纹和锁屏密码"),
    LEGACY_TRANSITION_COMPLETED("完成一次性过渡（改用指纹和锁屏密码）"),
    UNLOCK_FAILED("解锁失败"),
    AUTO_LOCKED("自动锁定"),
    MASTER_PASSWORD_SET("设置主密码"),
    MASTER_PASSWORD_CHANGED("修改主密码"),
    BIOMETRIC_ENABLED("启用指纹解锁"),
    BIOMETRIC_DISABLED("停用指纹解锁"),
    BIOMETRIC_INVALIDATED("指纹绑定失效"),
    BACKUP_EXPORTED("加密备份导出"),
    BACKUP_EXPORT_FAILED("加密备份导出失败"),
    BACKUP_REAUTH_FAILED("导出前重新验证失败"),
    RESTORE_SUCCEEDED("从备份恢复成功"),
    RESTORE_FAILED("从备份恢复失败"),
    SECURITY_SCAN("安全中心检测")
}

object SecurityEventSanitizer {
    private const val MAX_DETAIL_LENGTH = 120

    /**
     * detail 只允许计数/模式类非敏感信息：仅保留 [a-zA-Z0-9_:=,.\- ]，
     * 其余字符一律剔除并截断。即使调用方误传秘密片段，也无法原样落盘
     * （调用方仍不得把秘密传进来，此为纵深防御）。
     */
    fun sanitizeDetail(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.filter { ch ->
            ch.isLetterOrDigit() && ch.code < 128 ||
                ch == '_' || ch == ':' || ch == '=' || ch == ',' ||
                ch == '.' || ch == '-' || ch == ' '
        }.trim().take(MAX_DETAIL_LENGTH)
    }
}

/** 安全事件展示记录（解锁态界面用；detail 已过滤，不含秘密） */
data class SecurityEventRecord(
    val id: Long,
    val type: SecurityEventType?,
    val typeName: String,
    val detail: String,
    val createdAt: Long
)
