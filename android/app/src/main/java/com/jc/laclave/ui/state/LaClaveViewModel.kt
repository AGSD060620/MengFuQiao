package com.jc.laclave.ui.state

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jc.laclave.LaClaveApp
import com.jc.laclave.core.autofill.InstalledAppCatalog
import com.jc.laclave.core.crypto.AesGcmCipher
import com.jc.laclave.core.crypto.KeystoreEnvelopeManager
import com.jc.laclave.core.crypto.PassNoteDto
import com.jc.laclave.core.migration.LegacyV1ToRoomMigrator
import com.jc.laclave.core.security.AutoLockCoordinator
import com.jc.laclave.core.security.SecureClipboardManager
import com.jc.laclave.data.backup.BackupCryptoService
import com.jc.laclave.data.backup.PublicBackupStorage
import com.jc.laclave.data.parser.SmartParagraphParser
import com.jc.laclave.data.prefs.AppSettings
import com.jc.laclave.data.vault.VibrantColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LaClaveViewModel(application: Application) : AndroidViewModel(application) {

    private val app = LaClaveApp.from(application)
    private val db = app.database
    private val prefsRepo = app.prefsRepo
    private val vaultRepo = app.vaultRepo
    private val exportPayloadMutex = Mutex()

    private var alertJob: Job? = null
    private var pendingExportContent: String? = null
    private var hasCompletedFirstSetupCached = false
    private var hasActiveEntriesCached = false

    var onRequestAppExit: (() -> Unit)? = null

    val autoLock = AutoLockCoordinator(
        scope = viewModelScope,
        onLock = { auto -> lockApp(auto) },
        onAutoExit = { onRequestAppExit?.invoke() }
    )

    private val _uiState = MutableStateFlow(LaClaveUiState())
    val uiState: StateFlow<LaClaveUiState> = _uiState.asStateFlow()

    init {
        initializeStorageAndFlows()
    }

    private fun initializeStorageAndFlows() {
        viewModelScope.launch {
            runCatching {
                LegacyV1ToRoomMigrator.migrateIfNeeded(getApplication(), db, prefsRepo)
            }.onFailure {
                showAlert("安全密码库加载失败，请使用离线备份恢复", isBottom = true)
            }
            val hasEntries = withContext(Dispatchers.IO) { db.vaultDao().hasActiveEntries() }
            var firstSetupDone = prefsRepo.hasCompletedFirstSetup()
            if (hasEntries && !firstSetupDone) {
                prefsRepo.markFirstSetupCompleted()
                firstSetupDone = true
            }
            hasActiveEntriesCached = hasEntries
            hasCompletedFirstSetupCached = firstSetupDone
            _uiState.update { it.copy(isMigrationReady = true) }
        }

        viewModelScope.launch {
            prefsRepo.settingsFlow.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }

        viewModelScope.launch {
            vaultRepo.notes.collect { notes ->
                _uiState.update { state ->
                    if (state.isAuthPassed) hasActiveEntriesCached = notes.isNotEmpty()
                    state.copy(notes = notes)
                }
            }
        }
    }

    fun onBiometricAuthenticated() {
        viewModelScope.launch { unlockVaultAndEnter() }
    }

    private suspend fun unlockVaultAndEnter() {
        val wrap = prefsRepo.getKeyWrap()
        if (wrap == null) {
            showAlert("安全密钥缺失，请使用备份恢复", isBottom = true)
            return
        }
        var dek: ByteArray? = null
        try {
            dek = withContext(Dispatchers.IO) {
                KeystoreEnvelopeManager.unwrapDek(wrap.wrappedDek, wrap.wrapIv)
            }
            vaultRepo.unlockWithDek(dek)
            val newDrawer = _uiState.value.isEditorOpen && _uiState.value.editingNoteId == null
            _uiState.update { it.copy(isAuthPassed = true, isAutoLocked = false) }
            autoLock.onUnlocked(newDrawer)
            InstalledAppCatalog.preloadAfterUnlock(viewModelScope, getApplication())
        } catch (_: Exception) {
            showAlert("无法解密本地密码库，请使用离线备份恢复", isBottom = true)
        } finally {
            AesGcmCipher.wipe(dek)
        }
    }

    fun lockApp(isAutoLocked: Boolean) {
        autoLock.onLockedCleanup()
        viewModelScope.launch { vaultRepo.lockAndWipeMemory() }
        // 对齐 v1.1.5 并延展至配置抽屉：锁定时保留编辑态与配置自动填充未保存草稿，解锁后无缝恢复
        _uiState.update {
            it.copy(
                isAuthPassed = false,
                isAutoLocked = isAutoLocked,
                visiblePasswordIds = emptySet(),
                deleteConfirmNoteId = null,
                showAboutDialog = false,
                showAutofillGuideDialog = false,
                cryptoDialog = CryptoDialogState()
            )
        }
    }

    fun onUserActivity() {
        val st = _uiState.value
        autoLock.onUserActivity(st.isAuthPassed, st.isEditorOpen && st.editingNoteId == null)
    }

    fun selectTab(tab: MainTab) {
        _uiState.update {
            it.copy(
                activeTab = tab,
                isEditorOpen = false,
                editingNoteId = null,
                editorUris = emptyList(),
                editorDraft = null,
                showAutofillBindingDialog = false,
                autofillBindingAccentHex = null,
                autofillBindingDraftUris = null
            )
        }
        autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
    }

    fun togglePasswordVisibility(id: Long) {
        _uiState.update { state ->
            val next = if (id in state.visiblePasswordIds) state.visiblePasswordIds - id else state.visiblePasswordIds + id
            state.copy(visiblePasswordIds = next)
        }
    }

    fun openEditor(noteId: Long? = null) {
        InstalledAppCatalog.refreshIncrementalAsync(viewModelScope, getApplication())
        val notesSnapshot = _uiState.value.notes
        val targetNote = noteId?.let { id -> notesSnapshot.find { it.id == id } }
        val initialUris = targetNote?.uris.orEmpty()
        val categoryColorMap = linkedMapOf<String, String>()
        notesSnapshot.forEach { n ->
            if (!categoryColorMap.containsKey(n.category)) {
                categoryColorMap[n.category] = n.color ?: VibrantColors.PALETTE[0]
            }
        }
        val usedColors = categoryColorMap.values.toSet()
        val fallbackColor = VibrantColors.PALETTE.firstOrNull { it !in usedColors } ?: VibrantColors.PALETTE[0]
        val initialCategory = targetNote?.category ?: "银行"
        val initialColor = targetNote?.color ?: categoryColorMap[initialCategory] ?: fallbackColor
        val initialDraft = EditorDraft(
            editingNoteId = noteId,
            title = targetNote?.title ?: "",
            selectedCategory = initialCategory,
            isCustomCategory = false,
            customCategoryName = "",
            selectedColorHex = initialColor,
            account = targetNote?.account ?: "",
            password = targetNote?.password ?: "",
            extra = targetNote?.extra ?: "",
            iconBase64 = targetNote?.iconBase64
        )
        _uiState.update {
            it.copy(
                isEditorOpen = true,
                editingNoteId = noteId,
                editorUris = initialUris,
                editorDraft = initialDraft,
                showAutofillBindingDialog = false,
                autofillBindingAccentHex = null,
                autofillBindingDraftUris = null
            )
        }
        autoLock.onSceneChanged(_uiState.value.isAuthPassed, noteId == null)
    }

    /** 从图标库选择应用/公司后新建：预填标题与分类，卡片图标按标题自动匹配 */
    fun openEditorWithBrand(title: String, category: String) {
        openEditor(null)
        _uiState.update { state ->
            val draft = state.editorDraft ?: return@update state
            state.copy(
                editorDraft = draft.copy(
                    title = title,
                    selectedCategory = category.ifBlank { draft.selectedCategory }
                )
            )
        }
    }

    fun updateEditorDraft(draft: EditorDraft) {
        _uiState.update {
            if (!it.isEditorOpen) it else it.copy(editorDraft = draft)
        }
    }

    fun closeEditor() {
        _uiState.update {
            it.copy(
                isEditorOpen = false,
                editingNoteId = null,
                editorUris = emptyList(),
                editorDraft = null,
                showAutofillBindingDialog = false,
                autofillBindingAccentHex = null,
                autofillBindingDraftUris = null
            )
        }
        autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
    }

    fun openAutofillBindingDialog(accentHex: String) {
        _uiState.update {
            it.copy(
                showAutofillBindingDialog = true,
                autofillBindingAccentHex = accentHex,
                autofillBindingDraftUris = it.editorUris
            )
        }
    }

    fun updateAutofillBindingDraftUris(uris: List<String>) {
        _uiState.update {
            if (!it.showAutofillBindingDialog) it else it.copy(autofillBindingDraftUris = uris.distinct())
        }
    }

    fun closeAutofillBindingDialog() {
        _uiState.update {
            it.copy(
                showAutofillBindingDialog = false,
                autofillBindingAccentHex = null,
                autofillBindingDraftUris = null
            )
        }
    }

    fun updateEditorUris(uris: List<String>) {
        _uiState.update {
            it.copy(
                editorUris = uris.distinct(),
                showAutofillBindingDialog = false,
                autofillBindingAccentHex = null,
                autofillBindingDraftUris = null
            )
        }
    }

    fun saveNote(note: PassNoteDto) {
        viewModelScope.launch {
            vaultRepo.upsertNote(note)
            if (!hasCompletedFirstSetupCached) {
                prefsRepo.markFirstSetupCompleted()
                hasCompletedFirstSetupCached = true
            }
            hasActiveEntriesCached = true
            _uiState.update {
                it.copy(
                    isEditorOpen = false,
                    editingNoteId = null,
                    editorUris = emptyList(),
                    editorDraft = null,
                    showAutofillBindingDialog = false,
                    autofillBindingAccentHex = null,
                    autofillBindingDraftUris = null
                )
            }
            autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
            showAlert("已保存", isBottom = true)
        }
    }

    fun requestDeleteNote(id: Long?) {
        _uiState.update { it.copy(deleteConfirmNoteId = id) }
    }

    fun confirmDeleteNote() {
        val id = _uiState.value.deleteConfirmNoteId ?: return
        viewModelScope.launch {
            vaultRepo.deleteNote(id)
            val hasEntries = withContext(Dispatchers.IO) { db.vaultDao().hasActiveEntries() }
            hasActiveEntriesCached = hasEntries
            _uiState.update {
                it.copy(
                    deleteConfirmNoteId = null,
                    isEditorOpen = false,
                    editingNoteId = null,
                    editorUris = emptyList(),
                    editorDraft = null,
                    showAutofillBindingDialog = false,
                    autofillBindingAccentHex = null,
                    autofillBindingDraftUris = null
                )
            }
            autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
            showAlert("账号已删除", isBottom = true)
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { prefsRepo.updateSettings(transform) }
    }

    fun openCryptoDialog(mode: CryptoDialogMode, rawPayload: String = "") {
        _uiState.update {
            it.copy(cryptoDialog = CryptoDialogState(isOpen = true, mode = mode, importRawPayload = rawPayload))
        }
    }

    fun openDiscoveredBackupDialog(fileName: String, uriString: String) {
        _uiState.update {
            it.copy(
                cryptoDialog = CryptoDialogState(
                    isOpen = true,
                    mode = CryptoDialogMode.SMART_IMPORT,
                    discoveredFileName = fileName,
                    discoveredFileUri = uriString
                )
            )
        }
    }

    fun closeCryptoDialog() = _uiState.update { it.copy(cryptoDialog = CryptoDialogState()) }

    fun scanLatestBackupOrPickFile(context: Context, onOpenManualPicker: () -> Unit) {
        viewModelScope.launch {
            val discovered = withContext(Dispatchers.IO) {
                PublicBackupStorage.findLatestBackup(context)
            }
            if (discovered != null) {
                openDiscoveredBackupDialog(discovered.fileName, discovered.uri.toString())
            } else {
                onOpenManualPicker()
            }
        }
    }

    fun loadDiscoveredBackupAndPromptPassword(context: Context) {
        val uriStr = _uiState.value.cryptoDialog.discoveredFileUri
        if (uriStr.isBlank()) {
            showAlert("读取文件失败", isBottom = true)
            return
        }
        viewModelScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    PublicBackupStorage.readBackupText(context, android.net.Uri.parse(uriStr))
                }
                openCryptoDialog(CryptoDialogMode.IMPORT, raw)
            } catch (_: Exception) {
                showAlert("读取文件失败", isBottom = true)
            }
        }
    }

    fun exportBackupToDocuments(
        context: Context,
        password: String,
        onFallbackCreateFile: (suggestedName: String) -> Unit
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = true)) }
            val pwdChars = password.toCharArray()
            try {
                val payload = withContext(Dispatchers.Default) {
                    BackupCryptoService.exportModernBackup(_uiState.value.notes, pwdChars)
                }
                val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                val fileName = "LaClave_$today.laclave"
                val savedDirect = withContext(Dispatchers.IO) {
                    PublicBackupStorage.saveBackupToDocuments(context, fileName, payload)
                }
                if (savedDirect) {
                    _uiState.update { it.copy(cryptoDialog = CryptoDialogState()) }
                    showAlert("已加密导出至 Documents/LaClave 🔒", isBottom = true, durationMs = 6000L)
                } else {
                    exportPayloadMutex.withLock { pendingExportContent = payload }
                    autoLock.isSystemIntentActive = true
                    onFallbackCreateFile(fileName)
                }
            } catch (e: Exception) {
                showAlert("导出失败: ${e.message ?: "加密异常"}", isBottom = true)
                _uiState.update { it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = false)) }
            } finally {
                AesGcmCipher.wipe(pwdChars)
            }
        }
    }

    fun consumePendingExportPayload(): String? {
        val data = pendingExportContent
        pendingExportContent = null
        return data
    }

    fun finishExportResult(success: Boolean, errorMsg: String? = null) {
        _uiState.update { it.copy(cryptoDialog = CryptoDialogState()) }
        if (success) showAlert("已加密导出至自选路径 🔒", isBottom = true, durationMs = 4500L)
        else if (errorMsg != null) showAlert(errorMsg, isBottom = true)
    }

    fun executeImportBackup(password: String) {
        val raw = _uiState.value.cryptoDialog.importRawPayload
        viewModelScope.launch {
            _uiState.update { it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = true)) }
            val pwdChars = password.toCharArray()
            try {
                val res = withContext(Dispatchers.Default) {
                    BackupCryptoService.importBackupSmart(raw, pwdChars)
                }
                vaultRepo.mergeImportedNotes(res.notes)
                if (res.notes.isNotEmpty()) {
                    if (!hasCompletedFirstSetupCached) {
                        prefsRepo.markFirstSetupCompleted()
                        hasCompletedFirstSetupCached = true
                    }
                    hasActiveEntriesCached = true
                }
                val label = if (res.version == 1) "旧版格式" else "V2安全格式"
                _uiState.update {
                    it.copy(
                        cryptoDialog = CryptoDialogState()
                    )
                }
                showAlert("成功恢复 ${res.notes.size} 条账号 🔓 ($label)", isBottom = true)
            } catch (e: Exception) {
                _uiState.update { it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = false)) }
                showAlert("❌ ${e.message ?: "解密失败：密钥错误或文件损坏"}", isBottom = true)
            } finally {
                AesGcmCipher.wipe(pwdChars)
            }
        }
    }

    fun parseSmartConvert(rawText: String) {
        val existingColor = _uiState.value.notes.firstOrNull { it.category == "未分类" }?.color
        val result = SmartParagraphParser.parse(rawText, existingColor)
        if (result.notes.isEmpty()) {
            showAlert("未识别到有效格式", isBottom = false)
            return
        }
        _uiState.update {
            it.copy(
                cryptoDialog = it.cryptoDialog.copy(
                    mode = CryptoDialogMode.SMART_CONVERT_CONFIRM,
                    parsedSmartNotes = result.notes,
                    smartMergedDuplicateCount = result.mergedDuplicateCount
                )
            )
        }
    }

    fun confirmSmartConvertAppend() {
        val parsed = _uiState.value.cryptoDialog.parsedSmartNotes
        viewModelScope.launch {
            vaultRepo.mergeImportedNotes(parsed)
            if (parsed.isNotEmpty()) {
                if (!hasCompletedFirstSetupCached) {
                    prefsRepo.markFirstSetupCompleted()
                    hasCompletedFirstSetupCached = true
                }
                hasActiveEntriesCached = true
            }
            _uiState.update {
                it.copy(
                    cryptoDialog = CryptoDialogState()
                )
            }
            showAlert("成功导入 ${parsed.size} 条记录！", isBottom = false)
        }
    }

    fun setShowAboutDialog(show: Boolean) = _uiState.update { it.copy(showAboutDialog = show) }

    fun setShowAutofillGuideDialog(show: Boolean) = _uiState.update { it.copy(showAutofillGuideDialog = show) }

    fun copySensitive(
        context: Context,
        text: String,
        alertMessage: String,
        markSensitive: Boolean = true
    ) {
        SecureClipboardManager.copySensitive(context, text, markSensitive = markSensitive)
        showAlert(alertMessage, isBottom = false)
    }

    fun showAlert(message: String, isBottom: Boolean = false, durationMs: Long = 2000L) {
        val severity = when {
            listOf("失败", "错误", "占用", "绑定", "拒绝", "不能", "最多", "为空", "未成功", "未检测到").any { message.contains(it) } -> AlertSeverity.ERROR
            listOf("已", "成功", "恢复").any { message.contains(it) } -> AlertSeverity.SUCCESS
            else -> AlertSeverity.INFO
        }
        _uiState.update { it.copy(alertBanner = AlertBannerState(message, isBottom, severity)) }
        alertJob?.cancel()
        alertJob = viewModelScope.launch {
            delay(durationMs)
            _uiState.update { it.copy(alertBanner = null) }
        }
    }
}

