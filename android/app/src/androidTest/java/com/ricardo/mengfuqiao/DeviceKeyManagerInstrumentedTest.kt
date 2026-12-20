package com.ricardo.mengfuqiao

import android.security.keystore.UserNotAuthenticatedException
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ricardo.mengfuqiao.core.crypto.BiometricKeyManager
import com.ricardo.mengfuqiao.core.crypto.DeviceKeyManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom

/**
 * 设备认证绑定密钥 v2 的 Keystore 真机/模拟器测试。
 * 运行：./gradlew connectedDebugAndroidTest（需已设置锁屏密码的真机效果最佳；
 * 无锁屏的模拟器上密钥生成可能失败，相关用例以 assume 跳过）。
 * 状态：已编写，未运行（按用户要求先不编译，待其确认后再上传验证）。
 */
@RunWith(AndroidJUnit4::class)
class DeviceKeyManagerInstrumentedTest {

    @Before
    fun setUp() {
        DeviceKeyManager.deleteKey()
    }

    @After
    fun tearDown() {
        DeviceKeyManager.deleteKey()
    }

    @Test
    fun createFreshKey_keyExistsAndDeleteRemoves() {
        val created = runCatching { DeviceKeyManager.createFreshKey() }.isSuccess
        assumeTrue("设备不支持认证绑定密钥生成，跳过", created)
        assertTrue(DeviceKeyManager.keyExists())
        DeviceKeyManager.deleteKey()
        assertFalse(DeviceKeyManager.keyExists())
    }

    @Test
    fun wrapWithoutAuthentication_isRejectedByKeystore() {
        val created = runCatching { DeviceKeyManager.createFreshKey() }.isSuccess
        assumeTrue("设备不支持认证绑定密钥生成，跳过", created)
        val dek = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = DeviceKeyManager.newEncryptCipher()
        try {
            // 未经 BiometricPrompt CryptoObject 授权，Keystore 必须拒绝包裹 DEK
            DeviceKeyManager.wrapDekWithAuthorizedCipher(cipher, dek, dekVersion = 1)
            fail("无认证包裹 DEK 应被 Keystore 拒绝")
        } catch (e: UserNotAuthenticatedException) {
            // 预期：无认证不得包裹/解封 DEK
        }
    }

    @Test
    fun alias_isV2AndDistinctFromLegacyKeys() {
        assertEquals("mengfuqiao_device_kek_v2", DeviceKeyManager.KEY_ALIAS)
        assertFalse(DeviceKeyManager.KEY_ALIAS == BiometricKeyManager.KEY_ALIAS)
        assertFalse(DeviceKeyManager.KEY_ALIAS == "laclave_kek")
        assertTrue(DeviceKeyManager.isV2Wrap("v2:abc"))
        assertFalse(DeviceKeyManager.isV2Wrap("abc"))
    }
}
