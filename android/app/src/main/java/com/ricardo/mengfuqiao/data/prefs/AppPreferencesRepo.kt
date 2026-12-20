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
    /** 主题：system 跟随系统（默认）/ light 浅色 / dark 深色 */
    val themeMode: String = "system",
    val fontSizeMode: String = "standard",
    val allowPasswordCopy: Boolean = false,
    val allowScreenshot: Boolean = false,
    /** 阶段4 第一页排序方式（VaultSortMode 枚举名，非敏感偏好） */
    val passwordSortMode: String = "NAME",
    // ---- 备份新鲜度 / 自动锁定与剪贴板时长 ----
    /** 最近一次成功导出加密备份的时间（0 = 从未导出；仅手动备份，无自动云备份） */
    val lastBackupAt: Long = 0L,
    /** 前台无操作自动锁定秒数（切后台固定 8 秒，见 AutoLockCoordinator） */
    val autoLockSeconds: Int = 40,
    /** 复制敏感内容后剪贴板自动清除秒数 */
    val clipboardClearSeconds: Int = 60,
    /** 进软件验证开关：true=打开应用需指纹/锁屏真解封；false=直接进入，
     *  敏感查看/复制仍需验证（风险见 EntryKeyManager 与设置文案） */
    val entryAuthEnabled: Boolean = true,
    /** 动态验证码明文显示：默认关（遮蔽，验证后显示）；开后直接明文，不用验证。
     *  风险：拿到已解锁手机/旁人瞄屏即可看到验证码 */
    val totpPlaintextDisplay: Boolean = false,
    /** 复制动态验证码是否需验证：默认开（指纹/锁屏）；关后点验证码直接复制。
     *  风险：拿到已解锁手机的人可直接复制验证码 */
    val totpCopyRequiresAuth: Boolean = true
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
        val PASSWORD_SORT_MODE = stringPreferencesKey("password_sort_mode")
        val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        val MASTER_STRENGTH = stringPreferencesKey("master_strength_name")
        val MASTER_UPDATED_AT = longPreferencesKey("master_password_updated_at")
        val AUTO_LOCK_SECONDS = intPreferencesKey("auto_lock_seconds")
        val CLIPBOARD_CLEAR_SECONDS = intPreferencesKey("clipboard_clear_seconds")
        val ENTRY_AUTH_ENABLED = booleanPreferencesKey("entry_auth_enabled")
        val TOTP_PLAINTEXT_DISPLAY = booleanPreferencesKey("totp_plaintext_display")
        val TOTP_COPY_REQUIRES_AUTH = booleanPreferencesKey("totp_copy_requires_auth")
        val ENTRY_WRAP = stringPreferencesKey("entry_wrap")
        val ENTRY_WRAP_IV = stringPreferencesKey("entry_wrap_iv")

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
        themeMode = prefs[Keys.THEME_MODE] ?: "system",
        fontSizeMode = prefs[Keys.FONT_SIZE_MODE] ?: "standard",
        allowPasswordCopy = prefs[Keys.ALLOW_PWD_COPY] ?: false,
        allowScreenshot = prefs[Keys.ALLOW_SCREENSHOT] ?: false,
        passwordSortMode = prefs[Keys.PASSWORD_SORT_MODE] ?: "NAME",
        lastBackupAt = prefs[Keys.LAST_BACKUP_AT] ?: 0L,
        autoLockSeconds = (prefs[Keys.AUTO_LOCK_SECONDS] ?: 40).coerceIn(15, 1800),
        clipboardClearSeconds =
            (prefs[Keys.CLIPBOARD_CLEAR_SECONDS] ?: 60).coerceIn(10, 1800),
        entryAuthEnabled = prefs[Keys.ENTRY_AUTH_ENABLED] ?: true,
        totpPlaintextDisplay = prefs[Keys.TOTP_PLAINTEXT_DISPLAY] ?: false,
        totpCopyRequiresAuth = prefs[Keys.TOTP_COPY_REQUIRES_AUTH] ?: true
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
     * 旧无认证 key_wrap：仅迁移与存量过渡时可读。v2 设备包裹就绪后必须
     * clearKeyWrap()，不保留回滚副本（保留即保留无认证解封 DEK 的通道）。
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

    /**
     * 清除旧主密码时代的偏好残留（强度记录/更新时间/指纹启用提示标记）。
     * 过渡完成、v2 解锁成功或重置后调用；不涉及任何密钥材料。
     */
    suspend fun clearLegacyMasterPrefs() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.MASTER_STRENGTH)
            prefs.remove(Keys.MASTER_UPDATED_AT)
            prefs.remove(Keys.BIOMETRIC_ENABLE_PROMPT_DISMISSED)
        }
    }

    suspend fun importLegacyPrefs(snapshot: LegacyPrefsSnapshot) {
        dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = snapshot.themeMode
            prefs[Keys.FONT_SIZE_MODE] = snapshot.fontSizeMode
            prefs[Keys.ALLOW_PWD_COPY] = snapshot.allowPasswordCopy
            prefs[Keys.ALLOW_SCREENSHOT] = snapshot.allowScreenshot
        }
    }

    /** 入口验证关闭时的 DEK 包裹（EntryKeyManager）；开启入口验证后必须清除 */
    suspend fun getEntryWrap(): Pair<String, String>? {
        val prefs = dataStore.data.first()
        val wrapped = prefs[Keys.ENTRY_WRAP] ?: return null
        val iv = prefs[Keys.ENTRY_WRAP_IV] ?: return null
        return wrapped to iv
    }

    suspend fun saveEntryWrap(wrapped: String, iv: String) {
        dataStore.edit { prefs ->
            prefs[Keys.ENTRY_WRAP] = wrapped
            prefs[Keys.ENTRY_WRAP_IV] = iv
        }
    }

    suspend fun clearEntryWrap() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.ENTRY_WRAP)
            prefs.remove(Keys.ENTRY_WRAP_IV)
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val updated = transform(readSettings(prefs))
            prefs[Keys.THEME_MODE] = updated.themeMode
            prefs[Keys.FONT_SIZE_MODE] = updated.fontSizeMode
            prefs[Keys.ALLOW_PWD_COPY] = updated.allowPasswordCopy
            prefs[Keys.ALLOW_SCREENSHOT] = updated.allowScreenshot
            prefs[Keys.PASSWORD_SORT_MODE] = updated.passwordSortMode
            prefs[Keys.LAST_BACKUP_AT] = updated.lastBackupAt
            prefs[Keys.AUTO_LOCK_SECONDS] = updated.autoLockSeconds.coerceIn(15, 1800)
            prefs[Keys.CLIPBOARD_CLEAR_SECONDS] =
                updated.clipboardClearSeconds.coerceIn(10, 1800)
            prefs[Keys.ENTRY_AUTH_ENABLED] = updated.entryAuthEnabled
            prefs[Keys.TOTP_PLAINTEXT_DISPLAY] = updated.totpPlaintextDisplay
            prefs[Keys.TOTP_COPY_REQUIRES_AUTH] = updated.totpCopyRequiresAuth
        }
    }

}
