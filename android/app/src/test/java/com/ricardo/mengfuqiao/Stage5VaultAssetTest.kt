package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.backup.BackupCryptoService
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.vault.ASSET_CATEGORY_NAME
import com.ricardo.mengfuqiao.data.vault.AssetField
import com.ricardo.mengfuqiao.data.vault.AssetItem
import com.ricardo.mengfuqiao.data.vault.AssetLogic
import com.ricardo.mengfuqiao.data.vault.AssetPayload
import com.ricardo.mengfuqiao.data.vault.AssetTemplates
import com.ricardo.mengfuqiao.data.vault.AssetType
import com.ricardo.mengfuqiao.data.vault.ExpiryStatus
import com.ricardo.mengfuqiao.data.vault.VaultRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

/**
 * 阶段5 纯 JVM 测试：资产 payload 序列化/整包加密往返（AAD 绑定）、
 * 脱敏与列表摘要、到期判定、类型模板校验、搜索筛选、备份兼容与导入合并保护。
 */
class Stage5VaultAssetTest {

    private fun dek(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    private fun bankCard(
        id: Long = 1001L,
        expiry: String = "08/28",
        favorite: Boolean = false
    ) = AssetItem(
        id = id,
        type = AssetType.BANK_CARD,
        title = "招商银行储蓄卡",
        payload = AssetPayload(
            listOf(
                AssetField("holder", "持卡人", "依布拉音"),
                AssetField("cardNumber", "卡号", "6222021234567890", sensitive = true),
                AssetField("bank", "发卡银行", "招商银行"),
                AssetField("expiry", "有效期", expiry),
                AssetField("cvv", "CVV", "123", sensitive = true)
            )
        ),
        isFavorite = favorite,
        tags = listOf("常用"),
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_100_000L
    )

    // ---- payload 序列化 ----

    @Test
    fun payloadJsonRoundTripAllTypes() {
        for (type in AssetType.entries) {
            val payload = if (type == AssetType.CUSTOM) {
                AssetPayload(
                    listOf(
                        AssetField("custom_1", "保险单号", "P-12345", sensitive = true),
                        AssetField("custom_2", "公司", "某某保险")
                    )
                )
            } else {
                AssetPayload(
                    AssetTemplates.of(type).map {
                        AssetField(it.key, it.label, "值-${it.key}", it.sensitive)
                    }
                )
            }
            assertEquals(payload, AssetPayload.fromJson(payload.toJson()))
        }
        assertEquals(AssetPayload(), AssetPayload.fromJson(null))
        assertEquals(AssetPayload(), AssetPayload.fromJson("不是JSON"))
    }

    @Test
    fun dtoRoundTripAndSplit() {
        val asset = bankCard()
        val dto = AssetLogic.toDto(asset)
        assertEquals("bank_card", dto.itemType)
        assertEquals(ASSET_CATEGORY_NAME, dto.category)
        assertEquals("", dto.account)
        assertEquals(asset, AssetLogic.fromDto(dto))

        val login = PassNoteDto(id = 1L, title = "微信", category = "社交", account = "a")
        assertNull(AssetLogic.fromDto(login))
        assertEquals(listOf(asset), AssetLogic.assetsOf(listOf(login, dto)))
        assertEquals(listOf(login), AssetLogic.loginNotesOf(listOf(login, dto)))
    }

    // ---- 整包加密往返与 AAD ----

    @Test
    fun payloadEncryptionRoundTripAndNoPlaintextAtRest() {
        val key = dek()
        val dto = AssetLogic.toDto(bankCard())
        val entity = VaultCryptoMapper.toEntity(dto, key)

        assertEquals("bank_card", entity.itemType)
        assertTrue(entity.payloadEnc!!.startsWith("v2:"))
        assertNull(entity.passwordEnc)
        // 落盘列不得出现明文卡号/CVV/标题
        val atRest = listOf(
            entity.titleEnc, entity.accountEnc, entity.payloadEnc.orEmpty()
        ).joinToString()
        assertFalse(atRest.contains("6222021234567890"))
        assertFalse(atRest.contains("招商银行储蓄卡"))

        val restored = VaultCryptoMapper.toDto(entity, key)
        assertEquals(dto.payloadJson, restored.payloadJson)
        assertEquals(dto.title, restored.title)
        // 标签单独存 entry_tags 由仓库回填，实体往返本身不带标签
        assertEquals(bankCard().copy(tags = emptyList()), AssetLogic.fromDto(restored))
    }

    @Test
    fun payloadAadBindsRecordIdTypeAndVersion() {
        val key = dek()
        val entity = VaultCryptoMapper.toEntity(AssetLogic.toDto(bankCard()), key)
        // 篡改类型 / 记录ID / schemaVersion 任一，AAD 认证必须失败
        assertThrows(AEADBadTagException::class.java) {
            VaultCryptoMapper.toDto(entity.copy(itemType = "identity"), key)
        }
        assertThrows(AEADBadTagException::class.java) {
            VaultCryptoMapper.toDto(entity.copy(id = entity.id + 1), key)
        }
        assertThrows(AEADBadTagException::class.java) {
            VaultCryptoMapper.toDto(entity.copy(schemaVersion = 2), key)
        }
        // payload 密文剪切到另一条资产同样失败
        val other = VaultCryptoMapper.toEntity(AssetLogic.toDto(bankCard(id = 2002L)), key)
        assertThrows(AEADBadTagException::class.java) {
            VaultCryptoMapper.toDto(other.copy(payloadEnc = entity.payloadEnc), key)
        }
    }

    @Test
    fun loginEntityUnaffectedByAssetColumns() {
        val key = dek()
        val login = PassNoteDto(
            id = 7L, title = "GitHub", category = "工作",
            account = "user", password = "secret"
        )
        val entity = VaultCryptoMapper.toEntity(login, key)
        assertEquals("login", entity.itemType)
        assertNull(entity.payloadEnc)
        val restored = VaultCryptoMapper.toDto(entity, key)
        assertEquals("user", restored.account)
        assertEquals("secret", restored.password)
        assertNull(restored.payloadJson)
    }

    // ---- 脱敏与摘要 ----

    @Test
    fun maskingKeepsOnlyLastFour() {
        assertEquals("•••• 7890", AssetLogic.maskValue("6222021234567890"))
        assertEquals("••••", AssetLogic.maskValue("1234"))
        assertEquals("••••", AssetLogic.maskValue("12"))
        assertEquals("", AssetLogic.maskValue("  "))
        assertEquals("•••• •••• •••• 7890", AssetLogic.maskCardNumber("6222 0212 3456 7890"))
    }

    @Test
    fun summaryNeverLeaksFullSensitiveValue() {
        val summary = AssetLogic.summary(bankCard())
        assertEquals("招商银行 · 尾号 7890", summary)
        assertFalse(summary.contains("6222021234567890"))

        val identity = AssetItem(
            id = 2L, type = AssetType.IDENTITY, title = "身份证",
            payload = AssetPayload(
                listOf(
                    AssetField("docKind", "证件类型", "身份证"),
                    AssetField("docNumber", "证件号码", "650100200607010011", sensitive = true)
                )
            )
        )
        assertEquals("身份证 · ••••0011", AssetLogic.summary(identity))
        assertFalse(AssetLogic.summary(identity).contains("650100200607010011"))

        val note = AssetItem(
            id = 3L, type = AssetType.SECURE_NOTE, title = "备忘",
            payload = AssetPayload(
                listOf(AssetField("content", "内容", "绝密内容", sensitive = true))
            )
        )
        assertFalse(AssetLogic.summary(note).contains("绝密"))
    }

    // ---- 到期判定 ----

    @Test
    fun epochDayKnownValues() {
        assertEquals(0L, AssetLogic.epochDay(1970, 1, 1))
        assertEquals(10957L, AssetLogic.epochDay(2000, 1, 1))
        assertEquals(
            AssetLogic.epochDay(2024, 2, 29) + 1,
            AssetLogic.epochDay(2024, 3, 1)
        )
        assertEquals(
            AssetLogic.epochDay(2023, 2, 28) + 1,
            AssetLogic.epochDay(2023, 3, 1)
        )
    }

    @Test
    fun cardExpiryIsEndOfMonth() {
        assertEquals(
            AssetLogic.epochDay(2028, 8, 31),
            AssetLogic.parseCardExpiryEpochDay("08/28")
        )
        assertEquals(
            AssetLogic.epochDay(2028, 2, 29),
            AssetLogic.parseCardExpiryEpochDay("02/2028")
        )
        assertNull(AssetLogic.parseCardExpiryEpochDay("13/28"))
        assertNull(AssetLogic.parseCardExpiryEpochDay("2028-08"))
        assertNull(AssetLogic.parseCardExpiryEpochDay(""))
    }

    @Test
    fun dateParsingRejectsInvalidDates() {
        assertEquals(
            AssetLogic.epochDay(2030, 1, 15),
            AssetLogic.parseDateEpochDay("2030-01-15")
        )
        assertEquals(
            AssetLogic.epochDay(2030, 1, 15),
            AssetLogic.parseDateEpochDay("2030/1/15")
        )
        assertNull(AssetLogic.parseDateEpochDay("2030-02-30"))
        assertNull(AssetLogic.parseDateEpochDay("15-01-2030"))
        assertNull(AssetLogic.parseDateEpochDay("长期"))
    }

    @Test
    fun expiryStatusBoundaries() {
        val today = AssetLogic.epochDay(2026, 12, 20)
        fun identityExpiring(date: String) = AssetItem(
            id = 5L, type = AssetType.IDENTITY, title = "护照",
            payload = AssetPayload(
                listOf(AssetField("expiryDate", "有效期至", date))
            )
        )
        // 90 天整：提醒；91 天：不提醒
        val in90 = identityExpiring("2027-03-20")
        assertEquals(90L, AssetLogic.expiryEpochDay(in90)!! - today)
        assertEquals(
            ExpiryStatus.EXPIRING_SOON,
            AssetLogic.expiryInfo(in90, today).status
        )
        assertEquals(
            ExpiryStatus.OK,
            AssetLogic.expiryInfo(identityExpiring("2027-03-21"), today).status
        )
        assertEquals(
            ExpiryStatus.EXPIRED,
            AssetLogic.expiryInfo(identityExpiring("2026-12-20"), today).status
        )
        assertEquals(
            "已过期 1 天",
            AssetLogic.expiryInfo(identityExpiring("2026-12-19"), today).badgeText
        )
        // 无到期字段的类型不提醒
        val wifi = AssetItem(
            id = 6L, type = AssetType.WIFI, title = "家",
            payload = AssetPayload(listOf(AssetField("ssid", "网络名称", "Home")))
        )
        assertEquals(ExpiryStatus.NONE, AssetLogic.expiryInfo(wifi, today).status)
        assertNull(AssetLogic.expiryInfo(wifi, today).badgeText)
    }

    // ---- 模板校验 ----

    @Test
    fun validationPerType() {
        // 银行卡：缺卡号 / 卡号位数 / CVV / 有效期格式
        assertTrue(
            AssetLogic.validate(
                AssetType.BANK_CARD, "卡",
                AssetPayload(listOf(AssetField("cardNumber", "卡号", "")))
            ).any { it.contains("卡号") }
        )
        assertTrue(
            AssetLogic.validate(
                AssetType.BANK_CARD, "卡",
                AssetPayload(listOf(AssetField("cardNumber", "卡号", "12345")))
            ).any { it.contains("12–19") }
        )
        assertTrue(
            AssetLogic.validate(
                AssetType.BANK_CARD, "卡",
                AssetPayload(
                    listOf(
                        AssetField("cardNumber", "卡号", "6222 0212 3456 7890"),
                        AssetField("cvv", "CVV", "12"),
                        AssetField("expiry", "有效期", "2028-08")
                    )
                )
            ).size == 2
        )
        assertTrue(
            AssetLogic.validate(AssetType.BANK_CARD, "卡", bankCard().payload).isEmpty()
        )
        // 证件 / 笔记 / Wi-Fi / 许可证必填
        assertTrue(
            AssetLogic.validate(AssetType.IDENTITY, "证件", AssetPayload()).isNotEmpty()
        )
        assertTrue(
            AssetLogic.validate(AssetType.SECURE_NOTE, "笔记", AssetPayload()).isNotEmpty()
        )
        assertTrue(
            AssetLogic.validate(
                AssetType.WIFI, "Wi-Fi",
                AssetPayload(listOf(AssetField("ssid", "网络名称", "Home")))
            ).isEmpty()
        )
        assertTrue(
            AssetLogic.validate(
                AssetType.LICENSE, "许可证",
                AssetPayload(listOf(AssetField("product", "软件", "Office")))
            ).any { it.contains("许可证密钥") }
        )
        // 标题必填
        assertTrue(
            AssetLogic.validate(AssetType.WIFI, " ", bankCard().payload)
                .any { it.contains("标题") }
        )
        // 自定义：至少一个完整字段
        assertTrue(
            AssetLogic.validate(AssetType.CUSTOM, "自定义", AssetPayload()).isNotEmpty()
        )
        assertTrue(
            AssetLogic.validate(
                AssetType.CUSTOM, "自定义",
                AssetPayload(listOf(AssetField("c1", "单号", "X-1")))
            ).isEmpty()
        )
    }

    @Test
    fun templateMergeAndClean() {
        val partial = AssetPayload(
            listOf(AssetField("cardNumber", "旧标签", "6222021234567890"))
        )
        val merged = AssetTemplates.mergeWithTemplate(AssetType.BANK_CARD, partial)
        assertEquals(
            AssetTemplates.of(AssetType.BANK_CARD).map { it.key },
            merged.fields.map { it.key }
        )
        assertEquals("卡号", merged.fields.first { it.key == "cardNumber" }.label)
        assertEquals("6222021234567890", merged.valueOf("cardNumber"))

        val cleaned = AssetLogic.cleanedPayload(
            AssetType.BANK_CARD,
            AssetPayload(
                listOf(
                    AssetField("holder", "持卡人", "  张三 "),
                    AssetField("note", "备注", "   ")
                )
            )
        )
        assertEquals(1, cleaned.fields.size)
        assertEquals("张三", cleaned.valueOf("holder"))
    }

    // ---- 搜索 / 筛选 ----

    @Test
    fun searchFilterAndFavoriteSort() {
        val card = bankCard(id = 1L)
        val wifi = AssetItem(
            id = 2L, type = AssetType.WIFI, title = "家里 Wi-Fi",
            payload = AssetPayload(
                listOf(
                    AssetField("ssid", "网络名称", "HomeNet"),
                    AssetField("password", "Wi-Fi 密码", "pw123456", sensitive = true)
                )
            ),
            isFavorite = true,
            updatedAt = 1L
        )
        val assets = listOf(card, wifi)
        assertEquals(listOf(wifi), AssetLogic.search(assets, "homenet"))
        assertEquals(listOf(card), AssetLogic.search(assets, "7890"))
        assertEquals(listOf(card), AssetLogic.search(assets, "银行卡 招商"))
        assertEquals(2, AssetLogic.search(assets, "").size)
        // 收藏优先
        assertEquals(
            listOf(wifi, card),
            AssetLogic.visibleAssets(assets, "", null, favoritesOnly = false)
        )
        assertEquals(
            listOf(wifi),
            AssetLogic.visibleAssets(assets, "", null, favoritesOnly = true)
        )
        assertEquals(
            listOf(card),
            AssetLogic.visibleAssets(assets, "", AssetType.BANK_CARD, favoritesOnly = false)
        )
    }

    // ---- 备份兼容 ----

    @Test
    fun oldBackupJsonWithoutAssetFieldsStillDecodes() {
        val oldJson = """
            [{"id":1,"title":"微信","category":"社交","color":"#07C160",
              "account":"user","password":"secret","extra":null,
              "iconBase64":null,"updatedAt":123}]
        """.trimIndent()
        val notes = CryptoJson.compact.decodeFromString<List<PassNoteDto>>(oldJson)
        assertEquals(1, notes.size)
        assertEquals("login", notes[0].itemType)
        assertNull(notes[0].payloadJson)
        assertEquals(1, notes[0].schemaVersion)
    }

    @Test
    fun encryptedBackupRoundTripIncludesAssets() {
        val login = PassNoteDto(
            id = 1L, title = "微信", category = "社交", account = "user"
        )
        val assetDto = AssetLogic.toDto(bankCard())
        val password = "backup-pass-123".toCharArray()
        val exported = BackupCryptoService.exportModernBackup(
            listOf(login, assetDto), password.copyOf()
        )
        // 备份文件本身不得出现明文卡号
        assertFalse(exported.contains("6222021234567890"))
        val imported = BackupCryptoService.importBackupSmart(exported, password.copyOf())
        assertEquals(2, imported.notes.size)
        val restoredAsset = imported.notes.first { it.itemType == "bank_card" }
        assertEquals(assetDto.payloadJson, restoredAsset.payloadJson)
        assertEquals(bankCard(), AssetLogic.fromDto(restoredAsset))
    }

    @Test
    fun importMergeProtectsAssetsFromOldBackupCollision() {
        val localAsset = AssetLogic.toDto(bankCard(id = 42L, favorite = true))
        // 旧备份同 id 的 login 条目不得覆盖本地资产
        val oldLogin = PassNoteDto(
            id = 42L, title = "旧账号", category = "社交", account = "user"
        )
        val merged = VaultRepository.mergeNotesPreservingUris(
            listOf(localAsset), listOf(oldLogin)
        )
        assertEquals(1, merged.size)
        assertEquals("bank_card", merged[0].itemType)
        assertEquals(localAsset.payloadJson, merged[0].payloadJson)

        // 新导入资产归入系统分类且不带 URI；同类型覆盖保留收藏与标签并集
        val importedAsset = AssetLogic.toDto(bankCard(id = 43L))
            .copy(category = "随便什么分类", uris = listOf("https://example.com"))
        val merged2 = VaultRepository.mergeNotesPreservingUris(
            emptyList(), listOf(importedAsset)
        )
        assertEquals(ASSET_CATEGORY_NAME, merged2[0].category)
        assertTrue(merged2[0].uris.isEmpty())

        val updatedAsset = AssetLogic.toDto(
            bankCard(id = 42L).copy(tags = listOf("新标签"))
        )
        val merged3 = VaultRepository.mergeNotesPreservingUris(
            listOf(localAsset), listOf(updatedAsset)
        )
        assertTrue(merged3[0].isFavorite)
        assertEquals(setOf("常用", "新标签"), merged3[0].tags.toSet())
    }
}
