package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.crypto.Argon2id
import com.ricardo.mengfuqiao.core.crypto.MasterPasswordEngine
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

/**
 * 阶段2验收：错主密码拒绝、篡改密文/AAD 检出、Argon2 参数往返。
 * Argon2id 本体另有与 libargon2 的向量对照（本机验证，见阶段2报告）。
 */
class MasterPasswordEngineTest {

    private val dek: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val fastParams = MasterPasswordEngine.KdfParams(
        memoryKiB = 4096, iterations = 1, parallelism = 1
    )

    private fun metaWithMaster(password: String): VaultMetaEntity =
        MasterPasswordEngine.wrapDekWithMasterPassword(
            password.toCharArray(), dek, VaultMetaEntity(createdAt = 1L), fastParams
        )

    @Test
    fun correctMasterPassword_unwrapsDek() {
        val meta = metaWithMaster("correct horse battery")
        val unwrapped = MasterPasswordEngine.unwrapDekWithMasterPassword(
            "correct horse battery".toCharArray(), meta
        )
        assertNotNull(unwrapped)
        assertArrayEquals(dek, unwrapped)
    }

    @Test
    fun wrongMasterPassword_rejected() {
        val meta = metaWithMaster("correct horse battery")
        assertNull(
            MasterPasswordEngine.unwrapDekWithMasterPassword(
                "wrong password".toCharArray(), meta
            )
        )
        assertNull(
            MasterPasswordEngine.unwrapDekWithMasterPassword(
                "correct horse batter".toCharArray(), meta
            )
        )
        assertNull(
            MasterPasswordEngine.unwrapDekWithMasterPassword("".toCharArray(), meta)
        )
    }

    @Test
    fun tamperedWrappedDekOrSalt_rejected() {
        val meta = metaWithMaster("correct horse battery")
        val tamperedCt = meta.copy(
            wrappedDekByMaster = flipFirstBase64Char(meta.wrappedDekByMaster!!)
        )
        assertNull(
            MasterPasswordEngine.unwrapDekWithMasterPassword(
                "correct horse battery".toCharArray(), tamperedCt
            )
        )
        val tamperedSalt = meta.copy(masterSalt = flipFirstBase64Char(meta.masterSalt!!))
        assertNull(
            MasterPasswordEngine.unwrapDekWithMasterPassword(
                "correct horse battery".toCharArray(), tamperedSalt
            )
        )
    }

    @Test
    fun changeMasterPassword_oldRejectedNewAccepted() {
        val meta1 = metaWithMaster("old-master-123")
        val unwrapped = MasterPasswordEngine.unwrapDekWithMasterPassword(
            "old-master-123".toCharArray(), meta1
        )!!
        val meta2 = MasterPasswordEngine.wrapDekWithMasterPassword(
            "new-master-456".toCharArray(), unwrapped, meta1, fastParams
        )
        assertNull(
            MasterPasswordEngine.unwrapDekWithMasterPassword(
                "old-master-123".toCharArray(), meta2
            )
        )
        assertArrayEquals(
            dek,
            MasterPasswordEngine.unwrapDekWithMasterPassword(
                "new-master-456".toCharArray(), meta2
            )
        )
        // 每次设置使用独立随机 Salt
        assertFalse(meta1.masterSalt == meta2.masterSalt)
    }

    @Test
    fun kdfParams_roundtrip() {
        val params = MasterPasswordEngine.KdfParams(47104, 1, 1)
        assertEquals(params, MasterPasswordEngine.KdfParams.fromJson(params.toJson()))
        assertEquals(
            MasterPasswordEngine.KdfParams(),
            MasterPasswordEngine.KdfParams.fromJson(null)
        )
    }

    @Test
    fun argon2id_deterministicAndSaltSensitive() {
        val salt = ByteArray(16) { it.toByte() }
        val a = Argon2id.hash("password".toByteArray(), salt, 4096, 2, 1, 32)
        val b = Argon2id.hash("password".toByteArray(), salt, 4096, 2, 1, 32)
        assertArrayEquals(a, b)
        val c = Argon2id.hash("password".toByteArray(), ByteArray(16) { (it + 1).toByte() }, 4096, 2, 1, 32)
        assertFalse(a.contentEquals(c))
        assertEquals(32, a.size)
    }

    @Test
    fun aadField_tamperAndContextSwapDetected() {
        val aad = VaultCryptoMapper.fieldAad(42L, "login", 1, "passwordEnc")
        val packed = VaultCryptoMapper.encryptField(dek, "s3cret", aad)
        assertTrue(packed.startsWith("v2:"))
        assertEquals("s3cret", VaultCryptoMapper.decryptField(dek, packed, aad))
        // AAD 上下文互换（把密文挪到另一条记录/字段）必须检出
        assertThrows(AEADBadTagException::class.java) {
            VaultCryptoMapper.decryptField(
                dek, packed, VaultCryptoMapper.fieldAad(43L, "login", 1, "passwordEnc")
            )
        }
        assertThrows(AEADBadTagException::class.java) {
            VaultCryptoMapper.decryptField(
                dek, packed, VaultCryptoMapper.fieldAad(42L, "login", 1, "accountEnc")
            )
        }
        // 密文篡改检出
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
