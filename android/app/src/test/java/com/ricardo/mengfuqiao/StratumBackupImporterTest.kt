package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.crypto.Argon2id
import com.ricardo.mengfuqiao.data.backup.StratumBackupImporter
import com.ricardo.mengfuqiao.data.backup.StratumImportException
import com.ricardo.mengfuqiao.data.backup.importStratumBackup
import com.ricardo.mengfuqiao.data.backup.isStratumBackup
import com.ricardo.mengfuqiao.data.vault.TotpLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Stratum 备份导入单测：明文 / Strong（Argon2id 64MiB，测试内自加密）/
 * Legacy（PBKDF2-HmacSHA1，测试内自加密）三种形态、图标映射
 * （内置名 / Issuer 回退 / 自定义 base64）、分类转 tags、不支持类型与
 * 位数跳过计数、密码错误抛明确异常。
 */
class StratumBackupImporterTest {

    // 假 PNG 字节，仅验证 base64 原样透传
    private val customIconBase64: String = Base64.getEncoder().encodeToString(
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    )

    private val plainJson = """
        {
          "Authenticators": [
            {"Id": 1, "Type": 2, "Icon": "github", "Issuer": "GitHub",
             "Username": "ricardo", "Secret": "JBSWY3DPEHPK3PXP",
             "Algorithm": 0, "Digits": 6, "Period": 30, "Counter": 0},
            {"Id": 2, "Type": 2, "Icon": "@my-icon-1", "Issuer": "Google",
             "Username": "ricardo@example.com",
             "Secret": "JBSW Y3DP EHPK 3PXP",
             "Algorithm": 1, "Digits": 8, "Period": 60, "Counter": 0},
            {"Id": 3, "Type": 2, "Icon": "unknownbrand", "Issuer": "Binance",
             "Username": "trader", "Secret": "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
             "Algorithm": 2, "Digits": 6, "Period": 30, "Counter": 0},
            {"Id": 4, "Type": 1, "Icon": null, "Issuer": "HotpService",
             "Username": "u1", "Secret": "JBSWY3DPEHPK3PXP",
             "Algorithm": 0, "Digits": 6, "Period": 30, "Counter": 42},
            {"Id": 5, "Type": 4, "Icon": "steam", "Issuer": "Steam",
             "Username": "u2", "Secret": "JBSWY3DPEHPK3PXP",
             "Algorithm": 0, "Digits": 5, "Period": 30, "Counter": 0},
            {"Id": 6, "Type": 2, "Icon": null, "Issuer": "SevenDigits",
             "Username": "u3", "Secret": "JBSWY3DPEHPK3PXP",
             "Algorithm": 0, "Digits": 7, "Period": 30, "Counter": 0},
            {"Id": 7, "Type": 3, "Icon": null, "Issuer": "MotpService",
             "Username": "u4", "Secret": "JBSWY3DPEHPK3PXP",
             "Algorithm": 0, "Digits": 6, "Period": 10, "Counter": 0},
            {"Id": 8, "Type": 5, "Icon": null, "Issuer": "Yandex",
             "Username": "u5", "Secret": "JBSWY3DPEHPK3PXP",
             "Algorithm": 0, "Digits": 8, "Period": 30, "Counter": 0}
          ],
          "Categories": [
            {"Id": 10, "Name": "工作"},
            {"Id": 11, "Name": "金融"}
          ],
          "AuthenticatorCategories": [
            {"AuthenticatorId": 1, "CategoryId": 10},
            {"AuthenticatorId": 3, "CategoryId": 11}
          ],
          "CustomIcons": [
            {"Id": "my-icon-1", "Data": "$customIconBase64"}
          ]
        }
    """.trimIndent()

    @Test
    fun plaintext_parsesTotpMapsIconsTagsAndCountsSkips() {
        val bytes = plainJson.toByteArray(Charsets.UTF_8)
        assertTrue(isStratumBackup(bytes))
        assertTrue(StratumBackupImporter.isStratumBackup(bytes))

        val result = importStratumBackup(bytes, CharArray(0))

        assertEquals(3, result.notes.size)
        assertEquals(5, result.skippedCount)
        assertEquals(5, result.skippedReasons.size)
        val reasons = result.skippedReasons.joinToString("\n")
        assertTrue(reasons.contains("HOTP"))
        assertTrue(reasons.contains("Steam"))
        assertTrue(reasons.contains("mOTP"))
        assertTrue(reasons.contains("Yandex"))
        assertTrue(reasons.contains("位数 7"))
        // 跳过原因绝不含密钥
        assertFalse(reasons.contains("JBSWY3DPEHPK3PXP"))

        val items = result.notes.map { TotpLogic.fromDto(it) }
        assertTrue(items.all { it != null })
        val github = items[0]!!
        assertEquals("GitHub", github.title)
        assertEquals("GitHub", github.payload.issuer)
        assertEquals("ricardo", github.payload.account)
        assertEquals("JBSWY3DPEHPK3PXP", github.payload.secret)
        assertEquals("SHA1", github.payload.algorithm)
        assertEquals(6, github.payload.digits)
        assertEquals(30, github.payload.periodSeconds)
        // Icon "github" → BrandIcons 编号 1017
        assertEquals(1017, github.payload.iconId)
        assertEquals(1017, result.notes[0].iconId)
        assertNull(github.payload.customIconBase64)
        assertEquals(listOf("工作"), github.tags)

        val google = items[1]!!
        assertEquals("SHA256", google.payload.algorithm)
        assertEquals(8, google.payload.digits)
        assertEquals(60, google.payload.periodSeconds)
        // 密钥空格分组已规范化
        assertEquals("JBSWY3DPEHPK3PXP", google.payload.secret)
        // 自定义图标 base64 进 payload 与 DTO 顶层
        assertEquals(customIconBase64, google.payload.customIconBase64)
        assertEquals(customIconBase64, result.notes[1].iconBase64)
        // 编号图标按 Issuer 回退（Google=1001）
        assertEquals(1001, google.payload.iconId)

        val binance = items[2]!!
        assertEquals("SHA512", binance.payload.algorithm)
        // Icon 匹配不到时按 Issuer 匹配（Binance=1003）
        assertEquals(1003, binance.payload.iconId)
        assertEquals(listOf("金融"), binance.tags)

        // 临时 id 唯一且为正
        assertEquals(listOf(1L, 2L, 3L), result.notes.map { it.id })
        assertTrue(result.notes.all { it.itemType == "totp" })
    }

    @Test
    fun strongEncrypted_roundTripAndWrongPassword() {
        val password = "Stratum-Pass-2026!"
        val bytes = encryptStrong(plainJson, password)
        assertTrue(isStratumBackup(bytes))

        val result = StratumBackupImporter.importStratumBackup(
            bytes, password.toCharArray()
        )
        assertEquals(3, result.notes.size)
        assertEquals(5, result.skippedCount)
        assertEquals(
            "GitHub",
            TotpLogic.fromDto(result.notes[0])!!.payload.issuer
        )

        try {
            StratumBackupImporter.importStratumBackup(
                bytes, "wrong-password".toCharArray()
            )
            fail("密码错误应抛 StratumImportException")
        } catch (e: StratumImportException) {
            assertTrue(e.message!!.contains("密码错误"))
        }

        try {
            StratumBackupImporter.importStratumBackup(bytes, CharArray(0))
            fail("加密备份空密码应抛 StratumImportException")
        } catch (e: StratumImportException) {
            assertTrue(e.message!!.contains("请输入备份密码"))
        }
    }

    @Test
    fun legacyEncrypted_roundTripAndWrongPassword() {
        val password = "Legacy-Pass-2026!"
        val bytes = encryptLegacy(plainJson, password)
        assertTrue(isStratumBackup(bytes))

        val result = importStratumBackup(bytes, password.toCharArray())
        assertEquals(3, result.notes.size)
        assertEquals(5, result.skippedCount)
        val google = TotpLogic.fromDto(result.notes[1])!!
        assertEquals(customIconBase64, google.payload.customIconBase64)

        try {
            importStratumBackup(bytes, "wrong-password".toCharArray())
            fail("密码错误应抛 StratumImportException")
        } catch (e: StratumImportException) {
            assertNotNull(e.message)
            assertTrue(
                e.message!!.contains("密码错误") ||
                    e.message!!.contains("不是有效的")
            )
        }
    }

    @Test
    fun isStratumBackup_rejectsOtherContent() {
        assertFalse(isStratumBackup(ByteArray(0)))
        assertFalse(isStratumBackup("hello".toByteArray(Charsets.UTF_8)))
        assertFalse(
            isStratumBackup(
                """{"format":"laclave_vault_backup","version":3}"""
                    .toByteArray(Charsets.UTF_8)
            )
        )
        // 只有头、数据不完整
        assertFalse(
            isStratumBackup("AUTHENTICATORPRO".toByteArray(Charsets.UTF_8))
        )
        assertFalse(
            isStratumBackup("AuthenticatorPro".toByteArray(Charsets.UTF_8))
        )
    }

    @Test
    fun malformedPlaintext_throwsExplicitException() {
        try {
            importStratumBackup(
                """{"SomethingElse":[]}""".toByteArray(Charsets.UTF_8),
                CharArray(0)
            )
            fail("缺少 Authenticators 应抛 StratumImportException")
        } catch (e: StratumImportException) {
            assertTrue(e.message!!.contains("Authenticators"))
        }
    }

    // ---- 测试内按公开格式自加密构造样本 ----

    private fun encryptStrong(json: String, password: String): ByteArray {
        val salt = ByteArray(16) { it.toByte() }
        val iv = ByteArray(12) { (it + 1).toByte() }
        val key = Argon2id.hash(
            password.toByteArray(Charsets.UTF_8), salt,
            64 * 1024, 3, 4, 32
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, iv)
        )
        val ciphertext = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        return "AUTHENTICATORPRO".toByteArray(Charsets.UTF_8) +
            salt + iv + ciphertext
    }

    private fun encryptLegacy(json: String, password: String): ByteArray {
        val salt = ByteArray(20) { it.toByte() }
        val iv = ByteArray(16) { (it + 2).toByte() }
        // ASCII 密码下 PBEKeySpec 与 UTF-8 编码等价，可交叉验证导入器
        // 手工 PBKDF2-HmacSHA1 实现
        val spec = PBEKeySpec(password.toCharArray(), salt, 64_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(iv)
        )
        val ciphertext = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        return "AuthenticatorPro".toByteArray(Charsets.UTF_8) +
            salt + iv + ciphertext
    }
}
