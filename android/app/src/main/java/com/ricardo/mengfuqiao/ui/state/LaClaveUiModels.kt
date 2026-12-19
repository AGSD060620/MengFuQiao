package com.ricardo.mengfuqiao.ui.state

import com.ricardo.mengfuqiao.core.autofill.AssociationRecord
import com.ricardo.mengfuqiao.core.security.SecurityEventRecord
import com.ricardo.mengfuqiao.data.backup.BackupHeaderInfo
import com.ricardo.mengfuqiao.data.backup.RestoreMode
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.prefs.AppSettings
import com.ricardo.mengfuqiao.data.vault.CategoryInfo

/** 三页导航：密码 / 保险库（扩展资产，阶段5）/ 我 */
enum class MainTab { HOME, VAULT, SETTINGS }

enum class CryptoDialogMode {
    /** 阶段8 导出前重新验证（主密码或指纹） */
    EXPORT_REAUTH,
    EXPORT,
    /** 阶段8 恢复预检预览 + 备份密码 + 恢复模式 */
    IMPORT,
    SMART_IMPORT,
    SMART_CONVERT,
    SMART_CONVERT_CONFIRM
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
    val reauthError: String? = null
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
    /** 阶段4：标签输入文本（逗号分隔，保存时解析） */
    val tagsInput: String = "",
    /** 阶段4：收藏标记（编辑时透传，避免保存重置收藏） */
    val isFavorite: Boolean = false
)

enum class MasterPasswordDialogMode { NONE, SETUP, VERIFY, CHANGE }

data class MasterPasswordState(
    val isSet: Boolean = false,
    val dialogMode: MasterPasswordDialogMode = MasterPasswordDialogMode.NONE,
    val isProcessing: Boolean = false,
    val errorMessage: String? = null
)

/** 阶段3 指纹绑定状态：enabled 以 vault_meta 设备包裹 + Keystore 绑定密钥齐全为准 */
data class BiometricState(
    val enabled: Boolean = false,
    val showEnablePrompt: Boolean = false,
    val isProcessing: Boolean = false
)

data class LaClaveUiState(
    val isMigrationReady: Boolean = false,
    val isAuthPassed: Boolean = false,
    val isAutoLocked: Boolean = false,
    val migrationPromptPending: Boolean = false,
    val masterPassword: MasterPasswordState = MasterPasswordState(),
    val biometric: BiometricState = BiometricState(),
    val settings: AppSettings = AppSettings(),
    val activeTab: MainTab = MainTab.HOME,
    val notes: List<PassNoteDto> = emptyList(),
    /** 阶段7 自动填充关联（解锁态内存；锁定态为空） */
    val associations: List<AssociationRecord> = emptyList(),
    /** 阶段4 分类列表（含空分类；锁定态为空） */
    val categories: List<CategoryInfo> = emptyList(),
    val visiblePasswordIds: Set<Long> = emptySet(),
    val isEditorOpen: Boolean = false,
    val editingNoteId: Long? = null,
    val editorUris: List<String> = emptyList(),
    val editorDraft: EditorDraft? = null,
    val showAutofillBindingDialog: Boolean = false,
    val autofillBindingAccentHex: String? = null,
    val autofillBindingDraftUris: List<String>? = null,
    val deleteConfirmNoteId: Long? = null,
    val cryptoDialog: CryptoDialogState = CryptoDialogState(),
    /** 阶段9 安全事件（解锁态加载；锁定清空） */
    val securityEvents: List<SecurityEventRecord> = emptyList(),
    /** 保险库创建时间（vault_meta.createdAt，0 = 未知） */
    val vaultCreatedAt: Long = 0L,
    val showAboutDialog: Boolean = false,
    val showAutofillGuideDialog: Boolean = false,
    val alertBanner: AlertBannerState? = null
)
