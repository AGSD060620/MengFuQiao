package com.ricardo.mengfuqiao

import androidx.sqlite.db.SupportSQLiteDatabase
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.db.LaClaveDatabase
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.ui.passwords.BrandIcons
import com.ricardo.mengfuqiao.data.vault.VaultFilter
import com.ricardo.mengfuqiao.data.vault.VaultListLogic
import com.ricardo.mengfuqiao.data.vault.VaultSortMode
import com.ricardo.mengfuqiao.ui.state.PasswordGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.Proxy
import java.security.SecureRandom

/**
 * 阶段4 纯 JVM 测试：搜索过滤 / 收藏与最近筛选 / 排序 / 多账号分组 /
 * 标签解析 / 密码生成器与强度 / 品牌匹配 / v3→v4 标签迁移 SQL / 标签名密文。
 */
class Stage4VaultListTest {

    private fun note(
        id: Long,
        title: String,
        account: String = "user$id",
        category: String = "社交",
        favorite: Boolean = false,
        lastUsedAt: Long = 0L,
        createdAt: Long = 0L,
        tags: List<String> = emptyList()
    ) = PassNoteDto(
        id = id,
        title = title,
        category = category,
        account = account,
        password = "secret$id",
        isFavorite = favorite,
        lastUsedAt = lastUsedAt,
        createdAt = createdAt,
        tags = tags
    )

    private val notes = listOf(
        note(1, "微信", account = "wxid_main", favorite = true, lastUsedAt = 100, createdAt = 10, tags = listOf("常用")),
        note(2, "微信", account = "wxid_work", lastUsedAt = 300, createdAt = 30, tags = listOf("工作")),
        note(3, "GitHub", account = "ricardo@example.com", category = "开发", createdAt = 20, tags = listOf("工作", "代码")),
        note(4, "工商银行", account = "6222", category = "银行", favorite = true, lastUsedAt = 200, createdAt = 40)
    )

    @Test
    fun search_matchesTitleAccountCategoryAndTag() {
        assertEquals(listOf(1L, 2L), VaultListLogic.search(notes, "微信").map { it.id })
        assertEquals(listOf(3L), VaultListLogic.search(notes, "RICARDO@").map { it.id })
        assertEquals(listOf(4L), VaultListLogic.search(notes, "银行").map { it.id })
        assertEquals(listOf(2L, 3L), VaultListLogic.search(notes, "工作").map { it.id })
        // 多词跨字段 AND：标题含微信且标签含工作
        assertEquals(listOf(2L), VaultListLogic.search(notes, "微信 工作").map { it.id })
        assertTrue(VaultListLogic.search(notes, "不存在的词").isEmpty())
        assertEquals(notes, VaultListLogic.search(notes, "  "))
    }

    @Test
    fun filter_favoritesRecentCategoryTag() {
        assertEquals(
            listOf(1L, 4L),
            VaultListLogic.applyFilter(notes, VaultFilter.Favorites).map { it.id }
        )
        // 最近使用：仅 lastUsedAt>0，按时间倒序
        assertEquals(
            listOf(2L, 4L, 1L),
            VaultListLogic.applyFilter(notes, VaultFilter.Recent).map { it.id }
        )
        assertEquals(
            listOf(3L),
            VaultListLogic.applyFilter(notes, VaultFilter.Category("开发")).map { it.id }
        )
        assertEquals(
            listOf(2L, 3L),
            VaultListLogic.applyFilter(notes, VaultFilter.Tag("工作")).map { it.id }
        )
    }

    @Test
    fun sort_allModes() {
        assertEquals(
            listOf(3L, 4L, 1L, 2L),
            VaultListLogic.sort(notes, VaultSortMode.NAME).map { it.id }
        )
        assertEquals(
            listOf(2L, 4L, 1L, 3L),
            VaultListLogic.sort(notes, VaultSortMode.RECENT).map { it.id }
        )
        assertEquals(
            listOf(4L, 2L, 3L, 1L),
            VaultListLogic.sort(notes, VaultSortMode.CREATED).map { it.id }
        )
        val favFirst = VaultListLogic.sort(notes, VaultSortMode.FAVORITE_FIRST)
        assertTrue(favFirst.take(2).all { it.isFavorite })
        assertEquals(VaultSortMode.NAME, VaultSortMode.fromName("bogus"))
        assertEquals(VaultSortMode.RECENT, VaultSortMode.fromName("RECENT"))
    }

    @Test
    fun siblings_sameTitleGroupedAsMultiAccount() {
        val siblings = VaultListLogic.siblings(notes, notes[0])
        assertEquals(listOf("wxid_main", "wxid_work"), siblings.map { it.account })
        assertEquals(1, VaultListLogic.siblings(notes, notes[2]).size)
        assertEquals(2, VaultListLogic.groupSizes(notes)[VaultListLogic.groupKey(notes[0])])
    }

    @Test
    fun tags_parseAndNormalize() {
        assertEquals(
            listOf("工作", "常用", "bank"),
            VaultListLogic.parseTagsInput(" 工作，常用;bank、Bank\n#工作 ")
        )
        assertEquals("hello world", VaultListLogic.normalizeTag("  #hello   world "))
        assertTrue(VaultListLogic.parseTagsInput("，；、").isEmpty())
        assertEquals(listOf("代码", "工作", "常用"), VaultListLogic.allTags(notes))
    }

    @Test
    fun generator_respectsOptions() {
        val digitsOnly = PasswordGenerator.generate(
            PasswordGenerator.Options(
                length = 12, upper = false, lower = false,
                digits = true, symbols = false, excludeAmbiguous = true
            )
        )
        assertEquals(12, digitsOnly.length)
        assertTrue(digitsOnly.all { it.isDigit() && it !in "10" })

        val full = PasswordGenerator.generate(
            PasswordGenerator.Options(length = 20)
        )
        assertEquals(20, full.length)
        assertTrue(full.any { it.isUpperCase() })
        assertTrue(full.any { it.isLowerCase() })
        assertTrue(full.any { it.isDigit() })
        assertTrue(full.any { !it.isLetterOrDigit() })
        assertTrue(full.none { it in "iIl1oO0" })

        // 长度钳制与全关回退
        assertEquals(8, PasswordGenerator.generate(
            PasswordGenerator.Options(length = 4)
        ).length)
        val fallback = PasswordGenerator.generate(
            PasswordGenerator.Options(
                length = 10, upper = false, lower = false,
                digits = false, symbols = false
            )
        )
        assertEquals(10, fallback.length)
        assertTrue(fallback.all { it.isLowerCase() || it.isDigit() })
    }

    @Test
    fun generator_strengthEvaluation() {
        assertEquals(
            PasswordGenerator.Strength.WEAK,
            PasswordGenerator.evaluate("123456").strength
        )
        assertEquals(
            PasswordGenerator.Strength.WEAK,
            PasswordGenerator.evaluate("aaaaaaaaaaaa").strength
        )
        val strong = PasswordGenerator.evaluate("Xk9#mQ2\$vL8!pR4&")
        assertTrue(
            strong.strength == PasswordGenerator.Strength.STRONG ||
                strong.strength == PasswordGenerator.Strength.VERY_STRONG
        )
        assertTrue(strong.entropyBits >= 65)
    }

    @Test
    fun brandMatch_longestTermWins() {
        assertEquals("企业微信", BrandIcons.match("企业微信")?.name)
        assertEquals("QQ邮箱", BrandIcons.match("QQ邮箱")?.name)
        assertEquals("微信", BrandIcons.match("我的微信小号")?.name)
        assertEquals("钉钉", BrandIcons.match("dingtalk")?.name)
        assertTrue(BrandIcons.ALL.size >= 85)
    }

    @Test
    fun migration3to4_sqlOnlyAddsTagTables() {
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

        LaClaveDatabase.MIGRATION_3_4.migrate(fakeDb)

        val all = statements.joinToString("\n")
        assertTrue(all.contains("CREATE TABLE IF NOT EXISTS `tags`"))
        assertTrue(all.contains("`nameEnc` TEXT NOT NULL"))
        assertTrue(all.contains("CREATE TABLE IF NOT EXISTS `entry_tags`"))
        assertTrue(all.contains("PRIMARY KEY(`entryId`, `tagId`)"))
        assertTrue(all.contains("index_entry_tags_entryId"))
        assertTrue(all.contains("index_entry_tags_tagId"))
        // 纯加表：不触碰既有表与任何密文列、不删数据
        assertFalse(all.contains("ALTER TABLE"))
        assertFalse(all.contains("DROP"))
        assertFalse(all.contains("vault_entries` ADD"))
        assertFalse(all.contains("titleEnc"))
    }

    @Test
    fun tagName_encryptedRoundTripAndAadBinding() {
        val dek = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val packed = VaultCryptoMapper.encryptTagName(dek, 42L, "工作")
        assertTrue(packed.startsWith("v2:"))
        assertFalse(packed.contains("工作"))
        assertEquals("工作", VaultCryptoMapper.decryptTagName(dek, 42L, packed))
        // AAD 绑标签 id：换 id 解密必须失败（防密文挪用）
        try {
            VaultCryptoMapper.decryptTagName(dek, 43L, packed)
            fail("AAD 不匹配应抛异常")
        } catch (_: Exception) {
            // expected
        }
    }
}
