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
import com.ricardo.mengfuqiao.core.crypto.KeystoreEnvelopeManager
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.db.entities.CategoryEntity
import com.ricardo.mengfuqiao.data.prefs.AppSettings
import com.ricardo.mengfuqiao.data.vault.VibrantColors
import com.ricardo.mengfuqiao.ui.components.FloatingAlertBanner
import com.ricardo.mengfuqiao.ui.state.AlertBannerState
import com.ricardo.mengfuqiao.ui.state.AlertSeverity
import com.ricardo.mengfuqiao.ui.theme.LaClaveTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 透明认证与轻量选择 Activity：
 * - 独立解包局部临时 DEK 并在 finally 立即清零，不写入也不污染主 App 会话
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
        savePasswordPreview = ""
        saveManualPasswordInput = ""
        saveToken?.let { PendingAutofillSaveStore.discard(it) }
        BiometricAuthHelper.resetPromptState()
        super.onDestroy()
    }

    private fun maybeTriggerAuthPrompt() {
        if (!readyForAuth || hasPromptedBiometric || isAuthPassed) return
        hasPromptedBiometric = true
        BiometricAuthHelper.authenticate(
            activity = this,
            onSuccess = { lifecycleScope.launch { resolveVaultAndProceed() } },
            onUnavailable = { cancelAndFinish() },
            subtitleOverride = if (isSaveMode) "验证身份以保存密码" else "验证身份以自动填充",
            onError = { cancelAndFinish() }
        )
    }

    private suspend fun resolveVaultAndProceed() {
        val wrap = app.prefsRepo.getKeyWrap()
        if (wrap == null) {
            showAlert("安全密钥缺失，请先打开主应用恢复")
            delay(1200L)
            cancelAndFinish()
            return
        }

        var ephemeralDek: ByteArray? = null
        val decryptedNotes = try {
            withContext(Dispatchers.IO) {
                ephemeralDek = KeystoreEnvelopeManager.unwrapDek(wrap.wrappedDek, wrap.wrapIv)
                val dek = checkNotNull(ephemeralDek)
                val entities = app.database.vaultDao().getActiveEntries()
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
        } finally {
            AesGcmCipher.wipe(ephemeralDek)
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
            val wrap = app.prefsRepo.getKeyWrap()
            val staged = PendingAutofillSaveStore.consume(token)
            if (wrap == null || staged == null) {
                AesGcmCipher.wipe(staged?.passwordChars)
                showAlert("保存请求已失效，请重试")
                delay(900L)
                cancelAndFinish()
                return@launch
            }

            var ephemeralDek: ByteArray? = null
            try {
                withContext(Dispatchers.IO) {
                    ephemeralDek = KeystoreEnvelopeManager.unwrapDek(wrap.wrappedDek, wrap.wrapIv)
                    val dek = checkNotNull(ephemeralDek)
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
                    app.database.vaultDao().saveCategoriesAndEntries(
                        categories = listOf(CategoryEntity(name = noteToSave.category, colorHex = catColor, updatedAt = now)),
                        entries = listOf(VaultCryptoMapper.toEntity(noteToSave, dek, now))
                    )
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
                AesGcmCipher.wipe(ephemeralDek)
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

    private suspend fun persistAutoLearnedUri(entryId: Long, target: ParsedAutofillTarget) {
        val wrap = app.prefsRepo.getKeyWrap() ?: return
        val uriType = if (target is ParsedAutofillTarget.App) UriNormalizer.URI_TYPE_APP else UriNormalizer.URI_TYPE_WEB
        var ephemeralDek: ByteArray? = null
        try {
            withContext(Dispatchers.IO) {
                ephemeralDek = KeystoreEnvelopeManager.unwrapDek(wrap.wrappedDek, wrap.wrapIv)
                val dek = checkNotNull(ephemeralDek)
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
        } finally {
            AesGcmCipher.wipe(ephemeralDek)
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

