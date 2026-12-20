package com.ricardo.mengfuqiao.core.security

/**
 * 设备认证（指纹 / 锁屏密码）的纯逻辑决策层（无 Android 依赖，可 JVM 单测）：
 * 保险库认证状态判定、解锁路由、存量过渡决策、失败文案、重置资格。
 * Keystore / BiometricPrompt 的真机行为由 DeviceKeyManager /
 * BiometricAuthHelper 执行，本层只根据观测到的事实做决策。
 *
 * 主密码已下线：日常验证只有指纹与锁屏密码，经 CryptoObject 真解封 DEK。
 * 旧主密码 / 旧 v1 指纹包裹 / 旧无认证 key_wrap 只在存量过渡时出现一次。
 */

/** 保险库认证状态 */
enum class VaultAuthState {
    /** v2 设备包裹 + v2 密钥齐全：指纹/锁屏密码 CryptoObject 解封 */
    DEVICE_BOUND,

    /** 有旧主密码包裹、无可用 v2 绑定：首次解锁走旧路径后过渡到 v2 */
    LEGACY_MASTER_TRANSITION,

    /** 无主密码但有旧无认证 key_wrap（未完成旧 bootstrap）：认证后过渡到 v2 */
    LEGACY_KEYWRAP_TRANSITION,

    /** 无包裹、无条目：首次经指纹/锁屏认证生成 DEK 并 v2 包裹 */
    FRESH_SETUP,

    /**
     * 包裹与密钥不齐且无旧路径可恢复（如取消锁屏使密钥失效），或有条目却无
     * 任何包裹。绝不生成新 DEK 覆盖；只能重置后用加密备份恢复。
     */
    BROKEN
}

/** 解锁入口点击后的路由决策 */
enum class DeviceUnlockRoute {
    /** v2 CryptoObject 解封 DEK */
    DEVICE_CRYPTO,

    /** 旧 v1 指纹 CryptoObject 解封 DEK，随即 v2 包裹完成过渡 */
    LEGACY_V1_THEN_TRANSITION,

    /** 一次性旧主密码验证解封 DEK，随即 v2 包裹完成过渡 */
    LEGACY_MASTER_THEN_TRANSITION,

    /** 指纹/锁屏 UI 认证后以旧 key_wrap 取得 DEK，随即 v2 包裹完成过渡 */
    LEGACY_GATE_THEN_TRANSITION,

    /** 首次创建：生成 DEK 并经 CryptoObject v2 包裹 */
    FRESH_SETUP_CRYPTO,

    /** 设备认证不可用（未设锁屏/未录入指纹，或 API<30 仅锁屏无指纹） */
    DEVICE_AUTH_UNAVAILABLE,

    /** 绑定损坏：提示重置后用加密备份恢复 */
    BROKEN_BINDING
}

/** 旧路径拿到 DEK 后如何完成过渡 */
enum class TransitionDecision {
    /** 立即弹指纹/锁屏认证 v2 包裹；取消则保留旧包裹、下次重试，不进入 */
    WRAP_NOW,

    /**
     * 设备认证当前不可用（如未设锁屏、API<30 无指纹）时无法 v2 包裹：
     * 本次以旧路径进入并保留旧包裹，提示设置锁屏/指纹后下次解锁再过渡，
     * 绝不把用户锁在门外、绝不丢数据。
     */
    ENTER_LEGACY_EMERGENCY
}

/** BiometricPrompt 错误归类（错误码为 androidx.biometric 稳定常量值） */
enum class DeviceAuthFailureKind {
    USER_CANCELLED,
    NEGATIVE_BUTTON,
    LOCKOUT,
    LOCKOUT_PERMANENT,
    NO_BIOMETRIC_ENROLLED,
    HARDWARE_UNAVAILABLE,
    KEY_INVALIDATED,
    UNKNOWN
}

object DeviceAuthPolicy {

    // androidx.biometric.BiometricPrompt 错误码（与框架常量一致，此处用字面量保持纯 JVM）
    const val ERROR_HW_UNAVAILABLE = 1
    const val ERROR_UNABLE_TO_PROCESS = 2
    const val ERROR_TIMEOUT = 3
    const val ERROR_NO_SPACE = 4
    const val ERROR_CANCELED = 5
    const val ERROR_LOCKOUT = 7
    const val ERROR_VENDOR = 8
    const val ERROR_LOCKOUT_PERMANENT = 9
    const val ERROR_USER_CANCELED = 10
    const val ERROR_NO_BIOMETRICS = 11
    const val ERROR_HW_NOT_PRESENT = 12
    const val ERROR_NEGATIVE_BUTTON = 13
    const val ERROR_NO_DEVICE_CREDENTIAL = 14
    const val ERROR_SECURITY_UPDATE_REQUIRED = 15

    /** v2 包裹标记，与 DeviceKeyManager.WRAP_PREFIX 一致 */
    const val V2_WRAP_PREFIX = "v2:"

    fun isV2Wrap(wrappedDekByDevice: String?): Boolean =
        wrappedDekByDevice?.startsWith(V2_WRAP_PREFIX) == true

    /** 旧 v1 包裹：有值且无 v2 前缀（阶段2 假包裹同形，须再结合 v1 密钥存在判定） */
    fun isLegacyV1Wrap(wrappedDekByDevice: String?): Boolean =
        !wrappedDekByDevice.isNullOrBlank() && !isV2Wrap(wrappedDekByDevice)

    /**
     * 认证状态判定。关键不变量：
     * - v2 包裹与 v2 密钥齐全才算绑定（过渡中断留下的孤儿密钥/旧包裹不误判）；
     * - 未绑定但旧主密码包裹还在 → 可过渡恢复，优先于 BROKEN；
     * - 有条目却无任何可恢复包裹 → BROKEN，绝不当新用户生成新 DEK 孤儿化旧数据。
     */
    fun resolveVaultAuthState(
        hasV2Wrap: Boolean,
        hasV2Key: Boolean,
        hasLegacyMasterWrap: Boolean,
        hasLegacyKeyWrap: Boolean,
        hasEntries: Boolean
    ): VaultAuthState = when {
        hasV2Wrap && hasV2Key -> VaultAuthState.DEVICE_BOUND
        hasLegacyMasterWrap -> VaultAuthState.LEGACY_MASTER_TRANSITION
        hasLegacyKeyWrap -> VaultAuthState.LEGACY_KEYWRAP_TRANSITION
        hasV2Wrap -> VaultAuthState.BROKEN
        hasEntries -> VaultAuthState.BROKEN
        else -> VaultAuthState.FRESH_SETUP
    }

    /**
     * 解锁路由。[deviceAuthAvailable] 为 v2 CryptoObject 认证当前是否可用
     * （API30+ 指纹或锁屏任一；API<30 仅强指纹）；[legacyV1Available] 为旧 v1
     * 包裹+密钥+强指纹是否齐全。旧主密码入口在过渡期始终作为次选保留，
     * 不受本路由影响（界面单独提供）。
     */
    fun decideUnlockRoute(
        state: VaultAuthState,
        deviceAuthAvailable: Boolean,
        legacyV1Available: Boolean
    ): DeviceUnlockRoute = when (state) {
        VaultAuthState.DEVICE_BOUND ->
            if (deviceAuthAvailable) {
                DeviceUnlockRoute.DEVICE_CRYPTO
            } else {
                DeviceUnlockRoute.DEVICE_AUTH_UNAVAILABLE
            }
        VaultAuthState.LEGACY_MASTER_TRANSITION ->
            if (legacyV1Available) {
                DeviceUnlockRoute.LEGACY_V1_THEN_TRANSITION
            } else {
                DeviceUnlockRoute.LEGACY_MASTER_THEN_TRANSITION
            }
        VaultAuthState.LEGACY_KEYWRAP_TRANSITION ->
            if (deviceAuthAvailable) {
                DeviceUnlockRoute.LEGACY_GATE_THEN_TRANSITION
            } else {
                DeviceUnlockRoute.DEVICE_AUTH_UNAVAILABLE
            }
        VaultAuthState.FRESH_SETUP ->
            if (deviceAuthAvailable) {
                DeviceUnlockRoute.FRESH_SETUP_CRYPTO
            } else {
                DeviceUnlockRoute.DEVICE_AUTH_UNAVAILABLE
            }
        VaultAuthState.BROKEN -> DeviceUnlockRoute.BROKEN_BINDING
    }

    /** 旧路径拿到 DEK 后的过渡决策：能绑就立即绑，不能绑也不锁人、不丢数据 */
    fun decideTransition(deviceAuthAvailable: Boolean): TransitionDecision =
        if (deviceAuthAvailable) {
            TransitionDecision.WRAP_NOW
        } else {
            TransitionDecision.ENTER_LEGACY_EMERGENCY
        }

    /**
     * 是否可清除旧包裹（主密码字段 / v1 密钥 / key_wrap / 旧 KEK）：
     * 仅当 v2 包裹已成功持久化后。过渡取消/失败时绝不清除，下次重试。
     */
    fun shouldClearLegacyWraps(v2WrapPersisted: Boolean): Boolean = v2WrapPersisted

    /** 重置保险库（删旧数据后用备份恢复）仅在绑定损坏且无旧路径时提供 */
    fun resetAllowed(state: VaultAuthState): Boolean = state == VaultAuthState.BROKEN

    fun mapBiometricErrorCode(errorCode: Int): DeviceAuthFailureKind = when (errorCode) {
        ERROR_CANCELED, ERROR_USER_CANCELED -> DeviceAuthFailureKind.USER_CANCELLED
        ERROR_NEGATIVE_BUTTON -> DeviceAuthFailureKind.NEGATIVE_BUTTON
        ERROR_LOCKOUT -> DeviceAuthFailureKind.LOCKOUT
        ERROR_LOCKOUT_PERMANENT -> DeviceAuthFailureKind.LOCKOUT_PERMANENT
        ERROR_NO_BIOMETRICS -> DeviceAuthFailureKind.NO_BIOMETRIC_ENROLLED
        ERROR_HW_UNAVAILABLE, ERROR_HW_NOT_PRESENT,
        ERROR_NO_DEVICE_CREDENTIAL, ERROR_SECURITY_UPDATE_REQUIRED ->
            DeviceAuthFailureKind.HARDWARE_UNAVAILABLE
        else -> DeviceAuthFailureKind.UNKNOWN
    }

    /** 失败文案：只指向指纹/锁屏密码本身，不再有主密码回退 */
    fun failureMessage(kind: DeviceAuthFailureKind): String = when (kind) {
        DeviceAuthFailureKind.USER_CANCELLED -> "已取消验证，点击屏幕可重新验证指纹或锁屏密码"
        DeviceAuthFailureKind.NEGATIVE_BUTTON -> "已取消验证，点击屏幕可重新验证指纹或锁屏密码"
        DeviceAuthFailureKind.LOCKOUT ->
            "指纹验证失败次数过多，已暂时锁定，请改用锁屏密码或稍后再试"
        DeviceAuthFailureKind.LOCKOUT_PERMANENT ->
            "指纹验证已被系统锁定，请使用锁屏密码解锁"
        DeviceAuthFailureKind.NO_BIOMETRIC_ENROLLED ->
            "设备未录入指纹，请使用锁屏密码，或先在系统设置中录入指纹"
        DeviceAuthFailureKind.HARDWARE_UNAVAILABLE ->
            "指纹或锁屏密码暂时不可用，请确认已设置锁屏密码后重试"
        DeviceAuthFailureKind.KEY_INVALIDATED ->
            "设备认证绑定已失效（可能取消了锁屏密码），只能重置后用加密备份恢复"
        DeviceAuthFailureKind.UNKNOWN -> "验证未通过，请重新验证指纹或锁屏密码"
    }

    fun routeMessage(route: DeviceUnlockRoute): String? = when (route) {
        DeviceUnlockRoute.DEVICE_AUTH_UNAVAILABLE ->
            "未检测到可用的指纹或锁屏密码，请先在系统设置中设置锁屏密码（或录入指纹）"
        DeviceUnlockRoute.BROKEN_BINDING ->
            "设备认证绑定已失效，只能重置保险库后用加密备份恢复"
        else -> null
    }
}
