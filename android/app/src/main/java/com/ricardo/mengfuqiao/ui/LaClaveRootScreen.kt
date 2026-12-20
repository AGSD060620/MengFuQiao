package com.ricardo.mengfuqiao.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.ricardo.mengfuqiao.ui.auth.AuthSplashScreen
import com.ricardo.mengfuqiao.ui.auth.LegacyMasterPasswordDialog
import com.ricardo.mengfuqiao.ui.components.LaClaveConfirmDialog as MigrationConfirmDialog
import com.ricardo.mengfuqiao.ui.components.FloatingAlertBanner
import com.ricardo.mengfuqiao.ui.components.LiquidGlassTabBar
import com.ricardo.mengfuqiao.ui.components.LaClaveConfirmDialog
import com.ricardo.mengfuqiao.ui.editor.PassEditorDrawer
import com.ricardo.mengfuqiao.data.vault.AssetLogic
import com.ricardo.mengfuqiao.data.vault.TOTP_ITEM_TYPE
import com.ricardo.mengfuqiao.data.vault.TotpLogic
import com.ricardo.mengfuqiao.ui.passwords.PasswordListScreen
import com.ricardo.mengfuqiao.ui.vault.VaultAssetScreen
import com.ricardo.mengfuqiao.data.vault.VaultSortMode
import com.ricardo.mengfuqiao.ui.settings.AboutDialog
import com.ricardo.mengfuqiao.ui.settings.CryptoBackupDialogs
import com.ricardo.mengfuqiao.ui.settings.SettingsScreen
import com.ricardo.mengfuqiao.ui.state.CryptoDialogMode
import com.ricardo.mengfuqiao.ui.state.LaClaveUiState
import com.ricardo.mengfuqiao.ui.state.LaClaveViewModel
import com.ricardo.mengfuqiao.ui.state.MainTab
import com.ricardo.mengfuqiao.ui.theme.LaClaveTheme
import com.ricardo.mengfuqiao.ui.theme.adaptAccentColor

@Composable
fun LaClaveRootScreen(
    state: LaClaveUiState,
    viewModel: LaClaveViewModel,
    appVersion: String,
    onRequestBiometric: () -> Unit,
    onResumePendingDeviceAuth: () -> Unit = {},
    onRequestRebindDeviceAuth: () -> Unit = {},
    onRequestDeviceReauth: () -> Unit = {},
    onRequestCreateExportFile: (String) -> Unit,
    onRequestOpenImportFile: () -> Unit,
    onRequestOpenStratumFile: () -> Unit = {},
    onExitApp: () -> Unit
) {
    val context = LocalContext.current
    // 旧路径拿到 DEK 后 ViewModel 已备好过渡包裹 Cipher，自动续弹验证
    androidx.compose.runtime.LaunchedEffect(state.deviceAuth.promptRequest) {
        if (state.deviceAuth.promptRequest > 0L) onResumePendingDeviceAuth()
    }
    // 入口验证关闭时打开应用直接进入（敏感查看/复制仍需验证）
    androidx.compose.runtime.LaunchedEffect(
        state.settings.entryAuthEnabled, state.isAuthPassed, state.isMigrationReady
    ) {
        if (!state.settings.entryAuthEnabled && !state.isAuthPassed &&
            state.isMigrationReady
        ) {
            viewModel.tryEntryAutoUnlock()
        }
    }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val isDark = when (state.settings.themeMode) {
        "dark" -> true
        "light" -> false
        else -> systemDark // system：跟随系统深浅色
    }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    BackHandler(enabled = state.isAuthPassed) {
        when {
            state.cryptoDialog.isOpen -> viewModel.closeCryptoDialog()
            state.showAboutDialog -> viewModel.setShowAboutDialog(false)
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

    val rawBlur = when {
        state.cryptoDialog.isOpen || state.showAboutDialog ||
            state.deleteConfirmNoteId != null -> 8.dp
        else -> 0.dp
    }
    val blurRadius by animateDpAsState(
        targetValue = rawBlur,
        animationSpec = tween(durationMillis = 280),
        label = "root_blur_radius"
    )
    LaClaveTheme(
        isDark = isDark,
        fontSizeMode = state.settings.fontSizeMode
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            // 根背景：极淡纵向渐变 + 两团低透明度光晕，衬托各页磨砂玻璃
            // （导航栏/设置分组/编辑器面板）的半透明底，克制不抢内容。
            val rootBackgroundBrush = if (isDark) {
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF262626),
                        Color(0xFF212121),
                        Color(0xFF171717)
                    )
                )
            } else {
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White,
                        Color(0xFFF7F7F8),
                        Color(0xFFF1F1F1)
                    )
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(rootBackgroundBrush)
            ) {
            // 右上光晕（品牌青绿，极淡）
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 140.dp, y = (-160).dp)
                    .size(420.dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF10A37F).copy(alpha = if (isDark) 0.07f else 0.045f),
                                Color.Transparent
                            )
                        )
                    )
            )
            // 左下光晕（冷蓝，极淡，与右上平衡）
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = (-160).dp, y = 140.dp)
                    .size(460.dp)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF007AFF).copy(alpha = if (isDark) 0.05f else 0.035f),
                                Color.Transparent
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (blurRadius > 0.dp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.blur(blurRadius)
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
                        // 已绑定/过渡/首次创建时自动弹验证；损坏时不自动弹
                        autoTriggerBiometric = state.settings.entryAuthEnabled &&
                            !state.isAutoLocked &&
                            state.deviceAuth.authState !=
                            com.ricardo.mengfuqiao.core.security.VaultAuthState.BROKEN &&
                            !state.legacyTransition.showDialog,
                        disableTrigger = state.legacyTransition.showDialog,
                        authState = state.deviceAuth.authState,
                        onTriggerBiometric = onRequestBiometric,
                        // 键盘图标与指纹图标同一入口：系统弹窗内可选锁屏密码
                        onOpenLockScreenKeypad = onRequestBiometric,
                        onUseLegacyMaster = viewModel::openLegacyMasterDialog,
                        onResetVault = viewModel::requestResetVaultConfirm
                    )
                } else {
                    // enableEdgeToEdge 下主内容区统一避让状态栏（各页标题自带 14dp 顶部间距，
                    // 合计为状态栏高度 + 14dp；弹层 TopSheet 自带 statusBarsPadding 不受影响）
                    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {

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
                            // 三页切换：按方向横向滑入滑出 + 淡入淡出，避免网页式硬切
                            AnimatedContent(
                                targetState = state.activeTab,
                                transitionSpec = {
                                    val forward = targetState.ordinal > initialState.ordinal
                                    val dir = if (forward) 1 else -1
                                    (slideInHorizontally(
                                        animationSpec = tween(320, easing = FastOutSlowInEasing),
                                        initialOffsetX = { width -> dir * width / 3 }
                                    ) + fadeIn(tween(320, easing = FastOutSlowInEasing))) togetherWith
                                        (slideOutHorizontally(
                                            animationSpec = tween(320, easing = FastOutSlowInEasing),
                                            targetOffsetX = { width -> -dir * width / 3 }
                                        ) + fadeOut(tween(220, easing = FastOutSlowInEasing)))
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
                                        onSetPasswordVisible = viewModel::setPasswordVisible,
                                        onEditNote = { id -> viewModel.openEditor(id) },
                                        onAddWithBrand = { brand ->
                                            if (brand == null) viewModel.openEditor(null)
                                            else viewModel.openEditorWithBrand(brand.name, brand.category, brand.id)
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
                                        totpPlaintextDisplay = state.settings.totpPlaintextDisplay,
                                        totpCopyRequiresAuth = state.settings.totpCopyRequiresAuth,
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
                                        onOpenStratumImport = onRequestOpenStratumFile,
                                        onSetEntryAuthEnabled = viewModel::setEntryAuthEnabled,
                                        onOpenAbout = { viewModel.setShowAboutDialog(true) },
                                        deviceAuthBound = state.deviceAuth.bound,
                                        onRebindDeviceAuth = onRequestRebindDeviceAuth,
                                        onShowAlert = { msg, isBottom -> viewModel.showAlert(msg, isBottom) },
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

                        // 底部导航栏：液态玻璃悬浮栏（点击切换，选中胶囊平滑滑动）
                        LiquidGlassTabBar(
                            activeTab = state.activeTab,
                            isDark = isDark,
                            onSelectTab = viewModel::selectTab
                        )
                    }
                }
            }

            if (state.isAuthPassed && state.activeTab == MainTab.HOME) {
                val topInsetDp = 0.dp
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(30f)
                        .padding(top = topInsetDp)
                        .then(
                            if (blurRadius > 0.dp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Modifier.blur(blurRadius)
                            } else Modifier
                        )
                ) {
                    val editingNote = state.editingNoteId?.let { id -> state.notes.find { it.id == id } }
                    PassEditorDrawer(
                        isOpen = state.isEditorOpen,
                        isSearchDrawerHidden = false,
                        isDark = isDark,
                        editingNote = editingNote,
                        editorDraft = state.editorDraft,
                        allNotes = AssetLogic.loginNotesOf(state.notes),
                        categoryNames = state.categories.map { it.name },
                        onOpenNew = { viewModel.openEditor(null) },
                        onDismiss = viewModel::closeEditor,
                        onSave = viewModel::saveNote,
                        onRequestDelete = { id -> viewModel.requestDeleteNote(id) },
                        onDraftChange = viewModel::updateEditorDraft,
                        onShowAlert = { msg -> viewModel.showAlert(msg) }
                    )
                }
            }

            if (state.isAuthPassed) {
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
                    deviceAuthBound = state.deviceAuth.bound,
                    onReauthDevice = onRequestDeviceReauth,
                    onRestoreModeChange = viewModel::setRestoreMode,
                    onStratumImportConfirm = viewModel::executeStratumImport
                )

                AboutDialog(
                    isOpen = state.showAboutDialog,
                    isDark = isDark,
                    appVersion = appVersion,
                    onShowAlert = { msg -> viewModel.showAlert(msg, isBottom = false) },
                    onBeforeExternalJump = { viewModel.autoLock.isSystemIntentActive = true },
                    onDismiss = { viewModel.setShowAboutDialog(false) }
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

            LegacyMasterPasswordDialog(
                state = state.legacyTransition,
                isDark = isDark,
                onDismiss = viewModel::closeLegacyMasterDialog,
                onSubmitVerify = viewModel::submitLegacyMasterPassword
            )

            // 绑定损坏重置确认：删本机旧数据后用加密备份恢复，不可逆
            if (state.deviceAuth.showResetConfirm) {
                LaClaveConfirmDialog(
                    isDark = isDark,
                    visible = true,
                    title = "重置保险库？",
                    message = "设备认证绑定已失效，本机旧数据无法再解锁。重置将删除本机保险库数据，之后重新绑定指纹和锁屏密码，并用加密备份恢复。没有备份将无法找回，请确认已有备份再重置。",
                    confirmText = "确认重置",
                    confirmColor = adaptAccentColor(Color(0xFFA10022), isDark),
                    onDismiss = viewModel::dismissResetVaultConfirm,
                    onConfirm = viewModel::resetVaultForBackupRecovery
                )
            }

            MigrationConfirmDialog(
                isDark = isDark,
                visible = state.migrationPromptPending,
                title = "升级前备份提醒",
                message = "保险库将升级到新格式。建议先确认已有加密备份；升级会自动保留旧库副本并在解锁后校验，校验通过才删除。",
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
