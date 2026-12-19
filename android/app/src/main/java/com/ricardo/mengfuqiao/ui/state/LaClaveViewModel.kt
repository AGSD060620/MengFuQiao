package com.ricardo.mengfuqiao.ui.state

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ricardo.mengfuqiao.LaClaveApp
import com.ricardo.mengfuqiao.core.autofill.InstalledAppCatalog
import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.KeystoreEnvelopeManager
import com.ricardo.mengfuqiao.core.crypto.MasterPasswordEngine
import com.ricardo.mengfuqiao.data.db.MigrationGuard
import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.migration.LegacyV1ToRoomMigrator
import com.ricardo.mengfuqiao.core.security.AutoLockCoordinator
import com.ricardo.mengfuqiao.core.security.SecureClipboardManager
import com.ricardo.mengfuqiao.data.backup.BackupCryptoService
import com.ricardo.mengfuqiao.data.backup.PublicBackupStorage
import com.ricardo.mengfuqiao.data.parser.SmartParagraphParser
import com.ricardo.mengfuqiao.data.prefs.AppSettings
import com.ricardo.mengfuqiao.data.vault.VibrantColors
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
        // 阶段2：v2 旧库升级前先弹备份提示，确认后才打开数据库触发迁移
        if (MigrationGuard.needsBackupPrompt(getApplication())) {
            _uiState.update { it.copy(migrationPromptPending = true) }
            return
        }
        startStorageAndFlows()
    }

    fun confirmMigrationBackupPrompt() {
        MigrationGuard.acknowledgeBackupPrompt(getApplication())
        _uiState.update { it.copy(migrationPromptPending = false) }
        startStorageAndFlows()
    }

    private fun startStorageAndFlows() {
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
            val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
            _uiState.update {
                it.copy(
                    isMigrationReady = true,
                    masterPassword = it.masterPassword.copy(
                        isSet = MasterPasswordEngine.isMasterSet(meta)
                    )
                )
            }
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

    /** 指纹/锁屏密码路径（阶段3 将做生物识别密码学绑定；本阶段 DEK 来源切换为 vault_meta 体系） */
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
            enterWithDek(dek)
        } catch (_: Exception) {
            showAlert("无法解密本地密码库，请使用离线备份恢复", isBottom = true)
        } finally {
            AesGcmCipher.wipe(dek)
        }
    }

    fun openMasterPasswordVerify() {
        _uiState.update {
            it.copy(
                masterPassword = it.masterPassword.copy(
                    dialogMode = if (it.masterPassword.isSet) {
                        MasterPasswordDialogMode.VERIFY
                    } else {
                        MasterPasswordDialogMode.SETUP
                    },
                    errorMessage = null
                )
            )
        }
    }

    fun openChangeMasterPassword() {
        _uiState.update {
            it.copy(
                masterPassword = it.masterPassword.copy(
                    dialogMode = MasterPasswordDialogMode.CHANGE,
                    errorMessage = null
                )
            )
        }
    }

    fun closeMasterPasswordDialog() {
        if (_uiState.value.masterPassword.isProcessing) return
        _uiState.update {
            it.copy(
                masterPassword = it.masterPassword.copy(
                    dialogMode = MasterPasswordDialogMode.NONE,
                    errorMessage = null
                )
            )
        }
    }

    /** 主密码验证解锁（根验证）：错密码统一拒绝，不区分原因 */
    fun submitMasterPasswordVerify(password: CharArray) {
        if (_uiState.value.masterPassword.isProcessing) {
            AesGcmCipher.wipe(password)
            return
        }
        _uiState.update {
            it.copy(masterPassword = it.masterPassword.copy(isProcessing = true, errorMessage = null))
        }
        viewModelScope.launch {
            var dek: ByteArray? = null
            try {
                val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
                dek = if (meta == null) {
                    null
                } else {
                    withContext(Dispatchers.Default) {
                        MasterPasswordEngine.unwrapDekWithMasterPassword(password, meta)
                    }
                }
                if (dek == null) {
                    _uiState.update {
                        it.copy(
                            masterPassword = it.masterPassword.copy(
                                isProcessing = false,
                                errorMessage = "主密码不正确"
                            )
                        )
                    }
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        masterPassword = it.masterPassword.copy(
                            isProcessing = false,
                            dialogMode = MasterPasswordDialogMode.NONE
                        )
                    )
                }
                enterWithDek(dek)
            } finally {
                AesGcmCipher.wipe(password)
                AesGcmCipher.wipe(dek)
            }
        }
    }

    /** 首次设置主密码：需先经指纹/锁屏解锁拿到 DEK（pendingDekForSetup），或已解锁状态 */
    private var pendingDekForSetup: ByteArray? = null

    fun submitMasterPasswordSetup(password: CharArray) {
        if (_uiState.value.masterPassword.isProcessing) {
            AesGcmCipher.wipe(password)
            return
        }
        _uiState.update {
            it.copy(masterPassword = it.masterPassword.copy(isProcessing = true, errorMessage = null))
        }
        viewModelScope.launch {
            try {
                val dek = pendingDekForSetup ?: run {
                    val wrap = prefsRepo.getKeyWrap()
                    if (wrap == null) null else withContext(Dispatchers.IO) {
                        KeystoreEnvelopeManager.unwrapDek(wrap.wrappedDek, wrap.wrapIv)
                    }
                }
                if (dek == null) {
                    _uiState.update {
                        it.copy(
                            masterPassword = it.masterPassword.copy(
                                isProcessing = false,
                                errorMessage = "安全密钥缺失，请使用备份恢复"
                            )
                        )
                    }
                    return@launch
                }
                val now = System.currentTimeMillis()
                val base = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
                    ?: VaultMetaEntity(createdAt = now, updatedAt = now)
                val wrap = prefsRepo.getKeyWrap()
                val updated = withContext(Dispatchers.Default) {
                    MasterPasswordEngine.wrapDekWithMasterPassword(password, dek, base)
                }.copy(
                    wrappedDekByDevice = wrap?.wrappedDek,
                    wrappedDekByDeviceIv = wrap?.wrapIv
                )
                withContext(Dispatchers.IO) { db.vaultDao().upsertVaultMeta(updated) }
                val wasPending = pendingDekForSetup != null
                if (wasPending) {
                    // dek 即 pending 数组本身，进入后再清零（enterWithDek 内部复制）
                    pendingDekForSetup = null
                }
                _uiState.update {
                    it.copy(
                        masterPassword = it.masterPassword.copy(
                            isSet = true,
                            isProcessing = false,
                            dialogMode = MasterPasswordDialogMode.NONE
                        )
                    )
                }
                showAlert("主密码已设置", isBottom = true)
                if (wasPending && !_uiState.value.isAuthPassed) {
                    try {
                        enterWithDek(dek)
                    } finally {
                        AesGcmCipher.wipe(dek)
                    }
                } else {
                    AesGcmCipher.wipe(dek)
                }
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        masterPassword = it.masterPassword.copy(
                            isProcessing = false,
                            errorMessage = "设置失败，请重试"
                        )
                    )
                }
            } finally {
                AesGcmCipher.wipe(password)
            }
        }
    }

    /** 修改主密码：旧密码验证通过后以新 Salt 重新包裹同一 DEK */
    fun submitChangeMasterPassword(oldPassword: CharArray, newPassword: CharArray) {
        if (_uiState.value.masterPassword.isProcessing) {
            AesGcmCipher.wipe(oldPassword)
            AesGcmCipher.wipe(newPassword)
            return
        }
        _uiState.update {
            it.copy(masterPassword = it.masterPassword.copy(isProcessing = true, errorMessage = null))
        }
        viewModelScope.launch {
            var dek: ByteArray? = null
            try {
                val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
                dek = if (meta == null) {
                    null
                } else {
                    withContext(Dispatchers.Default) {
                        MasterPasswordEngine.unwrapDekWithMasterPassword(oldPassword, meta)
                    }
                }
                if (dek == null || meta == null) {
                    _uiState.update {
                        it.copy(
                            masterPassword = it.masterPassword.copy(
                                isProcessing = false,
                                errorMessage = "原主密码不正确"
                            )
                        )
                    }
                    return@launch
                }
                val updated = withContext(Dispatchers.Default) {
                    MasterPasswordEngine.wrapDekWithMasterPassword(newPassword, dek, meta)
                }
                withContext(Dispatchers.IO) { db.vaultDao().upsertVaultMeta(updated) }
                _uiState.update {
                    it.copy(
                        masterPassword = it.masterPassword.copy(
                            isProcessing = false,
                            dialogMode = MasterPasswordDialogMode.NONE
                        )
                    )
                }
                showAlert("主密码已修改", isBottom = true)
            } finally {
                AesGcmCipher.wipe(oldPassword)
                AesGcmCipher.wipe(newPassword)
                AesGcmCipher.wipe(dek)
            }
        }
    }

    private suspend fun enterWithDek(dek: ByteArray) {
        // 迁移校验必须在 AAD 渐进重加密（改密文）之前完成
        val verifyOk = withContext(Dispatchers.IO) {
            MigrationGuard.verifyAfterUnlock(getApplication())
        }
        if (!verifyOk) {
            showAlert("数据迁移校验未通过，已保留旧库备份，请勿卸载并联系处理", isBottom = true)
            return
        }
        // 未设置主密码时，先强制设置（根验证落地），设置完成再进入
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        if (!MasterPasswordEngine.isMasterSet(meta) && !_uiState.value.isAuthPassed) {
            AesGcmCipher.wipe(pendingDekForSetup)
            pendingDekForSetup = dek.copyOf()
            _uiState.update {
                it.copy(
                    masterPassword = it.masterPassword.copy(
                        isSet = false,
                        dialogMode = MasterPasswordDialogMode.SETUP,
                        errorMessage = null
                    )
                )
            }
            return
        }
        vaultRepo.unlockWithDek(dek)
        val newDrawer = _uiState.value.isEditorOpen && _uiState.value.editingNoteId == null
        _uiState.update { it.copy(isAuthPassed = true, isAutoLocked = false) }
        autoLock.onUnlocked(newDrawer)
        InstalledAppCatalog.preloadAfterUnlock(viewModelScope, getApplication())
    }

    fun lockApp(isAutoLocked: Boolean) {
        AesGcmCipher.wipe(pendingDekForSetup)
        pendingDekForSetup = null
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
                cryptoDialog = CryptoDialogState(),
                masterPassword = it.masterPassword.copy(
                    dialogMode = MasterPasswordDialogMode.NONE,
                    isProcessing = false,
                    errorMessage = null
                )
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

