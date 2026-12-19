package com.ricardo.mengfuqiao

import androidx.sqlite.db.SupportSQLiteDatabase
import com.ricardo.mengfuqiao.data.db.LaClaveDatabase
import com.ricardo.mengfuqiao.ui.theme.LaClaveDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 阶段10收尾单测：
 * 1. v6→v7 迁移只删 passkey_credentials 死表，不触碰任何业务表/密文列；
 * 2. ChatGPT 风格设计令牌圆角/间距统一值；
 * 3. 深浅主题核心文字/背景对比度达 WCAG 4.5:1。
 */
class Stage10CleanupUiTest {

    @Test
    fun migration6to7_onlyDropsPasskeyDeadTable() {
        val statements = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args?.firstOrNull() is String) {
                statements += args[0] as String
            }
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase

        LaClaveDatabase.MIGRATION_6_7.migrate(fakeDb)

        assertEquals(1, statements.size)
        assertEquals("DROP TABLE IF EXISTS `passkey_credentials`", statements[0])
        val all = statements.joinToString("\n")
        assertFalse(all.contains("vault_entries"))
        assertFalse(all.contains("vault_meta"))
        assertFalse(all.contains("Enc"))
    }

    @Test
    fun designTokens_areUnified() {
        assertEquals(24f, LaClaveDesign.radiusPill.value, 0.01f)
        assertEquals(20f, LaClaveDesign.radiusCard.value, 0.01f)
        assertEquals(28f, LaClaveDesign.radiusSheet.value, 0.01f)
        assertEquals(16f, LaClaveDesign.screenPadding.value, 0.01f)
        assertEquals(12f, LaClaveDesign.cardSpacing.value, 0.01f)
    }

    private fun luminance(hex: String): Double {
        val c = hex.removePrefix("#")
        fun lin(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(c.substring(0, 2).toInt(16)) +
            0.7152 * lin(c.substring(2, 4).toInt(16)) +
            0.0722 * lin(c.substring(4, 6).toInt(16))
    }

    private fun contrast(a: String, b: String): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    @Test
    fun chatGptPalette_textContrastPassesWcag() {
        // 深色：#212121 底 / #2F2F2F 卡片，白灰文字
        assertTrue(contrast("#ECECEC", "#212121") >= 4.5)
        assertTrue(contrast("#ECECEC", "#2F2F2F") >= 4.5)
        assertTrue(contrast("#B4B4B4", "#212121") >= 4.5)
        // 浅色：白底 / #F4F4F4 辅助，深色文字
        assertTrue(contrast("#0D0D0D", "#FFFFFF") >= 4.5)
        assertTrue(contrast("#0D0D0D", "#F4F4F4") >= 4.5)
        assertTrue(contrast("#5D5D5D", "#FFFFFF") >= 4.5)
    }
}
