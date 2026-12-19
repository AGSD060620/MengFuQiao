package com.ricardo.mengfuqiao

import com.ricardo.mengfuqiao.core.crypto.CryptoJson
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.crypto.PasswordHistoryDto
import com.ricardo.mengfuqiao.data.backup.BackupCryptoService
import com.ricardo.mengfuqiao.data.db.LaClaveDatabase
import com.ricardo.mengfuqiao.data.db.VaultCryptoMapper
import com.ricardo.mengfuqiao.data.vault.AssetLogic
import com.ricardo.mengfuqiao.data.vault.PasswordHistoryLogic
import com.ricardo.mengfuqiao.data.vault.TotpAlgorithm
import com.ricardo.mengfuqiao.data.vault.TotpItem
import com.ricardo.mengfuqiao.data.vault.TotpLogic
import com.ricardo.mengfuqiao.data.vault.TotpPayload
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 阶段6 单测：TOTP RFC 6238 标准向量、Base32、otpauth 解析、校验/查重/
 * 搜索排序、密钥加密落盘、密码历史留存判定/合并/加密、迁移与备份兼容。
 */
class Stage6TotpHistoryTest {

    private val dek = ByteArray(32) { (it * 7 + 3).toByte() }

    // ---- RFC 6238 Appendix B 标准测试向量（8 位，周期 30） ----

    @Test
    fun rfc6238Vectors_sha1Sha256Sha512() {
        val secrets = listOf(
            TotpAlgorithm.SHA1 to "12345678901234567890",
            TotpAlgorithm.SHA256 to "12345678901234567890123456789012",
            TotpAlgorithm.SHA512 to
                "1234567890123456789012345678901234567890123456789012345678901234"
        )
        val vectors = listOf(
            59L to listOf("94287082", "46119246", "90693936"),
            1111111109L to listOf("07081804", "68084774", "25091201"),
            1111111111L to listOf("14050471", "67062674", "99943326"),
            1234567890L to listOf("89005924", "91819424", "93441116"),
            2000000000L to listOf("69279037", "90698825", "38618901"),
            20000000000L to listOf("65353130", "77737706", "47863826")
        )
        for ((time, expected) in vectors) {
            secrets.forEachIndexed { idx, (algo, asciiSecret) ->
                val base32 = TotpLogic.base32Encode(
                    asciiSecret.toByteArray(Charsets.US_ASCII)
                )
                assertEquals(
                    "algo=$algo time=$time",
                    expected[idx],
                    TotpLogic.codeAt(base32, time, 30, 8, algo)
                )
            }
        }
    }

    @Test
    fun sixDigits_isEightDigitCodeModulo() {
        val secret = TotpLogic.base32Encode(
            "12345678901234567890".toByteArray(Charsets.US_ASCII)
        )
        assertEquals(
            "287082",
            TotpLogic.codeAt(secret, 59L, 30, 6, TotpAlgorithm.SHA1)
        )
        assertEquals("287 082", TotpLogic.formatCode("287082"))
        assertEquals("9428 7082", TotpLogic.formatCode("94287082"))
    }

    @Test
    fun remainingSecondsAndFraction_boundaries() {
        assertEquals(30, TotpLogic.remainingSeconds(30, 0L))
        assertEquals(30, TotpLogic.remainingSeconds(30, 30_000L))
        assertEquals(1, TotpLogic.remainingSeconds(30, 29_500L))
        assertEquals(15, TotpLogic.remainingSeconds(30, 15_000L))
        assertEquals(60, TotpLogic.remainingSeconds(60, 0L))
        assertTrue(TotpLogic.remainingFraction(30, 0L) > 0.99f)
        assertTrue(TotpLogic.remainingFraction(30, 29_900L) < 0.01f)
    }

    // ---- Base32 ----

    @Test
    fun base32_roundTripAndTolerance() {
        val raw = "Hello!\u00DE\u00AD\u00BE\u00EF".toByteArray(Charsets.ISO_8859_1)
        val encoded = TotpLogic.base32Encode(raw)
        assertTrue(raw.contentEquals(TotpLogic.base32Decode(encoded)!!))
        // 小写/空格/连字符/填充符容忍
        val messy = encoded.lowercase().chunked(4).joinToString(" - ") + "===="
        assertTrue(raw.contentEquals(TotpLogic.base32Decode(messy)!!))
        assertEquals(
            "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
            TotpLogic.base32Encode(
                "12345678901234567890".toByteArray(Charsets.US_ASCII)
            )
        )
    }

    @Test
    fun base32_rejectsInvalid() {
        assertNull(TotpLogic.base32Decode(""))
        assertNull(TotpLogic.base32Decode("ABC!DEFG"))
        assertNull(TotpLogic.base32Decode("A")) // 非法长度余数 1
        assertNull(TotpLogic.base32Decode("ABC")) // 余数 3
        assertFalse(TotpLogic.isValidSecret("JBSWY3DP")) // 5 字节太短
        assertTrue(TotpLogic.isValidSecret("JBSWY3DPEHPK3PXP"))
    }

    // ---- otpauth 解析 ----

    @Test
    fun otpAuth_parseFull() {
        val result = TotpLogic.parseOtpAuthUri(
            "otpauth://totp/GitHub:ricardo%40example.com" +
                "?secret=jbswy3dpehpk3pxp&issuer=GitHub" +
                "&algorithm=SHA256&digits=8&period=60"
        )
        val success = result as TotpLogic.OtpAuthParseResult.Success
        assertEquals("GitHub", success.suggestedTitle)
        assertEquals("GitHub", success.payload.issuer)
        assertEquals("ricardo@example.com", success.payload.account)
        assertEquals("JBSWY3DPEHPK3PXP", success.payload.secret)
        assertEquals("SHA256", success.payload.algorithm)
        assertEquals(8, success.payload.digits)
        assertEquals(60, success.payload.periodSeconds)
    }

    @Test
    fun otpAuth_parseDefaultsAndLabelOnly() {
        val result = TotpLogic.parseOtpAuthUri(
            "otpauth://totp/Example%20Co:user%40x.com?secret=JBSWY3DPEHPK3PXP"
        ) as TotpLogic.OtpAuthParseResult.Success
        assertEquals("Example Co", result.payload.issuer)
        assertEquals("user@x.com", result.payload.account)
        assertEquals("SHA1", result.payload.algorithm)
        assertEquals(6, result.payload.digits)
        assertEquals(30, result.payload.periodSeconds)

        val noLabel = TotpLogic.parseOtpAuthUri(
            "otpauth://totp/?secret=JBSWY3DPEHPK3PXP&issuer=OnlyIssuer"
        ) as TotpLogic.OtpAuthParseResult.Success
        assertEquals("OnlyIssuer", noLabel.suggestedTitle)
        assertEquals("", noLabel.payload.account)
    }

    @Test
    fun otpAuth_rejectsHotpMissingSecretBadParams() {
        fun failure(uri: String): String =
            (TotpLogic.parseOtpAuthUri(uri) as TotpLogic.OtpAuthParseResult.Failure)
                .message
        assertTrue(failure("otpauth://hotp/X?secret=JBSWY3DPEHPK3PXP&counter=1")
            .contains("HOTP"))
        assertTrue(failure("otpauth://totp/X?issuer=Y").contains("secret"))
        assertTrue(failure("https://example.com").contains("otpauth"))
        assertTrue(
            failure("otpauth://totp/X?secret=JBSWY3DPEHPK3PXP&digits=7")
                .contains("位数")
        )
        assertTrue(
            failure("otpauth://totp/X?secret=JBSWY3DPEHPK3PXP&algorithm=MD5")
                .contains("算法")
        )
        assertTrue(
            failure("otpauth://totp/X?secret=JBSWY3DPEHPK3PXP&period=1")
                .contains("周期")
        )
        assertTrue(failure("otpauth://totp/X?secret=!!!").contains("Base32"))
    }

    // ---- 校验 / 查重 / 搜索排序 / DTO ----

    private fun item(
        id: Long,
        issuer: String,
        account: String = "",
        secret: String = "JBSWY3DPEHPK3PXP",
        favorite: Boolean = false,
        tags: List<String> = emptyList()
    ) = TotpItem(
        id = id,
        title = issuer,
        payload = TotpPayload(issuer = issuer, account = account, secret = secret),
        isFavorite = favorite,
        tags = tags
    )

    @Test
    fun validate_catchesBadFields() {
        assertTrue(
            TotpLogic.validate(
                "GitHub", TotpPayload(issuer = "GitHub", secret = "JBSWY3DPEHPK3PXP")
            ).isEmpty()
        )
        assertTrue(TotpLogic.validate("", TotpPayload()).isNotEmpty())
        assertTrue(
            TotpLogic.validate(
                "X", TotpPayload(secret = "JBSWY3DPEHPK3PXP", digits = 7)
            ).any { it.contains("位数") }
        )
        assertTrue(
            TotpLogic.validate(
                "X", TotpPayload(secret = "JBSWY3DPEHPK3PXP", periodSeconds = 0)
            ).any { it.contains("周期") }
        )
    }

    @Test
    fun duplicate_sameIssuerAccountSecret() {
        val existing = listOf(item(1, "GitHub", "a@x.com"))
        assertNotNull(
            TotpLogic.findDuplicate(
                existing,
                TotpPayload(
                    issuer = "github", account = "A@x.com",
                    secret = "jbsw y3dp-ehpk 3pxp"
                )
            )
        )
        assertNull(
            TotpLogic.findDuplicate(
                existing,
                TotpPayload(
                    issuer = "GitHub", account = "b@x.com",
                    secret = "JBSWY3DPEHPK3PXP"
                )
            )
        )
        assertNull(
            TotpLogic.findDuplicate(
                existing, existing[0].payload, excludeId = 1L
            )
        )
    }

    @Test
    fun searchSortFavorites() {
        val items = listOf(
            item(1, "GitHub", "ricardo@x.com"),
            item(2, "Google", "ricardo@gmail.com", favorite = true),
            item(3, "GitLab", "work", tags = listOf("工作"))
        )
        assertEquals(
            listOf(2L, 1L, 3L),
            TotpLogic.visibleItems(items, "", false).map { it.id }
        )
        assertEquals(
            listOf(2L),
            TotpLogic.visibleItems(items, "", true).map { it.id }
        )
        assertEquals(
            listOf(1L),
            TotpLogic.visibleItems(items, "github ricardo", false).map { it.id }
        )
        assertEquals(
            listOf(3L),
            TotpLogic.visibleItems(items, "工作", false).map { it.id }
        )
        // 摘要绝不含密钥
        assertFalse(TotpLogic.summary(items[0]).contains("JBSW"))
    }

    @Test
    fun dtoRoundTrip_andListSeparation() {
        val dto = TotpLogic.toDto(item(9, "GitHub", "a@x.com", favorite = true))
        assertEquals("totp", dto.itemType)
        val back = TotpLogic.fromDto(dto)
        assertEquals("GitHub", back!!.payload.issuer)
        assertEquals("JBSWY3DPEHPK3PXP", back.payload.secret)
        assertTrue(back.isFavorite)

        val login = PassNoteDto(
            id = 1, title = "微信", category = "社交", account = "wx",
            password = "p"
        )
        val notes = listOf(login, dto)
        // 动态密钥不进密码页、不进资产列表；login 不进动态密钥列表
        assertEquals(listOf(1L), AssetLogic.loginNotesOf(notes).map { it.id })
        assertTrue(AssetLogic.assetsOf(notes).isEmpty())
        assertEquals(listOf(9L), TotpLogic.totpsOf(notes).map { it.id })
    }

    @Test
    fun totpSecret_encryptedAtRest() {
        val dto = TotpLogic.toDto(item(9, "GitHub", "a@x.com"))
        val entity = VaultCryptoMapper.toEntity(dto, dek)
        assertEquals("totp", entity.itemType)
        assertNotNull(entity.payloadEnc)
        assertFalse(entity.payloadEnc!!.contains("JBSWY3DPEHPK3PXP"))
        assertFalse(entity.titleEnc.contains("GitHub"))
        assertNull(entity.passwordEnc)
        val back = VaultCryptoMapper.toDto(entity, dek)
        assertEquals(dto.payloadJson, back.payloadJson)
        // AAD 绑定：把 payload 挪到另一条目解密必须失败
        val other = entity.copy(id = 10)
        try {
            VaultCryptoMapper.toDto(other, dek)
            fail("AAD 互换应被检出")
        } catch (expected: Exception) {
            // expected
        }
    }

    // ---- 密码历史逻辑 ----

    @Test
    fun history_shouldArchiveOnlyOnRealChange() {
        assertTrue(PasswordHistoryLogic.shouldArchive("old", "new"))
        assertTrue(PasswordHistoryLogic.shouldArchive("old", ""))
        assertTrue(PasswordHistoryLogic.shouldArchive("old", null))
        assertFalse(PasswordHistoryLogic.shouldArchive("same", "same"))
        assertFalse(PasswordHistoryLogic.shouldArchive("", "new"))
        assertFalse(PasswordHistoryLogic.shouldArchive(null, "new"))
    }

    @Test
    fun history_capKeepsLatest20() {
        val entries = (1..25).map {
            PasswordHistoryDto(id = it.toLong(), password = "p$it", changedAt = it * 1000L)
        }
        val capped = PasswordHistoryLogic.capped(entries)
        assertEquals(20, capped.size)
        assertEquals(25L, capped.first().id)
        assertEquals(6L, capped.last().id)
        assertEquals(5, PasswordHistoryLogic.overflow(entries).size)
    }

    @Test
    fun history_mergeUnionDedupeAndOverwriteArchive() {
        val local = listOf(
            PasswordHistoryDto(1, "a", 100),
            PasswordHistoryDto(2, "b", 200)
        )
        val imported = listOf(
            PasswordHistoryDto(99, "b", 200),
            PasswordHistoryDto(98, "c", 300)
        )
        val merged = PasswordHistoryLogic.merge(local, imported)
        assertEquals(listOf("c", "b", "a"), merged.map { it.password })
        // 本地 id 优先保留
        assertEquals(2L, merged.first { it.password == "b" }.id)

        val archive = PasswordHistoryLogic.archiveOnImportOverwrite(
            localPassword = "local-old",
            importedPassword = "imported-new",
            localUpdatedAt = 1234L,
            nowMs = 9999L
        )
        assertEquals("local-old", archive!!.password)
        assertEquals(1234L, archive.changedAt)
        assertNull(
            PasswordHistoryLogic.archiveOnImportOverwrite(
                "same", "same", 1L, 2L
            )
        )
    }

    @Test
    fun history_encryptedWithAadBinding() {
        val enc = VaultCryptoMapper.encryptPasswordHistory(dek, 42L, 7L, "old-pass")
        assertFalse(enc.contains("old-pass"))
        assertEquals(
            "old-pass",
            VaultCryptoMapper.decryptPasswordHistory(dek, 42L, 7L, enc)
        )
        // 挪到其他条目 / 其他历史行必须认证失败
        for ((hid, itemId) in listOf(42L to 8L, 43L to 7L)) {
            try {
                VaultCryptoMapper.decryptPasswordHistory(dek, hid, itemId, enc)
                fail("AAD 不匹配应被检出 hid=$hid item=$itemId")
            } catch (expected: Exception) {
                // expected
            }
        }
    }

    // ---- 迁移 / 备份兼容 ----

    @Test
    fun migration4to5_createsPasswordHistoryOnly() {
        // 以 SQL 语义验证：迁移对象存在且版本链包含 4->5（真机用例见 androidTest）
        assertEquals(4, LaClaveDatabase.MIGRATION_4_5.startVersion)
        assertEquals(5, LaClaveDatabase.MIGRATION_4_5.endVersion)
    }

    @Test
    fun oldBackupJson_withoutHistoryOrTotp_decodes() {
        val oldJson = """
            {"id":1,"title":"微信","category":"社交","account":"wx","password":"p"}
        """.trimIndent()
        val note = CryptoJson.compact.decodeFromString<PassNoteDto>(oldJson)
        assertEquals("login", note.itemType)
        assertTrue(note.passwordHistory.isEmpty())
        assertNull(note.payloadJson)
    }

    @Test
    fun encryptedBackup_roundTripIncludesTotpAndHistory() {
        val login = PassNoteDto(
            id = 1, title = "微信", category = "社交", account = "wx",
            password = "new-pass",
            passwordHistory = listOf(
                PasswordHistoryDto(id = 5, password = "old-pass", changedAt = 1000)
            )
        )
        val totp = TotpLogic.toDto(item(2, "GitHub", "a@x.com"))
        val payload = BackupCryptoService.exportModernBackup(
            listOf(login, totp), "backup-pass".toCharArray()
        )
        assertFalse(payload.contains("old-pass"))
        assertFalse(payload.contains("JBSWY3DPEHPK3PXP"))
        val restored = BackupCryptoService.importBackupSmart(
            payload, "backup-pass".toCharArray()
        ).notes
        assertEquals(2, restored.size)
        val restoredLogin = restored.first { it.id == 1L }
        assertEquals("old-pass", restoredLogin.passwordHistory.single().password)
        val restoredTotp = TotpLogic.totpsOf(restored).single()
        assertEquals("JBSWY3DPEHPK3PXP", restoredTotp.payload.secret)
    }

    @Test
    fun dtoJson_historyOmittedWhenEmpty() {
        val login = PassNoteDto(
            id = 1, title = "微信", category = "社交", account = "wx"
        )
        val json = CryptoJson.compact.encodeToString(login)
        assertFalse(json.contains("passwordHistory"))
    }
}
