package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.crypto.BackupV2PackageDto
import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.crypto.PasswordHistoryDto
import com.ricardo.mengfuqiao.data.backup.BackupCryptoService
import com.ricardo.mengfuqiao.data.backup.BackupPrecheckError
import com.ricardo.mengfuqiao.data.backup.BackupPrecheckResult
import com.ricardo.mengfuqiao.data.backup.RestoreLogic
import com.ricardo.mengfuqiao.data.backup.RestoreMode
import com.ricardo.mengfuqiao.data.backup.StagedRestore
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 阶段8 单测：v3 Argon2id 备份往返、旧 v2 PBKDF2 兼容读取、恢复预检
 * 拒绝（明文/篡改/版本过高/KDF 参数越界/校验和）、包头 AAD 篡改检出、
 * 结构校验、合并/替换恢复计划、暂存切换失败回滚。
 */
class Stage8BackupRestoreTest {

    private fun login(id: Long, title: String, password: String) = PassNoteDto(
        id = id, title = title, category = "社交",
        account = "user$id@example.com", password = password,
        uris = listOf("https://example.com"),
        createdAt = 1_700_000_000_000L, updatedAt = 1_700_000_100_000L,
        tags = listOf("常用"),
        passwordHistory = listOf(
            PasswordHistoryDto(id = 9L, password = "OldPass!234", changedAt = 123L)
        )
    )

    private fun asset(id: Long) = PassNoteDto(
        id = id, title = "银行卡", category = "保险库", account = "",
        itemType = "bank_card",
        payloadJson = """{"fields":[{"label":"卡号","value":"6222021234567890"}]}""",
        createdAt = 1_700_000_000_000L
    )

    private fun totp(id: Long) = PassNoteDto(
        id = id, title = "GitHub", category = "保险库", account = "",
        itemType = "totp",
        payloadJson = """{"issuer":"GitHub","account":"ricardo","secret":"JBSWY3DPEHPK3PXP"}""",
        createdAt = 1_700_000_000_000L
    )

    private val notes = listOf(
        login(1L, "微信", "Str0ng!Pass#2026"),
        login(2L, "GitHub", "An0ther!Pass#2026"),
        asset(3L),
        totp(4L)
    )

    @Test
    fun v3Argon2Backup_roundTripPreservesAllTypesAndHistory() {
        val exported = BackupCryptoService.exportModernBackup(
            notes, "Backup-Pass-2026!".toCharArray()
        )
        // 密文包不含任何明文秘密
        assertFalse(exported.contains("Str0ng!Pass#2026"))
        assertFalse(exported.contains("6222021234567890"))
        assertFalse(exported.contains("JBSWY3DPEHPK3PXP"))
        assertTrue(exported.contains("\"version\": 3"))
        assertTrue(exported.contains("Argon2id"))

        val pre = BackupCryptoService.precheck(exported)
        assertTrue(pre is BackupPrecheckResult.Valid)
        val info = (pre as BackupPrecheckResult.Valid).info
        assertEquals(3, info.version)
        assertEquals(4, info.itemCount)
        assertEquals(2, info.loginCount)
        assertEquals(1, info.assetCount)
        assertEquals(1, info.totpCount)
        assertEquals(true, info.checksumValid)
        assertTrue(info.kdfSummary.contains("Argon2id"))

        val imported = BackupCryptoService.importBackupSmart(
            exported, "Backup-Pass-2026!".toCharArray()
        )
        assertEquals(3, imported.version)
        assertEquals(notes, imported.notes)
    }

    @Test
    fun v3Backup_wrongPasswordRejectedWithLostPasswordHint() {
        val exported = BackupCryptoService.exportModernBackup(
            notes, "Right-Pass-2026!".toCharArray()
        )
        try {
            BackupCryptoService.importBackupSmart(
                exported, "Wrong-Pass-2026!".toCharArray()
            )
            fail("错误备份密码应被拒绝")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("遗失备份密码"))
        }
    }

    @Test
    fun legacyV2Pbkdf2Backup_stillReadable() {
        val exported = BackupCryptoService.exportLegacyPbkdf2BackupV2(
            notes, "Legacy-Pass-2026!".toCharArray()
        )
        val pre = BackupCryptoService.precheck(exported)
        assertTrue(pre is BackupPrecheckResult.Valid)
        val info = (pre as BackupPrecheckResult.Valid).info
        assertEquals(2, info.version)
        assertEquals(null, info.itemCount)
        assertTrue(info.kdfSummary.contains("PBKDF2"))

        val imported = BackupCryptoService.importBackupSmart(
            exported, "Legacy-Pass-2026!".toCharArray()
        )
        assertEquals(2, imported.version)
        assertEquals(notes, imported.notes)
    }

    @Test
    fun precheck_rejectsPlaintextEmptyAndGarbage() {
        val plain = BackupCryptoService.precheck(
            """[{"id":1,"title":"微信","password":"secret"}]"""
        )
        assertTrue(plain is BackupPrecheckResult.Invalid)
        assertEquals(
            BackupPrecheckError.UNENCRYPTED,
            (plain as BackupPrecheckResult.Invalid).error
        )
        assertEquals(
            BackupPrecheckError.EMPTY,
            (BackupCryptoService.precheck("  ")
                as BackupPrecheckResult.Invalid).error
        )
        assertTrue(
            BackupCryptoService.precheck("""{"hello":"world"}""")
                is BackupPrecheckResult.Invalid
        )
    }

    @Test
    fun precheck_rejectsTamperedChecksumAndFutureVersion() {
        val exported = BackupCryptoService.exportModernBackup(
            notes, "Backup-Pass-2026!".toCharArray()
        )
        val pkg = CryptoJson.compact.decodeFromString<BackupV2PackageDto>(exported)

        val tamperedCipher = CryptoJson.pretty.encodeToString(
            pkg.copy(ciphertext = pkg.ciphertext.dropLast(4) + "AAAA")
        )
        val pre1 = BackupCryptoService.precheck(tamperedCipher)
        assertTrue(pre1 is BackupPrecheckResult.Invalid)
        assertEquals(
            BackupPrecheckError.CHECKSUM_MISMATCH,
            (pre1 as BackupPrecheckResult.Invalid).error
        )

        val future = CryptoJson.pretty.encodeToString(pkg.copy(version = 99))
        val pre2 = BackupCryptoService.precheck(future)
        assertTrue(pre2 is BackupPrecheckResult.Invalid)
        assertEquals(
            BackupPrecheckError.UNSUPPORTED_VERSION,
            (pre2 as BackupPrecheckResult.Invalid).error
        )
    }

    @Test
    fun precheck_rejectsOutOfRangeKdfParams() {
        val exported = BackupCryptoService.exportModernBackup(
            notes, "Backup-Pass-2026!".toCharArray()
        )
        val pkg = CryptoJson.compact.decodeFromString<BackupV2PackageDto>(exported)
        val evil = CryptoJson.pretty.encodeToString(
            pkg.copy(kdf = pkg.kdf.copy(memoryKiB = 10_000_000))
        )
        val pre = BackupCryptoService.precheck(evil)
        assertTrue(pre is BackupPrecheckResult.Invalid)
        assertEquals(
            BackupPrecheckError.KDF_PARAMS_OUT_OF_RANGE,
            (pre as BackupPrecheckResult.Invalid).error
        )
    }

    @Test
    fun v3HeaderTamper_detectedByAadOnDecrypt() {
        val exported = BackupCryptoService.exportModernBackup(
            notes, "Backup-Pass-2026!".toCharArray()
        )
        val pkg = CryptoJson.compact.decodeFromString<BackupV2PackageDto>(exported)
        // 篡改包头条目数（校验和只覆盖密文，预检计数自洽仍可通过，
        // 但 AAD 绑定使解密认证失败）
        val tampered = CryptoJson.pretty.encodeToString(
            pkg.copy(
                itemCount = 5, loginCount = 3
            )
        )
        assertTrue(
            BackupCryptoService.precheck(tampered) is BackupPrecheckResult.Valid
        )
        try {
            BackupCryptoService.importBackupSmart(
                tampered, "Backup-Pass-2026!".toCharArray()
            )
            fail("包头篡改应被 AAD 检出")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("解密失败"))
        }
    }

    @Test
    fun validateImportedNotes_rejectsDuplicatesUnknownTypeBadPayload() {
        assertTrue(BackupCryptoService.validateImportedNotes(notes).isEmpty())
        val bad = listOf(
            login(1L, "a", "x"),
            login(1L, "b", "y"),
            PassNoteDto(
                id = 2L, title = "?", category = "保险库", account = "",
                itemType = "unknown_type", payloadJson = "{}"
            ),
            PassNoteDto(
                id = 3L, title = "卡", category = "保险库", account = "",
                itemType = "bank_card", payloadJson = "not-json"
            )
        )
        val problems = BackupCryptoService.validateImportedNotes(bad)
        assertTrue(problems.any { it.contains("重复") })
        assertTrue(problems.any { it.contains("未知条目类型") })
        assertTrue(problems.any { it.contains("合法 JSON") })
    }

    @Test
    fun restorePlan_mergeKeepsLocalOnlyAndReplaceDropsIt() {
        val current = listOf(
            login(1L, "微信", "Local!Pass#1"),
            login(99L, "本地独有", "LocalOnly!Pass#1")
        )
        val imported = listOf(
            login(1L, "微信", "Imported!Pass#1"),
            login(2L, "新条目", "New!Pass#2026")
        )
        val merged = RestoreLogic.buildFinalNotes(
            current, imported, RestoreMode.MERGE, nowMs = 1_800_000_000_000L
        )
        assertEquals(setOf(1L, 2L, 99L), merged.map { it.id }.toSet())
        // 导入覆盖本地密码时，本地旧密码补入历史
        val mergedWechat = merged.first { it.id == 1L }
        assertEquals("Imported!Pass#1", mergedWechat.password)
        assertTrue(
            mergedWechat.passwordHistory.any { it.password == "Local!Pass#1" }
        )

        val replaced = RestoreLogic.buildFinalNotes(
            current, imported, RestoreMode.REPLACE, nowMs = 1_800_000_000_000L
        )
        assertEquals(setOf(1L, 2L), replaced.map { it.id }.toSet())

        val summary = RestoreLogic.summarize(
            current, imported, replaced, RestoreMode.REPLACE
        )
        assertEquals(1, summary.addedCount)
        assertEquals(1, summary.updatedCount)
        assertEquals(1, summary.removedCount)
        assertFalse(summary.toEventDetail().contains("Pass"))
    }

    @Test
    fun restorePlan_invalidImportedRejectedBeforeAnyWrite() {
        val current = listOf(login(1L, "微信", "Local!Pass#1"))
        val badImported = listOf(login(1L, "a", "x"), login(1L, "b", "y"))
        try {
            RestoreLogic.buildFinalNotes(current, badImported, RestoreMode.REPLACE)
            fail("结构校验失败应在写库前拒绝")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("拒绝"))
        }
    }

    @Test
    fun stagedRestore_commitFailureRollsBackToOriginal() {
        val original = listOf(login(1L, "微信", "Local!Pass#1"))
        val staged = StagedRestore(original)
        val target = listOf(login(2L, "新库", "New!Pass#2026"))
        try {
            staged.switchTo(target) {
                // 模拟事务写入中途失败（空间不足/中断/校验不一致）
                throw IllegalStateException("模拟写入失败")
            }
            fail("写入失败应上抛")
        } catch (e: IllegalStateException) {
            assertEquals("模拟写入失败", e.message)
        }
        // 当前状态保持原样，未被失败的恢复覆盖
        assertEquals(original, staged.current)

        staged.switchTo(target) { /* 写入成功 */ }
        assertEquals(target, staged.current)
    }
}
