package com.ricardo.mengfuqiao.ui.state

import java.security.SecureRandom
import kotlin.math.log2

/**
 * 随机密码生成器（阶段4 补齐选项与强度提示；阶段6 再做重复检测/历史）。
 * 纯本地 SecureRandom，不联网、不记录生成的密码。
 */
object PasswordGenerator {

    /** 生成选项：长度 8..64；至少启用一种字符集（全关时回退小写+数字） */
    data class Options(
        val length: Int = 16,
        val upper: Boolean = true,
        val lower: Boolean = true,
        val digits: Boolean = true,
        val symbols: Boolean = true,
        val excludeAmbiguous: Boolean = true
    )

    enum class Strength(val label: String) {
        WEAK("弱"), FAIR("一般"), STRONG("强"), VERY_STRONG("很强")
    }

    data class StrengthResult(
        val strength: Strength,
        /** 估算熵（比特），按字符集大小与长度粗估，仅作提示 */
        val entropyBits: Int,
        val hint: String
    )

    private const val UPPER_ALL = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val LOWER_ALL = "abcdefghijklmnopqrstuvwxyz"
    private const val DIGITS_ALL = "0123456789"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{}<>?"

    /** 易混淆字符（与旧版规则一致并补齐）：i I l 1 o O 0 */
    private const val AMBIGUOUS = "iIl1oO0"

    private val random = SecureRandom()

    private fun charset(all: String, excludeAmbiguous: Boolean): String =
        if (excludeAmbiguous) all.filter { it !in AMBIGUOUS } else all

    /** 实际参与生成的字符集列表（每类一个字符串），供测试与强度估算复用 */
    fun charsets(options: Options): List<String> {
        val sets = mutableListOf<String>()
        if (options.upper) sets += charset(UPPER_ALL, options.excludeAmbiguous)
        if (options.lower) sets += charset(LOWER_ALL, options.excludeAmbiguous)
        if (options.digits) sets += charset(DIGITS_ALL, options.excludeAmbiguous)
        if (options.symbols) sets += SYMBOLS
        if (sets.isEmpty()) {
            sets += charset(LOWER_ALL, options.excludeAmbiguous)
            sets += charset(DIGITS_ALL, options.excludeAmbiguous)
        }
        return sets
    }

    /**
     * 按选项生成：保证每个启用字符集至少出现 1 个，
     * 其余位置从合并字符集均匀抽取，最后 SecureRandom 洗牌。
     */
    fun generate(options: Options = Options()): String {
        val length = options.length.coerceIn(8, 64)
        val sets = charsets(options)
        val pool = sets.joinToString("")
        val chars = ArrayList<Char>(length)
        for (set in sets) {
            if (chars.size >= length) break
            chars.add(set[random.nextInt(set.length)])
        }
        while (chars.size < length) {
            chars.add(pool[random.nextInt(pool.length)])
        }
        for (i in chars.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }
        return String(chars.toCharArray())
    }

    /**
     * 强度评估（提示用，非安全审计）：按实际出现的字符类别估算熵，
     * 常见弱模式（纯数字、连续序列、重复字符、常见词）降档。
     */
    fun evaluate(password: String): StrengthResult {
        if (password.isEmpty()) {
            return StrengthResult(Strength.WEAK, 0, "尚未填写密码")
        }
        var poolSize = 0
        if (password.any { it.isLowerCase() }) poolSize += 26
        if (password.any { it.isUpperCase() }) poolSize += 26
        if (password.any { it.isDigit() }) poolSize += 10
        if (password.any { !it.isLetterOrDigit() }) poolSize += SYMBOLS.length
        if (poolSize == 0) poolSize = 26
        var bits = (password.length * log2(poolSize.toDouble())).toInt()

        val lower = password.lowercase()
        val commonWords = listOf(
            "password", "123456", "qwerty", "abc123", "111111", "000000",
            "iloveyou", "admin", "letmein", "welcome"
        )
        val hasCommon = commonWords.any { lower.contains(it) }
        val allSame = password.all { it == password[0] }
        val sequential = password.length >= 4 && password.zipWithNext()
            .all { (a, b) -> b.code - a.code == 1 }
        if (hasCommon || allSame || sequential) bits = minOf(bits, 28)
        if (password.all { it.isDigit() } && password.length <= 8) bits = minOf(bits, 26)

        val strength = when {
            bits < 40 -> Strength.WEAK
            bits < 65 -> Strength.FAIR
            bits < 100 -> Strength.STRONG
            else -> Strength.VERY_STRONG
        }
        val hint = when {
            hasCommon -> "包含常见弱口令片段，建议更换"
            allSame -> "全部为重复字符，建议更换"
            sequential -> "为连续序列，建议更换"
            password.length < 12 -> "建议至少 12 位并混合大小写、数字与符号"
            strength == Strength.FAIR -> "可加长或加入符号进一步增强"
            else -> "强度良好，请勿在其他网站重复使用"
        }
        return StrengthResult(strength, bits, hint)
    }
}
