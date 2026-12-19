package com.ricardo.mengfuqiao.ui.state

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ricardo.mengfuqiao.LaClaveApp
import com.ricardo.mengfuqiao.core.autofill.InstalledAppCatalog
import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.BiometricKeyManager
import com.ricardo.mengfuqiao.core.crypto.KeystoreEnvelopeManager
import com.ricardo.mengfuqiao.core.crypto.MasterPasswordEngine
import com.ricardo.mengfuqiao.data.db.MigrationGuard
import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.migration.LegacyV1ToRoomMigrator
import com.ricardo.mengfuqiao.core.security.AutoLockCoordinator
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper
import com.ricardo.mengfuqiao.core.security.BiometricBindingState
import com.ricardo.mengfuqiao.core.security.BiometricFailureKind
import com.ricardo.mengfuqiao.core.security.BiometricUnlockPolicy
import com.ricardo.mengfuqiao.core.security.BiometricUnlockRoute
import com.ricardo.mengfuqiao.core.security.SecureClipboardManager
import javax.crypto.Cipher
import com.ricardo.mengfuqiao.core.security.SecurityEventRecord
import com.ricardo.mengfuqiao.core.security.SecurityEventSanitizer
import com.ricardo.mengfuqiao.core.security.SecurityEventType
import com.ricardo.mengfuqiao.data.backup.BackupCryptoService
import com.ricardo.mengfuqiao.data.backup.BackupPrecheckResult
import com.ricardo.mengfuqiao.data.backup.RestoreMode
import com.ricardo.mengfuqiao.data.db.entities.SecurityEventEntity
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

/** 指纹解锁准备结果：Activity 据此决定弹 CryptoObject 弹窗、bootstrap 弹窗或无动作（已回退主密码） */
sealed interface BiometricUnlockPrep {
    data class CryptoReady(val cipher: Cipher) : BiometricUnlockPrep
    data object Bootstrap : BiometricUnlockPrep
    data object HandledFallback : BiometricUnlockPrep
}

/** 指纹启用准备结果 */
sealed interface BiometricEnablePrep {
    data class CryptoReady(val cipher: Cipher) : BiometricEnablePrep
    data object Handled : BiometricEnablePrep
}

/** 阶段8 导出前指纹重新验证准备结果 */
sealed interface BiometricReauthPrep {
    data class CryptoReady(val cipher: Cipher) : BiometricReauthPrep
    data object Handled : BiometricReauthPrep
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
            val meta = cleanupLegacyWrapIfMasterReady()
            _uiState.update {
                it.copy(
                    isMigrationReady = true,
                    masterPassword = it.masterPassword.copy(
                        isSet = MasterPasswordEngine.isMasterSet(meta)
                    ),
                    biometric = it.biometric.copy(
                        enabled = bindingStateOf(meta) == BiometricBindingState.ENABLED
                    ),
                    vaultCreatedAt = meta?.createdAt ?: 0L
                )
            }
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
            vaultRepo.associations.collect { associations ->
                _uiState.update { state ->
                    state.copy(
                        associations = if (state.isAuthPassed) {
                            associations
                        } else {
                            emptyList()
                        }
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

    private fun bindingStateOf(meta: VaultMetaEntity?): BiometricBindingState =
        BiometricUnlockPolicy.resolveBindingState(
            masterSet = MasterPasswordEngine.isMasterSet(meta),
            hasDeviceWrap = meta?.wrappedDekByDevice != null && meta.wrappedDekByDeviceIv != null,
            hasBiometricKey = BiometricKeyManager.keyExists()
        )

    /**
     * 阶段9 安全事件记录：只记事件类型与非敏感计数 detail（写入前过滤），
     * 绝不记录密码/密钥/验证码/解密内容。记录失败不阻断主流程。
     */
    fun recordSecurityEvent(type: SecurityEventType, detail: String = "") {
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
            }
        }
    }

    /** 加载最近安全事件供安全中心展示；scanDetail 非空时先记一次检测事件 */
    fun refreshSecurityEvents(scanDetail: String? = null) {
        viewModelScope.launch {
            val records = runCatching {
                withContext(Dispatchers.IO) {
                    if (scanDetail != null) {
                        db.vaultDao().insertSecurityEvent(
                            SecurityEventEntity(
                                type = SecurityEventType.SECURITY_SCAN.name,
                                detail = SecurityEventSanitizer
                                    .sanitizeDetail(scanDetail),
                                createdAt = System.currentTimeMillis()
                            )
                        )
                        db.vaultDao().pruneSecurityEvents()
                    }
                    db.vaultDao().getRecentSecurityEvents(100).map { row ->
                        SecurityEventRecord(
                            id = row.id,
                            type = runCatching {
                                SecurityEventType.valueOf(row.type)
                            }.getOrNull(),
                            typeName = row.type,
                            detail = row.detail,
                            createdAt = row.createdAt
                        )
                    }
                }
            }.getOrDefault(emptyList())
            if (_uiState.value.isAuthPassed) {
                _uiState.update { it.copy(securityEvents = records) }
            }
        }
    }

    /**
     * vault_meta 主密码包裹就绪后消除旧无认证路径：清除 DataStore key_wrap、
     * 删除旧 KEK 别名、清掉阶段2 遗留的假设备包裹（有包裹无绑定密钥）。
     * 不保留回滚副本——保留即保留无认证解封 DEK 的通道。返回清理后的 meta。
     */
    private suspend fun cleanupLegacyWrapIfMasterReady(): VaultMetaEntity? {
        var meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        if (!BiometricUnlockPolicy.shouldClearLegacyKeyWrap(MasterPasswordEngine.isMasterSet(meta))) {
            return meta
        }
        prefsRepo.clearKeyWrap()
        withContext(Dispatchers.IO) { KeystoreEnvelopeManager.deleteLegacyKey() }
        if (bindingStateOf(meta) == BiometricBindingState.STALE_WRAP_WITHOUT_KEY && meta != null) {
            val cleaned = meta.copy(
                wrappedDekByDevice = null,
                wrappedDekByDeviceIv = null,
                updatedAt = System.currentTimeMillis()
            )
            withContext(Dispatchers.IO) { db.vaultDao().upsertVaultMeta(cleaned) }
            meta = cleaned
        }
        return meta
    }

    /** 清除指纹绑定：删 meta 设备包裹 + 删 Keystore 绑定密钥 */
    private suspend fun clearBiometricBinding() {
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        if (meta != null && (meta.wrappedDekByDevice != null || meta.wrappedDekByDeviceIv != null)) {
            withContext(Dispatchers.IO) {
                db.vaultDao().upsertVaultMeta(
                    meta.copy(
                        wrappedDekByDevice = null,
                        wrappedDekByDeviceIv = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        withContext(Dispatchers.IO) { BiometricKeyManager.deleteKey() }
        _uiState.update { it.copy(biometric = it.biometric.copy(enabled = false)) }
    }

    // ---- 阶段3 指纹绑定解锁 ----

    private var pendingBiometricWrappedDek: String? = null
    private var pendingBiometricDekVersion: Int = 1
    private var pendingEnableDek: ByteArray? = null

    /**
     * 指纹入口准备：按绑定状态与可用性路由。
     * 未启用/不可用/密钥失效一律回退主密码入口并给明确文案；
     * 主密码未设置时走一次性 bootstrap；已启用则返回待授权的解密 Cipher。
     */
    suspend fun prepareBiometricUnlock(): BiometricUnlockPrep {
        val meta = cleanupLegacyWrapIfMasterReady()
        val binding = bindingStateOf(meta)
        val available = BiometricAuthHelper.canAuthenticateStrong(getApplication())
        return when (val route = BiometricUnlockPolicy.decideUnlockRoute(binding, available)) {
            BiometricUnlockRoute.BOOTSTRAP_THEN_MASTER_SETUP -> BiometricUnlockPrep.Bootstrap
            BiometricUnlockRoute.MASTER_PASSWORD_NOT_ENABLED,
            BiometricUnlockRoute.MASTER_PASSWORD_UNAVAILABLE -> {
                BiometricUnlockPolicy.routeMessage(route)?.let {
                    showAlert(it, isBottom = true, durationMs = 3500L)
                }
                openMasterPasswordVerify()
                BiometricUnlockPrep.HandledFallback
            }
            BiometricUnlockRoute.BIOMETRIC_CRYPTO -> {
                val wrapped = meta?.wrappedDekByDevice
                val iv = meta?.wrappedDekByDeviceIv
                if (meta == null || wrapped == null || iv == null) {
                    showAlert("尚未启用指纹解锁，请先用主密码解锁，并在设置中启用", isBottom = true)
                    openMasterPasswordVerify()
                    return BiometricUnlockPrep.HandledFallback
                }
                try {
                    val cipher = withContext(Dispatchers.IO) {
                        BiometricKeyManager.newDecryptCipher(iv)
                    }
                    pendingBiometricWrappedDek = wrapped
                    pendingBiometricDekVersion = meta.dekVersion
                    BiometricUnlockPrep.CryptoReady(cipher)
                } catch (e: Exception) {
                    if (BiometricKeyManager.isKeyInvalidated(e)) {
                        onBiometricKeyInvalidated()
                    } else {
                        showAlert(
                            BiometricUnlockPolicy.fallbackMessage(BiometricFailureKind.UNKNOWN),
                            isBottom = true
                        )
                        openMasterPasswordVerify()
                    }
                    BiometricUnlockPrep.HandledFallback
                }
            }
        }
    }

    /** CryptoObject 认证成功：用已授权 Cipher 解封 DEK 并进入；失败回退主密码 */
    fun completeBiometricUnlock(authorizedCipher: Cipher) {
        val wrapped = pendingBiometricWrappedDek
        val dekVersion = pendingBiometricDekVersion
        pendingBiometricWrappedDek = null
        if (wrapped == null) {
            showAlert("指纹验证未通过，请使用主密码解锁", isBottom = true)
            openMasterPasswordVerify()
            return
        }
        viewModelScope.launch {
            var dek: ByteArray? = null
            try {
                dek = withContext(Dispatchers.IO) {
                    BiometricKeyManager.unwrapDekWithAuthorizedCipher(
                        authorizedCipher, wrapped, dekVersion
                    )
                }
                enterWithDek(dek, SecurityEventType.UNLOCK_SUCCESS_BIOMETRIC)
            } catch (e: Exception) {
                if (BiometricKeyManager.isKeyInvalidated(e)) {
                    onBiometricKeyInvalidated()
                } else {
                    showAlert("指纹验证未通过，请使用主密码解锁", isBottom = true)
                    openMasterPasswordVerify()
                }
            } finally {
                AesGcmCipher.wipe(dek)
            }
        }
    }

    /** 指纹失败/取消/锁定/不可用：回退主密码入口并给明确文案，绑定保留（密钥失效除外） */
    fun onBiometricUnlockError(errorCode: Int) {
        pendingBiometricWrappedDek = null
        val kind = BiometricUnlockPolicy.mapBiometricErrorCode(errorCode)
        if (kind != BiometricFailureKind.USER_CANCELLED &&
            kind != BiometricFailureKind.NEGATIVE_BUTTON
        ) {
            recordSecurityEvent(
                SecurityEventType.UNLOCK_FAILED, "method=biometric"
            )
        }
        showAlert(BiometricUnlockPolicy.fallbackMessage(kind), isBottom = true, durationMs = 3500L)
        openMasterPasswordVerify()
    }

    /** 密钥失效（指纹集变更）：清除绑定，主密码解锁后可重新启用 */
    private suspend fun onBiometricKeyInvalidated() {
        recordSecurityEvent(SecurityEventType.BIOMETRIC_INVALIDATED)
        clearBiometricBinding()
        // 失效后重新提示启用（覆盖此前的拒绝记录）
        prefsRepo.setBiometricEnablePromptDismissed(false)
        showAlert(
            BiometricUnlockPolicy.fallbackMessage(BiometricFailureKind.KEY_INVALIDATED),
            isBottom = true,
            durationMs = 4000L
        )
        openMasterPasswordVerify()
    }

    /**
     * 一次性 bootstrap：主密码未设置时，经指纹/锁屏认证后以旧 key_wrap 取得 DEK，
     * enterWithDek 随即强制设置主密码；设置完成即清除 key_wrap 并删除旧 KEK。
     * 主密码已设置时此路径拒绝执行，杜绝无认证解封。
     */
    fun onBootstrapAuthenticated() {
        viewModelScope.launch {
            val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
            if (MasterPasswordEngine.isMasterSet(meta)) {
                showAlert("请使用主密码或已启用的指纹解锁", isBottom = true)
                openMasterPasswordVerify()
                return@launch
            }
            val wrap = prefsRepo.getKeyWrap()
            if (wrap == null) {
                showAlert("安全密钥缺失，请使用备份恢复", isBottom = true)
                return@launch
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
    }

    /**
     * 启用指纹绑定准备：须已解锁且主密码已设置；生成全新绑定密钥，
     * 返回待 CryptoObject 授权的加密 Cipher，DEK 副本暂存至认证完成（用后清零）。
     */
    suspend fun prepareBiometricEnable(): BiometricEnablePrep {
        if (!_uiState.value.isAuthPassed) {
            showAlert("请先解锁后再启用指纹解锁", isBottom = true)
            return BiometricEnablePrep.Handled
        }
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        if (!MasterPasswordEngine.isMasterSet(meta)) {
            showAlert("请先设置主密码，再启用指纹解锁", isBottom = true)
            return BiometricEnablePrep.Handled
        }
        if (!BiometricAuthHelper.canAuthenticateStrong(getApplication())) {
            showAlert("设备未录入指纹或指纹不可用，无法启用指纹解锁", isBottom = true)
            return BiometricEnablePrep.Handled
        }
        val dek = vaultRepo.copyActiveDek()
        if (dek == null) {
            showAlert("密码库处于锁定状态，请解锁后重试", isBottom = true)
            return BiometricEnablePrep.Handled
        }
        return try {
            val cipher = withContext(Dispatchers.IO) {
                BiometricKeyManager.createFreshKey()
                BiometricKeyManager.newEncryptCipher()
            }
            AesGcmCipher.wipe(pendingEnableDek)
            pendingEnableDek = dek
            _uiState.update { it.copy(biometric = it.biometric.copy(isProcessing = true)) }
            BiometricEnablePrep.CryptoReady(cipher)
        } catch (_: Exception) {
            AesGcmCipher.wipe(dek)
            withContext(Dispatchers.IO) { BiometricKeyManager.deleteKey() }
            // 若此前已有绑定，旧密钥已被覆盖删除，meta 包裹成残留，一并清除防假启用
            val staleMeta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
            if (bindingStateOf(staleMeta) == BiometricBindingState.STALE_WRAP_WITHOUT_KEY) {
                clearBiometricBinding()
            }
            showAlert("启用指纹解锁失败，请重试", isBottom = true)
            BiometricEnablePrep.Handled
        }
    }

    /** 启用认证成功：以已授权 Cipher 包裹 DEK 存 vault_meta */
    fun completeBiometricEnable(authorizedCipher: Cipher) {
        val dek = pendingEnableDek
        pendingEnableDek = null
        if (dek == null) {
            _uiState.update { it.copy(biometric = it.biometric.copy(isProcessing = false)) }
            return
        }
        viewModelScope.launch {
            try {
                val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
                    ?: throw IllegalStateException("vault_meta 缺失")
                val (wrapped, iv) = withContext(Dispatchers.IO) {
                    BiometricKeyManager.wrapDekWithAuthorizedCipher(
                        authorizedCipher, dek, meta.dekVersion
                    )
                }
                withContext(Dispatchers.IO) {
                    db.vaultDao().upsertVaultMeta(
                        meta.copy(
                            wrappedDekByDevice = wrapped,
                            wrappedDekByDeviceIv = iv,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
                prefsRepo.setBiometricEnablePromptDismissed(false)
                _uiState.update {
                    it.copy(
                        biometric = it.biometric.copy(
                            enabled = true,
                            isProcessing = false,
                            showEnablePrompt = false
                        )
                    )
                }
                recordSecurityEvent(SecurityEventType.BIOMETRIC_ENABLED)
                showAlert("指纹解锁已启用", isBottom = true)
            } catch (_: Exception) {
                withContext(Dispatchers.IO) { BiometricKeyManager.deleteKey() }
                val staleMeta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
                if (bindingStateOf(staleMeta) == BiometricBindingState.STALE_WRAP_WITHOUT_KEY) {
                    clearBiometricBinding()
                }
                _uiState.update { it.copy(biometric = it.biometric.copy(isProcessing = false)) }
                showAlert("启用指纹解锁失败，请重试", isBottom = true)
            } finally {
                AesGcmCipher.wipe(dek)
            }
        }
    }

    /** 启用认证失败/取消：清暂存 DEK 与半成品密钥，不留半绑定状态 */
    fun onBiometricEnableError(errorCode: Int) {
        AesGcmCipher.wipe(pendingEnableDek)
        pendingEnableDek = null
        _uiState.update {
            it.copy(biometric = it.biometric.copy(isProcessing = false, showEnablePrompt = false))
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { BiometricKeyManager.deleteKey() }
            // 已有旧绑定被 createFreshKey 覆盖时 meta 包裹已无对应密钥，一并清除防假启用
            val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
            if (bindingStateOf(meta) == BiometricBindingState.STALE_WRAP_WITHOUT_KEY) {
                clearBiometricBinding()
            }
            prefsRepo.setBiometricEnablePromptDismissed(true)
        }
        val kind = BiometricUnlockPolicy.mapBiometricErrorCode(errorCode)
        showAlert(
            when (kind) {
                BiometricFailureKind.USER_CANCELLED,
                BiometricFailureKind.NEGATIVE_BUTTON -> "已取消启用指纹解锁，可在设置中随时启用"
                else -> "启用指纹解锁失败，可在设置中重试"
            },
            isBottom = true
        )
    }

    /** 停用指纹绑定：删 meta 设备包裹 + 删 Keystore 密钥，且不再弹出启用提示 */
    fun disableBiometric() {
        viewModelScope.launch {
            clearBiometricBinding()
            prefsRepo.setBiometricEnablePromptDismissed(true)
            recordSecurityEvent(SecurityEventType.BIOMETRIC_DISABLED)
            showAlert("指纹解锁已停用", isBottom = true)
        }
    }

    fun dismissBiometricEnablePrompt() {
        _uiState.update { it.copy(biometric = it.biometric.copy(showEnablePrompt = false)) }
        viewModelScope.launch { prefsRepo.setBiometricEnablePromptDismissed(true) }
    }

    fun hideBiometricEnablePromptForAttempt() {
        _uiState.update { it.copy(biometric = it.biometric.copy(showEnablePrompt = false)) }
    }

    /** 主密码解锁/设置成功后的一次性启用提示判定 */
    private suspend fun maybeOfferBiometricEnable() {
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        val offer = BiometricUnlockPolicy.shouldOfferEnablePrompt(
            bindingState = bindingStateOf(meta),
            biometricAvailable = BiometricAuthHelper.canAuthenticateStrong(getApplication()),
            promptDismissed = prefsRepo.isBiometricEnablePromptDismissed()
        )
        _uiState.update {
            it.copy(
                biometric = it.biometric.copy(
                    enabled = bindingStateOf(meta) == BiometricBindingState.ENABLED,
                    showEnablePrompt = offer && it.isAuthPassed
                )
            )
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
                    recordSecurityEvent(
                        SecurityEventType.UNLOCK_FAILED, "method=master"
                    )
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
                if (enterWithDek(dek, SecurityEventType.UNLOCK_SUCCESS_MASTER)) {
                    cleanupLegacyWrapIfMasterReady()
                    maybeOfferBiometricEnable()
                }
            } finally {
                AesGcmCipher.wipe(password)
                AesGcmCipher.wipe(dek)
            }
        }
    }

    /**
     * 首次设置主密码：DEK 只能来自 bootstrap 认证后的暂存（pendingDekForSetup）
     * 或已解锁会话的活动 DEK；绝不无认证解封旧 key_wrap（阶段3 消除的后门）。
     */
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
            var dek: ByteArray? = null
            try {
                // DEK 来源仅限 bootstrap 暂存或已解锁会话；无认证绝不解封旧 key_wrap
                dek = pendingDekForSetup ?: vaultRepo.copyActiveDek()
                if (dek == null) {
                    _uiState.update {
                        it.copy(
                            masterPassword = it.masterPassword.copy(
                                isProcessing = false,
                                dialogMode = MasterPasswordDialogMode.NONE,
                                errorMessage = null
                            )
                        )
                    }
                    showAlert("请先验证指纹或锁屏密码，再设置主密码", isBottom = true)
                    return@launch
                }
                val now = System.currentTimeMillis()
                val base = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
                    ?: VaultMetaEntity(createdAt = now, updatedAt = now)
                // 阶段3：设备包裹只来自指纹绑定启用流程，首次设置时为空，
                // 不再把旧无认证 KEK 的包裹副本写进 wrappedDekByDevice
                val updated = withContext(Dispatchers.Default) {
                    MasterPasswordEngine.wrapDekWithMasterPassword(password, dek, base)
                }.copy(
                    wrappedDekByDevice = null,
                    wrappedDekByDeviceIv = null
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
                // vault_meta 就绪：立即清除旧 key_wrap 并删除旧 KEK，不留回滚
                cleanupLegacyWrapIfMasterReady()
                // 阶段9：记录强度评估结果与更新时间（不记录密码本身）
                val strengthName = MasterPasswordEngine.evaluateStrength(password).name
                prefsRepo.updateSettings {
                    it.copy(
                        masterStrengthName = strengthName,
                        masterPasswordUpdatedAt = now
                    )
                }
                recordSecurityEvent(SecurityEventType.MASTER_PASSWORD_SET)
                showAlert("主密码已设置", isBottom = true)
                if (wasPending && !_uiState.value.isAuthPassed) {
                    if (enterWithDek(dek)) maybeOfferBiometricEnable()
                } else if (_uiState.value.isAuthPassed) {
                    maybeOfferBiometricEnable()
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
                // 失败时 pending 暂存保留待重试，不清零；成功/副本则清零
                if (dek !== pendingDekForSetup) AesGcmCipher.wipe(dek)
            }
        }
    }

    /** 修改主密码：旧密码验证通过后以新 Salt 重新包裹同一 DEK；DEK 不变，指纹绑定包裹原样保留 */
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
                val strengthName =
                    MasterPasswordEngine.evaluateStrength(newPassword).name
                prefsRepo.updateSettings {
                    it.copy(
                        masterStrengthName = strengthName,
                        masterPasswordUpdatedAt = System.currentTimeMillis()
                    )
                }
                recordSecurityEvent(SecurityEventType.MASTER_PASSWORD_CHANGED)
                showAlert("主密码已修改", isBottom = true)
            } finally {
                AesGcmCipher.wipe(oldPassword)
                AesGcmCipher.wipe(newPassword)
                AesGcmCipher.wipe(dek)
            }
        }
    }

    /** 进入保险库；返回是否真正进入（迁移校验失败/待设置主密码时为 false） */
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
            return false
        }
        val notes = vaultRepo.unlockWithDek(dek)
        if (unlockEvent != null) recordSecurityEvent(unlockEvent)
        val newDrawer = _uiState.value.isEditorOpen && _uiState.value.editingNoteId == null
        _uiState.update {
            it.copy(
                isAuthPassed = true,
                isAutoLocked = false,
                notes = notes,
                categories = vaultRepo.categories.value,
                biometric = it.biometric.copy(
                    enabled = bindingStateOf(meta) == BiometricBindingState.ENABLED
                ),
                vaultCreatedAt = meta?.createdAt ?: it.vaultCreatedAt
            )
        }
        autoLock.onUnlocked(newDrawer)
        InstalledAppCatalog.preloadAfterUnlock(viewModelScope, getApplication())
        return true
    }

    /**
     * 锁定：内存 DEK 与明文缓存清零，UI 状态不保留任何敏感内容
     * （明文列表、编辑草稿、导入载荷、待导出内容一并清除；
     * 阶段3 起不再保留未保存草稿跨锁定恢复，安全优先）。
     */
    fun lockApp(isAutoLocked: Boolean) {
        if (isAutoLocked && _uiState.value.isAuthPassed) {
            recordSecurityEvent(SecurityEventType.AUTO_LOCKED)
        }
        pendingReauthWrappedDek = null
        AesGcmCipher.wipe(pendingDekForSetup)
        pendingDekForSetup = null
        AesGcmCipher.wipe(pendingEnableDek)
        pendingEnableDek = null
        pendingBiometricWrappedDek = null
        pendingExportContent = null
        autoLock.onLockedCleanup()
        viewModelScope.launch { vaultRepo.lockAndWipeMemory() }
        _uiState.update {
            it.copy(
                isAuthPassed = false,
                isAutoLocked = isAutoLocked,
                notes = emptyList(),
                associations = emptyList(),
                securityEvents = emptyList(),
                categories = emptyList(),
                visiblePasswordIds = emptySet(),
                isEditorOpen = false,
                editingNoteId = null,
                editorUris = emptyList(),
                editorDraft = null,
                showAutofillBindingDialog = false,
                autofillBindingAccentHex = null,
                autofillBindingDraftUris = null,
                deleteConfirmNoteId = null,
                showAboutDialog = false,
                showAutofillGuideDialog = false,
                cryptoDialog = CryptoDialogState(),
                masterPassword = it.masterPassword.copy(
                    dialogMode = MasterPasswordDialogMode.NONE,
                    isProcessing = false,
                    errorMessage = null
                ),
                biometric = it.biometric.copy(showEnablePrompt = false, isProcessing = false)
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
        val willShow = id !in _uiState.value.visiblePasswordIds
        _uiState.update { state ->
            val next = if (id in state.visiblePasswordIds) state.visiblePasswordIds - id else state.visiblePasswordIds + id
            state.copy(visiblePasswordIds = next)
        }
        // 阶段4：查看密码记为最近使用
        if (willShow) markNoteUsed(id)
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

    fun setPasswordSortMode(modeName: String) {
        updateSettings { it.copy(passwordSortMode = modeName) }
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
            iconBase64 = targetNote?.iconBase64,
            tagsInput = targetNote?.tags?.joinToString("，") ?: "",
            isFavorite = targetNote?.isFavorite ?: false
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

    // ---- 阶段7：自动填充关联管理 ----

    fun addAssociation(entryId: Long, rawInput: String, forceType: Int?) {
        viewModelScope.launch {
            val error = runCatching {
                vaultRepo.addAssociation(entryId, rawInput, forceType)
            }.getOrElse { "关联保存失败，请重试" }
            showAlert(error ?: "已添加关联", isBottom = true)
        }
    }

    fun updateAssociation(
        uriId: Long,
        entryId: Long,
        rawInput: String,
        forceType: Int?
    ) {
        viewModelScope.launch {
            val error = runCatching {
                vaultRepo.updateAssociation(uriId, entryId, rawInput, forceType)
            }.getOrElse { "关联保存失败，请重试" }
            showAlert(error ?: "关联已更新", isBottom = true)
        }
    }

    fun removeAssociation(uriId: Long) {
        viewModelScope.launch {
            runCatching { vaultRepo.removeAssociation(uriId) }
                .onSuccess { showAlert("已解除关联", isBottom = true) }
                .onFailure { showAlert("解除失败，请重试", isBottom = true) }
        }
    }

    fun clearAutoLearnedAssociations() {
        viewModelScope.launch {
            val count = runCatching {
                vaultRepo.clearAutoLearnedAssociations()
            }.getOrDefault(0)
            showAlert(
                if (count > 0) "已解除 $count 条自动记忆关联" else "没有自动记忆关联",
                isBottom = true
            )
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
                    editorUris = emptyList(),
                    editorDraft = null,
                    showAutofillBindingDialog = false,
                    autofillBindingAccentHex = null,
                    autofillBindingDraftUris = null
                )
            }
            autoLock.onSceneChanged(_uiState.value.isAuthPassed, false)
            showAlert("已删除", isBottom = true)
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
                    isOpen = true, mode = mode, importRawPayload = rawPayload
                )
            )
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

    fun closeCryptoDialog() =
        _uiState.update { it.copy(cryptoDialog = CryptoDialogState()) }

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

    // ---- 阶段8：导出前重新验证（主密码或指纹）----

    private var pendingReauthWrappedDek: String? = null
    private var pendingReauthDekVersion: Int = 1

    /** 打开导出流程：必须先重新验证主密码或指纹，再设置独立备份密码 */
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

    /** 导出前主密码重新验证：解封 DEK 成功即通过（DEK 立即清零，不进入新会话） */
    fun verifyMasterPasswordForExport(password: String) {
        if (_uiState.value.cryptoDialog.isProcessing) return
        _uiState.update {
            it.copy(
                cryptoDialog = it.cryptoDialog.copy(
                    isProcessing = true, reauthError = null
                )
            )
        }
        viewModelScope.launch {
            val pwdChars = password.toCharArray()
            var dek: ByteArray? = null
            try {
                val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
                dek = if (meta == null) {
                    null
                } else {
                    withContext(Dispatchers.Default) {
                        MasterPasswordEngine.unwrapDekWithMasterPassword(pwdChars, meta)
                    }
                }
                if (dek == null) {
                    recordSecurityEvent(
                        SecurityEventType.BACKUP_REAUTH_FAILED, "method=master"
                    )
                    _uiState.update {
                        it.copy(
                            cryptoDialog = it.cryptoDialog.copy(
                                isProcessing = false,
                                reauthError = "主密码不正确，无法导出"
                            )
                        )
                    }
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        cryptoDialog = CryptoDialogState(
                            isOpen = true, mode = CryptoDialogMode.EXPORT
                        )
                    )
                }
            } finally {
                AesGcmCipher.wipe(pwdChars)
                AesGcmCipher.wipe(dek)
            }
        }
    }

    /** 导出前指纹重新验证准备：须已启用指纹绑定，走 CryptoObject 解封校验 */
    suspend fun prepareBiometricReauth(): BiometricReauthPrep {
        val meta = withContext(Dispatchers.IO) { db.vaultDao().getVaultMeta() }
        val wrapped = meta?.wrappedDekByDevice
        val iv = meta?.wrappedDekByDeviceIv
        if (meta == null || wrapped == null || iv == null ||
            bindingStateOf(meta) != BiometricBindingState.ENABLED
        ) {
            showAlert("尚未启用指纹解锁，请用主密码重新验证", isBottom = true)
            return BiometricReauthPrep.Handled
        }
        if (!BiometricAuthHelper.canAuthenticateStrong(getApplication())) {
            showAlert("指纹不可用，请用主密码重新验证", isBottom = true)
            return BiometricReauthPrep.Handled
        }
        return try {
            val cipher = withContext(Dispatchers.IO) {
                BiometricKeyManager.newDecryptCipher(iv)
            }
            pendingReauthWrappedDek = wrapped
            pendingReauthDekVersion = meta.dekVersion
            BiometricReauthPrep.CryptoReady(cipher)
        } catch (e: Exception) {
            if (BiometricKeyManager.isKeyInvalidated(e)) {
                recordSecurityEvent(SecurityEventType.BIOMETRIC_INVALIDATED)
                clearBiometricBinding()
                showAlert("指纹绑定已失效，请用主密码重新验证", isBottom = true)
            } else {
                showAlert("指纹验证不可用，请用主密码重新验证", isBottom = true)
            }
            BiometricReauthPrep.Handled
        }
    }

    /** 指纹重新验证成功：解封校验通过（DEK 立即清零），进入设置备份密码 */
    fun completeBiometricReauth(authorizedCipher: Cipher) {
        val wrapped = pendingReauthWrappedDek
        val dekVersion = pendingReauthDekVersion
        pendingReauthWrappedDek = null
        if (wrapped == null) {
            showAlert("指纹验证未通过，请用主密码重新验证", isBottom = true)
            return
        }
        viewModelScope.launch {
            var dek: ByteArray? = null
            try {
                dek = withContext(Dispatchers.IO) {
                    BiometricKeyManager.unwrapDekWithAuthorizedCipher(
                        authorizedCipher, wrapped, dekVersion
                    )
                }
                _uiState.update {
                    it.copy(
                        cryptoDialog = CryptoDialogState(
                            isOpen = true, mode = CryptoDialogMode.EXPORT
                        )
                    )
                }
            } catch (_: Exception) {
                recordSecurityEvent(
                    SecurityEventType.BACKUP_REAUTH_FAILED, "method=biometric"
                )
                showAlert("指纹验证未通过，请用主密码重新验证", isBottom = true)
            } finally {
                AesGcmCipher.wipe(dek)
            }
        }
    }

    fun onBiometricReauthError(errorCode: Int) {
        pendingReauthWrappedDek = null
        val kind = BiometricUnlockPolicy.mapBiometricErrorCode(errorCode)
        if (kind != BiometricFailureKind.USER_CANCELLED &&
            kind != BiometricFailureKind.NEGATIVE_BUTTON
        ) {
            recordSecurityEvent(
                SecurityEventType.BACKUP_REAUTH_FAILED, "method=biometric"
            )
            showAlert("指纹验证未通过，请用主密码重新验证", isBottom = true)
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
                val today = java.text.SimpleDateFormat(
                    "yyyy-MM-dd", java.util.Locale.US
                ).format(java.util.Date())
                val fileName = "LaClave_$today.laclave"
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
            is BackupPrecheckResult.Valid -> _uiState.update {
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
            is BackupPrecheckResult.Invalid -> _uiState.update {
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

    fun setRestoreMode(mode: RestoreMode) {
        _uiState.update {
            it.copy(cryptoDialog = it.cryptoDialog.copy(restoreMode = mode))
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

