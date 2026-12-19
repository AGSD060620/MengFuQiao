package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.autofill.AutofillResolutionMode
import com.ricardo.mengfuqiao.autofill.AutofillResolutionPolicy
import com.ricardo.mengfuqiao.core.autofill.AssociationFilter
import com.ricardo.mengfuqiao.core.autofill.AssociationLogic
import com.ricardo.mengfuqiao.core.autofill.AssociationRecord
import com.ricardo.mengfuqiao.core.autofill.ParsedAutofillTarget
import com.ricardo.mengfuqiao.core.autofill.UriNormalizer
import com.ricardo.mengfuqiao.core.autofill.VaultMatcher
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段7 单测：关联分组/多账号/搜索筛选、新增编辑校验（查重与多账号放行）、
 * 自动记忆筛选、多账号匹配排序与填充裁决（单账号直推、多账号选择）。
 */
class Stage7AssociationTest {

    private fun record(
        uriId: Long,
        entryId: Long,
        uri: String,
        auto: Boolean = false,
        lastMatched: Long = 0L
    ) = AssociationRecord(
        uriId = uriId,
        entryId = entryId,
        uri = uri,
        uriType = if (uri.startsWith("androidapp://")) {
            UriNormalizer.URI_TYPE_APP
        } else {
            UriNormalizer.URI_TYPE_WEB
        },
        isAutoLearned = auto,
        lastMatchedAt = lastMatched
    )

    private fun note(
        id: Long,
        title: String,
        account: String,
        uris: List<String> = emptyList(),
        favorite: Boolean = false,
        lastUsedAt: Long = 0L
    ) = PassNoteDto(
        id = id, title = title, category = "社交", account = account,
        password = "p$id", uris = uris,
        isFavorite = favorite, lastUsedAt = lastUsedAt
    )

    private val records = listOf(
        record(1, 1, "androidapp://com.tencent.mm", lastMatched = 100),
        record(2, 2, "androidapp://com.tencent.mm", auto = true, lastMatched = 200),
        record(3, 1, "https://github.com"),
        record(4, 3, "http://example.com", auto = true)
    )
    private val notes = listOf(
        note(1, "微信", "wx-main"),
        note(2, "微信小号", "wx-alt"),
        note(3, "示例站", "demo")
    )

    @Test
    fun groupByTarget_multiAccountFirst() {
        val groups = AssociationLogic.groupByTarget(records)
        assertEquals(3, groups.size)
        val wechat = groups.first()
        assertEquals("androidapp://com.tencent.mm", wechat.uri)
        assertTrue(wechat.isApp)
        assertTrue(wechat.isMultiAccount)
        assertTrue(wechat.hasAutoLearned)
        assertEquals(200L, wechat.lastMatchedAt)
        // 组内最近匹配优先
        assertEquals(listOf(2L, 1L), wechat.records.map { it.entryId })
    }

    @Test
    fun summary_counts() {
        val summary = AssociationLogic.summary(records)
        assertEquals(4, summary.totalRecords)
        assertEquals(3, summary.totalTargets)
        assertEquals(1, summary.multiAccountTargets)
        assertEquals(2, summary.autoLearnedRecords)
    }

    @Test
    fun filterAndSearch() {
        val groups = AssociationLogic.groupByTarget(records)
        val byId = notes.associateBy { it.id }
        fun uris(filter: AssociationFilter, q: String = "") =
            AssociationLogic.filterGroups(groups, filter, q, byId).map { it.uri }

        assertEquals(3, uris(AssociationFilter.ALL).size)
        assertEquals(
            listOf("androidapp://com.tencent.mm"),
            uris(AssociationFilter.APP)
        )
        assertEquals(2, uris(AssociationFilter.WEB).size)
        assertEquals(2, uris(AssociationFilter.AUTO_LEARNED).size)
        assertEquals(
            listOf("androidapp://com.tencent.mm"),
            uris(AssociationFilter.MULTI_ACCOUNT)
        )
        assertEquals(
            listOf("androidapp://com.tencent.mm"),
            uris(AssociationFilter.ALL, "wx-alt")
        )
        assertEquals(
            listOf("https://github.com"),
            uris(AssociationFilter.ALL, "github 微信")
        )
        assertTrue(uris(AssociationFilter.ALL, "不存在").isEmpty())
    }

    @Test
    fun displayLabel_andInsecureHttpFlag() {
        assertEquals(
            "com.tencent.mm",
            AssociationLogic.displayLabel("androidapp://com.tencent.mm")
        )
        assertEquals(
            "github.com",
            AssociationLogic.displayLabel("https://github.com")
        )
        assertTrue(records[3].isInsecureHttp)
        assertFalse(records[2].isInsecureHttp)
        assertFalse(records[0].isInsecureHttp)
    }

    @Test
    fun validate_addAppAndWeb() {
        val app = AssociationLogic.validate(
            "com.tencent.mm", entryId = 9, existing = records,
            forceType = UriNormalizer.URI_TYPE_APP
        ) as AssociationLogic.ValidationResult.Valid
        assertEquals("androidapp://com.tencent.mm", app.normalizedUri)
        assertEquals(UriNormalizer.URI_TYPE_APP, app.uriType)

        val web = AssociationLogic.validate(
            "www.GitHub.com/login", entryId = 9, existing = records,
            forceType = UriNormalizer.URI_TYPE_WEB
        ) as AssociationLogic.ValidationResult.Valid
        assertEquals("https://github.com", web.normalizedUri)

        // 裸包名自动识别（末段非顶级域）
        val auto = AssociationLogic.validate(
            "com.tencent.mm", entryId = 9, existing = emptyList()
        ) as AssociationLogic.ValidationResult.Valid
        assertEquals(UriNormalizer.URI_TYPE_APP, auto.uriType)
    }

    @Test
    fun validate_duplicateSameEntryRejected_multiAccountAllowed() {
        // 同账号重复关联同一目标拒绝
        val dup = AssociationLogic.validate(
            "com.tencent.mm", entryId = 1, existing = records,
            forceType = UriNormalizer.URI_TYPE_APP
        )
        assertTrue(dup is AssociationLogic.ValidationResult.Invalid)

        // 同一目标关联到另一账号（多账号）放行
        val multi = AssociationLogic.validate(
            "com.tencent.mm", entryId = 3, existing = records,
            forceType = UriNormalizer.URI_TYPE_APP
        )
        assertTrue(multi is AssociationLogic.ValidationResult.Valid)

        // 编辑自身不算重复
        val editSelf = AssociationLogic.validate(
            "com.tencent.mm", entryId = 1, existing = records,
            excludeUriId = 1, forceType = UriNormalizer.URI_TYPE_APP
        )
        assertTrue(editSelf is AssociationLogic.ValidationResult.Valid)

        // 编辑改到同账号已有目标拒绝
        val editDup = AssociationLogic.validate(
            "github.com", entryId = 1, existing = records,
            excludeUriId = 1, forceType = UriNormalizer.URI_TYPE_WEB
        )
        assertTrue(editDup is AssociationLogic.ValidationResult.Invalid)
    }

    @Test
    fun validate_rejectsGarbage() {
        for (bad in listOf("", "  ", "not a uri!!", "javascript:alert(1)")) {
            val result = AssociationLogic.validate(
                bad, entryId = 1, existing = emptyList(),
                forceType = UriNormalizer.URI_TYPE_WEB
            )
            assertTrue(
                "input=$bad",
                result is AssociationLogic.ValidationResult.Invalid
            )
        }
        val badPackage = AssociationLogic.validate(
            "微信", entryId = 1, existing = emptyList(),
            forceType = UriNormalizer.URI_TYPE_APP
        )
        assertTrue(badPackage is AssociationLogic.ValidationResult.Invalid)
    }

    @Test
    fun autoLearned_selectionForBulkClear() {
        assertEquals(
            listOf(2L, 4L),
            AssociationLogic.autoLearned(records).map { it.uriId }
        )
    }

    // ---- 多账号匹配排序与填充裁决 ----

    @Test
    fun matcher_multiAccount_recentAndFavoriteFirst() {
        val target = ParsedAutofillTarget.App(
            packageName = "com.tencent.mm",
            canonicalUri = "androidapp://com.tencent.mm"
        )
        val candidates = listOf(
            note(1, "微信", "old", uris = listOf("androidapp://com.tencent.mm"),
                lastUsedAt = 100),
            note(2, "微信", "recent", uris = listOf("androidapp://com.tencent.mm"),
                lastUsedAt = 900),
            note(3, "微信", "fav", uris = listOf("androidapp://com.tencent.mm"),
                favorite = true, lastUsedAt = 50),
            note(4, "其他", "none", uris = listOf("androidapp://com.other.app"))
        )
        val matches = VaultMatcher.matchForAutofill(candidates, target)
        assertEquals(listOf(3L, 2L, 1L), matches.map { it.note.id })

        // 多账号必须弹选择器，不直推
        val decision = AutofillResolutionPolicy.decide(matches, emptyList(), false)
        assertTrue(decision is AutofillResolutionMode.ShowPicker)
        assertEquals(
            3,
            (decision as AutofillResolutionMode.ShowPicker).trustedMatches.size
        )
    }

    @Test
    fun matcher_singleAccount_directFill() {
        val target = ParsedAutofillTarget.App(
            packageName = "com.tencent.mm",
            canonicalUri = "androidapp://com.tencent.mm"
        )
        val candidates = listOf(
            note(1, "微信", "only", uris = listOf("androidapp://com.tencent.mm"))
        )
        val matches = VaultMatcher.matchForAutofill(candidates, target)
        val decision = AutofillResolutionPolicy.decide(matches, emptyList(), false)
        assertTrue(decision is AutofillResolutionMode.DirectFill)
    }

    @Test
    fun matcher_webExactBeforeBaseDomain() {
        val web = UriNormalizer.normalizeWebUri("https://login.github.com")!!
        val target = ParsedAutofillTarget.Web(web)
        val candidates = listOf(
            note(1, "GitHub主域", "a", uris = listOf("https://github.com"),
                favorite = true, lastUsedAt = 999),
            note(2, "GitHub登录", "b", uris = listOf("https://login.github.com"))
        )
        val matches = VaultMatcher.matchForAutofill(candidates, target)
        // 精确主机层级优先于主域层级（收藏/最近使用只在同层内排序）
        assertEquals(listOf(2L, 1L), matches.map { it.note.id })
    }
}
