package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.security.AutofillAuthFallback
import com.ricardo.mengfuqiao.core.security.BiometricBindingState
import com.ricardo.mengfuqiao.core.security.BiometricFailureKind
import com.ricardo.mengfuqiao.core.security.BiometricUnlockPolicy
import com.ricardo.mengfuqiao.core.security.BiometricUnlockRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段3 纯 JVM 逻辑测试：绑定状态判定、解锁路由、失效回退决策、启用提示与旧路径清理时机。
 * Keystore/BiometricPrompt 真机行为见 androidTest 的 BiometricKeyManagerInstrumentedTest。
 */
class BiometricUnlockPolicyTest {

    @Test
    fun bindingState_requiresWrapAndKeyTogether() {
        assertEquals(
            BiometricBindingState.ENABLED,
            BiometricUnlockPolicy.resolveBindingState(
                masterSet = true, hasDeviceWrap = true, hasBiometricKey = true
            )
        )
        assertEquals(
            BiometricBindingState.NOT_ENABLED,
            BiometricUnlockPolicy.resolveBindingState(
                masterSet = true, hasDeviceWrap = false, hasBiometricKey = false
            )
        )
        // 有密钥无包裹（启用中断）不算启用
        assertEquals(
            BiometricBindingState.NOT_ENABLED,
            BiometricUnlockPolicy.resolveBindingState(
                masterSet = true, hasDeviceWrap = false, hasBiometricKey = true
            )
        )
    }

    @Test
    fun bindingState_stage2StaleWrapIsNotEnabled() {
        // 阶段2 把旧无认证 KEK 包裹写进 wrappedDekByDevice：有包裹无绑定密钥，
        // 绝不能判定为已启用指纹
        assertEquals(
            BiometricBindingState.STALE_WRAP_WITHOUT_KEY,
            BiometricUnlockPolicy.resolveBindingState(
                masterSet = true, hasDeviceWrap = true, hasBiometricKey = false
            )
        )
    }

    @Test
    fun bindingState_masterNotSetDominates() {
        assertEquals(
            BiometricBindingState.MASTER_NOT_SET,
            BiometricUnlockPolicy.resolveBindingState(
                masterSet = false, hasDeviceWrap = true, hasBiometricKey = true
            )
        )
    }

    @Test
    fun unlockRoute_enabledAndAvailableUsesCrypto() {
        assertEquals(
            BiometricUnlockRoute.BIOMETRIC_CRYPTO,
            BiometricUnlockPolicy.decideUnlockRoute(BiometricBindingState.ENABLED, true)
        )
    }

    @Test
    fun unlockRoute_enabledButUnavailableFallsBackToMaster() {
        assertEquals(
            BiometricUnlockRoute.MASTER_PASSWORD_UNAVAILABLE,
            BiometricUnlockPolicy.decideUnlockRoute(BiometricBindingState.ENABLED, false)
        )
    }

    @Test
    fun unlockRoute_notEnabledFallsBackToMasterWithPromptMessage() {
        val route = BiometricUnlockPolicy.decideUnlockRoute(
            BiometricBindingState.NOT_ENABLED, biometricAvailable = true
        )
        assertEquals(BiometricUnlockRoute.MASTER_PASSWORD_NOT_ENABLED, route)
        assertNotNull(BiometricUnlockPolicy.routeMessage(route))
        assertTrue(BiometricUnlockPolicy.routeMessage(route)!!.contains("主密码"))
    }

    @Test
    fun unlockRoute_staleWrapFallsBackToMaster() {
        assertEquals(
            BiometricUnlockRoute.MASTER_PASSWORD_NOT_ENABLED,
            BiometricUnlockPolicy.decideUnlockRoute(
                BiometricBindingState.STALE_WRAP_WITHOUT_KEY, biometricAvailable = true
            )
        )
    }

    @Test
    fun unlockRoute_masterNotSetBootstraps() {
        assertEquals(
            BiometricUnlockRoute.BOOTSTRAP_THEN_MASTER_SETUP,
            BiometricUnlockPolicy.decideUnlockRoute(
                BiometricBindingState.MASTER_NOT_SET, biometricAvailable = false
            )
        )
        assertNull(
            BiometricUnlockPolicy.routeMessage(BiometricUnlockRoute.BOOTSTRAP_THEN_MASTER_SETUP)
        )
    }

    @Test
    fun errorCodes_mapToFailureKinds() {
        assertEquals(
            BiometricFailureKind.USER_CANCELLED,
            BiometricUnlockPolicy.mapBiometricErrorCode(BiometricUnlockPolicy.ERROR_USER_CANCELED)
        )
        assertEquals(
            BiometricFailureKind.USER_CANCELLED,
            BiometricUnlockPolicy.mapBiometricErrorCode(BiometricUnlockPolicy.ERROR_CANCELED)
        )
        assertEquals(
            BiometricFailureKind.NEGATIVE_BUTTON,
            BiometricUnlockPolicy.mapBiometricErrorCode(BiometricUnlockPolicy.ERROR_NEGATIVE_BUTTON)
        )
        assertEquals(
            BiometricFailureKind.LOCKOUT,
            BiometricUnlockPolicy.mapBiometricErrorCode(BiometricUnlockPolicy.ERROR_LOCKOUT)
        )
        assertEquals(
            BiometricFailureKind.LOCKOUT_PERMANENT,
            BiometricUnlockPolicy.mapBiometricErrorCode(BiometricUnlockPolicy.ERROR_LOCKOUT_PERMANENT)
        )
        assertEquals(
            BiometricFailureKind.NO_BIOMETRIC_ENROLLED,
            BiometricUnlockPolicy.mapBiometricErrorCode(BiometricUnlockPolicy.ERROR_NO_BIOMETRICS)
        )
        assertEquals(
            BiometricFailureKind.HARDWARE_UNAVAILABLE,
            BiometricUnlockPolicy.mapBiometricErrorCode(BiometricUnlockPolicy.ERROR_HW_NOT_PRESENT)
        )
        assertEquals(
            BiometricFailureKind.UNKNOWN,
            BiometricUnlockPolicy.mapBiometricErrorCode(BiometricUnlockPolicy.ERROR_VENDOR)
        )
    }

    @Test
    fun everyFailureKind_hasMasterPasswordFallbackMessage() {
        for (kind in BiometricFailureKind.entries) {
            val msg = BiometricUnlockPolicy.fallbackMessage(kind)
            assertTrue("$kind 文案应指向主密码回退", msg.contains("主密码"))
        }
    }

    @Test
    fun onlyKeyInvalidated_clearsBinding() {
        assertTrue(BiometricUnlockPolicy.shouldClearBinding(BiometricFailureKind.KEY_INVALIDATED))
        for (kind in BiometricFailureKind.entries) {
            if (kind != BiometricFailureKind.KEY_INVALIDATED) {
                assertFalse("$kind 不应清除绑定", BiometricUnlockPolicy.shouldClearBinding(kind))
            }
        }
    }

    @Test
    fun offerEnablePrompt_onlyWhenNotEnabledAvailableAndNotDismissed() {
        assertTrue(
            BiometricUnlockPolicy.shouldOfferEnablePrompt(
                BiometricBindingState.NOT_ENABLED, biometricAvailable = true, promptDismissed = false
            )
        )
        assertTrue(
            BiometricUnlockPolicy.shouldOfferEnablePrompt(
                BiometricBindingState.STALE_WRAP_WITHOUT_KEY,
                biometricAvailable = true, promptDismissed = false
            )
        )
        assertFalse(
            BiometricUnlockPolicy.shouldOfferEnablePrompt(
                BiometricBindingState.ENABLED, biometricAvailable = true, promptDismissed = false
            )
        )
        assertFalse(
            BiometricUnlockPolicy.shouldOfferEnablePrompt(
                BiometricBindingState.MASTER_NOT_SET,
                biometricAvailable = true, promptDismissed = false
            )
        )
        assertFalse(
            BiometricUnlockPolicy.shouldOfferEnablePrompt(
                BiometricBindingState.NOT_ENABLED, biometricAvailable = false, promptDismissed = false
            )
        )
        assertFalse(
            BiometricUnlockPolicy.shouldOfferEnablePrompt(
                BiometricBindingState.NOT_ENABLED, biometricAvailable = true, promptDismissed = true
            )
        )
    }

    @Test
    fun legacyKeyWrap_clearedOnlyAfterMasterReady() {
        assertTrue(BiometricUnlockPolicy.shouldClearLegacyKeyWrap(masterSet = true))
        assertFalse(BiometricUnlockPolicy.shouldClearLegacyKeyWrap(masterSet = false))
    }

    @Test
    fun autofillProbe_requiresAuthenticatedDek() {
        assertFalse(BiometricUnlockPolicy.autofillProbeAllowed(hasAuthenticatedDek = false))
        assertTrue(BiometricUnlockPolicy.autofillProbeAllowed(hasAuthenticatedDek = true))
    }

    @Test
    fun autofillFallback_cancelEndsFillOthersGoMaster() {
        assertEquals(
            AutofillAuthFallback.CANCEL,
            BiometricUnlockPolicy.autofillFallbackFor(BiometricFailureKind.USER_CANCELLED)
        )
        assertEquals(
            AutofillAuthFallback.MASTER_PASSWORD,
            BiometricUnlockPolicy.autofillFallbackFor(BiometricFailureKind.NEGATIVE_BUTTON)
        )
        assertEquals(
            AutofillAuthFallback.MASTER_PASSWORD,
            BiometricUnlockPolicy.autofillFallbackFor(BiometricFailureKind.LOCKOUT)
        )
        assertEquals(
            AutofillAuthFallback.MASTER_PASSWORD,
            BiometricUnlockPolicy.autofillFallbackFor(BiometricFailureKind.KEY_INVALIDATED)
        )
    }
}
