package com.ricardo.mengfuqiao.ui.state

import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.prefs.AppSettings

enum class MainTab { HOME, SETTINGS }

enum class CryptoDialogMode {
    EXPORT,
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
    val isProcessing: Boolean = false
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
    val iconBase64: String? = null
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
    val showAboutDialog: Boolean = false,
    val showAutofillGuideDialog: Boolean = false,
    val alertBanner: AlertBannerState? = null
)
