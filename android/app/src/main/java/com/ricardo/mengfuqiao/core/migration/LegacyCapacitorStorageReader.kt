package com.ricardo.mengfuqiao.core.migration

import android.content.Context
import android.content.SharedPreferences
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.LegacyPrefsSnapshot
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.crypto.VaultV2DataDto

sealed interface LegacyVaultSource {
    data class V2Encrypted(
        val vaultData: VaultV2DataDto
    ) : LegacyVaultSource

    data class V1Plaintext(
        val notes: List<PassNoteDto>
    ) : LegacyVaultSource

    data object None : LegacyVaultSource
}

/**
 * 纯原生零 WebView 的历史存储直读器
 * 直接对接 @capacitor/preferences 底层 SharedPreferences ("CapacitorStorage")，
 * 覆盖 v1.1.1 / v1.1.1.2 明文期与 v1.1.5 V2 密文期全量对外版本。
 */
object LegacyCapacitorStorageReader {

    private const val PREFS_NAME = "CapacitorStorage"

    private const val KEY_VAULT_V2 = "laclave_vault_v2"
    private const val KEY_PIN_AUTH = "laclave_pin_auth"
    private const val KEY_LOCKOUT = "laclave_auth_lockout"
    private const val KEY_MIGRATION_DONE = "laclave_migration_done"
    private const val KEY_LEGACY_NOTES = "laclave_safe_notes"
    private const val KEY_LEGACY_PWD = "laclave_safe_pwd"

    private const val PREF_THEME = "laclave_theme"
    private const val PREF_FONT_SIZE = "laclave_font_size"
    private const val PREF_ALLOW_PWD_COPY = "laclave_allow_pwd_copy"
    private const val PREF_ALLOW_SCREENSHOT = "laclave_allow_screenshot"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun readVaultSource(context: Context): LegacyVaultSource {
        val sp = prefs(context)

        val v2Raw = sp.getString(KEY_VAULT_V2, null)
        if (!v2Raw.isNullOrBlank()) {
            val vaultData = CryptoJson.compact.decodeFromString<VaultV2DataDto>(v2Raw)
            return LegacyVaultSource.V2Encrypted(vaultData)
        }

        val legacyNotesRaw = sp.getString(KEY_LEGACY_NOTES, null)
        val legacyPwdRaw = sp.getString(KEY_LEGACY_PWD, null)
        if (!legacyNotesRaw.isNullOrBlank() || !legacyPwdRaw.isNullOrBlank()) {
            val notes = if (!legacyNotesRaw.isNullOrBlank()) {
                runCatching {
                    CryptoJson.compact.decodeFromString<List<PassNoteDto>>(legacyNotesRaw)
                }.getOrElse { emptyList() }
            } else {
                emptyList()
            }
            return LegacyVaultSource.V1Plaintext(notes)
        }

        return LegacyVaultSource.None
    }

    fun readLegacyPrefs(context: Context): LegacyPrefsSnapshot {
        val sp = prefs(context)
        val rawFont = sp.getString(PREF_FONT_SIZE, null)
        val normalizedFont = when (rawFont) {
            "large" -> "large"
            "small", "default" -> "small"
            else -> "standard"
        }
        return LegacyPrefsSnapshot(
            themeMode = sp.getString(PREF_THEME, null) ?: "light",
            fontSizeMode = normalizedFont,
            allowPasswordCopy = sp.getString(PREF_ALLOW_PWD_COPY, null)?.let { it == "true" } ?: false,
            allowScreenshot = sp.getString(PREF_ALLOW_SCREENSHOT, null)?.let { it == "true" } ?: false
        )
    }

    /**
     * 仅在 M8.3 Room 写入并完成端到端 SHA-256 校验 100% 吻合后调用，安全擦除旧数据键
     */
    fun clearMigratedLegacyKeys(context: Context) {
        prefs(context).edit()
            .remove(KEY_VAULT_V2)
            .remove(KEY_PIN_AUTH)
            .remove(KEY_LOCKOUT)
            .remove(KEY_LEGACY_NOTES)
            .remove(KEY_LEGACY_PWD)
            .remove(KEY_MIGRATION_DONE)
            .apply()
    }
}

