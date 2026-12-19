package com.ricardo.mengfuqiao.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.ricardo.mengfuqiao.ui.auth.AuthSplashScreen
import com.ricardo.mengfuqiao.ui.auth.MasterPasswordDialog
import com.ricardo.mengfuqiao.ui.components.LaClaveConfirmDialog as MigrationConfirmDialog
import com.ricardo.mengfuqiao.ui.components.FloatingAlertBanner
import com.ricardo.mengfuqiao.ui.components.LaClaveConfirmDialog
import com.ricardo.mengfuqiao.ui.editor.AutofillConfigTopDrawer
import com.ricardo.mengfuqiao.ui.editor.PassEditorDrawer
import com.ricardo.mengfuqiao.data.vault.AssetLogic
import com.ricardo.mengfuqiao.data.vault.TOTP_ITEM_TYPE
import com.ricardo.mengfuqiao.data.vault.TotpLogic
import com.ricardo.mengfuqiao.ui.passwords.PasswordListScreen
import com.ricardo.mengfuqiao.ui.vault.VaultAssetScreen
import com.ricardo.mengfuqiao.data.vault.VaultSortMode
import com.ricardo.mengfuqiao.ui.settings.AboutDialog
import com.ricardo.mengfuqiao.ui.settings.AutofillGuideDialog
import com.ricardo.mengfuqiao.ui.settings.CryptoBackupDialogs
import com.ricardo.mengfuqiao.ui.settings.SettingsScreen
import com.ricardo.mengfuqiao.ui.state.CryptoDialogMode
import com.ricardo.mengfuqiao.ui.state.LaClaveUiState
import com.ricardo.mengfuqiao.ui.state.LaClaveViewModel
import com.ricardo.mengfuqiao.ui.state.MainTab
import com.ricardo.mengfuqiao.ui.theme.LaClaveBoldWeight
import com.ricardo.mengfuqiao.ui.theme.LaClaveTheme
import com.ricardo.mengfuqiao.ui.theme.adaptAccentColor

@Composable
fun LaClaveRootScreen(
    state: LaClaveUiState,
    viewModel: LaClaveViewModel,
    appVersion: String,
    onRequestBiometric: () -> Unit,
    onRequestEnableBiometric: () -> Unit = {},
    onRequestBiometricReauth: () -> Unit = {},
    onRequestCreateExportFile: (String) -> Unit,
    onRequestOpenImportFile: () -> Unit,
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    val isDark = state.settings.themeMode == "dark"
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    BackHandler(enabled = state.isAuthPassed) {
        when {
            state.cryptoDialog.isOpen -> viewModel.closeCryptoDialog()
            state.showAboutDialog -> viewModel.setShowAboutDialog(false)
            state.showAutofillGuideDialog -> viewModel.setShowAutofillGuideDialog(false)
            state.showAutofillBindingDialog -> viewModel.closeAutofillBindingDialog()
            state.deleteConfirmNoteId != null -> viewModel.requestDeleteNote(null)
            state.isEditorOpen -> viewModel.closeEditor()
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs <= 2000L) {
                    onExitApp()
                } else {
                    lastBackPressMs = now
                    viewModel.showAlert("再划一次退出 App", isBottom = true)
                }
            }
        }
    }

    val rawNonConfigBlur = when {
        state.cryptoDialog.isOpen || state.showAboutDialog || state.showAutofillGuideDialog ||
            state.deleteConfirmNoteId != null -> 8.dp
        else -> 0.dp
    }
    val nonConfigBlurRadius by animateDpAsState(
        targetValue = rawNonConfigBlur,
        animationSpec = tween(durationMillis = 280),
        label = "root_blur_radius"
    )
    val solidBackdropAlpha by animateFloatAsState(
        targetValue = if (state.showAutofillBindingDialog) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (state.showAutofillBindingDialog) 360 else 440,
            easing = FastOutSlowInEasing
        ),
        label = "config_solid_backdrop_alpha"
    )
    var baseSunkTopInRootPx by remember { mutableStateOf<Float?>(null) }
    var liveTopDrawerBottomPx by remember { mutableStateOf<Float?>(null) }

    LaClaveTheme(
        isDark = isDark,
        fontSizeMode = state.settings.fontSizeMode
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (nonConfigBlurRadius > 0.dp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.blur(nonConfigBlurRadius)
                        } else Modifier
                    )
            ) {
                if (state.migrationPromptPending) {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                } else if (!state.isMigrationReady) {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                } else if (!state.isAuthPassed) {
                    AuthSplashScreen(
                        isDark = isDark,
                        skipAnimation = state.isAutoLocked,
                        // 仅指纹已启用（CryptoObject）或主密码未设置（bootstrap）时自动弹验证；
                        // 未启用时自动弹只会回退主密码，故不自动触发
                        autoTriggerBiometric = !state.isAutoLocked &&
                            (state.biometric.enabled || !state.masterPassword.isSet) &&
                            state.masterPassword.dialogMode ==
                            com.ricardo.mengfuqiao.ui.state.MasterPasswordDialogMode.NONE,
                        disableTrigger = state.masterPassword.dialogMode !=
                            com.ricardo.mengfuqiao.ui.state.MasterPasswordDialogMode.NONE,
                        biometricEnabled = state.biometric.enabled,
                        masterPasswordSet = state.masterPassword.isSet,
                        onTriggerBiometric = onRequestBiometric,
                        // 键盘图标：主密码已设置时直达主密码入口（锁屏密码不再解封 DEK）；
                        // 未设置时走 bootstrap 的指纹/锁屏认证
                        onOpenLockScreenKeypad = if (state.masterPassword.isSet) {
                            viewModel::openMasterPasswordVerify
                        } else {
                            onRequestBiometric
                        },
                        onUseMasterPassword = viewModel::openMasterPasswordVerify
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {

                        val shouldPadIme = !state.isEditorOpen && !state.cryptoDialog.isOpen
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .then(
                                    if (shouldPadIme) {
                                        Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                                    } else Modifier
                                )
                        ) {
                            AnimatedContent(
                                targetState = state.activeTab,
                                transitionSpec = {
                                    (fadeIn(tween(200)) + scaleIn(tween(200), initialScale = 0.98f)) togetherWith
                                        fadeOut(tween(140))
                                },
                                label = "main_tabs"
                            ) { tab ->
                                when (tab) {
                                    MainTab.HOME -> PasswordListScreen(
                                        notes = AssetLogic.loginNotesOf(state.notes),
                                        categories = state.categories,
                                        visiblePasswordIds = state.visiblePasswordIds,
                                        allowPasswordCopy = state.settings.allowPasswordCopy,
                                        sortMode = VaultSortMode.fromName(
                                            state.settings.passwordSortMode
                                        ),
                                        onTogglePasswordVisibility = viewModel::togglePasswordVisibility,
                                        onEditNote = { id -> viewModel.openEditor(id) },
                                        onAddWithBrand = { brand ->
                                            if (brand == null) viewModel.openEditor(null)
                                            else viewModel.openEditorWithBrand(brand.name, brand.category)
                                        },
                                        onCopyAccount = { note ->
                                            viewModel.copySensitive(
                                                context, note.account,
                                                "账号已复制，${state.settings.clipboardClearSeconds} 秒后自动清除",
                                                markSensitive = false, noteId = note.id
                                            )
                                        },
                                        onCopyPassword = { note ->
                                            viewModel.copySensitive(
                                                context, note.password.orEmpty(),
                                                "密码已复制，${state.settings.clipboardClearSeconds} 秒后自动清除",
                                                noteId = note.id
                                            )
                                        },
                                        onToggleFavorite = { note ->
                                            viewModel.setNoteFavorite(
                                                note.id, !note.isFavorite
                                            )
                                        },
                                        onDeleteNote = { id -> viewModel.requestDeleteNote(id) },
                                        onSortModeChange = { mode ->
                                            viewModel.setPasswordSortMode(mode.name)
                                        },
                                        onCreateCategory = viewModel::createCategory,
                                        onRenameCategory = viewModel::renameCategory,
                                        onDeleteCategory = viewModel::deleteCategory,
                                        onRestoreHistory = { note, entry ->
                                            viewModel.restorePasswordHistory(
                                                note.id, entry.id
                                            )
                                        },
                                        onDeleteHistory = { note, entry ->
                                            viewModel.deletePasswordHistory(
                                                note.id, entry.id
                                            )
                                        },
                                        onClearHistory = { note ->
                                            viewModel.clearPasswordHistory(note.id)
                                        },
                                        onCopyHistory = { note, entry ->
                                            viewModel.copySensitive(
                                                context, entry.password,
                                                "历史密码已复制，${state.settings.clipboardClearSeconds} 秒后自动清除",
                                                noteId = note.id
                                            )
                                        }
                                    )

                                    MainTab.VAULT -> VaultAssetScreen(
                                        assets = AssetLogic.assetsOf(state.notes),
                                        allowCopy = state.settings.allowPasswordCopy,
                                        onSaveAsset = viewModel::saveAsset,
                                        onToggleFavorite = { asset ->
                                            viewModel.setNoteFavorite(
                                                asset.id, !asset.isFavorite
                                            )
                                        },
                                        onDeleteAsset = { id ->
                                            viewModel.requestDeleteNote(id)
                                        },
                                        onCopyField = { asset, label, value ->
                                            viewModel.copySensitive(
                                                context, value,
                                                "$label 已复制，${state.settings.clipboardClearSeconds} 秒后自动清除",
                                                noteId = asset.id
                                            )
                                        },
                                        totps = TotpLogic.totpsOf(state.notes),
                                        onSaveTotp = viewModel::saveAsset,
                                        onToggleFavoriteTotp = { item ->
                                            viewModel.setNoteFavorite(
                                                item.id, !item.isFavorite
                                            )
                                        },
                                        onDeleteTotp = { id ->
                                            viewModel.requestDeleteNote(id)
                                        },
                                        onCopyTotpCode = { item, code ->
                                            viewModel.copySensitive(
                                                context, code,
                                                "验证码已复制，${state.settings.clipboardClearSeconds} 秒后自动清除",
                                                noteId = item.id
                                            )
                                        }
                                    )

                                    MainTab.SETTINGS -> SettingsScreen(
                                        settings = state.settings,
                                        onUpdateSettings = viewModel::updateSettings,
                                        onOpenExport = { viewModel.openExportReauth() },
                                        onOpenImport = {
                                            viewModel.scanLatestBackupOrPickFile(context, onRequestOpenImportFile)
                                        },
                                        onOpenSmartConvert = { viewModel.openCryptoDialog(CryptoDialogMode.SMART_CONVERT) },
                                        onOpenAbout = { viewModel.setShowAboutDialog(true) },
                                        onOpenAutofillGuide = { viewModel.setShowAutofillGuideDialog(true) },
                                        masterPasswordSet = state.masterPassword.isSet,
                                        biometricEnabled = state.biometric.enabled,
                                        onToggleBiometric = { wantEnable ->
                                            if (wantEnable) {
                                                onRequestEnableBiometric()
                                            } else {
                                                viewModel.disableBiometric()
                                            }
                                        },
                                        onOpenChangeMasterPassword = {
                                            if (state.masterPassword.isSet) {
                                                viewModel.openChangeMasterPassword()
                                            } else {
                                                viewModel.openMasterPasswordVerify()
                                            }
                                        },
                                        onBeforeExternalJump = { viewModel.autoLock.isSystemIntentActive = true },
                                        onShowAlert = { msg, isBottom -> viewModel.showAlert(msg, isBottom) },
                                        loginNotes = AssetLogic.loginNotesOf(state.notes),
                                        associations = state.associations,
                                        onAddAssociation = viewModel::addAssociation,
                                        onUpdateAssociation = viewModel::updateAssociation,
                                        onRemoveAssociation = viewModel::removeAssociation,
                                        onClearAutoLearnedAssociations =
                                            viewModel::clearAutoLearnedAssociations,
                                        allNotes = state.notes,
                                        securityEvents = state.securityEvents,
                                        vaultCreatedAt = state.vaultCreatedAt,
                                        onOpenSecurityEntry = { entryId ->
                                            viewModel.selectTab(MainTab.HOME)
                                            viewModel.openEditor(entryId)
                                        },
                                        onSecurityCenterOpened = { detail ->
                                            viewModel.refreshSecurityEvents(detail)
                                        }
                                    )
                                }
                            }
                        }

                        // 底部任务栏：Type-C 状悬浮长条胶囊（液态玻璃）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 28.dp, vertical = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            // 液态玻璃 Q 弹拖动：横向拉动时胶囊跟手移动并拉伸，松手弹簧回弹
                            var pillDragX by remember { mutableStateOf(0f) }
                            var pillDragging by remember { mutableStateOf(false) }
                            val pillOffsetX by animateFloatAsState(
                                targetValue = if (pillDragging) pillDragX else 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessLow
                                ),
                                label = "pill_offset"
                            )
                            val pillStretch by animateFloatAsState(
                                targetValue = if (pillDragging) {
                                    1f + (kotlin.math.abs(pillDragX) / 900f).coerceAtMost(0.16f)
                                } else 1f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessLow
                                ),
                                label = "pill_stretch"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(58.dp)
                                    .graphicsLayer {
                                        translationX = pillOffsetX * 0.45f
                                        scaleX = pillStretch
                                        scaleY = 2f - pillStretch
                                    }
                                    .pointerInput(Unit) {
                                        detectHorizontalDragGestures(
                                            onDragStart = { pillDragging = true },
                                            onDragEnd = {
                                                pillDragging = false
                                                pillDragX = 0f
                                            },
                                            onDragCancel = {
                                                pillDragging = false
                                                pillDragX = 0f
                                            }
                                        ) { change, dragAmount ->
                                            change.consume()
                                            pillDragX = (pillDragX + dragAmount).coerceIn(-260f, 260f)
                                        }
                                    }
                                    .clip(RoundedCornerShape(29.dp))
                                    .background(
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                            .copy(alpha = 0.94f)
                                    )
                                    .border(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(29.dp)
                                    )
                                    .padding(5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                listOf(
                                    Triple(MainTab.HOME, "密码", Icons.Rounded.Lock),
                                    Triple(MainTab.VAULT, "保险库", Icons.Rounded.Shield),
                                    Triple(MainTab.SETTINGS, "我", Icons.Rounded.Person)
                                ).forEach { (tab, label, icon) ->
                                    val selected = state.activeTab == tab
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxSize()
                                            .clip(RoundedCornerShape(24.dp))
                                            .background(
                                                if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else Color.Transparent
                                            )
                                            .clickable { viewModel.selectTab(tab) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            val tabColor = if (selected) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                            Icon(
                                                icon,
                                                contentDescription = label,
                                                tint = tabColor,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(Modifier.size(6.dp))
                                            Text(
                                                label,
                                                fontWeight = LaClaveBoldWeight,
                                                color = tabColor
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 配置抽屉打开时将底层平滑隐退为无 Blob 的纯色背景，确保双抽屉位于同一清晰视觉前景层
            if (state.isAuthPassed && solidBackdropAlpha > 0.005f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(20f)
                        .background(MaterialTheme.colorScheme.background.copy(alpha = solidBackdropAlpha))
                )
            }

            if (state.isAuthPassed && state.activeTab == MainTab.HOME) {
                val topInsetDp = 0.dp
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(30f)
                        .padding(top = topInsetDp)
                        .then(
                            if (nonConfigBlurRadius > 0.dp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Modifier.blur(nonConfigBlurRadius)
                            } else Modifier
                        )
                ) {
                    val editingNote = state.editingNoteId?.let { id -> state.notes.find { it.id == id } }
                    PassEditorDrawer(
                        isOpen = state.isEditorOpen,
                        isSearchDrawerHidden = false,
                        isDark = isDark,
                        editingNote = editingNote,
                        editorUris = state.editorUris,
                        editorDraft = state.editorDraft,
                        isAutofillConfigOpen = state.showAutofillBindingDialog,
                        magneticTopDrawerBottomPx = liveTopDrawerBottomPx,
                        allNotes = AssetLogic.loginNotesOf(state.notes),
                        categoryNames = state.categories.map { it.name },
                        onOpenNew = { viewModel.openEditor(null) },
                        onDismiss = viewModel::closeEditor,
                        onSave = viewModel::saveNote,
                        onRequestDelete = { id -> viewModel.requestDeleteNote(id) },
                        onOpenAutofillBinding = viewModel::openAutofillBindingDialog,
                        onDraftChange = viewModel::updateEditorDraft,
                        onBaseSunkTopMeasured = { baseSunkTopInRootPx = it },
                        onShowAlert = { msg -> viewModel.showAlert(msg) }
                    )
                }
            }

            if (state.isAuthPassed) {
                AutofillConfigTopDrawer(
                    isOpen = state.showAutofillBindingDialog,
                    isDark = isDark,
                    accentHex = state.autofillBindingAccentHex,
                    accountTitle = state.editorDraft?.title.orEmpty(),
                    initialUris = state.autofillBindingDraftUris ?: state.editorUris,
                    baseSunkTopInRootPx = baseSunkTopInRootPx,
                    onWorkingUrisChange = viewModel::updateAutofillBindingDraftUris,
                    onDismiss = viewModel::closeAutofillBindingDialog,
                    onConfirm = viewModel::updateEditorUris,
                    onLiveBottomChanged = { liveTopDrawerBottomPx = it },
                    onShowAlert = { msg -> viewModel.showAlert(msg, isBottom = false) }
                )

                Box(modifier = Modifier.fillMaxSize().zIndex(60f)) {
                CryptoBackupDialogs(
                    state = state.cryptoDialog,
                    isDark = isDark,
                    onDismiss = viewModel::closeCryptoDialog,
                    onExportConfirm = { pwd ->
                        viewModel.prepareExportBackup(pwd, onRequestCreateExportFile)
                    },
                    onImportConfirm = viewModel::executeImportBackup,
                    onSmartImportUseDiscovered = { viewModel.loadDiscoveredBackupAndPromptPassword(context) },
                    onSmartImportManualPick = {
                        viewModel.closeCryptoDialog()
                        onRequestOpenImportFile()
                    },
                    onSmartConvertParse = viewModel::parseSmartConvert,
                    onSmartConvertBack = { viewModel.openCryptoDialog(CryptoDialogMode.SMART_CONVERT) },
                    onSmartConvertCommit = viewModel::confirmSmartConvertAppend,
                    onShowAlert = { msg -> viewModel.showAlert(msg) },
                    masterPasswordSet = state.masterPassword.isSet,
                    biometricEnabled = state.biometric.enabled,
                    onReauthMasterConfirm = viewModel::verifyMasterPasswordForExport,
                    onReauthBiometric = onRequestBiometricReauth,
                    onRestoreModeChange = viewModel::setRestoreMode
                )

                AboutDialog(
                    isOpen = state.showAboutDialog,
                    isDark = isDark,
                    appVersion = appVersion,
                    onShowAlert = { msg -> viewModel.showAlert(msg, isBottom = false) },
                    onBeforeExternalJump = { viewModel.autoLock.isSystemIntentActive = true },
                    onDismiss = { viewModel.setShowAboutDialog(false) }
                )

                AutofillGuideDialog(
                    isOpen = state.showAutofillGuideDialog,
                    isDark = isDark,
                    onDismiss = { viewModel.setShowAutofillGuideDialog(false) }
                )

                LaClaveConfirmDialog(
                    isDark = isDark,
                    visible = state.deleteConfirmNoteId != null,
                    title = when {
                        state.notes.any {
                            it.id == state.deleteConfirmNoteId &&
                                it.itemType == TOTP_ITEM_TYPE
                        } -> "确认删除此动态密钥？"
                        state.notes.any {
                            it.id == state.deleteConfirmNoteId &&
                                com.ricardo.mengfuqiao.data.vault.AssetType
                                    .isAssetType(it.itemType)
                        } -> "确认删除此资产？"
                        else -> "确认删除此账号？"
                    },
                    message = "此操作不可逆，删除后数据将无法找回。",
                    confirmText = "确认删除",
                    confirmColor = adaptAccentColor(Color(0xFFA10022), isDark),
                    onDismiss = { viewModel.requestDeleteNote(null) },
                    onConfirm = viewModel::confirmDeleteNote
                )

                }
            }

            // 主密码解锁/设置成功后的一次性指纹启用提示（拒绝后不再弹，设置页可随时启用）
            if (state.isAuthPassed && state.biometric.showEnablePrompt) {
                LaClaveConfirmDialog(
                    isDark = isDark,
                    visible = true,
                    title = "启用指纹解锁？",
                    message = "指纹将与本机安全硬件绑定，用于快速解锁；主密码仍是保险库的根验证，忘记主密码无法恢复。新增或删除指纹后需用主密码重新启用。",
                    confirmText = "启用",
                    confirmColor = adaptAccentColor(Color(0xFF007AFF), isDark),
                    onDismiss = viewModel::dismissBiometricEnablePrompt,
                    onConfirm = {
                        viewModel.hideBiometricEnablePromptForAttempt()
                        onRequestEnableBiometric()
                    }
                )
            }

            MasterPasswordDialog(
                state = state.masterPassword,
                isDark = isDark,
                onDismiss = viewModel::closeMasterPasswordDialog,
                onSubmitVerify = viewModel::submitMasterPasswordVerify,
                onSubmitSetup = viewModel::submitMasterPasswordSetup,
                onSubmitChange = viewModel::submitChangeMasterPassword
            )

            MigrationConfirmDialog(
                isDark = isDark,
                visible = state.migrationPromptPending,
                title = "升级前备份提醒",
                message = "保险库将升级到新格式（主密码保护）。建议先确认已有加密备份；升级会自动保留旧库副本并在解锁后校验，校验通过才删除。",
                confirmText = "继续升级",
                confirmColor = adaptAccentColor(Color(0xFF007AFF), isDark),
                onDismiss = { },
                onConfirm = viewModel::confirmMigrationBackupPrompt
            )

            FloatingAlertBanner(alert = state.alertBanner)
            }
        }
    }
}
