package com.ricardo.mengfuqiao.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.KeyWrapInfoDto
import com.ricardo.mengfuqiao.core.crypto.LegacyPrefsSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString

private val Context.laClaveDataStore: DataStore<Preferences> by preferencesDataStore(name = "laclave_prefs")

data class AppSettings(
    val themeMode: String = "light",
    val fontSizeMode: String = "standard",
    val allowPasswordCopy: Boolean = false,
    val allowScreenshot: Boolean = false,
    val autofillSavePromptEnabled: Boolean = true,
    val autofillAutoLearnEnabled: Boolean = true,
    val autofillInlineEnabled: Boolean = true,
    val autofillOnlyBoundEnabled: Boolean = false,
    val autofillCompatBrowserSaveEnabled: Boolean = false,
    /** 阶段4 第一页排序方式（VaultSortMode 枚举名，非敏感偏好） */
    val passwordSortMode: String = "NAME",
    // ---- 阶段8/9：备份新鲜度 / 主密码强度记录 / 自动锁定与剪贴板时长 ----
    /** 最近一次成功导出加密备份的时间（0 = 从未导出；仅手动备份，无自动云备份） */
    val lastBackupAt: Long = 0L,
    /** 设置/修改主密码时评估的强度名；未记录为 null（安全中心如实显示） */
    val masterStrengthName: String? = null,
    val masterPasswordUpdatedAt: Long = 0L,
    /** 前台无操作自动锁定秒数（切后台固定 8 秒，见 AutoLockCoordinator） */
    val autoLockSeconds: Int = 40,
    /** 复制敏感内容后剪贴板自动清除秒数 */
    val clipboardClearSeconds: Int = 60
)

/**
 * Jetpack Preferences DataStore 仓库：持久化应用偏好与 Keystore 信封元数据
 */
class AppPreferencesRepo(context: Context) {

    private val dataStore = context.applicationContext.laClaveDataStore

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FONT_SIZE_MODE = stringPreferencesKey("font_size_mode")
        val ALLOW_PWD_COPY = booleanPreferencesKey("allow_pwd_copy")
        val ALLOW_SCREENSHOT = booleanPreferencesKey("allow_screenshot")
        val AUTOFILL_SAVE_PROMPT = booleanPreferencesKey("autofill_save_prompt")
        val AUTOFILL_AUTO_LEARN = booleanPreferencesKey("autofill_auto_learn")
        val AUTOFILL_INLINE = booleanPreferencesKey("autofill_inline")
        val AUTOFILL_ONLY_BOUND = booleanPreferencesKey("autofill_only_bound")
        val AUTOFILL_COMPAT_BROWSER_SAVE = booleanPreferencesKey("autofill_compat_browser_save")
        val PASSWORD_SORT_MODE = stringPreferencesKey("password_sort_mode")
        val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        val MASTER_STRENGTH = stringPreferencesKey("master_strength_name")
        val MASTER_UPDATED_AT = longPreferencesKey("master_password_updated_at")
        val AUTO_LOCK_SECONDS = intPreferencesKey("auto_lock_seconds")
        val CLIPBOARD_CLEAR_SECONDS = intPreferencesKey("clipboard_clear_seconds")

        val KEY_WRAP_JSON = stringPreferencesKey("key_wrap_json")
        val NATIVE_MIGRATION_DONE = booleanPreferencesKey("native_migration_v2_done")
        val HAS_COMPLETED_FIRST_SETUP = booleanPreferencesKey("has_completed_first_setup")
        val BIOMETRIC_ENABLE_PROMPT_DISMISSED =
            booleanPreferencesKey("biometric_enable_prompt_dismissed")
    }

    val settingsFlow: Flow<AppSettings> = dataStore.data.map { prefs ->
        readSettings(prefs)
    }

    private fun readSettings(prefs: Preferences): AppSettings = AppSettings(
        themeMode = prefs[Keys.THEME_MODE] ?: "light",
        fontSizeMode = prefs[Keys.FONT_SIZE_MODE] ?: "standard",
        allowPasswordCopy = prefs[Keys.ALLOW_PWD_COPY] ?: false,
        allowScreenshot = prefs[Keys.ALLOW_SCREENSHOT] ?: false,
        autofillSavePromptEnabled = prefs[Keys.AUTOFILL_SAVE_PROMPT] ?: true,
        autofillAutoLearnEnabled = prefs[Keys.AUTOFILL_AUTO_LEARN] ?: true,
        autofillInlineEnabled = prefs[Keys.AUTOFILL_INLINE] ?: true,
        autofillOnlyBoundEnabled = prefs[Keys.AUTOFILL_ONLY_BOUND] ?: false,
        autofillCompatBrowserSaveEnabled =
            prefs[Keys.AUTOFILL_COMPAT_BROWSER_SAVE] ?: false,
        passwordSortMode = prefs[Keys.PASSWORD_SORT_MODE] ?: "NAME",
        lastBackupAt = prefs[Keys.LAST_BACKUP_AT] ?: 0L,
        masterStrengthName = prefs[Keys.MASTER_STRENGTH],
        masterPasswordUpdatedAt = prefs[Keys.MASTER_UPDATED_AT] ?: 0L,
        autoLockSeconds = (prefs[Keys.AUTO_LOCK_SECONDS] ?: 40).coerceIn(15, 1800),
        clipboardClearSeconds =
            (prefs[Keys.CLIPBOARD_CLEAR_SECONDS] ?: 60).coerceIn(10, 1800)
    )

    suspend fun getSettingsSnapshot(): AppSettings = settingsFlow.first()

    suspend fun isNativeMigrationDone(): Boolean =
        dataStore.data.first()[Keys.NATIVE_MIGRATION_DONE] ?: false

    suspend fun markNativeMigrationDone() {
        dataStore.edit { it[Keys.NATIVE_MIGRATION_DONE] = true }
    }

    suspend fun hasCompletedFirstSetup(): Boolean =
        dataStore.data.first()[Keys.HAS_COMPLETED_FIRST_SETUP] ?: false

    suspend fun markFirstSetupCompleted() {
        dataStore.edit { it[Keys.HAS_COMPLETED_FIRST_SETUP] = true }
    }

    /**
     * 旧无认证 key_wrap：仅迁移与主密码未设置时的 bootstrap 可读。
     * vault_meta 主密码包裹就绪后必须 clearKeyWrap()，不保留回滚副本
     * （保留即保留无认证解封 DEK 的通道）。
     */
    suspend fun getKeyWrap(): KeyWrapInfoDto? =
        dataStore.data.first()[Keys.KEY_WRAP_JSON]?.let { raw ->
            runCatching { CryptoJson.compact.decodeFromString<KeyWrapInfoDto>(raw) }.getOrNull()
        }

    suspend fun saveKeyWrap(keyWrap: KeyWrapInfoDto) {
        dataStore.edit { it[Keys.KEY_WRAP_JSON] = CryptoJson.compact.encodeToString(keyWrap) }
    }

    suspend fun clearKeyWrap() {
        dataStore.edit { it.remove(Keys.KEY_WRAP_JSON) }
    }

    /** 用户是否已拒绝过解锁后的指纹启用一次性提示（设置页开关不受此影响） */
    suspend fun isBiometricEnablePromptDismissed(): Boolean =
        dataStore.data.first()[Keys.BIOMETRIC_ENABLE_PROMPT_DISMISSED] ?: false

    suspend fun setBiometricEnablePromptDismissed(dismissed: Boolean) {
        dataStore.edit { it[Keys.BIOMETRIC_ENABLE_PROMPT_DISMISSED] = dismissed }
    }

    suspend fun importLegacyPrefs(snapshot: LegacyPrefsSnapshot) {
        dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = snapshot.themeMode
            prefs[Keys.FONT_SIZE_MODE] = snapshot.fontSizeMode
            prefs[Keys.ALLOW_PWD_COPY] = snapshot.allowPasswordCopy
            prefs[Keys.ALLOW_SCREENSHOT] = snapshot.allowScreenshot
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val updated = transform(readSettings(prefs))
            prefs[Keys.THEME_MODE] = updated.themeMode
            prefs[Keys.FONT_SIZE_MODE] = updated.fontSizeMode
            prefs[Keys.ALLOW_PWD_COPY] = updated.allowPasswordCopy
            prefs[Keys.ALLOW_SCREENSHOT] = updated.allowScreenshot
            prefs[Keys.AUTOFILL_SAVE_PROMPT] = updated.autofillSavePromptEnabled
            prefs[Keys.AUTOFILL_AUTO_LEARN] = updated.autofillAutoLearnEnabled
            prefs[Keys.AUTOFILL_INLINE] = updated.autofillInlineEnabled
            prefs[Keys.AUTOFILL_ONLY_BOUND] = updated.autofillOnlyBoundEnabled
            prefs[Keys.AUTOFILL_COMPAT_BROWSER_SAVE] =
                updated.autofillCompatBrowserSaveEnabled
            prefs[Keys.PASSWORD_SORT_MODE] = updated.passwordSortMode
            prefs[Keys.LAST_BACKUP_AT] = updated.lastBackupAt
            if (updated.masterStrengthName == null) {
                prefs.remove(Keys.MASTER_STRENGTH)
            } else {
                prefs[Keys.MASTER_STRENGTH] = updated.masterStrengthName
            }
            prefs[Keys.MASTER_UPDATED_AT] = updated.masterPasswordUpdatedAt
            prefs[Keys.AUTO_LOCK_SECONDS] = updated.autoLockSeconds.coerceIn(15, 1800)
            prefs[Keys.CLIPBOARD_CLEAR_SECONDS] =
                updated.clipboardClearSeconds.coerceIn(10, 1800)
        }
    }

}
