package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.security.DeviceAuthFailureKind
import com.ricardo.mengfuqiao.core.security.DeviceAuthPolicy
import com.ricardo.mengfuqiao.core.security.DeviceUnlockRoute
import com.ricardo.mengfuqiao.core.security.TransitionDecision
import com.ricardo.mengfuqiao.core.security.VaultAuthState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 认证方式调整纯 JVM 逻辑测试：绑定状态、解锁路由、存量过渡决策、失败文案。
 * 替代原 BiometricUnlockPolicyTest（主密码回退/启用提示等用例随主密码下线删除）。
 * Keystore/BiometricPrompt 真机行为见 androidTest。
 */
class DeviceAuthPolicyTest {

    private fun state(
        v2Wrap: Boolean = false,
        v2Key: Boolean = false,
        legacyMaster: Boolean = false,
        legacyKeyWrap: Boolean = false,
        entries: Boolean = false
    ) = DeviceAuthPolicy.resolveVaultAuthState(
        hasV2Wrap = v2Wrap, hasV2Key = v2Key,
        hasLegacyMasterWrap = legacyMaster,
        hasLegacyKeyWrap = legacyKeyWrap, hasEntries = entries
    )

    @Test
    fun authState_boundRequiresV2WrapAndKeyTogether() {
        assertEquals(VaultAuthState.DEVICE_BOUND, state(v2Wrap = true, v2Key = true))
        // 过渡中断留下的孤儿 v2 密钥（无包裹）不算绑定，旧主密码仍可过渡
        assertEquals(
            VaultAuthState.LEGACY_MASTER_TRANSITION,
            state(v2Key = true, legacyMaster = true, entries = true)
        )
        // 有 v2 包裹无密钥且无旧路径：损坏，绝不当新用户
        assertEquals(VaultAuthState.BROKEN, state(v2Wrap = true, entries = true))
    }

    @Test
    fun authState_legacyPathsTakePriorityOverBroken() {
        // v2 包裹残留但旧主密码还在：可过渡恢复，不判损坏
        assertEquals(
            VaultAuthState.LEGACY_MASTER_TRANSITION,
            state(v2Wrap = true, legacyMaster = true, entries = true)
        )
        assertEquals(
            VaultAuthState.LEGACY_KEYWRAP_TRANSITION,
            state(legacyKeyWrap = true, entries = true)
        )
        // 已绑定时即使旧残留未清也走 v2（成功解封后才清旧）
        assertEquals(
            VaultAuthState.DEVICE_BOUND,
            state(v2Wrap = true, v2Key = true, legacyMaster = true, entries = true)
        )
    }

    @Test
    fun authState_freshOnlyWhenNoWrapAndNoEntries() {
        assertEquals(VaultAuthState.FRESH_SETUP, state())
        // 有条目却无任何包裹：损坏，绝不生成新 DEK 孤儿化旧数据
        assertEquals(VaultAuthState.BROKEN, state(entries = true))
    }

    @Test
    fun wrapMarker_distinguishesV2FromLegacyV1() {
        assertTrue(DeviceAuthPolicy.isV2Wrap("v2:abcDEF123+/="))
        assertFalse(DeviceAuthPolicy.isV2Wrap("abcDEF123+/="))
        assertFalse(DeviceAuthPolicy.isV2Wrap(null))
        assertTrue(DeviceAuthPolicy.isLegacyV1Wrap("abcDEF123+/="))
        assertFalse(DeviceAuthPolicy.isLegacyV1Wrap("v2:abcDEF123+/="))
        assertFalse(DeviceAuthPolicy.isLegacyV1Wrap(null))
        assertFalse(DeviceAuthPolicy.isLegacyV1Wrap(""))
    }

    @Test
    fun unlockRoute_boundUsesDeviceCryptoOrUnavailable() {
        assertEquals(
            DeviceUnlockRoute.DEVICE_CRYPTO,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.DEVICE_BOUND,
                deviceAuthAvailable = true, legacyV1Available = false
            )
        )
        assertEquals(
            DeviceUnlockRoute.DEVICE_AUTH_UNAVAILABLE,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.DEVICE_BOUND,
                deviceAuthAvailable = false, legacyV1Available = false
            )
        )
    }

    @Test
    fun unlockRoute_legacyMasterPrefersV1Fingerprint() {
        assertEquals(
            DeviceUnlockRoute.LEGACY_V1_THEN_TRANSITION,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.LEGACY_MASTER_TRANSITION,
                deviceAuthAvailable = true, legacyV1Available = true
            )
        )
        assertEquals(
            DeviceUnlockRoute.LEGACY_MASTER_THEN_TRANSITION,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.LEGACY_MASTER_TRANSITION,
                deviceAuthAvailable = true, legacyV1Available = false
            )
        )
        // 设备认证不可用时仍可先验旧主密码（之后紧急进入，下次再过渡）
        assertEquals(
            DeviceUnlockRoute.LEGACY_MASTER_THEN_TRANSITION,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.LEGACY_MASTER_TRANSITION,
                deviceAuthAvailable = false, legacyV1Available = false
            )
        )
    }

    @Test
    fun unlockRoute_keywrapFreshAndBroken() {
        assertEquals(
            DeviceUnlockRoute.LEGACY_GATE_THEN_TRANSITION,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.LEGACY_KEYWRAP_TRANSITION,
                deviceAuthAvailable = true, legacyV1Available = false
            )
        )
        assertEquals(
            DeviceUnlockRoute.FRESH_SETUP_CRYPTO,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.FRESH_SETUP,
                deviceAuthAvailable = true, legacyV1Available = false
            )
        )
        assertEquals(
            DeviceUnlockRoute.DEVICE_AUTH_UNAVAILABLE,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.FRESH_SETUP,
                deviceAuthAvailable = false, legacyV1Available = false
            )
        )
        assertEquals(
            DeviceUnlockRoute.BROKEN_BINDING,
            DeviceAuthPolicy.decideUnlockRoute(
                VaultAuthState.BROKEN,
                deviceAuthAvailable = true, legacyV1Available = false
            )
        )
        assertNotNull(
            DeviceAuthPolicy.routeMessage(DeviceUnlockRoute.BROKEN_BINDING)
        )
        assertNull(DeviceAuthPolicy.routeMessage(DeviceUnlockRoute.DEVICE_CRYPTO))
    }

    @Test
    fun transitionDecision_wrapNowOrEmergencyEnter() {
        assertEquals(
            TransitionDecision.WRAP_NOW,
            DeviceAuthPolicy.decideTransition(deviceAuthAvailable = true)
        )
        assertEquals(
            TransitionDecision.ENTER_LEGACY_EMERGENCY,
            DeviceAuthPolicy.decideTransition(deviceAuthAvailable = false)
        )
    }

    @Test
    fun legacyWraps_clearedOnlyAfterV2Persisted() {
        assertTrue(DeviceAuthPolicy.shouldClearLegacyWraps(v2WrapPersisted = true))
        assertFalse(DeviceAuthPolicy.shouldClearLegacyWraps(v2WrapPersisted = false))
    }

    @Test
    fun reset_onlyAllowedWhenBroken() {
        assertTrue(DeviceAuthPolicy.resetAllowed(VaultAuthState.BROKEN))
        for (s in VaultAuthState.entries) {
            if (s != VaultAuthState.BROKEN) {
                assertFalse("$s 不应允许重置", DeviceAuthPolicy.resetAllowed(s))
            }
        }
    }

    @Test
    fun errorCodes_mapToFailureKinds() {
        assertEquals(
            DeviceAuthFailureKind.USER_CANCELLED,
            DeviceAuthPolicy.mapBiometricErrorCode(DeviceAuthPolicy.ERROR_USER_CANCELED)
        )
        assertEquals(
            DeviceAuthFailureKind.NEGATIVE_BUTTON,
            DeviceAuthPolicy.mapBiometricErrorCode(DeviceAuthPolicy.ERROR_NEGATIVE_BUTTON)
        )
        assertEquals(
            DeviceAuthFailureKind.LOCKOUT,
            DeviceAuthPolicy.mapBiometricErrorCode(DeviceAuthPolicy.ERROR_LOCKOUT)
        )
        assertEquals(
            DeviceAuthFailureKind.LOCKOUT_PERMANENT,
            DeviceAuthPolicy.mapBiometricErrorCode(
                DeviceAuthPolicy.ERROR_LOCKOUT_PERMANENT
            )
        )
        assertEquals(
            DeviceAuthFailureKind.NO_BIOMETRIC_ENROLLED,
            DeviceAuthPolicy.mapBiometricErrorCode(DeviceAuthPolicy.ERROR_NO_BIOMETRICS)
        )
        assertEquals(
            DeviceAuthFailureKind.HARDWARE_UNAVAILABLE,
            DeviceAuthPolicy.mapBiometricErrorCode(
                DeviceAuthPolicy.ERROR_NO_DEVICE_CREDENTIAL
            )
        )
        assertEquals(
            DeviceAuthFailureKind.UNKNOWN,
            DeviceAuthPolicy.mapBiometricErrorCode(DeviceAuthPolicy.ERROR_VENDOR)
        )
    }

    @Test
    fun failureMessages_neverPointToMasterPassword() {
        for (kind in DeviceAuthFailureKind.entries) {
            val msg = DeviceAuthPolicy.failureMessage(kind)
            assertFalse("$kind 文案不应指向主密码", msg.contains("主密码"))
            assertTrue(
                "$kind 文案应指向指纹/锁屏/备份",
                msg.contains("指纹") || msg.contains("锁屏") || msg.contains("备份")
            )
        }
    }
}
