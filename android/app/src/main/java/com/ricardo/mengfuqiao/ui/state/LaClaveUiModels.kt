package com.ricardo.mengfuqiao.ui.state

import com.ricardo.mengfuqiao.core.security.SecurityEventRecord
import com.ricardo.mengfuqiao.core.security.VaultAuthState
import com.ricardo.mengfuqiao.data.backup.BackupHeaderInfo
import com.ricardo.mengfuqiao.data.backup.RestoreMode
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.prefs.AppSettings
import com.ricardo.mengfuqiao.data.vault.CategoryInfo

/** 三页导航：密码 / 保险库（扩展资产，阶段5）/ 我 */
enum class MainTab { HOME, VAULT, SETTINGS }

enum class CryptoDialogMode {
    /** 导出前重新验证（指纹或锁屏密码 CryptoObject） */
    EXPORT_REAUTH,
    EXPORT,
    /** 阶段8 恢复预检预览 + 备份密码 + 恢复模式 */
    IMPORT,
    SMART_IMPORT,
    SMART_CONVERT,
    SMART_CONVERT_CONFIRM,
    /** Stratum 备份凭密码导入（合并动态密钥） */
    STRATUM_IMPORT
}

data class CryptoDialogState(
    val isOpen: Boolean = false,
    val mode: CryptoDialogMode = CryptoDialogMode.EXPORT,
    val importRawPayload: String = "",
    val discoveredFileName: String = "",
    val discoveredFileUri: String = "",
    val parsedSmartNotes: List<PassNoteDto> = emptyList(),
    val smartMergedDuplicateCount: Int = 0,
    val isProcessing: Boolean = false,
    // ---- 阶段8 备份恢复预检 / 导出再验证 ----
    val importFileName: String = "",
    val precheckInfo: BackupHeaderInfo? = null,
    val precheckError: String? = null,
    val restoreMode: RestoreMode = RestoreMode.MERGE,
    // ---- v2.1.4 表单状态上提 ViewModel（原弹窗 remember，切后台/锁定即丢）----
    // 仅内存持有，绝不落盘；锁定暂存、解锁恢复，进程被杀需重填密码。
    val formPassword: String = "",
    val formPasswordConfirm: String = "",
    val smartText: String = ""
)

enum class AlertSeverity { SUCCESS, ERROR, INFO }

data class AlertBannerState(
    val message: String,
    val isBottom: Boolean,
    val severity: AlertSeverity
)

data class EditorDraft(
    val editingNoteId: Long? = null,
    val title: String = "",
    val selectedCategory: String = "银行",
    val isCustomCategory: Boolean = false,
    val customCategoryName: String = "",
    val selectedColorHex: String = "#007AFF",
    val account: String = "",
    val password: String = "",
    val extra: String = "",
    val iconBase64: String? = null,
    val iconId: Int? = null,
    /** 阶段4：标签输入文本（逗号分隔，保存时解析） */
    val tagsInput: String = "",
    /** 阶段4：收藏标记（编辑时透传，避免保存重置收藏） */
    val isFavorite: Boolean = false
)

/**
 * 一次性旧主密码过渡对话框状态：仅存量过渡期出现，完成后永不再显示。
 * 没有设置/修改模式——主密码已下线。
 */
data class LegacyTransitionState(
    val showDialog: Boolean = false,
    val isProcessing: Boolean = false,
    val errorMessage: String? = null
)

/**
 * 设备认证状态：bound 以 vault_meta v2 包裹 + v2 密钥齐全为准；
 * authState 决定启动页文案与解锁路由；promptRequest 为内部触发
 * CryptoObject 弹窗的计数（旧路径拿到 DEK 后自动弹过渡包裹验证）。
 */
data class DeviceAuthState(
    val bound: Boolean = false,
    val authState: VaultAuthState = VaultAuthState.FRESH_SETUP,
    val isProcessing: Boolean = false,
    val promptRequest: Long = 0L,
    val showResetConfirm: Boolean = false
)

data class LaClaveUiState(
    val isMigrationReady: Boolean = false,
    val isAuthPassed: Boolean = false,
    val isAutoLocked: Boolean = false,
    val migrationPromptPending: Boolean = false,
    val legacyTransition: LegacyTransitionState = LegacyTransitionState(),
    val deviceAuth: DeviceAuthState = DeviceAuthState(),
    val settings: AppSettings = AppSettings(),
    val activeTab: MainTab = MainTab.HOME,
    val notes: List<PassNoteDto> = emptyList(),
    /** 阶段4 分类列表（含空分类；锁定态为空） */
    val categories: List<CategoryInfo> = emptyList(),
    val visiblePasswordIds: Set<Long> = emptySet(),
    val isEditorOpen: Boolean = false,
    val editingNoteId: Long? = null,
    val editorDraft: EditorDraft? = null,
    val deleteConfirmNoteId: Long? = null,
    val cryptoDialog: CryptoDialogState = CryptoDialogState(),
    /** 阶段9 安全事件（解锁态加载；锁定清空） */
    val securityEvents: List<SecurityEventRecord> = emptyList(),
    /** 保险库创建时间（vault_meta.createdAt，0 = 未知） */
    val vaultCreatedAt: Long = 0L,
    val showAboutDialog: Boolean = false,
    val alertBanner: AlertBannerState? = null
)
