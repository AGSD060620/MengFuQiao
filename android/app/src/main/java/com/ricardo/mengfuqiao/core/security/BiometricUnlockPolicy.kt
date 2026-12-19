package com.ricardo.mengfuqiao.core.security

/**
 * 阶段3 指纹解锁的纯逻辑决策层（无 Android 依赖，可 JVM 单测）：
 * 绑定状态判定、解锁路由、指纹失败回退决策、启用提示时机、旧 key_wrap 清理时机。
 * Keystore / BiometricPrompt 的真机行为不在此层，由 BiometricKeyManager /
 * BiometricAuthHelper 执行，本层只根据观测到的事实做决策。
 */

/** 指纹绑定状态：以 vault_meta 设备包裹 + Keystore 绑定密钥是否同时存在判定 */
enum class BiometricBindingState {
    /** 主密码尚未设置：只能走 bootstrap（认证后强制设置主密码），指纹绑定无从谈起 */
    MASTER_NOT_SET,

    /** 主密码已设置，但未启用指纹绑定（无设备包裹，或包裹与密钥缺一） */
    NOT_ENABLED,

    /** 设备包裹与绑定密钥齐全，指纹可经 CryptoObject 解封 DEK */
    ENABLED,

    /**
     * 有设备包裹但绑定密钥不存在：阶段2 遗留的旧 KEK 包裹副本，或密钥已被删除。
     * 该包裹绝不能当作指纹绑定使用，应清理后按未启用处理。
     */
    STALE_WRAP_WITHOUT_KEY
}

/** 解锁入口点击后的路由决策 */
enum class BiometricUnlockRoute {
    /** 经 BiometricPrompt CryptoObject 授权的 Cipher 解封 DEK */
    BIOMETRIC_CRYPTO,

    /** 主密码未设置：先经指纹/锁屏认证拿到旧 DEK，再强制设置主密码（一次性 bootstrap） */
    BOOTSTRAP_THEN_MASTER_SETUP,

    /** 未启用绑定：提示先用主密码解锁并启用，回退主密码入口 */
    MASTER_PASSWORD_NOT_ENABLED,

    /** 指纹不可用（无硬件/未录入/暂时不可用）：回退主密码入口 */
    MASTER_PASSWORD_UNAVAILABLE
}

/** BiometricPrompt 错误归类（错误码为 androidx.biometric 稳定常量值） */
enum class BiometricFailureKind {
    USER_CANCELLED,
    NEGATIVE_BUTTON,
    LOCKOUT,
    LOCKOUT_PERMANENT,
    NO_BIOMETRIC_ENROLLED,
    HARDWARE_UNAVAILABLE,
    KEY_INVALIDATED,
    UNKNOWN
}

/** 自动填充场景指纹失败后的去向 */
enum class AutofillAuthFallback {
    /** 弹出主密码输入 */
    MASTER_PASSWORD,

    /** 用户明确取消，结束本次填充 */
    CANCEL
}

object BiometricUnlockPolicy {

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

    /**
     * 绑定状态判定。关键不变量：仅有设备包裹不算启用——阶段2 把旧无认证 KEK 的
     * 包裹副本写进了 wrappedDekByDevice，那份包裹没有绑定密钥，必须识别为失效残留。
     */
    fun resolveBindingState(
        masterSet: Boolean,
        hasDeviceWrap: Boolean,
        hasBiometricKey: Boolean
    ): BiometricBindingState = when {
        !masterSet -> BiometricBindingState.MASTER_NOT_SET
        hasDeviceWrap && hasBiometricKey -> BiometricBindingState.ENABLED
        hasDeviceWrap && !hasBiometricKey -> BiometricBindingState.STALE_WRAP_WITHOUT_KEY
        else -> BiometricBindingState.NOT_ENABLED
    }

    fun decideUnlockRoute(
        bindingState: BiometricBindingState,
        biometricAvailable: Boolean
    ): BiometricUnlockRoute = when (bindingState) {
        BiometricBindingState.MASTER_NOT_SET -> BiometricUnlockRoute.BOOTSTRAP_THEN_MASTER_SETUP
        BiometricBindingState.ENABLED ->
            if (biometricAvailable) {
                BiometricUnlockRoute.BIOMETRIC_CRYPTO
            } else {
                BiometricUnlockRoute.MASTER_PASSWORD_UNAVAILABLE
            }
        BiometricBindingState.NOT_ENABLED,
        BiometricBindingState.STALE_WRAP_WITHOUT_KEY ->
            BiometricUnlockRoute.MASTER_PASSWORD_NOT_ENABLED
    }

    fun mapBiometricErrorCode(errorCode: Int): BiometricFailureKind = when (errorCode) {
        ERROR_CANCELED, ERROR_USER_CANCELED -> BiometricFailureKind.USER_CANCELLED
        ERROR_NEGATIVE_BUTTON -> BiometricFailureKind.NEGATIVE_BUTTON
        ERROR_LOCKOUT -> BiometricFailureKind.LOCKOUT
        ERROR_LOCKOUT_PERMANENT -> BiometricFailureKind.LOCKOUT_PERMANENT
        ERROR_NO_BIOMETRICS -> BiometricFailureKind.NO_BIOMETRIC_ENROLLED
        ERROR_HW_UNAVAILABLE, ERROR_HW_NOT_PRESENT,
        ERROR_NO_DEVICE_CREDENTIAL, ERROR_SECURITY_UPDATE_REQUIRED ->
            BiometricFailureKind.HARDWARE_UNAVAILABLE
        else -> BiometricFailureKind.UNKNOWN
    }

    /** 指纹失败/取消/不可用/密钥失效一律回退主密码，并给出明确文案 */
    fun fallbackMessage(kind: BiometricFailureKind): String = when (kind) {
        BiometricFailureKind.USER_CANCELLED -> "已取消指纹验证，请使用主密码解锁"
        BiometricFailureKind.NEGATIVE_BUTTON -> "请使用主密码解锁"
        BiometricFailureKind.LOCKOUT -> "指纹验证失败次数过多，已暂时锁定，请使用主密码解锁"
        BiometricFailureKind.LOCKOUT_PERMANENT -> "指纹验证已被系统锁定，请使用主密码解锁"
        BiometricFailureKind.NO_BIOMETRIC_ENROLLED -> "设备未录入指纹，请使用主密码解锁"
        BiometricFailureKind.HARDWARE_UNAVAILABLE -> "指纹暂时不可用，请使用主密码解锁"
        BiometricFailureKind.KEY_INVALIDATED ->
            "指纹信息已变更，指纹解锁已失效，请用主密码解锁后重新启用"
        BiometricFailureKind.UNKNOWN -> "指纹验证未通过，请使用主密码解锁"
    }

    fun routeMessage(route: BiometricUnlockRoute): String? = when (route) {
        BiometricUnlockRoute.MASTER_PASSWORD_NOT_ENABLED ->
            "尚未启用指纹解锁，请先用主密码解锁，并在设置中启用"
        BiometricUnlockRoute.MASTER_PASSWORD_UNAVAILABLE ->
            "指纹暂时不可用，请使用主密码解锁"
        else -> null
    }

    /**
     * 是否应清除指纹绑定（删 meta 设备包裹 + 删 Keystore 密钥）：
     * 密钥失效（新增/删除指纹触发 KeyPermanentlyInvalidated）后绑定已不可用，
     * 必须清除以便主密码解锁后重新启用；取消/锁定等暂时失败保留绑定。
     */
    fun shouldClearBinding(kind: BiometricFailureKind): Boolean =
        kind == BiometricFailureKind.KEY_INVALIDATED

    /**
     * 主密码设置完成或主密码解锁成功后，是否弹出一次性启用提示：
     * 仅当主密码已设置、未启用、指纹可用、且用户未曾拒绝时提示，避免反复打扰；
     * 设置页开关始终可手动启用。
     */
    fun shouldOfferEnablePrompt(
        bindingState: BiometricBindingState,
        biometricAvailable: Boolean,
        promptDismissed: Boolean
    ): Boolean =
        (bindingState == BiometricBindingState.NOT_ENABLED ||
            bindingState == BiometricBindingState.STALE_WRAP_WITHOUT_KEY) &&
            biometricAvailable &&
            !promptDismissed

    /**
     * 旧 DataStore key_wrap（无认证 KEK 包裹）的清理时机：vault_meta 主密码包裹
     * 就绪后立即清除，不保留回滚副本——保留它就等于保留一条无认证解封 DEK 的
     * 通道，与阶段3 目标直接冲突。主密码未设置前它是 bootstrap 的唯一 DEK 来源，
     * 必须保留到主密码设置完成。
     */
    fun shouldClearLegacyKeyWrap(masterSet: Boolean): Boolean = masterSet

    /**
     * 自动填充存在性探测的放行条件：探测需要 DEK 计算盲索引，
     * 而阶段3 后无认证不得解封 DEK，Service 进程内永远没有已认证 DEK，
     * 因此探测降级为不探测（恒不放行），匹配推迟到认证后的 AuthActivity 内完成。
     */
    fun autofillProbeAllowed(hasAuthenticatedDek: Boolean): Boolean = hasAuthenticatedDek

    /**
     * 自动填充指纹失败去向：点「使用主密码」负按钮或验证锁定/不可用时回退主密码；
     * 用户主动取消（返回/下滑）则结束本次填充，不强弹主密码。
     */
    fun autofillFallbackFor(kind: BiometricFailureKind): AutofillAuthFallback = when (kind) {
        BiometricFailureKind.USER_CANCELLED -> AutofillAuthFallback.CANCEL
        else -> AutofillAuthFallback.MASTER_PASSWORD
    }
}
