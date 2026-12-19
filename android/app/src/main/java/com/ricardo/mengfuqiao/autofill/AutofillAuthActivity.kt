package com.ricardo.mengfuqiao.autofill

import android.app.Activity
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.view.autofill.AutofillManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.ricardo.mengfuqiao.LaClaveApp
import com.ricardo.mengfuqiao.core.autofill.AssistStructureParser
import com.ricardo.mengfuqiao.core.autofill.AutofillMatchResult
import com.ricardo.mengfuqiao.core.autofill.ParsedAutofillForm
import com.ricardo.mengfuqiao.core.autofill.ParsedAutofillTarget
import com.ricardo.mengfuqiao.core.autofill.UriNormalizer
import com.ricardo.mengfuqiao.core.autofill.VaultMatcher
import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.BiometricKeyManager
import com.ricardo.mengfuqiao.core.crypto.MasterPasswordEngine
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper
import com.ricardo.mengfuqiao.core.security.BiometricBindingState
import com.ricardo.mengfuqiao.core.security.BiometricUnlockPolicy
import com.ricardo.mengfuqiao.core.security.AutofillAuthFallback
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import com.ricardo.mengfuqiao.data.db.entities.PasswordHistoryEntity
import com.ricardo.mengfuqiao.data.vault.PasswordHistoryLogic
import java.security.SecureRandom
import com.ricardo.mengfuqiao.data.prefs.AppSettings
import com.ricardo.mengfuqiao.data.vault.VibrantColors
import com.ricardo.mengfuqiao.ui.auth.MasterPasswordDialog
import com.ricardo.mengfuqiao.ui.components.FloatingAlertBanner
import com.ricardo.mengfuqiao.ui.state.AlertBannerState
import com.ricardo.mengfuqiao.ui.state.AlertSeverity
import com.ricardo.mengfuqiao.ui.state.MasterPasswordDialogMode
import com.ricardo.mengfuqiao.ui.state.MasterPasswordState
import com.ricardo.mengfuqiao.ui.theme.LaClaveTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 透明认证与轻量选择 Activity（阶段3）：
 * - DEK 只能经指纹 CryptoObject 解封或主密码验证取得，存会话字段供本次
 *   填充/保存/自动记忆使用，Activity 销毁时清零；无认证绝不解封 DEK，
 *   不再使用旧无认证 KEK / DataStore key_wrap，也不污染主 App 会话
 * - 单条精确/主域命中直接回填 Dataset；多命中、未命中或 HTTP 降级弹出底部选择器
 */
@RequiresApi(Build.VERSION_CODES.O)
class AutofillAuthActivity : FragmentActivity() {

    companion object {
        const val EXTRA_SAVE_TOKEN = "com.ricardo.mengfuqiao.autofill.EXTRA_SAVE_TOKEN"
        const val EXTRA_MASKED_SKIP_TIP = "com.ricardo.mengfuqiao.autofill.EXTRA_MASKED_SKIP_TIP"
    }

    private lateinit var app: LaClaveApp
    private var parsedForm: ParsedAutofillForm? = null
    private var saveToken: String? = null
    private var isSaveMode by mutableStateOf(false)
    private var saveTarget by mutableStateOf<ParsedAutofillTarget?>(null)
    private var saveDecision by mutableStateOf<AutofillSaveDecision?>(null)
    private var saveTitleInput by mutableStateOf("")
    private var saveAccountInput by mutableStateOf("")
    private var savePasswordLength by mutableStateOf(0)
    private var saveShowPassword by mutableStateOf(false)
    private var savePasswordPreview by mutableStateOf("")
    private var saveRequiresManualPassword by mutableStateOf(false)
    private var saveManualPasswordInput by mutableStateOf("")

    private var callingAppLabel: String? = null
    private var hasPromptedBiometric = false
    private var readyForAuth by mutableStateOf(false)
    private var settings by mutableStateOf(AppSettings())

    private var isAuthPassed by mutableStateOf(false)
    private var alertBanner by mutableStateOf<AlertBannerState?>(null)

    private var trustedMatches by mutableStateOf<List<AutofillMatchResult>>(emptyList())
    private var unverifiedSuggestions by mutableStateOf<List<PassNoteDto>>(emptyList())
    private var allNotes by mutableStateOf<List<PassNoteDto>>(emptyList())
    private var searchQuery by mutableStateOf("")
    private var rememberBinding by mutableStateOf(true)
    private var requiresHttpWarning by mutableStateOf(false)
    private var isSubmitting by mutableStateOf(false)
    private var isClosingSheet by mutableStateOf(false)

    private var alertJob: Job? = null

    /** 本次认证会话 DEK（指纹 CryptoObject 或主密码取得），销毁时清零 */
    private var sessionDek: ByteArray? = null
    private var masterPasswordState by mutableStateOf(MasterPasswordState())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 严格防截屏/录屏，必须在 setContent 前注入
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        app = LaClaveApp.from(this)
        val isMaskedSkipTip = intent.getBooleanExtra(EXTRA_MASKED_SKIP_TIP, false)
        saveToken = intent.getStringExtra(EXTRA_SAVE_TOKEN)
        val incomingToken = saveToken
        val pendingStructure: AssistStructure?
        if (isMaskedSkipTip) {
            pendingStructure = null
        } else if (incomingToken != null) {
            val staged = PendingAutofillSaveStore.peek(incomingToken)
            if (staged == null) {
                cancelAndFinish()
                return
            }
            isSaveMode = true
            saveTarget = staged.target
            callingAppLabel = staged.callingAppLabel
            savePasswordLength = staged.passwordChars.size
            pendingStructure = null
        } else {
            val structure = IntentCompat.getParcelableExtra(
                intent,
                AutofillManager.EXTRA_ASSIST_STRUCTURE,
                AssistStructure::class.java
            )
            if (structure == null) {
                cancelAndFinish()
                return
            }
            pendingStructure = structure
        }

        lifecycleScope.launch {
            if (isMaskedSkipTip) {
                settings = app.prefsRepo.getSettingsSnapshot()
                showAlert("仅识别到等长密文，已跳过更新")
                delay(1100L)
                setResult(Activity.RESULT_OK)
                finish()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
                } else {
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                }
                return@launch
            }
            if (pendingStructure != null) {
                val parsed = withContext(Dispatchers.Default) {
                    AssistStructureParser.parse(pendingStructure, this@AutofillAuthActivity)
                }
                if (parsed.target == null || !parsed.hasFillableFields) {
                    cancelAndFinish()
                    return@launch
                }
                parsedForm = parsed
                val pkg = (parsed.target as? ParsedAutofillTarget.App)?.packageName
                    ?: pendingStructure.activityComponent?.packageName
                callingAppLabel = withContext(Dispatchers.IO) {
                    pkg?.let { resolveAppLabel(it) }
                }
            }

            settings = app.prefsRepo.getSettingsSnapshot()
            readyForAuth = true
            if (hasWindowFocus()) maybeTriggerAuthPrompt()
        }

        setContent {
            val isDark = settings.themeMode == "dark"
            LaClaveTheme(isDark = isDark, fontSizeMode = settings.fontSizeMode) {
                BackHandler(enabled = !isClosingSheet) { cancelAndFinish() }
                Box(modifier = Modifier.fillMaxSize()) {
                    if (isAuthPassed && !isSaveMode) {
                        val activeForm = parsedForm
                        val activeTarget = activeForm?.target
                        if (activeTarget != null) {
                            AutofillPickerOverlay(
                                isDark = isDark,
                                target = activeTarget,
                                callingAppLabel = callingAppLabel,
                                trustedMatches = trustedMatches,
                                unverifiedSuggestions = unverifiedSuggestions,
                                allNotes = allNotes,
                                searchQuery = searchQuery,
                                requiresHttpWarning = requiresHttpWarning,
                                canAutoLearnAny = AutofillResolutionPolicy.canOfferAutoLearn(
                                    target = activeTarget,
                                    note = null,
                                    autoLearnSettingEnabled = settings.autofillAutoLearnEnabled
                                ),
                                rememberBinding = rememberBinding,
                                isSubmitting = isSubmitting,
                                visible = !isClosingSheet,
                                onQueryChange = { searchQuery = it },
                                onToggleRemember = { rememberBinding = it },
                                onSelectNote = ::onNoteSelected,
                                onDismiss = { cancelAndFinish() }
                            )
                        }
                    }

                    if (isAuthPassed && isSaveMode && saveDecision != null && saveTarget != null) {
                        AutofillSaveConfirmOverlay(
                            isDark = isDark,
                            target = saveTarget!!,
                            callingAppLabel = callingAppLabel,
                            decision = saveDecision!!,
                            titleInput = saveTitleInput,
                            accountInput = saveAccountInput,
                            passwordLength = savePasswordLength,
                            showPassword = saveShowPassword,
                            passwordPreview = savePasswordPreview,
                            requiresManualPassword = saveRequiresManualPassword,
                            manualPasswordInput = saveManualPasswordInput,
                            isSubmitting = isSubmitting,
                            visible = !isClosingSheet,
                            onTitleChange = { saveTitleInput = it },
                            onAccountChange = { saveAccountInput = it },
                            onManualPasswordChange = { saveManualPasswordInput = it },
                            onToggleShowPassword = {
                                if (saveRequiresManualPassword) {
                                    saveShowPassword = !saveShowPassword
                                } else if (!saveShowPassword) {
                                    savePasswordPreview = saveToken?.let { t ->
                                        PendingAutofillSaveStore.peek(t)?.passwordChars?.concatToString()
                                    }.orEmpty()
                                    saveShowPassword = true
                                } else {
                                    saveShowPassword = false
                                    savePasswordPreview = ""
                                }
                            },
                            onConfirm = ::confirmSaveCredential,
                            onDismiss = { cancelAndFinish() }
                        )
                    }

                    MasterPasswordDialog(
                        state = masterPasswordState,
                        isDark = isDark,
                        onDismiss = { cancelAndFinish() },
                        onSubmitVerify = ::submitMasterPassword,
                        onSubmitSetup = { pwd -> AesGcmCipher.wipe(pwd) },
                        onSubmitChange = { old, new ->
                            AesGcmCipher.wipe(old)
                            AesGcmCipher.wipe(new)
                        }
                    )

                    FloatingAlertBanner(alert = alertBanner)
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) maybeTriggerAuthPrompt()
    }

    override fun onDestroy() {
        AesGcmCipher.wipe(sessionDek)
        sessionDek = null
        allNotes = emptyList()
        trustedMatches = emptyList()
        unverifiedSuggestions = emptyList()
        savePasswordPreview = ""
        saveManualPasswordInput = ""
        saveToken?.let { PendingAutofillSaveStore.discard(it) }
        BiometricAuthHelper.resetPromptState()
        super.onDestroy()
    }

    private fun maybeTriggerAuthPrompt() {
        if (!readyForAuth || hasPromptedBiometric || isAuthPassed) return
        hasPromptedBiometric = true
        lifecycleScope.launch { startAuthentication() }
    }

    /**
     * 认证入口：指纹绑定已启用且可用 → CryptoObject 解封 DEK；
     * 未启用/不可用/密钥失效 → 主密码输入；主密码未设置 → 提示回主应用设置。
     */
    private suspend fun startAuthentication() {
        val meta = withContext(Dispatchers.IO) { app.database.vaultDao().getVaultMeta() }
        if (!MasterPasswordEngine.isMasterSet(meta)) {
            showAlert("请先打开梦浮桥设置主密码")
            delay(1400L)
            cancelAndFinish()
            return
        }
        val binding = BiometricUnlockPolicy.resolveBindingState(
            masterSet = true,
            hasDeviceWrap = meta?.wrappedDekByDevice != null && meta.wrappedDekByDeviceIv != null,
            hasBiometricKey = BiometricKeyManager.keyExists()
        )
        val wrapped = meta?.wrappedDekByDevice
        val iv = meta?.wrappedDekByDeviceIv
        if (binding != BiometricBindingState.ENABLED || wrapped == null || iv == null ||
            !BiometricAuthHelper.canAuthenticateStrong(this)
        ) {
            if (binding != BiometricBindingState.ENABLED) {
                showAlert("尚未启用指纹解锁，请使用主密码")
            }
            showMasterPasswordDialog()
            return
        }
        val cipher = try {
            withContext(Dispatchers.IO) { BiometricKeyManager.newDecryptCipher(iv) }
        } catch (e: Exception) {
            if (BiometricKeyManager.isKeyInvalidated(e)) {
                clearBiometricBinding()
                showAlert("指纹信息已变更，指纹解锁已失效，请使用主密码")
            } else {
                showAlert("指纹验证未通过，请使用主密码")
            }
            showMasterPasswordDialog()
            return
        }
        val dekVersion = meta.dekVersion
        BiometricAuthHelper.authenticateWithCrypto(
            activity = this,
            cipher = cipher,
            title = if (isSaveMode) "验证身份以保存密码" else "验证身份以自动填充",
            subtitle = "验证指纹以解锁梦浮桥",
            negativeButtonText = "使用主密码",
            onSuccess = { authorized ->
                lifecycleScope.launch {
                    try {
                        sessionDek = withContext(Dispatchers.IO) {
                            BiometricKeyManager.unwrapDekWithAuthorizedCipher(
                                authorized, wrapped, dekVersion
                            )
                        }
                        resolveVaultAndProceed()
                    } catch (e: Exception) {
                        if (BiometricKeyManager.isKeyInvalidated(e)) {
                            clearBiometricBinding()
                            showAlert("指纹信息已变更，指纹解锁已失效，请使用主密码")
                        } else {
                            showAlert("指纹验证未通过，请使用主密码")
                        }
                        showMasterPasswordDialog()
                    }
                }
            },
            onError = { code, _ ->
                val kind = BiometricUnlockPolicy.mapBiometricErrorCode(code)
                when (BiometricUnlockPolicy.autofillFallbackFor(kind)) {
                    AutofillAuthFallback.CANCEL -> cancelAndFinish()
                    AutofillAuthFallback.MASTER_PASSWORD -> {
                        showAlert(BiometricUnlockPolicy.fallbackMessage(kind))
                        showMasterPasswordDialog()
                    }
                }
            }
        )
    }

    private fun showMasterPasswordDialog() {
        masterPasswordState = MasterPasswordState(
            isSet = true,
            dialogMode = MasterPasswordDialogMode.VERIFY,
            isProcessing = false,
            errorMessage = null
        )
    }

    private fun submitMasterPassword(password: CharArray) {
        if (masterPasswordState.isProcessing) {
            AesGcmCipher.wipe(password)
            return
        }
        masterPasswordState = masterPasswordState.copy(isProcessing = true, errorMessage = null)
        lifecycleScope.launch {
            var dek: ByteArray? = null
            try {
                val meta = withContext(Dispatchers.IO) { app.database.vaultDao().getVaultMeta() }
                dek = if (meta == null) {
                    null
                } else {
                    withContext(Dispatchers.Default) {
                        MasterPasswordEngine.unwrapDekWithMasterPassword(password, meta)
                    }
                }
                if (dek == null) {
                    masterPasswordState = masterPasswordState.copy(
                        isProcessing = false,
                        errorMessage = "主密码不正确"
                    )
                    return@launch
                }
                sessionDek = dek
                dek = null
                masterPasswordState = MasterPasswordState(isSet = true)
                resolveVaultAndProceed()
            } finally {
                AesGcmCipher.wipe(password)
                AesGcmCipher.wipe(dek)
            }
        }
    }

    /** 密钥失效后清除绑定（删 meta 设备包裹 + 删 Keystore 密钥） */
    private suspend fun clearBiometricBinding() {
        val meta = withContext(Dispatchers.IO) { app.database.vaultDao().getVaultMeta() }
        if (meta != null) {
            withContext(Dispatchers.IO) {
                app.database.vaultDao().upsertVaultMeta(
                    meta.copy(
                        wrappedDekByDevice = null,
                        wrappedDekByDeviceIv = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        withContext(Dispatchers.IO) { BiometricKeyManager.deleteKey() }
    }

    private suspend fun resolveVaultAndProceed() {
        // DEK 必须已由指纹 CryptoObject 或主密码认证取得，无认证不解封
        val dek = sessionDek
        if (dek == null) {
            showAlert("尚未完成验证，请重试")
            delay(1200L)
            cancelAndFinish()
            return
        }

        val decryptedNotes = try {
            withContext(Dispatchers.IO) {
                // 阶段5：自动填充只处理 login 条目，扩展资产不参与匹配/保存判定
                val entities = app.database.vaultDao().getActiveEntries()
                    .filter { it.itemType == "login" }
                val urisByEntryId = app.database.vaultEntryUriDao().getAllUris().groupBy { it.entryId }
                entities.map { entity ->
                    val noteUris = urisByEntryId[entity.id].orEmpty().mapNotNull { row ->
                        runCatching { VaultCryptoMapper.decryptUriValue(row, dek) }.getOrNull()
                    }.distinct()
                    VaultCryptoMapper.toDto(entity, dek).copy(uris = noteUris)
                }
            }
        } catch (_: Exception) {
            showAlert("无法解密本地密码库")
            delay(1200L)
            cancelAndFinish()
            return
        }

        val activeForm = parsedForm
        val token = saveToken
        if (isSaveMode && token != null) {
            val staged = PendingAutofillSaveStore.peek(token)
            if (staged == null) {
                showAlert("保存请求已超时，请重新提交")
                delay(900L)
                cancelAndFinish()
                return
            }
            val pwdStr = String(staged.passwordChars)
            val decision = AutofillSaveResolutionPolicy.resolve(
                existingNotes = decryptedNotes,
                target = staged.target,
                account = staged.account,
                password = pwdStr,
                callingAppLabel = staged.callingAppLabel
            )
            when (decision) {
                is AutofillSaveDecision.AlreadyUpToDate -> {
                    PendingAutofillSaveStore.discard(token)
                    showAlert(
                        if (decision.isMaskedLengthFallback) "仅识别到等长密文，已跳过更新"
                        else "该账号密码已在密码本中"
                    )
                    delay(1000L)
                    setResult(Activity.RESULT_OK)
                    finish()
                }
                is AutofillSaveDecision.UpdateExisting -> {
                    val needsManual = staged.isSuspectedMaskedPassword
                    saveTitleInput = decision.existingNote.title
                    saveAccountInput = decision.existingNote.account.ifBlank { staged.account }
                    saveRequiresManualPassword = needsManual
                    saveManualPasswordInput = ""
                    saveShowPassword = needsManual
                    saveDecision = decision
                    isAuthPassed = true
                }
                is AutofillSaveDecision.CreateNew -> {
                    val needsManual = staged.isSuspectedMaskedPassword
                    saveTitleInput = decision.suggestedTitle
                    saveAccountInput = staged.account
                    saveRequiresManualPassword = needsManual
                    saveManualPasswordInput = ""
                    saveShowPassword = needsManual
                    saveDecision = decision
                    isAuthPassed = true
                }
            }
            return
        }

        val target = activeForm?.target ?: run {
            cancelAndFinish()
            return
        }
        val matches = VaultMatcher.matchForAutofill(decryptedNotes, target)
        val matchedIds = matches.map { it.note.id }.toSet()
        val suggestions = VaultMatcher.rankUnverifiedSuggestions(
            notes = decryptedNotes.filterNot { it.id in matchedIds },
            appLabel = callingAppLabel,
            packageName = (target as? ParsedAutofillTarget.App)?.packageName,
            webHost = (target as? ParsedAutofillTarget.Web)?.normalized?.host
        )
        val isInsecureHttp = (target as? ParsedAutofillTarget.Web)?.normalized?.isInsecureHttp == true

        when (val decision = AutofillResolutionPolicy.decide(matches, suggestions, isInsecureHttp)) {
            is AutofillResolutionMode.DirectFill -> {
                val matchedNote = decision.match.note
                // 阶段7：记录关联最近匹配与条目最近使用（失败不阻断填充）
                runCatching {
                    withContext(Dispatchers.IO) {
                        recordAssociationMatch(decision.match, dek)
                        app.database.vaultDao()
                            .setEntryLastUsedAt(matchedNote.id, System.currentTimeMillis())
                    }
                }
                val dataset = AutofillPresentationFactory.buildFillDataset(this, activeForm, matchedNote)
                if (dataset != null) {
                    RecentAutofillFillTracker.recordFill(
                        targetCanonicalUri = target.canonicalUri,
                        account = matchedNote.account,
                        passwordLength = matchedNote.password.orEmpty().length,
                        elapsedRealtimeMs = SystemClock.elapsedRealtime()
                    )
                    val reply = Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset)
                    setResult(Activity.RESULT_OK, reply)
                } else {
                    setResult(Activity.RESULT_CANCELED)
                }
                finish()
            }
            is AutofillResolutionMode.ShowPicker -> {
                allNotes = decryptedNotes
                trustedMatches = decision.trustedMatches
                unverifiedSuggestions = decision.suggestions
                requiresHttpWarning = decision.requiresHttpWarning
                isAuthPassed = true
            }
        }
    }

    private fun confirmSaveCredential() {
        if (isSubmitting) return
        val token = saveToken ?: return
        val decision = saveDecision ?: return
        val cleanTitle = saveTitleInput.trim()
        val cleanAccount = saveAccountInput.trim()
        if (cleanTitle.isBlank()) {
            showAlert("请填写标题！")
            return
        }
        val manualPwdSnapshot = saveManualPasswordInput
        if (saveRequiresManualPassword) {
            if (manualPwdSnapshot.isEmpty()) {
                showAlert("请输入密码！")
                return
            }
            if (AutofillSaveResolutionPolicy.isSuspectedMaskedPassword(manualPwdSnapshot)) {
                showAlert("密码包含掩码字符，请重新输入！")
                return
            }
        }

        isSubmitting = true
        savePasswordPreview = ""
        lifecycleScope.launch {
            val dek = sessionDek
            val staged = PendingAutofillSaveStore.consume(token)
            if (dek == null || staged == null) {
                AesGcmCipher.wipe(staged?.passwordChars)
                showAlert("保存请求已失效，请重试")
                delay(900L)
                cancelAndFinish()
                return@launch
            }

            try {
                withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    val passwordStr = if (saveRequiresManualPassword) manualPwdSnapshot else String(staged.passwordChars)
                    val noteToSave = when (decision) {
                        is AutofillSaveDecision.UpdateExisting -> decision.existingNote.copy(
                            title = cleanTitle,
                            account = cleanAccount,
                            password = passwordStr,
                            updatedAt = now,
                            uris = decision.mergedUris
                        )
                        is AutofillSaveDecision.CreateNew -> PassNoteDto(
                            id = now,
                            title = cleanTitle,
                            category = decision.suggestedCategory,
                            color = decision.suggestedColorHex,
                            account = cleanAccount,
                            password = passwordStr,
                            extra = "",
                            updatedAt = now,
                            uris = decision.initialUris
                        )
                        is AutofillSaveDecision.AlreadyUpToDate -> return@withContext
                    }

                    val catColor = noteToSave.color ?: VibrantColors.PALETTE[0]
                    // 阶段4：更新既有条目时透传 existing，保留收藏/最近使用/创建时间/分类 id
                    val existingEntry = app.database.vaultDao().getEntryById(noteToSave.id)
                    app.database.vaultDao().saveCategoriesAndEntries(
                        categories = listOf(CategoryEntity(name = noteToSave.category, colorHex = catColor, updatedAt = now)),
                        entries = listOf(
                            VaultCryptoMapper.toEntity(noteToSave, dek, now, existing = existingEntry)
                        )
                    )
                    // 阶段6：自动填充更新密码时旧密码加密留存进密码历史
                    if (decision is AutofillSaveDecision.UpdateExisting &&
                        PasswordHistoryLogic.shouldArchive(
                            decision.existingNote.password, passwordStr
                        )
                    ) {
                        archivePasswordHistory(
                            dek = dek,
                            itemId = noteToSave.id,
                            oldPassword = decision.existingNote.password.orEmpty(),
                            nowMs = now
                        )
                    }
                    for (uri in noteToSave.uris) {
                        val (normalized, uriType) = UriNormalizer.normalizeAnyUri(uri) ?: continue
                        val uriEntity = VaultCryptoMapper.toUriEntity(
                            entryId = noteToSave.id,
                            normalizedUri = normalized,
                            uriType = uriType,
                            dekBytes = dek,
                            isAutoLearned = false,
                            nowMs = now
                        )
                        app.database.vaultEntryUriDao().upsertUriIdempotent(uriEntity)
                    }
                }
                app.prefsRepo.markFirstSetupCompleted()
                app.vaultRepo.refreshAllFromDiskIfUnlocked()
                saveManualPasswordInput = ""
                setResult(Activity.RESULT_OK)
                finish()
            } catch (_: Exception) {
                isSubmitting = false
                showAlert("保存失败，请打开主应用重试")
            } finally {
                AesGcmCipher.wipe(staged.passwordChars)
            }
        }
    }

    private fun onNoteSelected(note: PassNoteDto) {
        if (isSubmitting) return
        val activeForm = parsedForm ?: return
        val target = activeForm.target ?: run {
            cancelAndFinish()
            return
        }
        isSubmitting = true

        lifecycleScope.launch {
            val shouldLearn = rememberBinding && AutofillResolutionPolicy.canOfferAutoLearn(
                target = target,
                note = note,
                autoLearnSettingEnabled = settings.autofillAutoLearnEnabled
            )
            if (shouldLearn) {
                persistAutoLearnedUri(note.id, target)
            }
            // 阶段4：自动填充成功选用记为最近使用（失败不阻断填充）
            // 阶段7：若为已关联命中，同步更新关联最近匹配时间
            runCatching {
                withContext(Dispatchers.IO) {
                    val dek = sessionDek
                    val match = trustedMatches.find { it.note.id == note.id }
                    if (dek != null && match != null) {
                        recordAssociationMatch(match, dek)
                    }
                    app.database.vaultDao()
                        .setEntryLastUsedAt(note.id, System.currentTimeMillis())
                }
            }
            val dataset = AutofillPresentationFactory.buildFillDataset(this@AutofillAuthActivity, activeForm, note)
            if (dataset != null) {
                RecentAutofillFillTracker.recordFill(
                    targetCanonicalUri = target.canonicalUri,
                    account = note.account,
                    passwordLength = note.password.orEmpty().length,
                    elapsedRealtimeMs = SystemClock.elapsedRealtime()
                )
                val reply = Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset)
                setResult(Activity.RESULT_OK, reply)
            } else {
                setResult(Activity.RESULT_CANCELED)
            }
            finish()
        }
    }

    /** 阶段7：更新关联行最近匹配时间（盲索引定位，不解密其他行） */
    private suspend fun recordAssociationMatch(match: AutofillMatchResult, dek: ByteArray) {
        val normalized = UriNormalizer.normalizeAnyUri(match.matchedUri)?.first
            ?: return
        val hash = VaultCryptoMapper.computeUriHash(dek, normalized)
        val row = app.database.vaultEntryUriDao()
            .findByEntryAndHash(match.note.id, hash) ?: return
        app.database.vaultEntryUriDao()
            .updateLastMatchedAt(row.uriId, System.currentTimeMillis())
    }

    /** 阶段6：旧密码加密留存（随机行 id 绑 AAD，超上限清理最旧） */
    private suspend fun archivePasswordHistory(
        dek: ByteArray,
        itemId: Long,
        oldPassword: String,
        nowMs: Long
    ) {
        var inserted = false
        repeat(3) {
            if (inserted) return@repeat
            val candidate = SecureRandom().nextLong() and Long.MAX_VALUE
            if (candidate == 0L) return@repeat
            inserted = runCatching {
                app.database.vaultDao().insertPasswordHistory(
                    PasswordHistoryEntity(
                        id = candidate,
                        itemId = itemId,
                        passwordEnc = VaultCryptoMapper.encryptPasswordHistory(
                            dek, candidate, itemId, oldPassword
                        ),
                        changedAt = nowMs
                    )
                )
            }.isSuccess
        }
        if (!inserted) return
        val rows = app.database.vaultDao().getPasswordHistoryForEntry(itemId)
        for (row in rows.drop(PasswordHistoryLogic.MAX_ENTRIES)) {
            app.database.vaultDao().deletePasswordHistoryById(row.id)
        }
    }

    private suspend fun persistAutoLearnedUri(entryId: Long, target: ParsedAutofillTarget) {
        // 仅用本次已认证会话 DEK；无 DEK 时跳过自动记忆，不无认证解封
        val dek = sessionDek ?: return
        val uriType = if (target is ParsedAutofillTarget.App) UriNormalizer.URI_TYPE_APP else UriNormalizer.URI_TYPE_WEB
        try {
            withContext(Dispatchers.IO) {
                val entity = VaultCryptoMapper.toUriEntity(
                    entryId = entryId,
                    normalizedUri = target.canonicalUri,
                    uriType = uriType,
                    dekBytes = dek,
                    isAutoLearned = true
                )
                app.database.vaultEntryUriDao().upsertUriIdempotent(entity)
            }
            app.prefsRepo.markFirstSetupCompleted()
            app.vaultRepo.refreshAllFromDiskIfUnlocked()
        } catch (_: Exception) {
            // 自动记忆失败不得阻断本次凭据填充
        }
    }

    private fun resolveAppLabel(pkg: String): String? = runCatching {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun showAlert(message: String) {
        val severity = when {
            listOf("失败", "错误", "锁定", "无法", "缺失", "等长密文").any { message.contains(it) } -> AlertSeverity.ERROR
            else -> AlertSeverity.INFO
        }
        alertBanner = AlertBannerState(message, isBottom = false, severity = severity)
        alertJob?.cancel()
        alertJob = lifecycleScope.launch {
            delay(2000L)
            alertBanner = null
        }
    }

    private fun cancelAndFinish() {
        if (isClosingSheet) return
        val hasVisibleSheet = isAuthPassed
        if (!hasVisibleSheet) {
            finishCanceledImmediately()
            return
        }
        isClosingSheet = true
        lifecycleScope.launch {
            delay(AUTOFILL_SHEET_EXIT_DURATION_MS + 5L)
            finishCanceledImmediately()
        }
    }

    private fun finishCanceledImmediately() {
        savePasswordPreview = ""
        saveManualPasswordInput = ""
        saveToken?.let { PendingAutofillSaveStore.discard(it) }
        setResult(Activity.RESULT_CANCELED)
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}

