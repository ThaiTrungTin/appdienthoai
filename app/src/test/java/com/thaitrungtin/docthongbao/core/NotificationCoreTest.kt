package com.thaitrungtin.docthongbao.core

import com.thaitrungtin.docthongbao.data.AppConditionOverrides
import com.thaitrungtin.docthongbao.data.AppPriority
import com.thaitrungtin.docthongbao.data.BankReadStyle
import com.thaitrungtin.docthongbao.data.ImportantReadMode
import com.thaitrungtin.docthongbao.data.ScreenCondition
import com.thaitrungtin.docthongbao.data.TriStateOverride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCoreTest {

    @Test
    fun zaloImportantSenderFormatsExactlyAsRequested() {
        val payload = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "Nguyễn Văn A",
            text = "Chiều nay đi cafe không?",
            category = "msg"
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Zalo: Nguyễn Văn A vừa gửi tin nhắn", spoken)
    }

    @Test
    fun zaloImportantStripsTrailingMessageCountInTitle() {
        val payload = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "Nguyễn Văn A (3 tin nhắn)",
            text = "Alo alo",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Zalo: Nguyễn Văn A vừa gửi tin nhắn", spoken)
    }

    @Test
    fun zaloAggregateTitleDoesNotAppendVuaGuiTinNhan() {
        val payload = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "3 tin nhắn mới",
            text = "Từ 2 cuộc trò chuyện",
            category = "msg"
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Zalo: 3 tin nhắn mới", spoken)
    }

    @Test
    fun normalAppSpeaksBriefAppNameOnly() {
        val payload = NotificationPayload(
            packageName = "com.fpt.app",
            rawAppName = "FPT Play - Truyền hình & Phim",
            customAlias = null,
            title = "Khuyến mãi gói VIP",
            text = "Giảm 50% hôm nay",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.NORMAL,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Thông báo từ FPT Play", spoken)
    }

    @Test
    fun customAliasOverridesCleanedAppName() {
        val payload = NotificationPayload(
            packageName = "com.fpt.app",
            rawAppName = "FPT Play - Truyền hình & Phim",
            customAlias = "FPT",
            title = "Khuyến mãi",
            text = "Chi tiết",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.NORMAL,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertEquals("Thông báo từ FPT", spoken)
    }

    @Test
    fun nonMessagingImportantAppSpeaksAppAndTitleNaturally() {
        val delivery = NotificationPayload(
            packageName = "com.grabtaxi.passenger",
            rawAppName = "Grab",
            customAlias = null,
            title = "Tài xế đang đến",
            text = "Còn 2 phút nữa",
            category = null
        )

        assertEquals(
            "Grab: Tài xế đang đến",
            NotificationFormatter.formatSpeech(
                payload = delivery,
                priority = AppPriority.IMPORTANT,
                importantReadMode = ImportantReadMode.SENDER_MESSAGE
            )
        )

        val bank = NotificationPayload(
            packageName = "com.VCB",
            rawAppName = "VCB Digibank",
            customAlias = "Vietcombank",
            title = "Biến động số dư",
            text = "+500,000 VND",
            category = null
        )

        assertEquals(
            "Vietcombank: Bạn đã nhận 500.000 đồng",
            NotificationFormatter.formatSpeech(
                payload = bank,
                priority = AppPriority.IMPORTANT,
                importantReadMode = ImportantReadMode.SENDER_MESSAGE
            )
        )
    }

    @Test
    fun importantTitleAndBodyStripsUrlsAndEmojis() {
        val payload = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "Zalo: Trần B 😀",
            text = "Xem link này nhé https://example.com/abc 🔥",
            category = "msg"
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.TITLE_AND_BODY
        )

        assertEquals("Zalo: Trần B. Xem link này nhé", spoken)
    }

    @Test
    fun mutedPriorityReturnsNull() {
        val payload = NotificationPayload(
            packageName = "com.shopee.vn",
            rawAppName = "Shopee",
            customAlias = null,
            title = "Flash sale",
            text = "Mua ngay",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.MUTED,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE
        )

        assertNull(spoken)
    }

    @Test
    fun filterSkipsSystemNoiseButAllowsExplicitUserOverride() {
        val base = FilterInput(
            packageName = "com.zing.zalo",
            ownPackageName = "com.thaitrungtin.docthongbao",
            isOngoing = false,
            isForegroundService = false,
            isGroupSummary = false,
            hasProgress = false,
            category = "msg",
            importance = NotificationFilter.IMPORTANCE_DEFAULT,
            explicitPriority = AppPriority.IMPORTANT
        )
        assertNull(NotificationFilter.skipReason(base))

        assertNotNull(NotificationFilter.skipReason(base.copy(isOngoing = true)))
        assertNotNull(NotificationFilter.skipReason(base.copy(isGroupSummary = true)))
        assertNotNull(NotificationFilter.skipReason(base.copy(hasProgress = true)))
        assertNotNull(NotificationFilter.skipReason(base.copy(importance = 2)))
        assertNotNull(NotificationFilter.skipReason(base.copy(packageName = base.ownPackageName)))

        val systemDefault = base.copy(packageName = "com.android.vending", explicitPriority = null)
        assertNotNull(NotificationFilter.skipReason(systemDefault))
        assertNull(NotificationFilter.skipReason(systemDefault.copy(explicitPriority = AppPriority.NORMAL)))
    }

    @Test
    fun quietHoursHandlesOvernightAndDaytimeWindows() {
        val startOvernight = 22 * 60
        val endOvernight = 7 * 60
        assertTrue(NotificationFilter.isWithinQuietHours(22 * 60, startOvernight, endOvernight))
        assertTrue(NotificationFilter.isWithinQuietHours(23 * 60 + 30, startOvernight, endOvernight))
        assertTrue(NotificationFilter.isWithinQuietHours(2 * 60, startOvernight, endOvernight))
        assertTrue(NotificationFilter.isWithinQuietHours(6 * 60 + 59, startOvernight, endOvernight))
        assertFalse(NotificationFilter.isWithinQuietHours(7 * 60, startOvernight, endOvernight))
        assertFalse(NotificationFilter.isWithinQuietHours(15 * 60, startOvernight, endOvernight))
        assertFalse(NotificationFilter.isWithinQuietHours(21 * 60 + 59, startOvernight, endOvernight))

        val startDay = 12 * 60
        val endDay = 13 * 60 + 30
        assertTrue(NotificationFilter.isWithinQuietHours(12 * 60 + 15, startDay, endDay))
        assertFalse(NotificationFilter.isWithinQuietHours(14 * 60, startDay, endDay))
    }

    @Test
    fun deduplicatorCooldownSeparatesSendersForImportantAndGroupsForNormal() {
        val dedup = NotificationDeduplicator()
        val cooldown = 8_000L

        assertTrue(dedup.shouldAllow("com.zing.zalo", "Nguyễn Văn A", AppPriority.IMPORTANT, cooldown, 10_000L))
        // Same sender within 8s -> blocked
        assertFalse(dedup.shouldAllow("com.zing.zalo", "Nguyễn Văn A", AppPriority.IMPORTANT, cooldown, 13_000L))
        // Different sender on same Important app -> allowed
        assertTrue(dedup.shouldAllow("com.zing.zalo", "Trần Thị B", AppPriority.IMPORTANT, cooldown, 13_500L))
        // Original sender after 8s -> allowed again
        assertTrue(dedup.shouldAllow("com.zing.zalo", "Nguyễn Văn A", AppPriority.IMPORTANT, cooldown, 18_500L))

        // Normal app groups regardless of title
        assertTrue(dedup.shouldAllow("com.fpt.app", "Tin 1", AppPriority.NORMAL, cooldown, 20_000L))
        assertFalse(dedup.shouldAllow("com.fpt.app", "Tin 2", AppPriority.NORMAL, cooldown, 23_000L))
        assertTrue(dedup.shouldAllow("com.fpt.app", "Tin 3", AppPriority.NORMAL, cooldown, 29_000L))
    }

    @Test
    fun updateParserReadsValidVersionJsonAndRejectsInvalid() {
        val json = """
            {
              "versionCode": 2,
              "versionName": "1.1.0",
              "apkUrl": "https://raw.githubusercontent.com/ThaiTrungTin/appdienthoai/main/release/DocThongBao-latest.apk",
              "notes": "Tu khoi chay\nGiu dich vu ben bi"
            }
        """.trimIndent()

        val parsed = UpdateParser.parseVersionJson(json)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.versionCode)
        assertEquals("1.1.0", parsed.versionName)
        assertTrue(parsed.apkUrl.startsWith("https://"))
        assertTrue(parsed.notes.contains("Giu dich vu ben bi"))

        assertNull(UpdateParser.parseVersionJson("""{"versionCode": 2}"""))
        assertNull(UpdateParser.parseVersionJson("""{"versionCode": 2, "versionName": "1.1", "apkUrl": "http://insecure"}"""))
    }

    @Test
    fun bankSmartModeParsesMbBankAndHidesTotalBalance() {
        val payload = NotificationPayload(
            packageName = "com.mbmobile",
            rawAppName = "MB Bank",
            customAlias = null,
            title = "Thông báo biến động số dư",
            text = "TK 0987654321|GD: +1,500,000VND 06/12/26 19:05 |SD: 25,000,000VND|ND: TRAN THI B thanh toan don hang",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE,
            bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_AND_NOTE)
        )

        assertEquals(
            "MB Bank: Bạn đã nhận 1.500.000 đồng. Nội dung: TRAN THI B thanh toan don hang",
            spoken
        )
    }

    @Test
    fun bankSmartModeParsesVcbRefFormat() {
        val payload = NotificationPayload(
            packageName = "com.VCB",
            rawAppName = "VCB Digibank",
            customAlias = "VCB",
            title = "Biến động số dư",
            text = "Số dư TK VCB 0071001234567 thay đổi +250,000 VND lúc 06-12-2026 19:05:12. Số dư hiện tại 12,500,000 VND. Ref MBVCB.8371263.NGUYEN VAN A chuyen khoan",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE,
            bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_AND_NOTE)
        )

        assertEquals(
            "VCB: Bạn đã nhận 250.000 đồng. Nội dung: NGUYEN VAN A chuyen khoan",
            spoken
        )
    }

    @Test
    fun bankSmartModeParsesTechcombankAmountInTitleAndBidvDebit() {
        val bankNoteCfg = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_AND_NOTE)
        val tcb = NotificationPayload(
            packageName = "vn.com.techcombank.bb.app",
            rawAppName = "Techcombank",
            customAlias = null,
            title = "+ 350,000 VND",
            text = "Tài khoản: 1903456789012 Số dư: 8,200,000 VND. Nội dung: NGUYEN VAN A chuyen tien cafe",
            category = null
        )
        assertEquals(
            "Techcombank: Bạn đã nhận 350.000 đồng. Nội dung: NGUYEN VAN A chuyen tien cafe",
            NotificationFormatter.formatSpeech(tcb, AppPriority.IMPORTANT, ImportantReadMode.SENDER_MESSAGE, bankConfig = bankNoteCfg)
        )

        val bidv = NotificationPayload(
            packageName = "com.vnpay.bidv",
            rawAppName = "BIDV SmartBanking",
            customAlias = "BIDV",
            title = "Biến động số dư",
            text = "Tài khoản 31410001234567 vừa thay đổi -120,000 VND vào lúc 19:05 06/12/2026. Số dư mới: 5,400,000 VND. Nội dung: Thanh toan dien",
            category = null
        )
        assertEquals(
            "BIDV: Đã trừ 120.000 đồng. Nội dung: Thanh toan dien",
            NotificationFormatter.formatSpeech(bidv, AppPriority.IMPORTANT, ImportantReadMode.SENDER_MESSAGE, bankConfig = bankNoteCfg)
        )
    }

    @Test
    fun bankSmartModeParsesMomoWalletWithSenderAndNote() {
        val momo = NotificationPayload(
            packageName = "com.mservice.momotransfer",
            rawAppName = "MoMo",
            customAlias = null,
            title = "Nhận tiền thành công",
            text = "Bạn vừa nhận được 200.000đ từ Nguyễn Văn A. Lời nhắn: Tiền ăn trưa",
            category = null
        )
        assertEquals(
            "MoMo: Bạn đã nhận 200.000 đồng từ Nguyễn Văn A. Nội dung: Tiền ăn trưa",
            NotificationFormatter.formatSpeech(
                momo,
                AppPriority.IMPORTANT,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_AND_NOTE)
            )
        )
    }

    @Test
    fun fullBodyModeReadsLongBankNotificationAndNormalizesCurrency() {
        val payload = NotificationPayload(
            packageName = "com.VCB",
            rawAppName = "VCB",
            customAlias = null,
            title = "Biến động số dư",
            text = "TK 0071001234567 thay đổi +250,000 VND lúc 19:05. Số dư hiện tại 12,500,000 VND. Nội dung: NGUYEN VAN A thanh toan hoa don mua hang so 1024 tai cua hang",
            category = null
        )

        val spoken = NotificationFormatter.formatSpeech(
            payload = payload,
            priority = AppPriority.IMPORTANT,
            importantReadMode = ImportantReadMode.SENDER_MESSAGE,
            bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.FULL_BODY)
        )!!

        assertTrue(spoken.contains("cộng 250.000 đồng"))
        assertTrue(spoken.contains("12.500.000 đồng"))
        assertTrue(spoken.contains("tai cua hang"))
    }

    @Test
    fun vcbRealScreenshotNotificationAutoReadsShortAmountWithoutFullMemo() {
        val payload = NotificationPayload(
            packageName = "com.VCB",
            rawAppName = "VCB Digibank",
            customAlias = "Vietcombank",
            title = "Thông báo VCB",
            text = "Số dư TK VCB 1018006758 +2,000 VND lúc 06-12-2026 19:20:05. Số dư 5,000,000 VND. MBVCB.8371263.9988.NGUYEN VAN A chuyen tien",
            category = null
        )

        // Under Option B: NORMAL bank app only says "Thông báo từ <App>"
        assertEquals(
            "Thông báo từ Vietcombank",
            NotificationFormatter.formatSpeech(
                payload,
                AppPriority.NORMAL,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_WITH_APP)
            )
        )

        // IMPORTANT bank app speaks transfer amount via Bank section
        assertEquals(
            "Vietcombank: Bạn đã nhận 2.000 đồng",
            NotificationFormatter.formatSpeech(
                payload,
                AppPriority.IMPORTANT,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_WITH_APP)
            )
        )

        assertEquals(
            "Bạn đã nhận 2.000 đồng",
            NotificationFormatter.formatSpeech(
                payload,
                AppPriority.IMPORTANT,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_ONLY)
            )
        )
    }

    @Test
    fun vibMyVib2FormatsAreParsedAutomaticallyIncludingTangGiamAndGhiCo() {
        val vibCredit = NotificationPayload(
            packageName = "com.vib.myvib2",
            rawAppName = "MyVIB",
            customAlias = "VIB",
            title = "Thông báo biến động số dư",
            text = "Tài khoản 012345678 vừa tăng 10,000 VND lúc 19:45 06/12/2026. Số dư: 5,000,000 VND.",
            category = null
        )
        assertEquals(
            "VIB: Bạn đã nhận 10.000 đồng",
            NotificationFormatter.formatSpeech(
                vibCredit,
                AppPriority.IMPORTANT,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_WITH_APP)
            )
        )
        assertEquals(
            "Bạn đã nhận 10.000 đồng",
            NotificationFormatter.formatSpeech(
                vibCredit,
                AppPriority.IMPORTANT,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_ONLY)
            )
        )

        val vibDebit = vibCredit.copy(
            text = "Tài khoản 012345678 vừa giảm 50,000 VND lúc 19:45. Số dư: 4,950,000 VND."
        )
        assertEquals(
            "VIB: Đã trừ 50.000 đồng",
            NotificationFormatter.formatSpeech(
                vibDebit,
                AppPriority.IMPORTANT,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_WITH_APP)
            )
        )

        val vibGhiCo = vibCredit.copy(
            text = "Tài khoản 012345678 ghi có VND 250,000 lúc 19:45. Số dư: 5,200,000 VND."
        )
        assertEquals(
            "VIB: Bạn đã nhận 250.000 đồng",
            NotificationFormatter.formatSpeech(
                vibGhiCo,
                AppPriority.IMPORTANT,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_WITH_APP)
            )
        )

        val vibLabelled = vibCredit.copy(
            text = "Số tiền giao dịch: 150,000 VND. Số dư khả dụng: 3,000,000 VND."
        )
        assertEquals(
            "VIB: Biến động 150.000 đồng",
            NotificationFormatter.formatSpeech(
                vibLabelled,
                AppPriority.IMPORTANT,
                ImportantReadMode.SENDER_MESSAGE,
                bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_WITH_APP)
            )
        )
        assertTrue(NotificationFilter.isNoisyStatusTitle("Bong bóng chat đang bật"))
    }

    @Test
    fun dedicatedBankSectionFiltersPromosAndOnlyIncomingIndependentlyFromZalo() {
        val bankCfg = BankSpeechConfig(
            enabled = true,
            style = BankReadStyle.AMOUNT_ONLY,
            onlyIncoming = true,
            skipPromos = true
        )

        // Bank promo spam at IMPORTANT -> skipped!
        val promo = NotificationPayload(
            packageName = "com.vnpay.vpbankonline",
            rawAppName = "VPBank NEO",
            customAlias = null,
            title = "Ưu đãi mở thẻ tín dụng",
            text = "Hoàn tiền hấp dẫn khi chi tiêu cuối tuần",
            category = null
        )
        assertNull(
            NotificationFormatter.formatSpeech(promo, AppPriority.IMPORTANT, ImportantReadMode.SENDER_MESSAGE, bankConfig = bankCfg)
        )

        // Outgoing debit at IMPORTANT when onlyIncoming = true -> skipped!
        val debit = promo.copy(
            title = "Biến động số dư",
            text = "TK 123456 -50,000 VND. SD: 2,000,000 VND"
        )
        assertNull(
            NotificationFormatter.formatSpeech(debit, AppPriority.IMPORTANT, ImportantReadMode.SENDER_MESSAGE, bankConfig = bankCfg)
        )

        // Incoming credit at IMPORTANT -> spoken cleanly!
        val credit = promo.copy(
            title = "Biến động số dư",
            text = "TK 123456 +10,000 VND. SD: 2,010,000 VND"
        )
        assertEquals(
            "Bạn đã nhận 10.000 đồng",
            NotificationFormatter.formatSpeech(credit, AppPriority.IMPORTANT, ImportantReadMode.SENDER_MESSAGE, bankConfig = bankCfg)
        )

        // Bank app at NORMAL -> brief app name only!
        assertEquals(
            "Thông báo từ VPBank NEO",
            NotificationFormatter.formatSpeech(credit, AppPriority.NORMAL, ImportantReadMode.SENDER_MESSAGE, bankConfig = bankCfg)
        )

        // Default-muted or explicitly-muted bank stays completely silent until user enables it!
        assertNull(
            NotificationFormatter.formatSpeech(credit, AppPriority.MUTED, ImportantReadMode.SENDER_MESSAGE, bankConfig = bankCfg)
        )
        assertNull(
            NotificationFormatter.formatSpeech(credit, AppPriority.MUTED, ImportantReadMode.SENDER_MESSAGE, bankConfig = bankCfg, explicitlyMuted = true)
        )
    }

    @Test
    fun momoRealScreenshotDoesNotMisparsePhoneNumberAfterHyphenAsDebit() {
        // Test BOTH keyboard 'đ' (U+0111) AND real MoMo Dong sign '₫' (U+20AB)
        for (symbol in listOf("đ", "\u20AB")) {
            val momoReal = NotificationPayload(
                packageName = "com.mservice.momotransfer",
                rawAppName = "MoMo",
                customAlias = null,
                title = "Nhận tiền chuyển khoản từ THAI TRUNG TIN",
                text = "Số tiền 2.000 $symbol, kèm lời nhắn: \"THAI TRUNG TIN chuyen tien den THAI TRUNG TIN - 0364605514\".",
                category = null
            )

            assertEquals(
                "Bạn đã nhận 2.000 đồng",
                NotificationFormatter.formatSpeech(
                    momoReal,
                    AppPriority.IMPORTANT,
                    ImportantReadMode.SENDER_MESSAGE,
                    perAppReadOverride = ImportantReadMode.BANK_AMOUNT_ONLY,
                    bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_WITH_APP)
                )
            )

            assertEquals(
                "MoMo: Bạn đã nhận 2.000 đồng",
                NotificationFormatter.formatSpeech(
                    momoReal,
                    AppPriority.IMPORTANT,
                    ImportantReadMode.SENDER_MESSAGE,
                    bankConfig = BankSpeechConfig(enabled = true, style = BankReadStyle.AMOUNT_WITH_APP)
                )
            )
        }
    }

    @Test
    fun guardEvaluatorAppliesGlobalAndPerAppScreenSilentDndOverrides() {
        val global = GlobalGuardConfig(
            screenCondition = ScreenCondition.SCREEN_OFF_ONLY,
            respectSilentVibrate = true,
            respectDnd = true,
            onlyWhenHeadphonesConnected = false,
            quietHoursEnabled = true
        )
        val envUnlockedSilent = RuntimeEnvironment(
            isInCall = false,
            isRingerNormal = false,
            isDndActive = true,
            isPhoneUnlocked = true,
            isHeadphonesConnected = false,
            isWithinQuietHours = true
        )

        // App inheriting global rules -> blocked because phone is UNLOCKED
        assertNotNull(NotificationGuardEvaluator.blockReason(global, AppConditionOverrides(), envUnlockedSilent))

        // Bank app overriding screen=BOTH, silent=FORCE_OFF, dnd=FORCE_OFF, quiet=FORCE_OFF -> allowed!
        val bankExceptions = AppConditionOverrides(
            screenCondition = ScreenCondition.BOTH,
            respectSilent = TriStateOverride.FORCE_OFF,
            respectDnd = TriStateOverride.FORCE_OFF,
            respectQuietHours = TriStateOverride.FORCE_OFF
        )
        assertNull(NotificationGuardEvaluator.blockReason(global, bankExceptions, envUnlockedSilent))

        // App overriding screen=SCREEN_ON_ONLY ("Khi mở khóa") -> allowed when unlocked, blocked when locked
        val unlockedOnlyApp = AppConditionOverrides(screenCondition = ScreenCondition.SCREEN_ON_ONLY)
        val normalEnvUnlocked = envUnlockedSilent.copy(isRingerNormal = true, isDndActive = false, isWithinQuietHours = false, isPhoneUnlocked = true)
        val normalEnvLocked = normalEnvUnlocked.copy(isPhoneUnlocked = false)
        assertNull(NotificationGuardEvaluator.blockReason(global, unlockedOnlyApp, normalEnvUnlocked))
        assertNotNull(NotificationGuardEvaluator.blockReason(global, unlockedOnlyApp, normalEnvLocked))

        // Locked screen (even if woken up by call/notification) allows SCREEN_OFF_ONLY ("Khi khóa MH")
        assertNull(NotificationGuardEvaluator.blockReason(global, AppConditionOverrides(), normalEnvLocked))

        // Active phone call ALWAYS blocks even with overrides
        assertNotNull(
            NotificationGuardEvaluator.blockReason(global, bankExceptions, envUnlockedSilent.copy(isInCall = true))
        )
    }

    @Test
    fun zaloAndMessengerMissedCallsSpeakVoiceOrVideoInsteadOfMessage() {
        val zaloMissedVoice = NotificationPayload(
            packageName = "com.zing.zalo",
            rawAppName = "Zalo",
            customAlias = null,
            title = "Thái Thái",
            text = "Bạn đã nhỡ cuộc gọi thoại",
            category = "msg"
        )
        assertEquals(
            "Zalo: Thái Thái, đã nhỡ cuộc gọi thoại",
            NotificationFormatter.formatSpeech(zaloMissedVoice, AppPriority.IMPORTANT, ImportantReadMode.SENDER_MESSAGE)
        )

        val messMissedVideo = NotificationPayload(
            packageName = "com.facebook.orca",
            rawAppName = "Messenger",
            customAlias = null,
            title = "Thái Thái",
            text = "Bạn đã bỏ lỡ cuộc gọi video từ Thái Thái",
            category = "msg"
        )
        assertEquals(
            "Messenger: Thái Thái, đã nhỡ cuộc gọi video",
            NotificationFormatter.formatSpeech(messMissedVideo, AppPriority.IMPORTANT, ImportantReadMode.SENDER_MESSAGE)
        )

        val messEnglishMissedVideo = messMissedVideo.copy(text = "Missed video call")
        assertEquals(
            "Messenger: Thái Thái, đã nhỡ cuộc gọi video",
            NotificationFormatter.formatSpeech(messEnglishMissedVideo, AppPriority.IMPORTANT, ImportantReadMode.SENDER_MESSAGE)
        )
    }

    @Test
    fun vietnameseLunarCalendarMatchesKnownDatesAndTet() {
        // Dates verified directly against Vietnam GMT+7 calendar & user's reference widget
        val dec5 = VietnameseLunarCalendar.solarToLunar(5, 12, 2026)
        assertEquals(27, dec5.day)
        assertEquals(10, dec5.month)
        assertEquals(2026, dec5.year)
        assertFalse(dec5.isLeapMonth)
        assertEquals("27/10", dec5.formatShort())
        assertEquals("27", dec5.formatGridCell())

        val dec6 = VietnameseLunarCalendar.solarToLunar(6, 12, 2026)
        assertEquals(28, dec6.day)
        assertEquals(10, dec6.month)
        assertEquals("28/10", dec6.formatShort())

        // Tết Ất Tỵ 2025: 29/01/2025 -> 1/1/2025
        val tet2025 = VietnameseLunarCalendar.solarToLunar(29, 1, 2025)
        assertEquals(1, tet2025.day)
        assertEquals(1, tet2025.month)
        assertEquals(2025, tet2025.year)
        assertEquals("1/1", tet2025.formatGridCell())

        // Tết Bính Ngọ 2026: 17/02/2026 -> 1/1/2026
        val tet2026 = VietnameseLunarCalendar.solarToLunar(17, 2, 2026)
        assertEquals(1, tet2026.day)
        assertEquals(1, tet2026.month)
        assertEquals(2026, tet2026.year)
        assertFalse(tet2026.isLeapMonth)
    }

    @Test
    fun weatherParserParsesOpenMeteoResponseAndDayNightIcons() {
        val sampleNightJson = """
            {
              "latitude": 10.84,
              "longitude": 106.72,
              "current": {
                "time": "2026-12-06T23:45",
                "temperature_2m": 28.7,
                "weather_code": 0,
                "is_day": 0
              },
              "daily": {
                "time": ["2026-12-06", "2026-12-07"],
                "weather_code": [51, 95],
                "temperature_2m_max": [33.2, 32.0],
                "temperature_2m_min": [25.8, 26.1],
                "precipitation_probability_max": [57, 71]
              }
            }
        """.trimIndent()

        val nightSnap = WeatherParser.parseOpenMeteoJson(sampleNightJson, "Thủ Đức, TP. HCM", 1_700_000_000_000L)
        assertNotNull(nightSnap)
        assertEquals("Thủ Đức, TP. HCM", nightSnap!!.locationName)
        assertEquals(29, nightSnap.currentTemp)
        assertFalse(nightSnap.isDay)
        assertEquals("Đêm quang", WeatherParser.descriptionVi(nightSnap.currentCode, nightSnap.isDay))
        assertEquals(WeatherIconType.CLEAR_NIGHT, WeatherParser.iconType(0, isDay = false))
        assertEquals(WeatherIconType.CLEAR_DAY, WeatherParser.iconType(0, isDay = true))
        assertEquals(WeatherIconType.PARTLY_NIGHT, WeatherParser.iconType(2, isDay = false))
        assertEquals(WeatherIconType.PARTLY_DAY, WeatherParser.iconType(2, isDay = true))
        assertEquals(WeatherIconType.STORM, WeatherParser.iconType(95, isDay = false))
        assertEquals(26, nightSnap.days[0].minTemp)
        assertEquals(33, nightSnap.days[0].maxTemp)
        assertEquals(57, nightSnap.days[0].rainProb)

        assertNull(WeatherParser.parseOpenMeteoJson("""{"invalid":true}""", "Test", 0L))
    }

    @Test
    fun vietnamDistrictAndProvinceFormatterHandlesHcmAndProvinces() {
        assertEquals(
            "Thủ Đức, TP. HCM",
            WeatherParser.formatDistrictAndProvince("Thành phố Thủ Đức", "Thành phố Hồ Chí Minh")
        )
        assertEquals(
            "Bình Thạnh, TP. HCM",
            WeatherParser.formatDistrictAndProvince("Quận Bình Thạnh", "Thành phố Hồ Chí Minh")
        )
        assertEquals(
            "Quận 7, TP. HCM",
            WeatherParser.formatDistrictAndProvince("Quận 7", "Thành phố Hồ Chí Minh")
        )
        assertEquals(
            "Quận 1, TP. HCM",
            WeatherParser.formatDistrictAndProvince("District 1", "Ho Chi Minh City")
        )
        assertEquals(
            "Dĩ An, Bình Dương",
            WeatherParser.formatDistrictAndProvince("Thành phố Dĩ An", "Tỉnh Bình Dương")
        )

        val nominatimJson = """
            {
              "address": {
                "city_district": "Thành phố Thủ Đức",
                "city": "Thành phố Hồ Chí Minh",
                "country": "Việt Nam"
              }
            }
        """.trimIndent()
        assertEquals("Thủ Đức, TP. HCM", WeatherParser.parseNominatimDistrictProvince(nominatimJson))
    }

    @Test
    fun airPodsBleParserAndHeadsetBatterySummaryWorkAccurately() {
        val normalPacket = ByteArray(27)
        normalPacket[0] = 0x07
        normalPacket[1] = 0x19
        normalPacket[5] = 0x20 // Left is primary (not flipped)
        normalPacket[6] = 0x89.toByte() // Left = 8 (80%), Right = 9 (90%)
        normalPacket[7] = 0x45.toByte() // Case = 5 (50%)

        val normal = AirPodsBleParser.parseManufacturerData(normalPacket)
        assertNotNull(normal)
        assertEquals(80, normal!!.leftPercent)
        assertEquals(90, normal.rightPercent)
        assertEquals(50, normal.casePercent)

        val flippedPacket = normalPacket.copyOf()
        flippedPacket[5] = 0x00 // Flipped: Right is primary, Left is secondary
        flippedPacket[7] = 0x0F // Case closed/disconnected (0xF)
        val flipped = AirPodsBleParser.parseManufacturerData(flippedPacket)
        assertNotNull(flipped)
        assertEquals(90, flipped!!.leftPercent)
        assertEquals(80, flipped.rightPercent)
        assertNull(flipped.casePercent)

        assertNull(AirPodsBleParser.parseManufacturerData(byteArrayOf(0x01, 0x02, 0x03)))

        val detailedHs = HeadsetStatus(
            connected = true,
            name = "AirPods Pro",
            batteryPercent = 85,
            leftPercent = 80,
            rightPercent = 90,
            casePercent = 50
        )
        assertEquals("T:80% · P:90% · Hộp:50%", detailedHs.formatCompactBattery())

        val singleHs = HeadsetStatus(connected = true, name = "Redmi Buds 6", batteryPercent = 75)
        assertEquals("Pin 75%", singleHs.formatCompactBattery())

        val wiredHs = HeadsetStatus(connected = true, name = "Tai nghe dây", batteryPercent = null, isWired = true)
        assertEquals("Tai nghe dây", wiredHs.formatCompactBattery())
        assertEquals("Dây", wiredHs.formatWidgetBadge())

        assertEquals("T80 P90 H50", detailedHs.formatWidgetBadge())
        assertEquals(85, detailedHs.effectivePercent())
        assertEquals("75%", singleHs.formatWidgetBadge())
        assertEquals("Chưa kết nối", HeadsetStatus(false, "", null).formatWidgetBadge())
    }

    @Test
    fun weatherParserParsesHumidityWindCompassAndOemRange() {
        val sampleJson = """
            {
              "current": {
                "temperature_2m": 28.1,
                "relative_humidity_2m": 91,
                "apparent_temperature": 34.8,
                "weather_code": 3,
                "is_day": 0,
                "wind_speed_10m": 7.8,
                "wind_direction_10m": 135
              },
              "daily": {
                "time": ["2026-12-07"],
                "weather_code": [3],
                "temperature_2m_max": [34.0],
                "temperature_2m_min": [25.0],
                "precipitation_probability_max": [40]
              }
            }
        """.trimIndent()

        val snap = WeatherParser.parseOpenMeteoJson(sampleJson, "Thủ Đức, TP. HCM", 1_700_000_000_000L)
        assertNotNull(snap)
        assertEquals(28, snap!!.currentTemp)
        assertEquals(91, snap.humidity)
        assertEquals(35, snap.feelsLike)
        assertEquals(7.8f, snap.windSpeedKmh, 0.01f)
        assertEquals(135, snap.windDirectionDeg)
        assertEquals("Đông Nam", WeatherParser.windDirectionVi(snap.windDirectionDeg))
        assertEquals("Bắc", WeatherParser.windDirectionVi(0))
        assertEquals("Tây Bắc", WeatherParser.windDirectionVi(315))
        assertEquals(25 to 34, WeatherParser.parseTemperatureRange("34°/25°"))
        assertEquals(25 to 34, WeatherParser.parseTemperatureRange("25~34"))
    }

    @Test
    fun widgetSemanticColorsReflectBatteryTempRamStorageAndHeadsetLevels() {
        // Battery: <=20 Red, 21..45 Amber, >=46 Green
        assertEquals(WidgetColorPalette.RED_LIGHT, WidgetColorPalette.batteryColor(15, false))
        assertEquals(WidgetColorPalette.AMBER_LIGHT, WidgetColorPalette.batteryColor(34, false))
        assertEquals(WidgetColorPalette.GREEN_LIGHT, WidgetColorPalette.batteryColor(80, false))

        // Temperature: <34 Sky, 34..<38 Green, 38..<40.5 Amber, >=40.5 Red
        assertEquals(WidgetColorPalette.SKY_LIGHT, WidgetColorPalette.temperatureColor(31.5f, false))
        assertEquals(WidgetColorPalette.GREEN_LIGHT, WidgetColorPalette.temperatureColor(36.0f, false))
        assertEquals(WidgetColorPalette.AMBER_LIGHT, WidgetColorPalette.temperatureColor(39.0f, false))
        assertEquals(WidgetColorPalette.RED_LIGHT, WidgetColorPalette.temperatureColor(40.6f, false))

        // RAM & Storage load levels
        assertEquals(WidgetColorPalette.BLUE_LIGHT, WidgetColorPalette.ramColor(61, false))
        assertEquals(WidgetColorPalette.AMBER_LIGHT, WidgetColorPalette.ramColor(75, false))
        assertEquals(WidgetColorPalette.RED_LIGHT, WidgetColorPalette.ramColor(88, false))

        assertEquals(WidgetColorPalette.TEAL_LIGHT, WidgetColorPalette.storageColor(25, false))
        assertEquals(WidgetColorPalette.AMBER_LIGHT, WidgetColorPalette.storageColor(82, false))
        assertEquals(WidgetColorPalette.RED_LIGHT, WidgetColorPalette.storageColor(94, false))

        // Headset state colors
        assertEquals(WidgetColorPalette.MUTED_LIGHT, WidgetColorPalette.headsetColor(false, null, false))
        assertEquals(WidgetColorPalette.GREEN_LIGHT, WidgetColorPalette.headsetColor(true, 100, false))
        assertEquals(WidgetColorPalette.RED_LIGHT, WidgetColorPalette.headsetColor(true, 18, false))
    }

    @Test
    fun metarParserExtractsClosestAirportStationTempHumidityAndWind() {
        val metarJson = """
            [
              {"icaoId":"VVTS","temp":28,"dewp":26,"wdir":120,"wspd":5,"lat":10.817,"lon":106.667},
              {"icaoId":"VVCT","temp":26,"dewp":25,"wdir":90,"wspd":3,"lat":10.085,"lon":105.712}
            ]
        """.trimIndent()

        // User in Thủ Đức, TP. HCM -> picks VVTS (Tân Sơn Nhất, ~10 km away)
        val obs = WeatherParser.parseClosestMetarJson(metarJson, 10.85, 106.75)
        assertNotNull(obs)
        assertEquals("VVTS", obs!!.icaoId)
        assertEquals(28, obs.tempCelsius)
        assertEquals(89, obs.humidityPercent)
        assertEquals(120, obs.windDirectionDeg)
        assertEquals("Đông Nam", WeatherParser.windDirectionVi(obs.windDirectionDeg!!))
        assertEquals(9.26f, obs.windSpeedKmh!!, 0.05f)
        assertTrue(obs.distanceKm < 15.0)

        // Far away coordinates -> rejected (> 55 km)
        assertNull(WeatherParser.parseClosestMetarJson(metarJson, 21.02, 105.85))
    }

    @Test
    fun chargingWattsAndTimeOfDaySlotsWorkAccurately() {
        assertEquals(19, DeviceStatusReader.computeChargingWatts(-4_500_000, 4200))
        assertEquals(50, DeviceStatusReader.computeChargingWatts(6_000_000, 8400))
        assertEquals(10, DeviceStatusReader.computeChargingWatts(2500, 4000))
        assertNull(DeviceStatusReader.computeChargingWatts(0, 4000))

        val charging = PhoneBatteryStatus(34, 40.6f, true, 25)
        assertEquals("40.6°·25W", charging.formatTempOrPowerCompact())
        assertEquals("34% ⚡25W", charging.formatPercentWithCharge())

        val idle = PhoneBatteryStatus(34, 40.6f, false, null)
        assertEquals("40.6°C", idle.formatTempOrPowerCompact())
        assertEquals("34%", idle.formatPercentWithCharge())

        assertEquals(TimeOfDaySlot.DAWN, WidgetColorPalette.timeOfDaySlot(6))
        assertFalse(TimeOfDaySlot.DAWN.isDark)
        assertEquals(TimeOfDaySlot.DAY, WidgetColorPalette.timeOfDaySlot(12))
        assertFalse(TimeOfDaySlot.DAY.isDark)
        assertEquals(TimeOfDaySlot.DUSK, WidgetColorPalette.timeOfDaySlot(17))
        assertTrue(TimeOfDaySlot.DUSK.isDark)
        assertEquals(TimeOfDaySlot.NIGHT, WidgetColorPalette.timeOfDaySlot(23))
        assertEquals(TimeOfDaySlot.NIGHT, WidgetColorPalette.timeOfDaySlot(1))
        assertTrue(TimeOfDaySlot.NIGHT.isDark)

        // Charging wattage dynamic alert colors
        assertEquals(WidgetColorPalette.AMBER_LIGHT, WidgetColorPalette.chargingPowerColor(8, false))
        assertEquals(WidgetColorPalette.GREEN_LIGHT, WidgetColorPalette.chargingPowerColor(22, false))
        assertEquals(WidgetColorPalette.SKY_LIGHT, WidgetColorPalette.chargingPowerColor(45, false))
        assertEquals(WidgetColorPalette.SKY_DARK, WidgetColorPalette.chargingPowerColor(67, true))
        assertEquals(WidgetColorPalette.AMBER_DARK, WidgetColorPalette.chargingPowerColor(null, true))
    }

    @Test
    fun mediaTimeFormatterAndRamBoostFormatterWorkAccurately() {
        assertEquals("0:00", MediaTimeFormatter.formatDuration(0L))
        assertEquals("0:05", MediaTimeFormatter.formatDuration(5_400L))
        assertEquals("18:34", MediaTimeFormatter.formatDuration((18 * 60 + 34) * 1000L))
        assertEquals("1:01:36", MediaTimeFormatter.formatDuration((3600 + 60 + 36) * 1000L))

        assertEquals("", RamBoostHelper.formatFreedMemory(0L))
        assertEquals("", RamBoostHelper.formatFreedMemory(500_000L))
        assertEquals("420 MB", RamBoostHelper.formatFreedMemory(420L * 1024L * 1024L))
        assertEquals("1.50 GB", RamBoostHelper.formatFreedMemory((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun vietnameseCalendarEventsDetectHolidaysMung1RamAndUserBirthdays() {
        // Tết Nguyên Đán 2026 (17/02/2026 = 1/1 ÂL) & Giao thừa / Tất niên (16/02/2026)
        assertEquals("Tết Nguyên Đán (Mùng 1)", CalendarEventLookup.holidayNameForDate(17, 2, 2026))
        assertEquals("Mùng 2 Tết Nguyên Đán", CalendarEventLookup.holidayNameForDate(18, 2, 2026))
        assertEquals("Giao thừa · Tất niên", CalendarEventLookup.holidayNameForDate(16, 2, 2026))

        // Solar holidays
        assertEquals("Tết Dương lịch", CalendarEventLookup.holidayNameForDate(1, 1, 2026))
        assertEquals("Lễ Giáng sinh", CalendarEventLookup.holidayNameForDate(25, 12, 2026))
        assertEquals("Quốc khánh 2/9", CalendarEventLookup.holidayNameForDate(2, 9, 2026))

        // Monthly Mùng 1 & Rằm (15 ÂL) for lunar month 11 of 2026
        val dec9Lunar = VietnameseLunarCalendar.solarToLunar(9, 12, 2026)
        assertEquals(1, dec9Lunar.day)
        assertEquals(11, dec9Lunar.month)
        assertEquals("Mùng 1/11 Âm lịch", CalendarEventLookup.holidayNameForDate(9, 12, 2026))

        val dec23Lunar = VietnameseLunarCalendar.solarToLunar(23, 12, 2026)
        assertEquals(15, dec23Lunar.day)
        assertEquals(11, dec23Lunar.month)
        assertEquals("Ngày Rằm (15/11)", CalendarEventLookup.holidayNameForDate(23, 12, 2026))

        // Priority 1: Today's personal birthday overrides holiday / countdown
        val bdayToday = CalendarEventLookup.resolveHighlight(
            todayDay = 25,
            todayMonth = 12,
            todayYear = 2026,
            userEvents = listOf(UserCalendarEvent("Sinh nhật Minh", 0L, allDay = true, daysUntil = 0))
        )
        assertTrue(bdayToday.isToday)
        assertEquals("Hôm nay · Sự kiện", bdayToday.header)
        assertEquals("Sinh nhật Minh", bdayToday.title)

        // Priority 2: Today's holiday when no personal event today
        val xmasToday = CalendarEventLookup.resolveHighlight(25, 12, 2026)
        assertTrue(xmasToday.isToday)
        assertEquals("Hôm nay · Kỷ niệm", xmasToday.header)
        assertEquals("Lễ Giáng sinh", xmasToday.title)

        // Priority 3: Regular day (07/12/2026 = 29/10 ÂL) counts down to nearest Mùng 1/11 ÂL (09/12 -> 2 days)
        val regularDay = CalendarEventLookup.resolveHighlight(7, 12, 2026)
        assertFalse(regularDay.isToday)
        assertEquals(2, regularDay.daysUntil)
        assertEquals("Còn 2 ngày", regularDay.header)
        assertEquals("Mùng 1/11 Âm lịch", regularDay.title)

        // Priority 3 with a closer personal event (tomorrow = 1 day) -> picks personal event!
        val closerBday = CalendarEventLookup.resolveHighlight(
            todayDay = 7,
            todayMonth = 12,
            todayYear = 2026,
            userEvents = listOf(UserCalendarEvent("Sinh nhật Mẹ", 0L, allDay = true, daysUntil = 1))
        )
        assertFalse(closerBday.isToday)
        assertEquals(1, closerBday.daysUntil)
        assertEquals("Ngày mai · Lịch", closerBday.header)
        assertEquals("Sinh nhật Mẹ", closerBday.title)
    }

    @Test
    fun deliveryOrderParserTracksVietnameseRideAndDeliveryAndBlocksPromos() {
        // 1. ShopeeFood ongoing delivery with ETA, distance & license plate
        val sf = DeliveryOrderParser.parse(
            key = "k1",
            packageName = "com.deliverynow",
            rawTitle = "Tài xế Nguyễn Văn Nam đang giao",
            rawBody = "Còn 4 phút · 350m · Biển số 59X3-456.78 · Trà sữa Phúc Long",
            isOngoing = true,
            progress = 72,
            progressMax = 100,
            updatedAtMs = 1_000L
        )
        assertNotNull(sf)
        assertEquals("ShopeeFood", sf!!.appName)
        assertEquals(DeliveryStage.ON_THE_WAY, sf.stage)
        assertEquals(72, sf.progressPercent)
        assertEquals("4p", sf.compactBadge)
        assertEquals("59X3-456.78", sf.licensePlate)

        // 2. Grab ride driver arrived at pickup point (step 1 of Ride lifecycle: Tìm xe -> Đang đến -> Trên xe -> Đã đến)
        val grab = DeliveryOrderParser.parse(
            key = "k2",
            packageName = "com.grabtaxi.passenger",
            rawTitle = "Tài xế đã đến điểm đón",
            rawBody = "51G-889.12 · Honda Wave",
            isOngoing = true,
            progress = 0,
            progressMax = 0,
            updatedAtMs = 2_000L
        )
        assertNotNull(grab)
        assertEquals("Grab", grab!!.appName)
        assertEquals(OrderKind.RIDE, grab.orderKind)
        assertEquals(DeliveryStage.PREPARING, grab.stage)
        assertEquals(64, grab.progressPercent)
        assertEquals("Đã đón", grab.compactBadge)
        assertEquals("51G-889.12", grab.licensePlate)

        // 3. Shopee parcel shipping notification (non-ongoing)
        val shopee = DeliveryOrderParser.parse(
            key = "k3",
            packageName = "com.shopee.vn",
            rawTitle = "Đơn hàng đang trên đường giao đến bạn",
            rawBody = "Shipper đang giao đơn hàng #261207 · Vui lòng chú ý điện thoại",
            isOngoing = false,
            progress = 0,
            progressMax = 0,
            updatedAtMs = 3_000L
        )
        assertNotNull(shopee)
        assertEquals("Shopee", shopee!!.appName)
        assertEquals(DeliveryStage.ON_THE_WAY, shopee.stage)
        assertEquals("Đang giao", shopee.compactBadge)

        // 4. Shopee promo / voucher spam MUST be rejected!
        assertNull(
            DeliveryOrderParser.parse(
                key = "k4",
                packageName = "com.shopee.vn",
                rawTitle = "Săn sale 12.12 - Mã giảm giá 50%",
                rawBody = "Voucher freeship đơn hàng 0đ khung giờ vàng hôm nay",
                isOngoing = false,
                progress = 0,
                progressMax = 0,
                updatedAtMs = 4_000L
            )
        )

        // 5. Xanh SM ride preparing / picking up with distance in km
        val xanhSm = DeliveryOrderParser.parse(
            key = "k5",
            packageName = "com.gsm.customer",
            rawTitle = "Tài xế Xanh SM đang đến đón bạn",
            rawBody = "Cách bạn 1.2 km · 51K-123.45",
            isOngoing = true,
            progress = 0,
            progressMax = 0,
            updatedAtMs = 5_000L
        )
        assertNotNull(xanhSm)
        assertEquals("Xanh SM", xanhSm!!.appName)
        assertEquals("1.2km", xanhSm.compactBadge)
        assertEquals("51K-123.45", xanhSm.licensePlate)

        // 6. TikTok normal chat notification rejected, TikTok Shop order accepted
        assertNull(
            DeliveryOrderParser.parse(
                key = "k6",
                packageName = "com.ss.android.ugc.trill",
                rawTitle = "Minh đã thích video của bạn",
                rawBody = "Chạm để xem ngay",
                isOngoing = false,
                progress = 0,
                progressMax = 0,
                updatedAtMs = 6_000L
            )
        )
        assertNotNull(
            DeliveryOrderParser.parse(
                key = "k7",
                packageName = "com.ss.android.ugc.trill",
                rawTitle = "Đơn hàng của bạn đang giao",
                rawBody = "Đơn hàng đang được shipper vận chuyển đến bạn",
                isOngoing = false,
                progress = 0,
                progressMax = 0,
                updatedAtMs = 7_000L
            )
        )
    }

    @Test
    fun unreadNotifFilterKeepsClearableUserAppsNewestFirstAndExcludesOngoingSystem() {
        // Real user unread apps -> included
        assertTrue(
            UnreadNotifFilter.shouldInclude(
                packageName = "com.zing.zalo",
                ownPackageName = "com.thaitrungtin.docthongbao",
                isClearable = true,
                isOngoing = false,
                isForegroundService = false,
                isGroupSummary = false,
                category = "msg"
            )
        )
        // Own app / ongoing / foreground / group summary / systemUI -> excluded
        assertFalse(
            UnreadNotifFilter.shouldInclude("com.thaitrungtin.docthongbao", "com.thaitrungtin.docthongbao", true, false, false, false, null)
        )
        assertFalse(
            UnreadNotifFilter.shouldInclude("com.spotify.music", "com.thaitrungtin.docthongbao", false, true, true, false, "transport")
        )
        assertFalse(
            UnreadNotifFilter.shouldInclude("com.android.systemui", "com.thaitrungtin.docthongbao", true, false, false, false, null)
        )
        assertFalse(
            UnreadNotifFilter.shouldInclude("com.zing.zalo", "com.thaitrungtin.docthongbao", true, false, false, true, "msg")
        )

        // Groups by package with accurate per-app unread count & newest-first order
        val list = listOf(
            UnreadNotifEntry("k1", "com.zing.zalo", "Zalo", "Minh", "Alo", 1000L, messageCount = 2),
            UnreadNotifEntry("k2", "com.facebook.orca", "Messenger", "An", "Đi ăn không", 3000L, messageCount = 1),
            UnreadNotifEntry("k3", "com.zing.zalo", "Zalo", "Lan", "Gửi ảnh nhé", 5000L, messageCount = 3),
            UnreadNotifEntry("k4", "com.google.android.gm", "Gmail", "Bank", "Sao kê", 2000L, messageCount = 1)
        )
        assertEquals(
            listOf("com.zing.zalo", "com.facebook.orca", "com.google.android.gm"),
            UnreadNotifFilter.distinctLatestPackages(list)
        )
        val grouped = UnreadNotifFilter.groupByApp(list)
        assertEquals(3, grouped.size)
        assertEquals("com.zing.zalo", grouped[0].packageName)
        assertEquals(5, grouped[0].count) // 2 + 3 unread messages in Zalo
        assertEquals("Lan", grouped[0].latestTitle)
        assertEquals("Gửi ảnh nhé", grouped[0].latestBody)
        assertEquals(1, grouped[1].count)
        assertEquals("Messenger", grouped[1].appName)
    }

    @Test
    fun islandCycleStateYieldsToNativeMusicAndUsesDualMeasuredProfiles() {
        val state = IslandCycleState()
        val pages = listOf("unread", "headset", "temp_widget")
        val musicProfile = IslandPillGeometry(yDp = 9, widthDp = 114, heightDp = 34)
        val idleProfile = IslandPillGeometry(yDp = 11, widthDp = 88, heightDp = 26)

        // 1. No music active -> uses exact user-calibrated IDLE profile (88x26 at Y=11)
        state.syncMusicTransition(isMusicActive = false, yieldNativeMusic = true, hasActiveDelivery = false)
        assertFalse(state.isHidden)
        val idleGeom = IslandCycleState.computePillGeometry(false, musicProfile, idleProfile, isMusicActive = false)
        assertEquals(88, idleGeom.widthDp)
        assertEquals(26, idleGeom.heightDp)
        assertEquals(11, idleGeom.yDp)

        // 2. Music starts -> automatically yields (invisible 44dp camera hitbox at music Y & H)
        state.syncMusicTransition(isMusicActive = true, yieldNativeMusic = true, hasActiveDelivery = false)
        assertTrue(state.isHidden)
        assertTrue(state.autoYieldedForMusic)
        val hiddenGeom = IslandCycleState.computePillGeometry(true, musicProfile, idleProfile, isMusicActive = true)
        assertEquals(44, hiddenGeom.widthDp)
        assertEquals(9, hiddenGeom.yDp)
        assertEquals(34, hiddenGeom.heightDp)

        // 3. Swipe 1 -> Unread tab using exact MUSIC profile (114x34 at Y=9); Swipe 2 -> Headset; Swipe 3 -> TempWidget; Swipe 4 -> Hidden!
        assertTrue(state.swipePill(pages, 1, isMusicActive = true, yieldNativeMusic = true))
        assertEquals("unread", state.selectedPageId)
        val coverGeom = IslandCycleState.computePillGeometry(false, musicProfile, idleProfile, isMusicActive = true)
        assertEquals(114, coverGeom.widthDp)
        assertEquals(34, coverGeom.heightDp)
        assertEquals(9, coverGeom.yDp)

        assertFalse(state.swipePill(pages, 1, isMusicActive = true, yieldNativeMusic = true))
        assertEquals("headset", state.selectedPageId)
        assertFalse(state.swipePill(pages, 1, isMusicActive = true, yieldNativeMusic = true))
        assertEquals("temp_widget", state.selectedPageId)
        assertFalse(state.swipePill(pages, 1, isMusicActive = true, yieldNativeMusic = true))
        assertTrue(state.isHidden)
        assertTrue(state.autoYieldedForMusic)

        // 4. Music closes -> automatically restores back to idle pill!
        state.syncMusicTransition(isMusicActive = false, yieldNativeMusic = true, hasActiveDelivery = false)
        assertFalse(state.isHidden)
        assertFalse(state.autoYieldedForMusic)
    }

    @Test
    fun hyperIslandPayloadBuilderProducesValidParamV2Json() {
        val json = HyperIslandPayloadBuilder.buildParamV2Json(
            HyperIslandPayloadInput(
                leftLabel = "Zalo",
                chipText = "Zalo 3",
                title = "Zalo (3) · Minh",
                content = "Chiều nay đi uống cà phê nhé",
                progressPercent = 75
            )
        )
        assertTrue(json.contains("\"param_v2\""))
        assertTrue(json.contains("\"param_island\""))
        assertTrue(json.contains("\"bigIslandArea\""))
        assertTrue(json.contains("\"smallIslandArea\""))
        assertTrue(json.contains("miui.focus.pic_icon"))
        assertTrue(json.contains("Zalo 3"))
        assertTrue(json.contains("\"progress\":75"))
        assertEquals("12345678", HyperIslandPayloadBuilder.formatShortChip("1234567890"))
    }

    @Test
    fun grabBackgroundNoiseFilteredAndRideLifecycleMergesPlateAndDriver() {
        DeliveryTrackerStore.clearAll()

        // 1. Real Grab background safety GPS service notification MUST be completely rejected!
        assertNull(
            DeliveryOrderParser.parse(
                key = "grab_bg_1",
                packageName = "com.grabtaxi.passenger",
                rawTitle = "Ứng dụng đang chạy ở chế độ nền",
                rawBody = "Theo dõi vị trí được kích hoạt trong suốt chuyến đi vì sự an toàn của bạn.",
                isOngoing = true,
                progress = 0,
                progressMax = 0,
                updatedAtMs = 10_000L
            )
        )
        assertNull(
            DeliveryOrderParser.parse(
                key = "grab_bg_2",
                packageName = "com.grabtaxi.passenger",
                rawTitle = "App is running in the background",
                rawBody = "Location tracking is active during your trip for your safety.",
                isOngoing = true,
                progress = 0,
                progressMax = 0,
                updatedAtMs = 10_500L
            )
        )

        // 2. Real Grab ride notification with driver name, plate & ETA -> RIDE lifecycle!
        val accepted1 = DeliveryTrackerStore.onNotificationPosted(
            key = "grab_ride_1",
            packageName = "com.grabtaxi.passenger",
            rawTitle = "Tài xế đang đến",
            rawBody = "Nguyễn Chí Khải (50N1-817.34) · Honda AirBlade 125 sẽ đến trong 4 phút",
            isOngoing = false,
            progress = 0,
            progressMax = 0,
            contentIntent = null,
            nowMs = 20_000L
        )
        assertTrue(accepted1)
        val firstSnap = DeliveryTrackerStore.snapshot(nowMs = 21_000L)
        assertEquals(1, firstSnap.size)
        val ride1 = firstSnap.first()
        assertEquals(OrderKind.RIDE, ride1.orderKind)
        assertEquals(listOf("Tìm xe", "Đang đến", "Trên xe", "Đã đến"), ride1.orderKind.stepLabelsVi())
        assertEquals("50N1-817.34", ride1.licensePlate)
        assertEquals("Nguyễn Chí Khải", ride1.driverName)
        assertEquals("4p", ride1.compactBadge)

        // 3. Follow-up shorter Grab ETA update WITHOUT plate MUST preserve 50N1-817.34 & driver!
        val accepted2 = DeliveryTrackerStore.onNotificationPosted(
            key = "grab_ride_2",
            packageName = "com.grabtaxi.passenger",
            rawTitle = "Tài xế còn cách bạn 1 phút",
            rawBody = "Vui lòng ra điểm đón 22/24 Đường Số 8",
            isOngoing = false,
            progress = 0,
            progressMax = 0,
            contentIntent = null,
            nowMs = 25_000L
        )
        assertTrue(accepted2)
        val secondSnap = DeliveryTrackerStore.snapshot(nowMs = 26_000L)
        assertEquals(1, secondSnap.size)
        val ride2 = secondSnap.first()
        assertEquals(OrderKind.RIDE, ride2.orderKind)
        assertEquals("50N1-817.34", ride2.licensePlate)
        assertEquals("Nguyễn Chí Khải", ride2.driverName)
        assertEquals("1p", ride2.compactBadge)

        // 4. Subsequent background GPS notification MUST NOT overwrite or break the active ride!
        val ignoredBg = DeliveryTrackerStore.onNotificationPosted(
            key = "grab_bg_3",
            packageName = "com.grabtaxi.passenger",
            rawTitle = "Ứng dụng đang chạy ở chế độ nền",
            rawBody = "Theo dõi vị trí được kích hoạt trong suốt chuyến đi vì sự an toàn của bạn.",
            isOngoing = true,
            progress = 0,
            progressMax = 0,
            contentIntent = null,
            nowMs = 27_000L
        )
        assertFalse(ignoredBg)
        assertEquals("50N1-817.34", DeliveryTrackerStore.snapshot(nowMs = 28_000L).first().licensePlate)

        // 5. Trip in progress -> ON_THE_WAY (Trên xe)
        val onTrip = DeliveryOrderParser.parse(
            key = "grab_ride_3",
            packageName = "com.grabtaxi.passenger",
            rawTitle = "Chuyến đi đã bắt đầu",
            rawBody = "Đang đưa bạn đến điểm đến · Còn 12 phút",
            isOngoing = true,
            progress = 0,
            progressMax = 0,
            updatedAtMs = 30_000L
        )
        assertNotNull(onTrip)
        assertEquals(OrderKind.RIDE, onTrip!!.orderKind)
        assertEquals(DeliveryStage.ON_THE_WAY, onTrip.stage)
        assertEquals("12p", onTrip.compactBadge)

        // 6. GrabFood still classifies as DELIVERY (not RIDE!)
        val grabFood = DeliveryOrderParser.parse(
            key = "grab_food_1",
            packageName = "com.grabtaxi.passenger",
            rawTitle = "GrabFood · Quán đang làm món",
            rawBody = "Đơn hàng của bạn đang chuẩn bị · Dự kiến 15 phút",
            isOngoing = false,
            progress = 0,
            progressMax = 0,
            updatedAtMs = 35_000L
        )
        assertNotNull(grabFood)
        assertEquals(OrderKind.DELIVERY, grabFood!!.orderKind)
        assertEquals(listOf("Xác nhận", "Chuẩn bị", "Đang giao", "Tới nơi"), grabFood.orderKind.stepLabelsVi())
        assertEquals(DeliveryStage.PREPARING, grabFood.stage)

        DeliveryTrackerStore.clearAll()
    }

    @Test
    fun netBlockPolicyProtectsFcmSystemAndOwnAppAndFormatsSummary() {
        val ownPkg = "com.thaitrungtin.docthongbao"
        val installed = setOf(
            ownPkg,
            "com.google.android.gms",
            "com.xiaomi.xmsf",
            "com.facebook.orca",
            "com.zing.zalo",
            "org.telegram.messenger"
        )
        // Must NEVER allow blocking Google Play Services (FCM), Xiaomi Push, or our own app!
        assertTrue(NetBlockPolicy.isProtectedPackage("com.google.android.gms", ownPkg))
        assertTrue(NetBlockPolicy.isProtectedPackage("com.xiaomi.xmsf", ownPkg))
        assertTrue(NetBlockPolicy.isProtectedPackage(ownPkg, ownPkg))
        assertFalse(NetBlockPolicy.isProtectedPackage("com.facebook.orca", ownPkg))
        assertFalse(NetBlockPolicy.isProtectedPackage("com.zing.zalo", ownPkg))

        // Filtering selected packages strips protected & uninstalled apps cleanly
        val effective = NetBlockPolicy.resolveEffectiveBlockedPackages(
            selectedPackages = listOf(
                "com.zing.zalo",
                "com.google.android.gms",
                ownPkg,
                "com.facebook.orca",
                "com.uninstalled.fake"
            ),
            installedPackages = installed,
            ownPackageName = ownPkg
        )
        assertEquals(listOf("com.facebook.orca", "com.zing.zalo"), effective)

        // Empty selection returns empty list so VPN is NEVER started globally
        assertTrue(
            NetBlockPolicy.resolveEffectiveBlockedPackages(
                selectedPackages = listOf("com.google.android.gms"),
                installedPackages = installed,
                ownPackageName = ownPkg
            ).isEmpty()
        )

        assertEquals("Messenger, Zalo", NetBlockPolicy.formatBlockedSummary(listOf("Messenger", "Zalo")))
        assertEquals(
            "Messenger, Telegram và +2 app khác",
            NetBlockPolicy.formatBlockedSummary(listOf("Messenger", "Telegram", "WhatsApp", "Zalo"))
        )

        // Pin vs Temporary (faded-red) state separation:
        // 1. Queued + master ON -> ACTIVE_BLOCKED (solid red)
        assertEquals(
            NetBlockItemState.ACTIVE_BLOCKED,
            NetBlockPolicy.resolveItemState(isBlocked = true, isPinned = true, isMasterActive = true)
        )
        assertEquals(
            NetBlockItemState.ACTIVE_BLOCKED,
            NetBlockPolicy.resolveItemState(isBlocked = true, isPinned = false, isMasterActive = true)
        )
        // 2. Queued + master OFF -> PAUSED_TEMPORARY (faded red — toggled by Quick Tile / Master switch)
        assertEquals(
            NetBlockItemState.PAUSED_TEMPORARY,
            NetBlockPolicy.resolveItemState(isBlocked = true, isPinned = false, isMasterActive = false)
        )
        assertEquals(
            NetBlockItemState.PAUSED_TEMPORARY,
            NetBlockPolicy.resolveItemState(isBlocked = true, isPinned = true, isMasterActive = false)
        )
        // 3. Pinned + individually unblocked -> PINNED_ONLINE (stays in tab, untouched by Master ON/OFF!)
        assertEquals(
            NetBlockItemState.PINNED_ONLINE,
            NetBlockPolicy.resolveItemState(isBlocked = false, isPinned = true, isMasterActive = true)
        )
        assertEquals(
            NetBlockItemState.PINNED_ONLINE,
            NetBlockPolicy.resolveItemState(isBlocked = false, isPinned = true, isMasterActive = false)
        )
        // 4. Neither blocked nor pinned -> NONE
        assertEquals(
            NetBlockItemState.NONE,
            NetBlockPolicy.resolveItemState(isBlocked = false, isPinned = false, isMasterActive = false)
        )
        // 5. Tab visibility: both blocked/faded-red AND pinned-online stay visible in Chặn mạng tab
        assertTrue(NetBlockPolicy.shouldAppearInNetBlockTab(isBlocked = true, isPinned = false))
        assertTrue(NetBlockPolicy.shouldAppearInNetBlockTab(isBlocked = false, isPinned = true))
        assertTrue(NetBlockPolicy.shouldAppearInNetBlockTab(isBlocked = true, isPinned = true))
        assertFalse(NetBlockPolicy.shouldAppearInNetBlockTab(isBlocked = false, isPinned = false))
    }

    @Test
    fun autoDismissEvaluatorHandlesGlobalPerAppLockStateAndSafetyGuards() {
        val ownPkg = "com.thaitrungtin.docthongbao"
        val base = AutoDismissInput(
            packageName = "com.shopee.vn",
            ownPackageName = ownPkg,
            globalSeconds = 0,
            perAppOverrideSeconds = null,
            globalOnlyUnlocked = true,
            perAppOnlyUnlockedOverride = TriStateOverride.INHERIT,
            isPhoneUnlocked = true,
            isClearable = true,
            isOngoing = false,
            isForegroundService = false,
            isGroupSummary = false,
            hasProgress = false,
            category = null
        )

        // 1. Global OFF + no per-app override -> null (disabled)
        assertNull(AutoDismissEvaluator.resolveDelayMs(base))

        // 2. Global OFF + per-app override 5s -> auto-dismisses Shopee after 5000ms when unlocked
        assertEquals(5_000L, AutoDismissEvaluator.resolveDelayMs(base.copy(perAppOverrideSeconds = 5)))

        // 3. Global 10s + per-app override 0 (protect Zalo/Outlook/Bank) -> null (never dismiss!)
        assertNull(
            AutoDismissEvaluator.resolveDelayMs(
                base.copy(
                    packageName = "com.zing.zalo",
                    globalSeconds = 10,
                    perAppOverrideSeconds = 0
                )
            )
        )

        // 4. Global 10s + onlyUnlocked=true -> unlocked dismisses, locked preserves notification
        val globalOn = base.copy(globalSeconds = 10, globalOnlyUnlocked = true)
        assertEquals(10_000L, AutoDismissEvaluator.resolveDelayMs(globalOn.copy(isPhoneUnlocked = true)))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(isPhoneUnlocked = false)))

        // 5. Global onlyUnlocked=false OR per-app override FORCE_OFF -> also dismisses while locked
        assertEquals(
            10_000L,
            AutoDismissEvaluator.resolveDelayMs(globalOn.copy(globalOnlyUnlocked = false, isPhoneUnlocked = false))
        )
        assertEquals(
            10_000L,
            AutoDismissEvaluator.resolveDelayMs(
                globalOn.copy(
                    isPhoneUnlocked = false,
                    perAppOnlyUnlockedOverride = TriStateOverride.FORCE_OFF
                )
            )
        )

        // 6. Per-app FORCE_ON protects notification on lockscreen even when global allows lockscreen dismiss
        assertNull(
            AutoDismissEvaluator.resolveDelayMs(
                globalOn.copy(
                    globalOnlyUnlocked = false,
                    isPhoneUnlocked = false,
                    perAppOnlyUnlockedOverride = TriStateOverride.FORCE_ON
                )
            )
        )

        // 7. Strict safety guards: ongoing, non-clearable, foreground service, group summary,
        //    progress bars, calls, alarms, media, navigation, and protected system/own packages
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(isClearable = false)))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(isOngoing = true)))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(isForegroundService = true)))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(isGroupSummary = true)))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(hasProgress = true)))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(category = "call")))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(category = "alarm")))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(category = "transport")))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(category = "navigation")))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(packageName = ownPkg)))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(packageName = "com.android.systemui")))
        assertNull(AutoDismissEvaluator.resolveDelayMs(globalOn.copy(packageName = "com.google.android.dialer")))

        // 8. Formatting helpers
        assertEquals("Tắt", AutoDismissEvaluator.formatSecondsLabel(0))
        assertEquals("5 giây", AutoDismissEvaluator.formatSecondsLabel(5))
        assertEquals("Theo chung (Tắt)", AutoDismissEvaluator.formatPerAppLabel(null, 0))
        assertEquals("Theo chung (10 giây)", AutoDismissEvaluator.formatPerAppLabel(null, 10))
        assertEquals("Không gạt (giữ lại)", AutoDismissEvaluator.formatPerAppLabel(0, 10))
        assertEquals("15 giây", AutoDismissEvaluator.formatPerAppLabel(15, 0))
        assertNull(AutoDismissEvaluator.formatPerAppBadge(null))
        assertEquals("Giữ t.báo", AutoDismissEvaluator.formatPerAppBadge(0))
        assertEquals("Tự gạt 5s", AutoDismissEvaluator.formatPerAppBadge(5))
    }
}
