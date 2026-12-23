package com.ricardo.mengfuqiao.ui.state

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ricardo.mengfuqiao.LaClaveApp
import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.BiometricKeyManager
import com.ricardo.mengfuqiao.core.crypto.KeystoreEnvelopeManager
import com.ricardo.mengfuqiao.core.crypto.DeviceKeyManager
import com.ricardo.mengfuqiao.core.crypto.EntryKeyManager
import com.ricardo.mengfuqiao.core.crypto.LegacyMasterPasswordEngine
import com.ricardo.mengfuqiao.data.db.MigrationGuard
import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.migration.LegacyV1ToRoomMigrator
import com.ricardo.mengfuqiao.core.security.AutoLockCoordinator
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper
import com.ricardo.mengfuqiao.core.security.DeviceAuthFailureKind
import com.ricardo.mengfuqiao.core.security.DeviceAuthPolicy
import com.ricardo.mengfuqiao.core.security.DeviceUnlockRoute
import com.ricardo.mengfuqiao.core.security.TransitionDecision
import com.ricardo.mengfuqiao.core.security.VaultAuthState
import com.ricardo.mengfuqiao.core.security.SecureClipboardManager
import javax.crypto.Cipher
import com.ricardo.mengfuqiao.core.security.SecurityEventRecord
import com.ricardo.mengfuqiao.core.security.SecurityEventSanitizer
import com.ricardo.mengfuqiao.core.security.SecurityEventType
import com.ricardo.mengfuqiao.data.backup.BackupCryptoService
import com.ricardo.mengfuqiao.data.backup.BackupPrecheckResult
import com.ricardo.mengfuqiao.data.backup.RestoreMode
import com.ricardo.mengfuqiao.data.backup.StratumBackupImporter
import com.ricardo.mengfuqiao.data.db.entities.SecurityEventEntity
import com.ricardo.mengfuqiao.data.backup.PendingImportStore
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

/** 设备认证准备结果：Activity 据此弹 CryptoObject 弹窗、旧过渡 UI 认证或无动作 */
sealed interface DeviceAuthPrep {
    data class CryptoReady(
        val cipher: Cipher,
        val allowDeviceCredential: Boolean,
        val title: String,
        val subtitle: String,
        val negativeButtonText: String = "取消"
    ) : DeviceAuthPrep
    data object LegacyGate : DeviceAuthPrep
    data object Handled : DeviceAuthPrep
}

class LaClaveViewModel(application: Application) : AndroidViewModel(application) {

    private val app = LaClaveApp.from(application)
    private val db = app.database
    private val prefsRepo = app.prefsRepo
    private val vaultRepo = app.vaultRepo
    private val exportPayloadMutex = Mutex()

    private var alertJob: Job? = null
    private var pendingExportContent: String? = null
    private var pendingExportItemCount: Int = 0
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

    // ---- v2.1.4 流程状态暂存（切后台找密码 / 锁定 / 进程回收不丢）----
    // 锁定瞬间把进行中的导入/编辑流程暂存内存，解锁后原样恢复；
    // 加密导入载荷另落私有目录（PendingImportStore，仅密文）防进程回收。
    // 已填密码/智能导入文本/编辑草稿只活内存，绝不落盘。
    private data class PendingFlowStash(
        val cryptoDialog: CryptoDialogState? = null,
        val editorDraft: EditorDraft? = null,
        val editingNoteId: Long? = null,
        val activeTab: MainTab? = null,
        val fromDisk: Boolean = false
    )

    private var pendingFlowStash: PendingFlowStash? = null

    init {
        // 导入/编辑流程打开时后台宽限 5 分钟（普通状态仍 8 秒）
        autoLock.isFlowActiveProvider = {
            val st = _uiState.value
            st.cryptoDialog.isOpen || st.isEditorOpen
        }
        initializeStorageAndFlows()
        loadPendingImportFromDisk()
    }

    /** 进程回收后恢复未完成的加密导入（解锁后才展示，见 enterWithDek） */
    private fun loadPendingImportFromDisk() {
        viewModelScope.launch {
            val pending = withContext(Dispatchers.IO) {
                PendingImportStore.load(getApplication())
            } ?: return@launch
            when (pending.kind) {
                PendingImportStore.Kind.MENGFUQIAO_BACKUP -> {
                    val raw = pending.payload.toString(Charsets.UTF_8)
                    when (val pre = BackupCryptoService.precheck(raw)) {
                        is BackupPrecheckResult.Valid -> {
                            pendingFlowStash = PendingFlowStash(
                                cryptoDialog = CryptoDialogState(
                                    isOpen = true,
                                    mode = CryptoDialogMode.IMPORT,
                                    importRawPayload = raw,
                                    importFileName = pending.fileName,
                                    precheckInfo = pre.info,
                                    restoreMode = pending.restoreMode
                                ),
                                fromDisk = true
                            )
                            applyStashIfUnlocked()
                        }
                        is BackupPrecheckResult.Invalid -> withContext(Dispatchers.IO) {
                            PendingImportStore.clear(getApplication())
                        }
                    }
                }
                PendingImportStore.Kind.STRATUM_ENCRYPTED -> {
                    if (StratumBackupImporter.isStratumBackup(pending.payload)) {
                        pendingStratumBytes = pending.payload
                        pendingFlowStash = PendingFlowStash(
                            cryptoDialog = CryptoDialogState(
                                isOpen = true,
                                mode = CryptoDialogMode.STRATUM_IMPORT,
                                importFileName = pending.fileName
                            ),
                            fromDisk = true
                        )
                        applyStashIfUnlocked()
                    } else {
                        withContext(Dispatchers.IO) {
                            PendingImportStore.clear(getApplication())
                        }
                    }
                }
            }
        }
    }

    /** 磁盘暂存加载完成时若已解锁（入口验证关闭自动进入等），立即恢复展示 */
    private fun applyStashIfUnlocked() {
        val stash = pendingFlowStash ?: return
        if (!_uiState.value.isAuthPassed) return
        if (_uiState.value.cryptoDialog.isOpen || _uiState.value.isEditorOpen) return
        pendingFlowStash = null
        _uiState.update {
            it.copy(
                activeTab = stash.activeTab ?: it.activeTab,
                cryptoDialog = stash.cryptoDialog ?: it.cryptoDialog,
                isEditorOpen = stash.editorDraft != null,
                editingNoteId = stash.editingNoteId,
                editorDraft = stash.editorDraft
            )
        }
        if (stash.fromDisk) {
            showAlert("已恢复未完成的导入，输入备份密码即可继续", isBottom = true, durationMs = 4500L)
        }
    }

    private fun clearPendingImportStore() {
        viewModelScope.launch(Dispatchers.IO) {
            PendingImportStore.clear(getApplication())
        }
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
            // 只判定认证状态，不提前清除任何旧包裹（过渡成功后才清，防丢数据）
            refreshDeviceAuthState()
            _uiState.update { it.copy(isMigrationReady = true) }
        }

        viewModelScope.launch {
            prefsRepo.settingsFlow.collect { settings ->
                autoLock.inactivityTimeoutSeconds = settings.autoLockSeconds
                _uiState.update { it.copy(settings = settings) }
            }
        }

        viewModelScope.launch {
            vaultRepo.categories.collect { categories ->
                _uiState.update { state ->
                    state.copy(
                        categories = if (state.isAuthPassed) categories else emptyList()
                    )
                }
            }
        }

        viewModelScope.launch {
            vaultRepo.notes.collect { notes ->
                _uiState.update { state ->
                    if (state.isAuthPassed) hasActiveEntriesCached = notes.isNotEmpty()
                    // 锁定态绝不持有明文列表（解锁时 enterWithDek 显式注入）
                    state.copy(notes = if (state.isAuthPassed) notes else emptyList())
                }
            }
        }
    }

    // ---- 设备认证（指纹 / 锁屏密码）与存量过渡 ----
    //
    // 日常解锁只有一条路：v2 设备密钥 CryptoObject 真解封 DEK。
    // 存量用户（旧主密码包裹 / 旧 v1 指纹包裹 / 旧无认证 key_wrap）首次解锁
    // 走旧路径拿到 DEK 后，立即弹指纹/锁屏认证 v2 包裹；成功才清除旧包裹，
    // 取消/失败保留旧包裹下次重试，绝不丢数据。设备认证不可用时旧路径
    // 本次可进入（紧急入口），提示设置锁屏/指纹后下次再过渡。

    private enum class PendingAuthPurpose {
        UNLOCK, LEGACY_V1_UNLOCK, TRANSITION_WRAP, FRESH_SETUP_WRAP,
        REBIND_WRAP, EXPORT_REAUTH
    }

    private var pendingPurpose: PendingAuthPurpose? = null
    private var pendingCipher: Cipher? = null
    private var pendingWrappedDek: String? = null
    private var pendingDekVersion: Int = 1
    private var pendingDekForWrap: ByteArray? = null
    private var pendingUnlockEvent: SecurityEventType? = null
    private var pendingAllowDeviceCredential: Boolean = true
    private var pendingTitle: String = ""
    private var pendingSubtitle: String = ""
    private var pendingNegativeButton: String = "取消"

    private fun setPendingCrypto(
        purpose: PendingAuthPurpose,
        cipher: Cipher,
        allowDeviceCredential: Boolean,
        title: String,
        subtitle: String,
        negativeButtonText: String = "取消"
    ): DeviceAuthPrep {
        pendingPurpose = purpose
        pendingCipher = cipher
        pendingAllowDeviceCredential = allowDeviceCredential
        pendingTitle = title
        pendingSubtitle = subtitle
        pendingNegativeButton = negativeButtonText
        return DeviceAuthPrep.CryptoReady(
            cipher, allowDeviceCredential, title, subtitle, negativeButtonText
        )
    }

    private fun clearPendingAuth(wipeDek: Boolean = true) {
        if (wipeDek) AesGcmCipher.wipe(pendingDekForWrap)
        pendingDekForWrap = null
        pendingPurpose = null
        pendingCipher = null
        pendingWrappedDek = null
        pendingUnlockEvent = null
    }

    /** 内部已准备好的 CryptoObject 弹窗（过渡包裹等），供界面 effect 续弹 */
    fun resumePendingDeviceAuth(): DeviceAuthPrep {
        val cipher = pendingCipher ?: return DeviceAuthPrep.Handled
        return DeviceAuthPrep.CryptoReady(
            cipher, pendingAllowDeviceCredential,
            pendingTitle, pendingSubtitle, pendingNegativeButton
        )
    }

    private suspend fun authStateOf(
        meta: VaultMetaEntity?,
        hasLegacyKeyWrap: Boolean,
        hasEntries: Boolean
    ): VaultAuthState = DeviceAuthPolicy.resolveVaultAuthState(
        hasV2Wrap = DeviceKeyManager.isV2Wrap(meta?.wrappedDekByDevice) &&
            meta?.wrappedDekByDeviceIv != null,
        hasV2Key = DeviceKeyManager.keyExists(),
        hasLegacyMasterWrap = LegacyMasterPasswordEngine.hasLegacyMasterWrap(meta),
        hasLegacyKeyWrap = hasLegacyKeyWrap,
        hasEntries = hasEntries
    )

    private suspend fun refreshDeviceAuthState(): VaultAuthState {
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        val hasKeyWrap = prefsRepo.getKeyWrap() != null
        val hasEntries = withContext(Dispatchers.IO) { db.vaultDao().hasActiveEntries() }
        val state = authStateOf(meta, hasKeyWrap, hasEntries)
        _uiState.update {
            it.copy(
                deviceAuth = it.deviceAuth.copy(
                    bound = state == VaultAuthState.DEVICE_BOUND,
                    authState = state,
                ),
                vaultCreatedAt = meta?.createdAt ?: it.vaultCreatedAt
            )
        }
        return state
    }

    /**
     * v2 绑定成功后清除旧路径残留：旧主密码字段、key_wrap、v1 密钥、旧无认证
     * KEK、旧主密码偏好。仅在 v2 包裹已持久化/已成功解封后调用，绝不提前清。
     */
    private suspend fun cleanupLegacyResidue() {
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        if (meta != null && (meta.wrappedDekByMaster != null || meta.masterSalt != null ||
                meta.kdfAlgorithm != null || meta.kdfParamsJson != null)
        ) {
            withContext(Dispatchers.IO) {
                db.vaultDao().upsertVaultMeta(
                    meta.copy(
                        kdfAlgorithm = null,
                        kdfParamsJson = null,
                        masterSalt = null,
                        wrappedDekByMaster = null,
                        wrappedDekByMasterIv = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        prefsRepo.clearKeyWrap()
        prefsRepo.clearLegacyMasterPrefs()
        withContext(Dispatchers.IO) {
            BiometricKeyManager.deleteKey()
            KeystoreEnvelopeManager.deleteLegacyKey()
        }
    }

    /**
     * 解锁入口准备：按认证状态路由。已绑定走 v2 CryptoObject；存量走旧路径
     * 后过渡；新用户走首次创建；不可用/损坏给明确文案，不回退主密码。
     */
    suspend fun prepareDeviceUnlock(): DeviceAuthPrep {
        if (pendingCipher != null) return resumePendingDeviceAuth()
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        val hasKeyWrap = prefsRepo.getKeyWrap() != null
        val hasEntries = withContext(Dispatchers.IO) { db.vaultDao().hasActiveEntries() }
        val state = authStateOf(meta, hasKeyWrap, hasEntries)
        _uiState.update {
            it.copy(
                deviceAuth = it.deviceAuth.copy(
                    bound = state == VaultAuthState.DEVICE_BOUND,
                    authState = state
                )
            )
        }
        val deviceAvailable =
            BiometricAuthHelper.canAuthenticateDeviceCrypto(getApplication())
        val legacyV1Available =
            DeviceAuthPolicy.isLegacyV1Wrap(meta?.wrappedDekByDevice) &&
                meta?.wrappedDekByDeviceIv != null &&
                BiometricKeyManager.keyExists() &&
                BiometricAuthHelper.canAuthenticateStrong(getApplication())
        return when (val route = DeviceAuthPolicy.decideUnlockRoute(
            state, deviceAvailable, legacyV1Available
        )) {
            DeviceUnlockRoute.DEVICE_CRYPTO -> {
                val wrapped = meta?.wrappedDekByDevice
                val iv = meta?.wrappedDekByDeviceIv
                if (meta == null || wrapped == null || iv == null) {
                    showAlert("设备认证绑定不完整，只能重置后用加密备份恢复", isBottom = true)
                    DeviceAuthPrep.Handled
                } else {
                    try {
                        val cipher = withContext(Dispatchers.IO) {
                            DeviceKeyManager.newDecryptCipher(iv)
                        }
                        pendingWrappedDek = wrapped
                        pendingDekVersion = meta.dekVersion
                        setPendingCrypto(
                            PendingAuthPurpose.UNLOCK, cipher,
                            allowDeviceCredential = true,
                            title = "解锁梦浮桥",
                            subtitle = if (android.os.Build.VERSION.SDK_INT >=
                                android.os.Build.VERSION_CODES.R
                            ) {
                                "验证指纹或锁屏密码以解锁"
                            } else {
                                "验证指纹以解锁（当前系统锁屏密码不能解封）"
                            }
                        )
                    } catch (e: Exception) {
                        if (DeviceKeyManager.isKeyInvalidated(e)) {
                            onBoundKeyInvalidated(meta)
                        } else {
                            showAlert(
                                DeviceAuthPolicy.failureMessage(
                                    DeviceAuthFailureKind.UNKNOWN
                                ),
                                isBottom = true
                            )
                        }
                        DeviceAuthPrep.Handled
                    }
                }
            }
            DeviceUnlockRoute.LEGACY_V1_THEN_TRANSITION -> {
                val wrapped = meta?.wrappedDekByDevice
                val iv = meta?.wrappedDekByDeviceIv
                if (meta == null || wrapped == null || iv == null) {
                    openLegacyMasterDialog()
                    DeviceAuthPrep.Handled
                } else {
                    try {
                        val cipher = withContext(Dispatchers.IO) {
                            BiometricKeyManager.newDecryptCipher(iv)
                        }
                        pendingWrappedDek = wrapped
                        pendingDekVersion = meta.dekVersion
                        setPendingCrypto(
                            PendingAuthPurpose.LEGACY_V1_UNLOCK, cipher,
                            allowDeviceCredential = false,
                            title = "一次性过渡验证",
                            subtitle = "验证指纹，之后只用指纹和锁屏密码解锁",
                            negativeButtonText = "使用旧主密码"
                        )
                    } catch (e: Exception) {
                        if (BiometricKeyManager.isKeyInvalidated(e)) {
                            // 旧指纹已变更：删失效 v1 密钥，改走一次性旧主密码
                            withContext(Dispatchers.IO) { BiometricKeyManager.deleteKey() }
                            recordSecurityEvent(SecurityEventType.BIOMETRIC_INVALIDATED)
                            showAlert(
                                "指纹信息已变更，请用旧主密码完成一次性过渡",
                                isBottom = true, durationMs = 4000L
                            )
                            openLegacyMasterDialog()
                        } else {
                            showAlert("指纹验证不可用，请用旧主密码完成一次性过渡", isBottom = true)
                            openLegacyMasterDialog()
                        }
                        DeviceAuthPrep.Handled
                    }
                }
            }
            DeviceUnlockRoute.LEGACY_MASTER_THEN_TRANSITION -> {
                openLegacyMasterDialog()
                DeviceAuthPrep.Handled
            }
            DeviceUnlockRoute.LEGACY_GATE_THEN_TRANSITION -> DeviceAuthPrep.LegacyGate
            DeviceUnlockRoute.FRESH_SETUP_CRYPTO -> prepareFreshSetup(hasEntries)
            DeviceUnlockRoute.DEVICE_AUTH_UNAVAILABLE -> {
                showAlert(
                    BiometricAuthHelper.deviceAuthUnavailableMessage(getApplication()),
                    isBottom = true, durationMs = 4500L
                )
                DeviceAuthPrep.Handled
            }
            DeviceUnlockRoute.BROKEN_BINDING -> {
                showAlert(
                    DeviceAuthPolicy.routeMessage(route)
                        ?: "设备认证绑定已失效，只能重置后用加密备份恢复",
                    isBottom = true, durationMs = 4500L
                )
                DeviceAuthPrep.Handled
            }
        }
    }

    /** v2 密钥失效：有旧包裹可恢复则转过渡，无旧路径则标记损坏待重置恢复 */
    private suspend fun onBoundKeyInvalidated(meta: VaultMetaEntity?) {
        recordSecurityEvent(SecurityEventType.BIOMETRIC_INVALIDATED)
        val hasKeyWrap = prefsRepo.getKeyWrap() != null
        when {
            LegacyMasterPasswordEngine.hasLegacyMasterWrap(meta) -> {
                _uiState.update {
                    it.copy(
                        deviceAuth = it.deviceAuth.copy(
                            bound = false,
                            authState = VaultAuthState.LEGACY_MASTER_TRANSITION
                        )
                    )
                }
                showAlert(
                    "设备认证绑定已失效，请用旧主密码完成一次性过渡",
                    isBottom = true, durationMs = 4500L
                )
                openLegacyMasterDialog()
            }
            hasKeyWrap -> {
                _uiState.update {
                    it.copy(
                        deviceAuth = it.deviceAuth.copy(
                            bound = false,
                            authState = VaultAuthState.LEGACY_KEYWRAP_TRANSITION
                        )
                    )
                }
                showAlert(
                    "设备认证绑定已失效，请点击屏幕重新完成一次性过渡",
                    isBottom = true, durationMs = 4500L
                )
            }
            else -> {
                _uiState.update {
                    it.copy(
                        deviceAuth = it.deviceAuth.copy(
                            bound = false,
                            authState = VaultAuthState.BROKEN
                        )
                    )
                }
                showAlert(
                    DeviceAuthPolicy.failureMessage(DeviceAuthFailureKind.KEY_INVALIDATED),
                    isBottom = true, durationMs = 5000L
                )
            }
        }
    }

    /** 首次创建：生成 DEK 并经指纹/锁屏 CryptoObject v2 包裹，不设主密码 */
    private suspend fun prepareFreshSetup(hasEntries: Boolean): DeviceAuthPrep {
        if (hasEntries) {
            // 有条目却无包裹：绝不生成新 DEK 孤儿化旧数据
            _uiState.update {
                it.copy(
                    deviceAuth = it.deviceAuth.copy(
                        bound = false, authState = VaultAuthState.BROKEN
                    )
                )
            }
            showAlert("保险库绑定已失效，只能重置后用加密备份恢复", isBottom = true)
            return DeviceAuthPrep.Handled
        }
        val dek = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        return try {
            val cipher = withContext(Dispatchers.IO) {
                DeviceKeyManager.createFreshKey()
                DeviceKeyManager.newEncryptCipher()
            }
            AesGcmCipher.wipe(pendingDekForWrap)
            pendingDekForWrap = dek
            pendingUnlockEvent = SecurityEventType.UNLOCK_SUCCESS_DEVICE
            setPendingCrypto(
                PendingAuthPurpose.FRESH_SETUP_WRAP, cipher,
                allowDeviceCredential = true,
                title = "创建保险库",
                subtitle = "验证指纹或锁屏密码绑定本机，之后用它解锁"
            )
        } catch (_: Exception) {
            AesGcmCipher.wipe(dek)
            withContext(Dispatchers.IO) { DeviceKeyManager.deleteKey() }
            showAlert("创建保险库失败，请确认已设置锁屏密码后重试", isBottom = true)
            DeviceAuthPrep.Handled
        }
    }

    /**
     * 旧路径已拿到 DEK：立即弹指纹/锁屏认证 v2 包裹完成过渡（取消保留旧包裹
     * 下次重试、不进入）；设备认证不可用时本次紧急进入并保留旧包裹。
     * 调用方负责清零传入的 dek（本函数内部复制）。
     */
    private suspend fun beginTransitionWrap(
        dek: ByteArray,
        unlockEvent: SecurityEventType
    ) {
        val deviceAvailable =
            BiometricAuthHelper.canAuthenticateDeviceCrypto(getApplication())
        if (DeviceAuthPolicy.decideTransition(deviceAvailable) ==
            TransitionDecision.ENTER_LEGACY_EMERGENCY
        ) {
            showAlert(
                "当前无法绑定指纹/锁屏密码（${BiometricAuthHelper
                    .deviceAuthUnavailableMessage(getApplication())}），" +
                    "本次先进入，下次解锁再完成一次性过渡",
                isBottom = true, durationMs = 6000L
            )
            enterWithDek(dek, unlockEvent)
            refreshDeviceAuthState()
            return
        }
        try {
            val cipher = withContext(Dispatchers.IO) {
                DeviceKeyManager.createFreshKey()
                DeviceKeyManager.newEncryptCipher()
            }
            AesGcmCipher.wipe(pendingDekForWrap)
            pendingDekForWrap = dek.copyOf()
            pendingUnlockEvent = unlockEvent
            setPendingCrypto(
                PendingAuthPurpose.TRANSITION_WRAP, cipher,
                allowDeviceCredential = true,
                title = "绑定指纹和锁屏密码",
                subtitle = "再验证一次指纹或锁屏密码完成一次性过渡，之后只用它解锁"
            )
            // 通知界面续弹 CryptoObject 弹窗
            _uiState.update {
                it.copy(
                    deviceAuth = it.deviceAuth.copy(
                        promptRequest = it.deviceAuth.promptRequest + 1
                    )
                )
            }
        } catch (_: Exception) {
            // 绑定技术失败不锁人：保留旧包裹本次进入，下次解锁重试过渡
            withContext(Dispatchers.IO) { DeviceKeyManager.deleteKey() }
            showAlert(
                "绑定指纹/锁屏密码失败，本次先进入，下次解锁再完成一次性过渡",
                isBottom = true, durationMs = 5000L
            )
            enterWithDek(dek, unlockEvent)
            refreshDeviceAuthState()
        }
    }

    /** CryptoObject 认证成功：按待处理目的真解封/包裹 DEK */
    fun completeDeviceAuth(authorizedCipher: Cipher) {
        val purpose = pendingPurpose ?: return
        val wrapped = pendingWrappedDek
        val dekVersion = pendingDekVersion
        val dekForWrap = pendingDekForWrap
        val unlockEvent = pendingUnlockEvent
        pendingPurpose = null
        pendingCipher = null
        pendingWrappedDek = null
        pendingDekForWrap = null
        pendingUnlockEvent = null
        viewModelScope.launch {
            var dek: ByteArray? = null
            try {
                when (purpose) {
                    PendingAuthPurpose.UNLOCK,
                    PendingAuthPurpose.EXPORT_REAUTH -> {
                        if (wrapped == null) throw IllegalStateException("包裹缺失")
                        dek = withContext(Dispatchers.IO) {
                            DeviceKeyManager.unwrapDekWithAuthorizedCipher(
                                authorizedCipher, wrapped, dekVersion
                            )
                        }
                        if (purpose == PendingAuthPurpose.UNLOCK) {
                            if (enterWithDek(
                                    dek, SecurityEventType.UNLOCK_SUCCESS_DEVICE
                                )
                            ) {
                                // v2 已成功解封，才清除旧路径残留
                                cleanupLegacyResidue()
                                refreshDeviceAuthState()
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    cryptoDialog = CryptoDialogState(
                                        isOpen = true, mode = CryptoDialogMode.EXPORT
                                    )
                                )
                            }
                        }
                    }
                    PendingAuthPurpose.LEGACY_V1_UNLOCK -> {
                        if (wrapped == null) throw IllegalStateException("包裹缺失")
                        dek = withContext(Dispatchers.IO) {
                            BiometricKeyManager.unwrapDekWithAuthorizedCipher(
                                authorizedCipher, wrapped, dekVersion
                            )
                        }
                        beginTransitionWrap(
                            dek, SecurityEventType.UNLOCK_SUCCESS_BIOMETRIC
                        )
                    }
                    PendingAuthPurpose.TRANSITION_WRAP,
                    PendingAuthPurpose.FRESH_SETUP_WRAP,
                    PendingAuthPurpose.REBIND_WRAP -> {
                        if (dekForWrap == null) throw IllegalStateException("DEK 缺失")
                        dek = dekForWrap
                        val meta = withContext(Dispatchers.IO) {
                            db.vaultDao().getVaultMeta()
                        }
                        val now = System.currentTimeMillis()
                        val base = meta ?: VaultMetaEntity(
                            createdAt = now, updatedAt = now
                        )
                        val (wrappedV2, iv) = withContext(Dispatchers.IO) {
                            DeviceKeyManager.wrapDekWithAuthorizedCipher(
                                authorizedCipher, dek, base.dekVersion
                            )
                        }
                        // 单次 upsert 原子完成：写 v2 包裹 + 清旧主密码字段
                        withContext(Dispatchers.IO) {
                            db.vaultDao().upsertVaultMeta(
                                base.copy(
                                    kdfAlgorithm = null,
                                    kdfParamsJson = null,
                                    masterSalt = null,
                                    wrappedDekByMaster = null,
                                    wrappedDekByMasterIv = null,
                                    wrappedDekByDevice = wrappedV2,
                                    wrappedDekByDeviceIv = iv,
                                    createdAt = if (base.createdAt > 0L) {
                                        base.createdAt
                                    } else {
                                        now
                                    },
                                    updatedAt = now
                                )
                            )
                        }
                        // v2 包裹已持久化，才清除其余旧路径
                        check(
                            DeviceAuthPolicy.shouldClearLegacyWraps(
                                v2WrapPersisted = true
                            )
                        )
                        cleanupLegacyResidue()
                        refreshDeviceAuthState()
                        when (purpose) {
                            PendingAuthPurpose.REBIND_WRAP -> {
                                recordSecurityEvent(
                                    SecurityEventType.DEVICE_AUTH_BOUND
                                )
                                showAlert("已重新绑定指纹和锁屏密码", isBottom = true)
                            }
                            PendingAuthPurpose.TRANSITION_WRAP -> {
                                recordSecurityEvent(
                                    SecurityEventType.LEGACY_TRANSITION_COMPLETED
                                )
                                showAlert(
                                    "过渡完成，之后只用指纹和锁屏密码解锁。" +
                                        "请务必导出加密备份：取消锁屏或换机只能靠备份恢复",
                                    isBottom = true, durationMs = 6000L
                                )
                                enterWithDek(
                                    dek,
                                    unlockEvent
                                        ?: SecurityEventType.UNLOCK_SUCCESS_DEVICE
                                )
                            }
                            else -> {
                                recordSecurityEvent(
                                    SecurityEventType.DEVICE_AUTH_BOUND
                                )
                                showAlert(
                                    "保险库已创建，用指纹或锁屏密码解锁。" +
                                        "请务必导出加密备份：取消锁屏或换机只能靠备份恢复",
                                    isBottom = true, durationMs = 6000L
                                )
                                enterWithDek(
                                    dek, SecurityEventType.UNLOCK_SUCCESS_DEVICE
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                when (purpose) {
                    PendingAuthPurpose.UNLOCK -> {
                        if (DeviceKeyManager.isKeyInvalidated(e)) {
                            val meta = withContext(Dispatchers.IO) {
                                db.vaultDao().getVaultMeta()
                            }
                            onBoundKeyInvalidated(meta)
                        } else {
                            recordSecurityEvent(
                                SecurityEventType.UNLOCK_FAILED, "method=device"
                            )
                            showAlert(
                                DeviceAuthPolicy.failureMessage(
                                    DeviceAuthFailureKind.UNKNOWN
                                ),
                                isBottom = true
                            )
                        }
                    }
                    PendingAuthPurpose.LEGACY_V1_UNLOCK -> {
                        if (BiometricKeyManager.isKeyInvalidated(e)) {
                            withContext(Dispatchers.IO) {
                                BiometricKeyManager.deleteKey()
                            }
                            recordSecurityEvent(
                                SecurityEventType.BIOMETRIC_INVALIDATED
                            )
                            showAlert(
                                "指纹信息已变更，请用旧主密码完成一次性过渡",
                                isBottom = true, durationMs = 4000L
                            )
                        } else {
                            showAlert(
                                "指纹验证未通过，请用旧主密码完成一次性过渡",
                                isBottom = true
                            )
                        }
                        openLegacyMasterDialog()
                    }
                    PendingAuthPurpose.TRANSITION_WRAP,
                    PendingAuthPurpose.FRESH_SETUP_WRAP -> {
                        // 包裹失败：删半成品 v2 密钥，旧包裹/数据原样保留可重试
                        withContext(Dispatchers.IO) { DeviceKeyManager.deleteKey() }
                        refreshDeviceAuthState()
                        showAlert(
                            if (purpose == PendingAuthPurpose.TRANSITION_WRAP) {
                                "过渡未完成，旧数据保留完好，点击屏幕可重试"
                            } else {
                                "创建保险库失败，点击屏幕可重试"
                            },
                            isBottom = true, durationMs = 4500L
                        )
                    }
                    PendingAuthPurpose.REBIND_WRAP -> {
                        _uiState.update {
                            it.copy(
                                deviceAuth = it.deviceAuth.copy(
                                    bound = false,
                                    authState = VaultAuthState.BROKEN
                                )
                            )
                        }
                        showAlert(
                            "重新绑定失败，请勿锁定应用，在设置中重试绑定",
                            isBottom = true, durationMs = 5000L
                        )
                    }
                    PendingAuthPurpose.EXPORT_REAUTH -> {
                        recordSecurityEvent(
                            SecurityEventType.BACKUP_REAUTH_FAILED, "method=device"
                        )
                        if (DeviceKeyManager.isKeyInvalidated(e)) {
                            _uiState.update {
                                it.copy(
                                    deviceAuth = it.deviceAuth.copy(
                                        bound = false,
                                        authState = VaultAuthState.BROKEN
                                    )
                                )
                            }
                            showAlert(
                                "设备认证绑定已失效，请先在设置中重新绑定再导出",
                                isBottom = true, durationMs = 5000L
                            )
                        } else {
                            showAlert("验证未通过，无法导出备份", isBottom = true)
                        }
                    }
                }
            } finally {
                AesGcmCipher.wipe(dek)
                if (dekForWrap !== dek) AesGcmCipher.wipe(dekForWrap)
                _uiState.update {
                    it.copy(deviceAuth = it.deviceAuth.copy(isProcessing = false))
                }
            }
        }
    }

    /** CryptoObject 认证失败/取消：旧包裹一律保留，不回退主密码 */
    fun onDeviceAuthError(errorCode: Int) {
        val purpose = pendingPurpose ?: return
        clearPendingAuth()
        _uiState.update {
            it.copy(deviceAuth = it.deviceAuth.copy(isProcessing = false))
        }
        val kind = DeviceAuthPolicy.mapBiometricErrorCode(errorCode)
        viewModelScope.launch {
            when (purpose) {
                PendingAuthPurpose.LEGACY_V1_UNLOCK -> {
                    if (kind == DeviceAuthFailureKind.NEGATIVE_BUTTON) {
                        openLegacyMasterDialog()
                    } else {
                        if (kind != DeviceAuthFailureKind.USER_CANCELLED) {
                            recordSecurityEvent(
                                SecurityEventType.UNLOCK_FAILED, "method=biometric"
                            )
                        }
                        showAlert(
                            "指纹验证未完成，可重试或用旧主密码完成一次性过渡",
                            isBottom = true, durationMs = 4000L
                        )
                        openLegacyMasterDialog()
                    }
                }
                PendingAuthPurpose.TRANSITION_WRAP,
                PendingAuthPurpose.FRESH_SETUP_WRAP -> {
                    withContext(Dispatchers.IO) { DeviceKeyManager.deleteKey() }
                    refreshDeviceAuthState()
                    showAlert(
                        if (purpose == PendingAuthPurpose.TRANSITION_WRAP) {
                            "已取消过渡，旧数据保留完好，下次解锁再过渡"
                        } else {
                            "已取消创建保险库，点击屏幕可重试"
                        },
                        isBottom = true, durationMs = 4500L
                    )
                }
                PendingAuthPurpose.REBIND_WRAP -> {
                    showAlert(
                        "已取消重新绑定，请勿锁定应用，在设置中重试绑定",
                        isBottom = true, durationMs = 5000L
                    )
                }
                PendingAuthPurpose.EXPORT_REAUTH -> {
                    if (kind != DeviceAuthFailureKind.USER_CANCELLED &&
                        kind != DeviceAuthFailureKind.NEGATIVE_BUTTON
                    ) {
                        recordSecurityEvent(
                            SecurityEventType.BACKUP_REAUTH_FAILED, "method=device"
                        )
                        showAlert("验证未通过，无法导出备份", isBottom = true)
                    }
                }
                PendingAuthPurpose.UNLOCK -> {
                    if (kind != DeviceAuthFailureKind.USER_CANCELLED &&
                        kind != DeviceAuthFailureKind.NEGATIVE_BUTTON
                    ) {
                        recordSecurityEvent(
                            SecurityEventType.UNLOCK_FAILED, "method=device"
                        )
                    }
                    showAlert(
                        DeviceAuthPolicy.failureMessage(kind),
                        isBottom = true, durationMs = 4000L
                    )
                }
            }
        }
    }

    /**
     * 旧 key_wrap 过渡第一步 UI 认证通过：以旧无认证 KEK 取得 DEK 后立即
     * v2 包裹并清除旧路径。已有主密码包裹或已绑定时拒绝，杜绝无认证解封。
     */
    fun onLegacyGateAuthenticated() {
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
            val hasKeyWrap = prefsRepo.getKeyWrap() != null
            val hasEntries = withContext(Dispatchers.IO) {
                db.vaultDao().hasActiveEntries()
            }
            if (authStateOf(meta, hasKeyWrap, hasEntries) !=
                VaultAuthState.LEGACY_KEYWRAP_TRANSITION
            ) {
                showAlert("请点击屏幕验证指纹或锁屏密码解锁", isBottom = true)
                refreshDeviceAuthState()
                return@launch
            }
            val wrap = prefsRepo.getKeyWrap()
            if (wrap == null) {
                showAlert("安全密钥缺失，只能重置后用加密备份恢复", isBottom = true)
                refreshDeviceAuthState()
                return@launch
            }
            var dek: ByteArray? = null
            try {
                dek = withContext(Dispatchers.IO) {
                    KeystoreEnvelopeManager.unwrapDek(wrap.wrappedDek, wrap.wrapIv)
                }
                beginTransitionWrap(dek, SecurityEventType.UNLOCK_SUCCESS_DEVICE)
            } catch (_: Exception) {
                showAlert("无法解密本地密码库，只能重置后用加密备份恢复", isBottom = true)
            } finally {
                AesGcmCipher.wipe(dek)
            }
        }
    }

    fun onLegacyGateUnavailable() {
        showAlert(
            BiometricAuthHelper.deviceAuthUnavailableMessage(getApplication()),
            isBottom = true, durationMs = 4500L
        )
    }

    fun onLegacyGateError() {
        showAlert("已取消验证，点击屏幕可重新完成一次性过渡", isBottom = true)
    }

    /** 打开一次性旧主密码过渡对话框（仅存量过渡期） */
    fun openLegacyMasterDialog() {
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
            if (!LegacyMasterPasswordEngine.hasLegacyMasterWrap(meta)) {
                showAlert("请点击屏幕验证指纹或锁屏密码解锁", isBottom = true)
                refreshDeviceAuthState()
                return@launch
            }
            _uiState.update {
                it.copy(
                    legacyTransition = it.legacyTransition.copy(
                        showDialog = true, errorMessage = null
                    )
                )
            }
        }
    }

    fun closeLegacyMasterDialog() {
        if (_uiState.value.legacyTransition.isProcessing) return
        _uiState.update {
            it.copy(
                legacyTransition = it.legacyTransition.copy(
                    showDialog = false, errorMessage = null
                )
            )
        }
    }

    /** 一次性旧主密码验证：解封 DEK 后立即过渡到指纹/锁屏绑定 */
    fun submitLegacyMasterPassword(password: CharArray) {
        if (_uiState.value.legacyTransition.isProcessing) {
            AesGcmCipher.wipe(password)
            return
        }
        _uiState.update {
            it.copy(
                legacyTransition = it.legacyTransition.copy(
                    isProcessing = true, errorMessage = null
                )
            )
        }
        viewModelScope.launch {
            var dek: ByteArray? = null
            try {
                val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
                dek = if (meta == null) {
                    null
                } else {
                    withContext(Dispatchers.Default) {
                        LegacyMasterPasswordEngine
                            .unwrapDekWithLegacyMasterPassword(password, meta)
                    }
                }
                if (dek == null) {
                    recordSecurityEvent(
                        SecurityEventType.UNLOCK_FAILED, "method=legacy_master"
                    )
                    _uiState.update {
                        it.copy(
                            legacyTransition = it.legacyTransition.copy(
                                isProcessing = false,
                                errorMessage = "旧主密码不正确"
                            )
                        )
                    }
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        legacyTransition = it.legacyTransition.copy(
                            showDialog = false, isProcessing = false,
                            errorMessage = null
                        )
                    )
                }
                beginTransitionWrap(dek, SecurityEventType.UNLOCK_SUCCESS_MASTER)
            } finally {
                AesGcmCipher.wipe(password)
                AesGcmCipher.wipe(dek)
            }
        }
    }

    /**
     * 设置中重新绑定：仅已解锁且绑定不健康时（过渡紧急进入/绑定损坏）。
     * 健康绑定不重建密钥，避免旧包裹失效；绑定不可停用——停用即无人能解锁。
     */
    suspend fun prepareRebindDeviceAuth(): DeviceAuthPrep {
        if (pendingCipher != null) return resumePendingDeviceAuth()
        if (!_uiState.value.isAuthPassed) {
            showAlert("请先解锁后再绑定指纹和锁屏密码", isBottom = true)
            return DeviceAuthPrep.Handled
        }
        if (_uiState.value.deviceAuth.bound) {
            showAlert("已绑定指纹和锁屏密码，无需重新绑定", isBottom = true)
            return DeviceAuthPrep.Handled
        }
        if (!BiometricAuthHelper.canAuthenticateDeviceCrypto(getApplication())) {
            showAlert(
                BiometricAuthHelper.deviceAuthUnavailableMessage(getApplication()),
                isBottom = true, durationMs = 4500L
            )
            return DeviceAuthPrep.Handled
        }
        val dek = vaultRepo.copyActiveDek()
        if (dek == null) {
            showAlert("密码库处于锁定状态，请解锁后重试", isBottom = true)
            return DeviceAuthPrep.Handled
        }
        return try {
            val cipher = withContext(Dispatchers.IO) {
                DeviceKeyManager.createFreshKey()
                DeviceKeyManager.newEncryptCipher()
            }
            AesGcmCipher.wipe(pendingDekForWrap)
            pendingDekForWrap = dek
            _uiState.update {
                it.copy(deviceAuth = it.deviceAuth.copy(isProcessing = true))
            }
            setPendingCrypto(
                PendingAuthPurpose.REBIND_WRAP, cipher,
                allowDeviceCredential = true,
                title = "重新绑定指纹和锁屏密码",
                subtitle = "验证指纹或锁屏密码绑定本机"
            )
        } catch (_: Exception) {
            AesGcmCipher.wipe(dek)
            showAlert("重新绑定失败，请勿锁定应用并重试", isBottom = true)
            DeviceAuthPrep.Handled
        }
    }

    fun requestResetVaultConfirm() {
        _uiState.update {
            it.copy(deviceAuth = it.deviceAuth.copy(showResetConfirm = true))
        }
    }

    fun dismissResetVaultConfirm() {
        _uiState.update {
            it.copy(deviceAuth = it.deviceAuth.copy(showResetConfirm = false))
        }
    }

    /**
     * 绑定损坏且无旧路径时重置保险库：删除本机旧数据与全部包裹/密钥，
     * 之后重新创建绑定并用加密备份恢复。仅 BROKEN 状态可执行。
     */
    fun resetVaultForBackupRecovery() {
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
            val hasKeyWrap = prefsRepo.getKeyWrap() != null
            val hasEntries = withContext(Dispatchers.IO) {
                db.vaultDao().hasActiveEntries()
            }
            val state = authStateOf(meta, hasKeyWrap, hasEntries)
            // 密钥失效型损坏在状态判定上仍是 DEVICE_BOUND，以界面标记为准
            val uiBroken = _uiState.value.deviceAuth.authState == VaultAuthState.BROKEN
            if (!DeviceAuthPolicy.resetAllowed(state) && !uiBroken) {
                showAlert("当前绑定正常，无需重置保险库", isBottom = true)
                dismissResetVaultConfirm()
                refreshDeviceAuthState()
                return@launch
            }
            if (LegacyMasterPasswordEngine.hasLegacyMasterWrap(meta) || hasKeyWrap) {
                showAlert("仍有旧路径可过渡，无需重置保险库", isBottom = true)
                dismissResetVaultConfirm()
                refreshDeviceAuthState()
                return@launch
            }
            withContext(Dispatchers.IO) {
                db.vaultDao().replaceAllData(emptyList(), emptyList())
                val now = System.currentTimeMillis()
                db.vaultDao().upsertVaultMeta(
                    VaultMetaEntity(createdAt = now, updatedAt = now)
                )
                DeviceKeyManager.deleteKey()
                EntryKeyManager.deleteKey()
                BiometricKeyManager.deleteKey()
                KeystoreEnvelopeManager.deleteLegacyKey()
            }
            prefsRepo.clearKeyWrap()
            prefsRepo.clearLegacyMasterPrefs()
            dismissResetVaultConfirm()
            refreshDeviceAuthState()
            showAlert(
                "已重置保险库，请验证指纹或锁屏密码创建后，从加密备份恢复",
                isBottom = true, durationMs = 6000L
            )
        }
    }

    /** 进入保险库；返回是否真正进入（迁移校验失败时为 false）。调用方须已完成认证 */
    private suspend fun enterWithDek(
        dek: ByteArray,
        unlockEvent: SecurityEventType? = null
    ): Boolean {
        // 迁移校验必须在 AAD 渐进重加密（改密文）之前完成
        val verifyOk = withContext(Dispatchers.IO) {
            MigrationGuard.verifyAfterUnlock(getApplication())
        }
        if (!verifyOk) {
            showAlert("数据迁移校验未通过，已保留旧库备份，请勿卸载并联系处理", isBottom = true)
            return false
        }
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        val notes = vaultRepo.unlockWithDek(dek)
        if (unlockEvent != null) recordSecurityEvent(unlockEvent)
        val stash = pendingFlowStash
        pendingFlowStash = null
        val newDrawer = (stash?.editorDraft != null && stash.editingNoteId == null) ||
            (_uiState.value.isEditorOpen && _uiState.value.editingNoteId == null)
        _uiState.update {
            it.copy(
                isAuthPassed = true,
                isAutoLocked = false,
                notes = notes,
                categories = vaultRepo.categories.value,
                // v2.1.4：恢复锁定/进程回收前的导入/编辑流程（无暂存时保持原样）
                activeTab = stash?.activeTab ?: it.activeTab,
                cryptoDialog = stash?.cryptoDialog ?: it.cryptoDialog,
                isEditorOpen = if (stash?.editorDraft != null) true else it.isEditorOpen,
                editingNoteId = stash?.editingNoteId ?: it.editingNoteId,
                editorDraft = stash?.editorDraft ?: it.editorDraft,
                deviceAuth = it.deviceAuth.copy(
                    bound = DeviceKeyManager.isV2Wrap(meta?.wrappedDekByDevice) &&
                        DeviceKeyManager.keyExists()
                ),
                vaultCreatedAt = meta?.createdAt ?: it.vaultCreatedAt
            )
        }
        autoLock.onUnlocked(newDrawer)
        if (stash?.fromDisk == true) {
            showAlert("已恢复未完成的导入，输入备份密码即可继续", isBottom = true, durationMs = 4500L)
        }
        return true
    }

    // ---- 阶段9：安全事件（只记事件类型/计数 detail/时间，不记秘密）----

    /**
     * 记录一条安全事件：detail 先经 SecurityEventSanitizer 过滤再落盘，
     * 仅保留最近 500 条；解锁态下同步刷新界面事件列表。
     * 记录失败绝不影响解锁/导出等主流程（吞掉异常）。
     */
    private fun recordSecurityEvent(type: SecurityEventType, detail: String = "") {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    db.vaultDao().insertSecurityEvent(
                        SecurityEventEntity(
                            type = type.name,
                            detail = SecurityEventSanitizer.sanitizeDetail(detail),
                            createdAt = System.currentTimeMillis()
                        )
                    )
                    db.vaultDao().pruneSecurityEvents()
                }
                loadSecurityEvents()
            }
        }
    }

    /** 安全中心打开时调用：记一条检测事件（detail 为评分计数），并刷新列表 */
    fun refreshSecurityEvents(detail: String) {
        recordSecurityEvent(SecurityEventType.SECURITY_SCAN, detail)
    }

    /** 加载最近安全事件到界面状态；锁定态不持有事件列表 */
    private suspend fun loadSecurityEvents() {
        val records = withContext(Dispatchers.IO) {
            db.vaultDao().getRecentSecurityEvents().map { entity ->
                SecurityEventRecord(
                    id = entity.id,
                    type = runCatching {
                        SecurityEventType.valueOf(entity.type)
                    }.getOrNull(),
                    typeName = entity.type,
                    detail = entity.detail,
                    createdAt = entity.createdAt
                )
            }
        }
        _uiState.update { state ->
            if (state.isAuthPassed) state.copy(securityEvents = records) else state
        }
    }

    /**
     * 锁定：内存 DEK 与明文列表清零，锁定界面不保留任何敏感内容。
     * v2.1.4：进行中的导入/编辑流程（选好的加密文件、已填表单、编辑草稿）
     * 暂存内存，解锁后恢复——切出去找备份密码回来不用重新导入。
     * 导出流程不暂存（导出前重新验证必须重走）；暂存不落盘，
     * 加密导入载荷的进程回收恢复走 PendingImportStore（仅密文）。
     */
    fun lockApp(isAutoLocked: Boolean) {
        val stBeforeLock = _uiState.value
        val dialog = stBeforeLock.cryptoDialog
        val stashDialog = if (
            dialog.isOpen && dialog.mode in setOf(
                CryptoDialogMode.IMPORT,
                CryptoDialogMode.STRATUM_IMPORT,
                CryptoDialogMode.SMART_IMPORT,
                CryptoDialogMode.SMART_CONVERT,
                CryptoDialogMode.SMART_CONVERT_CONFIRM
            )
        ) dialog.copy(isProcessing = false) else null
        if (stashDialog != null || stBeforeLock.isEditorOpen) {
            pendingFlowStash = PendingFlowStash(
                cryptoDialog = stashDialog,
                editorDraft = if (stBeforeLock.isEditorOpen) {
                    stBeforeLock.editorDraft
                } else {
                    null
                },
                editingNoteId = stBeforeLock.editingNoteId,
                activeTab = stBeforeLock.activeTab
            )
        }
        if (isAutoLocked && _uiState.value.isAuthPassed) {
            recordSecurityEvent(SecurityEventType.AUTO_LOCKED)
        }
        clearPendingAuth()
        pendingExportContent = null
        autoLock.onLockedCleanup()
        viewModelScope.launch { vaultRepo.lockAndWipeMemory() }
        _uiState.update {
            it.copy(
                isAuthPassed = false,
                isAutoLocked = isAutoLocked,
                notes = emptyList(),
                securityEvents = emptyList(),
                categories = emptyList(),
                visiblePasswordIds = emptySet(),
                isEditorOpen = false,
                editingNoteId = null,
                editorDraft = null,
                deleteConfirmNoteId = null,
                showAboutDialog = false,
                cryptoDialog = CryptoDialogState(),
                legacyTransition = LegacyTransitionState(),
                deviceAuth = it.deviceAuth.copy(
                    isProcessing = false, showResetConfirm = false
                )
            )
        }
    }

    /** 回前台：后台超时锁定，或未超时重排无操作计时（见 AutoLockCoordinator） */
    fun onAppForeground() {
        val st = _uiState.value
        autoLock.onAppForeground(
            isAuthenticated = st.isAuthPassed,
            isNewEntryDrawerOpen = st.isEditorOpen && st.editingNoteId == null
        )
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
                editorDraft = null,
            )
        }
        autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
    }

    /**
     * 设置详情页密码显隐（幂等）：显示前 UI 层先经指纹/锁屏门控，
     * 验证回调里直接置 true，避免验证期间状态变化时 toggle 误隐藏；
     * 隐藏不需要验证。
     */
    fun setPasswordVisible(id: Long, visible: Boolean) {
        _uiState.update { state ->
            val next = if (visible) state.visiblePasswordIds + id
            else state.visiblePasswordIds - id
            state.copy(visiblePasswordIds = next)
        }
        // 阶段4：查看密码记为最近使用
        if (visible) markNoteUsed(id)
    }

    // ---- 阶段4 第一页：收藏 / 最近使用 / 分类管理 / 排序 ----

    fun setNoteFavorite(id: Long, favorite: Boolean) {
        viewModelScope.launch {
            runCatching { vaultRepo.setFavorite(id, favorite) }
                .onFailure { showAlert("收藏状态保存失败", isBottom = true) }
        }
    }

    fun markNoteUsed(id: Long) {
        viewModelScope.launch { runCatching { vaultRepo.markUsed(id) } }
    }

    fun createCategory(name: String) {
        viewModelScope.launch {
            val ok = runCatching { vaultRepo.createCategory(name) }.getOrDefault(false)
            showAlert(
                if (ok) "分类已创建" else "分类已存在或名称为空",
                isBottom = true
            )
        }
    }

    fun renameCategory(oldName: String, newName: String) {
        viewModelScope.launch {
            val ok = runCatching { vaultRepo.renameCategory(oldName, newName) }
                .getOrDefault(false)
            showAlert(
                if (ok) "分类已重命名" else "重命名失败：名称为空或已存在",
                isBottom = true
            )
        }
    }

    fun deleteCategory(name: String) {
        viewModelScope.launch {
            val ok = runCatching { vaultRepo.deleteCategory(name) }.getOrDefault(false)
            showAlert(
                if (ok) "分类已删除，条目已归入未分类" else "该分类不能删除",
                isBottom = true
            )
        }
    }

    /** 浮生页多选批量改分类（目标分类不存在时仓库层自动创建） */
    fun batchChangeCategory(ids: Set<Long>, categoryName: String) {
        if (ids.isEmpty() || categoryName.isBlank()) return
        viewModelScope.launch {
            val count = runCatching {
                vaultRepo.batchChangeCategory(ids, categoryName)
            }.getOrDefault(0)
            showAlert(
                if (count > 0) {
                    "已将 $count 条改为「${categoryName.trim()}」分类"
                } else {
                    "批量改分类失败，请重试"
                },
                isBottom = true
            )
        }
    }

    fun setPasswordSortMode(modeName: String) {
        updateSettings { it.copy(passwordSortMode = modeName) }
    }

    fun openEditor(noteId: Long? = null) {
        val notesSnapshot = _uiState.value.notes
        val targetNote = noteId?.let { id -> notesSnapshot.find { it.id == id } }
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
            iconBase64 = targetNote?.iconBase64,
            iconId = targetNote?.iconId,
            tagsInput = targetNote?.tags?.joinToString("，") ?: "",
            isFavorite = targetNote?.isFavorite ?: false
        )
        _uiState.update {
            it.copy(
                isEditorOpen = true,
                editingNoteId = noteId,
                editorDraft = initialDraft,
            )
        }
        autoLock.onSceneChanged(_uiState.value.isAuthPassed, noteId == null)
    }

    /** 从图标库选择应用/公司后新建：预填标题与分类，卡片图标按标题自动匹配 */
    fun openEditorWithBrand(title: String, category: String, iconId: Int? = null) {
        openEditor(null)
        _uiState.update { state ->
            val draft = state.editorDraft ?: return@update state
            state.copy(
                editorDraft = draft.copy(
                    title = title,
                    selectedCategory = category.ifBlank { draft.selectedCategory },
                    iconId = iconId
                )
            )
        }
    }

    /** 从图标包选择图标后新建：预填标题/分类，图标以自定义图标存入条目随备份保存 */
    fun openEditorWithImportedIcon(title: String, category: String, iconBase64: String?) {
        openEditor(null)
        _uiState.update { state ->
            val draft = state.editorDraft ?: return@update state
            state.copy(
                editorDraft = draft.copy(
                    title = title,
                    selectedCategory = category.ifBlank { draft.selectedCategory },
                    iconBase64 = iconBase64,
                    iconId = null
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
                editorDraft = null,
            )
        }
        autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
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
                    editorDraft = null,
                )
            }
            autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
            showAlert("已保存", isBottom = true)
        }
    }

    // ---- 阶段6：密码历史 ----

    fun restorePasswordHistory(itemId: Long, historyId: Long) {
        viewModelScope.launch {
            val ok = runCatching {
                vaultRepo.restorePasswordHistory(itemId, historyId)
            }.getOrDefault(false)
            showAlert(
                if (ok) "已恢复历史密码，当前密码已留存" else "恢复失败，请重试",
                isBottom = true
            )
        }
    }

    fun deletePasswordHistory(itemId: Long, historyId: Long) {
        viewModelScope.launch {
            runCatching { vaultRepo.deletePasswordHistory(itemId, historyId) }
                .onSuccess { showAlert("已删除该条历史", isBottom = true) }
                .onFailure { showAlert("删除失败，请重试", isBottom = true) }
        }
    }

    fun clearPasswordHistory(itemId: Long) {
        viewModelScope.launch {
            runCatching { vaultRepo.clearPasswordHistory(itemId) }
                .onSuccess { showAlert("密码历史已清空", isBottom = true) }
                .onFailure { showAlert("清空失败，请重试", isBottom = true) }
        }
    }


    /** 阶段5/6：保存扩展资产/动态密钥（payload 整包加密落盘，见 VaultCryptoMapper） */
    fun saveAsset(asset: PassNoteDto) {
        viewModelScope.launch {
            runCatching { vaultRepo.upsertNote(asset) }
                .onSuccess {
                    hasActiveEntriesCached = true
                    showAlert("已保存", isBottom = true)
                }
                .onFailure { showAlert("保存失败，请重试", isBottom = true) }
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
                    editorDraft = null,
                )
            }
            autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
            showAlert("已删除", isBottom = true)
        }
    }

    private var entryAutoUnlockInFlight = false

    /**
     * 进软件验证开关。关闭：已解锁态下用 EntryKeyManager（Keystore 无认证
     * 密钥）包裹 DEK 存 DataStore，之后打开应用直接进入；敏感查看/复制
     * 仍走指纹/锁屏门控。开启：立即删除无认证包裹与密钥，恢复 v2 真解封。
     */
    fun setEntryAuthEnabled(enabled: Boolean) {
        viewModelScope.launch {
            try {
                if (enabled) {
                    prefsRepo.clearEntryWrap()
                    withContext(Dispatchers.IO) { EntryKeyManager.deleteKey() }
                    prefsRepo.updateSettings { it.copy(entryAuthEnabled = true) }
                    showAlert("已开启进软件验证，打开应用需验证指纹或锁屏密码", isBottom = true)
                } else {
                    val dek = vaultRepo.copyActiveDek()
                    if (dek == null) {
                        showAlert("请先解锁后再关闭进软件验证", isBottom = true)
                        return@launch
                    }
                    try {
                        val (wrapped, iv) = withContext(Dispatchers.IO) {
                            EntryKeyManager.wrapDek(dek)
                        }
                        prefsRepo.saveEntryWrap(wrapped, iv)
                    } finally {
                        AesGcmCipher.wipe(dek)
                    }
                    prefsRepo.updateSettings { it.copy(entryAuthEnabled = false) }
                    showAlert(
                        "已关闭进软件验证：打开应用直接进入，查看/复制敏感内容仍需验证",
                        isBottom = true, durationMs = 4500L
                    )
                }
            } catch (_: Exception) {
                showAlert("设置失败，请重试", isBottom = true)
            }
        }
    }

    /** 入口验证关闭时自动解封进入（启动/自动锁定后回前台调用，防重入） */
    fun tryEntryAutoUnlock() {
        val st = _uiState.value
        if (st.settings.entryAuthEnabled || st.isAuthPassed ||
            !st.isMigrationReady || entryAutoUnlockInFlight
        ) return
        entryAutoUnlockInFlight = true
        viewModelScope.launch {
            try {
                val wrap = prefsRepo.getEntryWrap() ?: return@launch
                val dek = withContext(Dispatchers.IO) {
                    EntryKeyManager.unwrapDek(wrap.first, wrap.second)
                }
                try {
                    enterWithDek(dek, null)
                } finally {
                    AesGcmCipher.wipe(dek)
                }
            } catch (_: Exception) {
                showAlert("自动进入失败，请验证指纹或锁屏密码解锁", isBottom = true)
            } finally {
                entryAutoUnlockInFlight = false
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val before = _uiState.value.settings
        viewModelScope.launch {
            prefsRepo.updateSettings(transform)
            // 自动锁定时长变更即时重排计时（不等下一次触摸）
            val after = transform(before)
            if (after.autoLockSeconds != before.autoLockSeconds &&
                _uiState.value.isAuthPassed
            ) {
                autoLock.inactivityTimeoutSeconds = after.autoLockSeconds
                autoLock.onSceneChanged(true, false)
            }
        }
    }

    fun openCryptoDialog(mode: CryptoDialogMode, rawPayload: String = "") {
        _uiState.update {
            it.copy(
                cryptoDialog = CryptoDialogState(
                    isOpen = true, mode = mode, importRawPayload = rawPayload,
                    // 智能转换确认页返回修改时保留已粘贴文本
                    smartText = if (mode == CryptoDialogMode.SMART_CONVERT) {
                        it.cryptoDialog.smartText
                    } else {
                        ""
                    }
                )
            )
        }
    }

    // v2.1.4 表单状态（内存）：切后台/锁定恢复不丢，关闭弹窗即清
    fun updateCryptoFormPassword(value: String) {
        _uiState.update {
            it.copy(cryptoDialog = it.cryptoDialog.copy(formPassword = value))
        }
    }

    fun updateCryptoFormPasswordConfirm(value: String) {
        _uiState.update {
            it.copy(
                cryptoDialog = it.cryptoDialog.copy(formPasswordConfirm = value)
            )
        }
    }

    fun updateCryptoSmartText(value: String) {
        _uiState.update {
            it.copy(cryptoDialog = it.cryptoDialog.copy(smartText = value))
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

    /** 用户主动关闭：流程结束，内存暂存与磁盘密文暂存一并清除 */
    fun closeCryptoDialog() {
        pendingStratumBytes = null
        pendingFlowStash = pendingFlowStash?.copy(cryptoDialog = null)
        clearPendingImportStore()
        _uiState.update { it.copy(cryptoDialog = CryptoDialogState()) }
    }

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
        val fileName = _uiState.value.cryptoDialog.discoveredFileName
        if (uriStr.isBlank()) {
            showAlert("读取文件失败", isBottom = true)
            return
        }
        viewModelScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    PublicBackupStorage.readBackupText(
                        context, android.net.Uri.parse(uriStr)
                    )
                }
                openImportPrecheck(raw, fileName)
            } catch (_: Exception) {
                showAlert("读取文件失败", isBottom = true)
            }
        }
    }

    // ---- 导出前重新验证（指纹 / 锁屏密码 CryptoObject）----

    /** 打开导出流程：必须先经指纹/锁屏重新验证，再设置独立备份密码 */
    fun openExportReauth() {
        if (!_uiState.value.isAuthPassed) {
            showAlert("请先解锁后再导出备份", isBottom = true)
            return
        }
        _uiState.update {
            it.copy(
                cryptoDialog = CryptoDialogState(
                    isOpen = true, mode = CryptoDialogMode.EXPORT_REAUTH
                )
            )
        }
    }

    /** 导出前设备认证准备：v2 CryptoObject 解封校验（DEK 用后清零，不进新会话） */
    suspend fun prepareDeviceReauth(): DeviceAuthPrep {
        if (pendingCipher != null) return resumePendingDeviceAuth()
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        val wrapped = meta?.wrappedDekByDevice
        val iv = meta?.wrappedDekByDeviceIv
        if (meta == null || wrapped == null || iv == null ||
            !DeviceKeyManager.isV2Wrap(wrapped) || !DeviceKeyManager.keyExists()
        ) {
            showAlert(
                "尚未绑定指纹和锁屏密码，请先在设置中重新绑定再导出",
                isBottom = true, durationMs = 4500L
            )
            return DeviceAuthPrep.Handled
        }
        if (!BiometricAuthHelper.canAuthenticateDeviceCrypto(getApplication())) {
            showAlert(
                BiometricAuthHelper.deviceAuthUnavailableMessage(getApplication()),
                isBottom = true, durationMs = 4500L
            )
            return DeviceAuthPrep.Handled
        }
        return try {
            val cipher = withContext(Dispatchers.IO) {
                DeviceKeyManager.newDecryptCipher(iv)
            }
            pendingWrappedDek = wrapped
            pendingDekVersion = meta.dekVersion
            setPendingCrypto(
                PendingAuthPurpose.EXPORT_REAUTH, cipher,
                allowDeviceCredential = true,
                title = "导出前重新验证",
                subtitle = "验证指纹或锁屏密码以导出加密备份"
            )
        } catch (e: Exception) {
            if (DeviceKeyManager.isKeyInvalidated(e)) {
                recordSecurityEvent(SecurityEventType.BIOMETRIC_INVALIDATED)
                _uiState.update {
                    it.copy(
                        deviceAuth = it.deviceAuth.copy(
                            bound = false, authState = VaultAuthState.BROKEN
                        )
                    )
                }
                showAlert(
                    "设备认证绑定已失效，请先在设置中重新绑定再导出",
                    isBottom = true, durationMs = 5000L
                )
            } else {
                showAlert("验证不可用，无法导出备份", isBottom = true)
            }
            DeviceAuthPrep.Handled
        }
    }

    /**
     * 生成 v3 加密备份并经 SAF 由用户选择保存位置（不再写公共 Documents；
     * 无自动云备份）。[onCreateFile] 负责拉起系统文件创建器。
     */
    fun prepareExportBackup(
        password: String,
        onCreateFile: (suggestedName: String) -> Unit
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = true))
            }
            val pwdChars = password.toCharArray()
            try {
                val notesSnapshot = _uiState.value.notes
                val payload = withContext(Dispatchers.Default) {
                    BackupCryptoService.exportModernBackup(notesSnapshot, pwdChars)
                }
                val stamp = java.text.SimpleDateFormat(
                    "yyyyMMdd-HHmm", java.util.Locale.US
                ).format(java.util.Date())
                val fileName = "AGSD-backup-$stamp.laclave"
                exportPayloadMutex.withLock {
                    pendingExportContent = payload
                    pendingExportItemCount = notesSnapshot.size
                }
                autoLock.isSystemIntentActive = true
                onCreateFile(fileName)
            } catch (e: Exception) {
                recordSecurityEvent(SecurityEventType.BACKUP_EXPORT_FAILED)
                showAlert("导出失败: ${e.message ?: "加密异常"}", isBottom = true)
                _uiState.update {
                    it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = false))
                }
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
        val itemCount = pendingExportItemCount
        pendingExportItemCount = 0
        _uiState.update { it.copy(cryptoDialog = CryptoDialogState()) }
        when {
            success -> {
                viewModelScope.launch {
                    prefsRepo.updateSettings {
                        it.copy(lastBackupAt = System.currentTimeMillis())
                    }
                }
                recordSecurityEvent(
                    SecurityEventType.BACKUP_EXPORTED, "items=$itemCount,version=3"
                )
                showAlert(
                    "已加密导出至自选位置 🔒 请确认该位置为本地存储并妥善保管备份密码",
                    isBottom = true, durationMs = 6000L
                )
            }
            errorMsg != null -> {
                recordSecurityEvent(SecurityEventType.BACKUP_EXPORT_FAILED)
                showAlert(errorMsg, isBottom = true)
            }
            else -> showAlert("已取消导出，未写入任何文件", isBottom = true)
        }
    }

    // ---- 阶段8：恢复预检预览 + 原子恢复 ----

    /**
     * 打开恢复预检：先校验格式/版本/KDF 参数/校验和并预览条目数，
     * 预检不通过直接拒绝（不要求输入备份密码，不触碰现有保险库）。
     */
    fun openImportPrecheck(rawPayload: String, fileName: String = "") {
        when (val pre = BackupCryptoService.precheck(rawPayload)) {
            is BackupPrecheckResult.Valid -> {
                // 密文载荷暂存私有目录：进程被回收后解锁即可继续，不用重选文件
                viewModelScope.launch(Dispatchers.IO) {
                    PendingImportStore.saveBackup(
                        getApplication(), rawPayload, fileName, RestoreMode.MERGE
                    )
                }
                _uiState.update {
                it.copy(
                    cryptoDialog = CryptoDialogState(
                        isOpen = true,
                        mode = CryptoDialogMode.IMPORT,
                        importRawPayload = rawPayload,
                        importFileName = fileName,
                        precheckInfo = pre.info
                    )
                )
                }
            }
            is BackupPrecheckResult.Invalid -> {
                clearPendingImportStore()
                _uiState.update {
                it.copy(
                    cryptoDialog = CryptoDialogState(
                        isOpen = true,
                        mode = CryptoDialogMode.IMPORT,
                        importFileName = fileName,
                        precheckError = pre.message
                    )
                )
                }
            }
        }
    }

    fun setRestoreMode(mode: RestoreMode) {
        _uiState.update {
            it.copy(cryptoDialog = it.cryptoDialog.copy(restoreMode = mode))
        }
        viewModelScope.launch(Dispatchers.IO) {
            PendingImportStore.updateRestoreMode(getApplication(), mode)
        }
    }

    /**
     * 执行恢复：解密+结构校验后，合并/完全替换均在单一事务内原子写入，
     * 失败回滚且现有保险库不被覆盖（见 VaultRepository.restoreImportedNotes）。
     */
    fun executeImportBackup(password: String) {
        val dialog = _uiState.value.cryptoDialog
        if (dialog.precheckError != null || dialog.importRawPayload.isEmpty()) return
        val raw = dialog.importRawPayload
        val mode = dialog.restoreMode
        viewModelScope.launch {
            _uiState.update {
                it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = true))
            }
            val pwdChars = password.toCharArray()
            try {
                val res = withContext(Dispatchers.Default) {
                    BackupCryptoService.importBackupSmart(raw, pwdChars)
                }
                val summary = vaultRepo.restoreImportedNotes(res.notes, mode)
                if (res.notes.isNotEmpty()) {
                    if (!hasCompletedFirstSetupCached) {
                        prefsRepo.markFirstSetupCompleted()
                        hasCompletedFirstSetupCached = true
                    }
                    hasActiveEntriesCached = true
                }
                recordSecurityEvent(
                    SecurityEventType.RESTORE_SUCCEEDED,
                    summary.toEventDetail() + ",version=${res.version}"
                )
                clearPendingImportStore()
                _uiState.update { it.copy(cryptoDialog = CryptoDialogState()) }
                val label = when (res.version) {
                    1 -> "旧版 v1 格式"
                    2 -> "v2 格式"
                    else -> "v3 Argon2id 格式"
                }
                showAlert(
                    "恢复完成 🔓 ${mode.label}：导入 ${summary.importedCount} 条，" +
                        "保险库共 ${summary.finalCount} 条（$label）",
                    isBottom = true, durationMs = 5000L
                )
            } catch (e: Exception) {
                recordSecurityEvent(
                    SecurityEventType.RESTORE_FAILED, "mode=${mode.name.lowercase()}"
                )
                _uiState.update {
                    it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = false))
                }
                showAlert(
                    "❌ ${e.message ?: "解密失败：备份密码错误或文件损坏"}",
                    isBottom = true, durationMs = 5000L
                )
            } finally {
                AesGcmCipher.wipe(pwdChars)
            }
        }
    }

    private var pendingStratumBytes: ByteArray? = null

    /** 选好 Stratum 备份文件后打开密码输入（明文 JSON 也走此框，密码可空） */
    fun openStratumImport(bytes: ByteArray, fileName: String = "") {
        if (!StratumBackupImporter.isStratumBackup(bytes)) {
            showAlert("不是 Stratum 备份文件（.authpro 或明文 JSON）", isBottom = true)
            return
        }
        pendingStratumBytes = bytes
        if (StratumBackupImporter.isEncryptedBackup(bytes)) {
            viewModelScope.launch(Dispatchers.IO) {
                PendingImportStore.saveStratum(getApplication(), bytes, fileName)
            }
        } else {
            // 明文 JSON 含明文密钥：只内存暂存，绝不落盘
            clearPendingImportStore()
        }
        _uiState.update {
            it.copy(
                cryptoDialog = CryptoDialogState(
                    isOpen = true,
                    mode = CryptoDialogMode.STRATUM_IMPORT,
                    importFileName = fileName
                )
            )
        }
    }

    fun executeStratumImport(password: String) {
        val bytes = pendingStratumBytes ?: return
        viewModelScope.launch {
            _uiState.update {
                it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = true))
            }
            val pwdChars = password.toCharArray()
            try {
                val result = withContext(Dispatchers.Default) {
                    StratumBackupImporter.importStratumBackup(bytes, pwdChars)
                }
                // 合并导入：导入条目是临时编号，先重分配 id 再合并，
                // 避免与本地条目同 id 覆盖/被跳过
                val reassigned = StratumBackupImporter.reassignIdsForMerge(
                    result.notes,
                    _uiState.value.notes.map { it.id }.toSet()
                )
                val summary = vaultRepo.restoreImportedNotes(
                    reassigned, RestoreMode.MERGE
                )
                pendingStratumBytes = null
                clearPendingImportStore()
                _uiState.update { it.copy(cryptoDialog = CryptoDialogState()) }
                val skipped = if (result.skippedCount > 0) {
                    "，跳过 ${result.skippedCount} 条不支持类型"
                } else {
                    ""
                }
                showAlert(
                    "Stratum 导入完成：动态密钥 ${result.notes.size} 条$skipped，" +
                        "保险库共 ${summary.finalCount} 条",
                    isBottom = true, durationMs = 5500L
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(cryptoDialog = it.cryptoDialog.copy(isProcessing = false))
                }
                showAlert(
                    "❌ ${e.message ?: "导入失败：备份密码错误或文件损坏"}",
                    isBottom = true, durationMs = 5000L
                )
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


    fun copySensitive(
        context: Context,
        text: String,
        alertMessage: String,
        markSensitive: Boolean = true,
        noteId: Long? = null
    ) {
        SecureClipboardManager.copySensitive(
            context, text, markSensitive = markSensitive,
            clearDelayMs = _uiState.value.settings.clipboardClearSeconds * 1000L
        )
        // 阶段4：复制记为最近使用；提示中明示自动清除时长（见调用方文案）
        if (noteId != null) markNoteUsed(noteId)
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

