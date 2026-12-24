package app.yomi

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LockRulesTest {
    @Test
    fun onlyFiveDistinctTabsAreAccepted() {
        validSequence("13524") shouldBe true
        listOf("13124", "1234", "123456", "02345", "11111").forEach { validSequence(it) shouldBe false }
    }

    @Test
    fun expiresExactlyOneDayAfterTheLastManualUnlock() {
        validWindow(4, 4, 100, 86_400_099) shouldBe true
        validWindow(4, 4, 100, 86_400_100) shouldBe false
    }

    @Test
    fun fingerprintRequiresKnownBootAndManualUnlock() {
        validWindow(3, 4, 10, 500) shouldBe false
        validWindow(-1, -1, 10, 500) shouldBe false
        validWindow(4, 4, -1, 500) shouldBe false
        validWindow(4, 4, 600, 500) shouldBe false
    }

    @Test
    fun patternIncludesSkippedDotsOnlyOnce() {
        appendDot("0", 8) shouldBe "048"
        appendDot("0", 2) shouldBe "012"
        appendDot("2", 8) shouldBe "258"
        appendDot("40", 8) shouldBe "408"
        appendDot("40", 4) shouldBe "40"
        appendDot("0", 5) shouldBe "05"
    }
}
