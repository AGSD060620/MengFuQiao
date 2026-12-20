package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.crypto.AesGcmCipher
import com.ricardo.mengfuqiao.core.crypto.Argon2id
import com.ricardo.mengfuqiao.core.crypto.LegacyMasterPasswordEngine
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.db.entities.VaultMetaEntity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 存量过渡验收：旧主密码包裹格式（Argon2id + AES-256-GCM + AAD）仍可一次性
 * 解封，错密码/篡改拒绝。旧包裹在本测试中按旧格式手工构造——生产代码已无
 * 任何主密码包裹能力（原 MasterPasswordEngineTest 的设置/修改用例随之下线）。
 * Argon2id 本体因备份加密仍在使用，保留其确定性用例。
 */
@OptIn(ExperimentalEncodingApi::class)
class LegacyMasterPasswordTransitionTest {

    private val dek: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    /** 按旧主密码格式构造 vault_meta（与下线前的 wrapDekWithMasterPassword 一致） */
    private fun metaWithLegacyMaster(password: String): VaultMetaEntity {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val pwdBytes = AesGcmCipher.charsToUtf8Bytes(password.toCharArray())
        val kek = Argon2id.hash(pwdBytes, salt, 4096, 1, 1, 32)
        val aad = "vault_meta|master|dekVersion=1".toByteArray(Charsets.UTF_8)
        val wrapped = AesGcmCipher.encryptBytes(kek, dek, aad)
        AesGcmCipher.wipe(pwdBytes)
        AesGcmCipher.wipe(kek)
        return VaultMetaEntity(
            createdAt = 1L,
            kdfAlgorithm = "argon2id",
            kdfParamsJson =
                """{"memoryKiB":4096,"iterations":1,"parallelism":1,"version":19}""",
            masterSalt = Base64.encode(salt),
            wrappedDekByMaster = wrapped.ciphertext,
            wrappedDekByMasterIv = wrapped.iv,
            dekVersion = 1
        )
    }

    @Test
    fun correctLegacyMasterPassword_unwrapsDekForTransition() {
        val meta = metaWithLegacyMaster("correct horse battery")
        assertTrue(LegacyMasterPasswordEngine.hasLegacyMasterWrap(meta))
        val unwrapped = LegacyMasterPasswordEngine
            .unwrapDekWithLegacyMasterPassword(
                "correct horse battery".toCharArray(), meta
            )
        assertNotNull(unwrapped)
        assertArrayEquals(dek, unwrapped)
    }

    @Test
    fun wrongLegacyMasterPassword_rejected() {
        val meta = metaWithLegacyMaster("correct horse battery")
        assertNull(
            LegacyMasterPasswordEngine.unwrapDekWithLegacyMasterPassword(
                "wrong password".toCharArray(), meta
            )
        )
        assertNull(
            LegacyMasterPasswordEngine.unwrapDekWithLegacyMasterPassword(
                "".toCharArray(), meta
            )
        )
    }

    @Test
    fun tamperedLegacyWrapOrSalt_rejected() {
        val meta = metaWithLegacyMaster("correct horse battery")
        val tamperedCt = meta.copy(
            wrappedDekByMaster = flipFirstBase64Char(meta.wrappedDekByMaster!!)
        )
        assertNull(
            LegacyMasterPasswordEngine.unwrapDekWithLegacyMasterPassword(
                "correct horse battery".toCharArray(), tamperedCt
            )
        )
        val tamperedSalt = meta.copy(
            masterSalt = flipFirstBase64Char(meta.masterSalt!!)
        )
        assertNull(
            LegacyMasterPasswordEngine.unwrapDekWithLegacyMasterPassword(
                "correct horse battery".toCharArray(), tamperedSalt
            )
        )
    }

    @Test
    fun clearedLegacyFields_noLongerCountAsLegacyWrap() {
        // 过渡成功后字段置空：不再判定为待过渡，旧密码也无从解封
        val cleared = metaWithLegacyMaster("correct horse battery").copy(
            kdfAlgorithm = null, kdfParamsJson = null, masterSalt = null,
            wrappedDekByMaster = null, wrappedDekByMasterIv = null,
            wrappedDekByDevice = "v2:placeholder", wrappedDekByDeviceIv = "placeholder"
        )
        assertFalse(LegacyMasterPasswordEngine.hasLegacyMasterWrap(cleared))
        assertNull(
            LegacyMasterPasswordEngine.unwrapDekWithLegacyMasterPassword(
                "correct horse battery".toCharArray(), cleared
            )
        )
        assertFalse(LegacyMasterPasswordEngine.hasLegacyMasterWrap(null))
    }

    @Test
    fun kdfParams_parseStoredJsonAndDefaults() {
        assertEquals(
            LegacyMasterPasswordEngine.KdfParams(47104, 1, 1),
            LegacyMasterPasswordEngine.KdfParams.fromJson(
                """{"memoryKiB":47104,"iterations":1,"parallelism":1,"version":19}"""
            )
        )
        assertEquals(
            LegacyMasterPasswordEngine.KdfParams(),
            LegacyMasterPasswordEngine.KdfParams.fromJson(null)
        )
    }

    @Test
    fun argon2id_deterministicAndSaltSensitive() {
        val salt = ByteArray(16) { it.toByte() }
        val a = Argon2id.hash("password".toByteArray(), salt, 4096, 2, 1, 32)
        val b = Argon2id.hash("password".toByteArray(), salt, 4096, 2, 1, 32)
        assertArrayEquals(a, b)
        val c = Argon2id.hash(
            "password".toByteArray(),
            ByteArray(16) { (it + 1).toByte() }, 4096, 2, 1, 32
        )
        assertFalse(a.contentEquals(c))
        assertEquals(32, a.size)
    }

    @Test
    fun aadField_tamperAndContextSwapDetected() {
        val aad = VaultCryptoMapper.fieldAad(42L, "login", 1, "passwordEnc")
        val packed = VaultCryptoMapper.encryptField(dek, "s3cret", aad)
        assertTrue(packed.startsWith("v2:"))
        assertEquals("s3cret", VaultCryptoMapper.decryptField(dek, packed, aad))
        assertThrows(AEADBadTagException::class.java) {
            VaultCryptoMapper.decryptField(
                dek, packed, VaultCryptoMapper.fieldAad(43L, "login", 1, "passwordEnc")
            )
        }
        val parts = packed.removePrefix("v2:").split(":")
        val tampered = "v2:" + parts[0] + ":" + flipFirstBase64Char(parts[1])
        assertThrows(AEADBadTagException::class.java) {
            VaultCryptoMapper.decryptField(dek, tampered, aad)
        }
    }

    private fun flipFirstBase64Char(s: String): String {
        val first = if (s[0] == 'A') 'B' else 'A'
        return first + s.substring(1)
    }
}
