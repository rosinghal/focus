package app.focus.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val MIN = 60_000L

/** The same cases as test/codes.test.js: both apps must read a message the same way, or merging breaks. */
class CodesTest {
    @Test
    fun findsCodesInCommonMessages() {
        mapOf(
            "Your OTP is 482913. Do not share it with anyone." to "482913",
            "4821 is your verification code for Uber." to "4821",
            "G-739201 is your Google verification code." to "739201",
            "Your WhatsApp code: 123-456" to "123456",
            "Slack confirmation code: 123 456" to "123456",
            "Use login code K7F2Q9 to continue" to "K7F2Q9",
            "OTP for txn of Rs. 2500 on card ending 4417 is 902211. Valid for 10 minutes." to "902211",
            "INR 15,000.00 to be debited from A/c XX8812. OTP: 551203" to "551203",
            "Copyright 2026 Acme. Your sign-in code is 77120456" to "77120456",
            "Your code is 2026" to "2026",
            "Your OTP for A/c No. XX8812 is 551203" to "551203",
            "OTP for account number 88123456 is 902211" to "902211",
            "Sign in to your Acme account\n482913 is your code" to "482913",
            "OTPは123456です" to "123456",
            "Enter this to log in.\n\n@github.com #839201" to "839201",
        ).forEach { (text, code) -> assertEquals(code, detectCode(text), text) }
    }

    @Test
    fun ignoresMessagesWithoutACode() {
        listOf(
            "Your order 482913 has shipped",
            "Rs. 2500 paid from account 88123456. Not you? Call 18001234 to verify.",
            "Meeting at 10:30, call 98765 43210",
            "Verify your account by opening the link below",
            "Sign in on 12/11/2026 from a new device",
        ).forEach { assertNull(detectCode(it), it) }
    }

    @Test
    fun ignoresAdvertsAndFocusItself() {
        listOf(
            "Use code SAVE20 for 20% off your next order",
            "Focus: someone wants 15 more minutes on the computer during sleep hours. Code: 482913",
        ).forEach { assertNull(detectCode(it), it) }
        assertEquals("482913", detectCode("Your OTP is 482913 for checkout at Acme"))
    }

    @Test
    fun readsWhatTheRelayDelivers() {
        val now = 1_000_000L
        assertEquals(CodeEntry("482913", CodeSource.EMAIL, "GitHub", 900_000), fromCodePayload("482 913", "GitHub", "email", "", 900, now))
        assertEquals(CodeEntry("4821", CodeSource.IPHONE, "HDFCBK", now), fromCodePayload("4821", "VM-HDFCBK-S", "", "Your OTP is 4821", 5000, now))
        assertNull(fromCodePayload("482913", "", "", "Focus: someone wants 15 more minutes. 482913", 900, now))
        assertNull(fromCodePayload("<b>", "", "", "", 900, now))
    }

    @Test
    fun aResentCodeReplacesTheEarlierOne() {
        val merged = mergeCodes(listOf(CodeEntry("1111", CodeSource.ANDROID, "HDFC", 0), CodeEntry("2222", CodeSource.ANDROID, "HDFC", MIN)), MIN)
        assertEquals(listOf("2222" to "1111", "1111" to null), merged.map { it.code to it.replaces })
        assertEquals(listOf(false, true), merged.map { it.replaced })
    }

    @Test
    fun prefersANameOverANumber() {
        val merged = mergeCodes(listOf(CodeEntry("1111", CodeSource.ANDROID, "+1 415 555 0100", 0), CodeEntry("1111", CodeSource.EMAIL, "GitHub", 1)), MIN)
        assertEquals("GitHub", merged.single().from)
        assertEquals("From Android phone and Email", codeSources(merged.single()))
        assertEquals("From this phone and Email", codeSources(merged.single(), ownPhone = true))
        assertEquals("just now", codeAge(merged.single(), 5))
        assertEquals("3 min ago", codeAge(merged.single(), 3 * MIN + 1))
    }

    @Test
    fun keepsOneCopyOfAnEntryThatComesBack() {
        val entry = CodeEntry("482913", CodeSource.ANDROID, "GitHub", 1_500)
        assertEquals(1, addCodeEntry(listOf(entry), entry.copy(at = 1_000), 2_000).size)
        assertEquals(2, addCodeEntry(listOf(entry), entry.copy(source = CodeSource.EMAIL), 2_000).size)
        assertEquals(1, addCodeEntry(listOf(entry), entry.copy(code = "1"), CODE_TTL_MS + CODE_MERGE_WINDOW_MS + 1_500).size)
    }

    @Test
    fun formatsLongCodesInTwoHalves() {
        assertEquals(listOf("482 913", "4821", "7712 0456", "K7F2Q9"), listOf("482913", "4821", "77120456", "K7F2Q9").map(::formatCode))
    }

    @Test
    fun readsSenders() {
        assertEquals("HDFCBK", codeSenderName("VM-HDFCBK-S"))
        assertEquals("GitHub", codeSenderName("GitHub <noreply@github.com>"))
        assertEquals("github.com", codeSenderName("noreply@github.com"))
        assertEquals("+14155550100", codeSenderName("+14155550100"))
        assertEquals(
            CodeEntry("482913", CodeSource.ANDROID, "SWIGGY", 5),
            toCodeEntry(CodeSource.ANDROID, "AX-SWIGGY", "Your OTP is 482913", 5),
        )
    }

    @Test
    fun mergesTheSameCodeFromSeveralPlaces() {
        val merged = mergeCodes(
            listOf(
                CodeEntry("482913", CodeSource.EMAIL, "GitHub", 2 * MIN),
                CodeEntry("482913", CodeSource.IPHONE, "", MIN),
                CodeEntry("482913", CodeSource.IPHONE, "", MIN + 1),
                CodeEntry("111222", CodeSource.ANDROID, "Uber", 3 * MIN),
            ),
            4 * MIN,
        )
        assertEquals(
            listOf(
                SharedCode("111222", "Uber", listOf(CodeSource.ANDROID), 3 * MIN, 3 * MIN),
                SharedCode("482913", "GitHub", listOf(CodeSource.IPHONE, CodeSource.EMAIL), MIN, 2 * MIN),
            ),
            merged,
        )
    }

    @Test
    fun separatesLateRepeatsAndDropsExpired() {
        val late = CODE_MERGE_WINDOW_MS + 1
        val entries = listOf(0L, late).map { CodeEntry("1234", CodeSource.MAC, "A", it) }
        assertEquals(2, mergeCodes(entries, late).size)
        assertEquals(1, mergeCodes(entries.take(1), CODE_TTL_MS - 1).size)
        assertEquals(0, mergeCodes(entries.take(1), CODE_TTL_MS).size)
    }
}
