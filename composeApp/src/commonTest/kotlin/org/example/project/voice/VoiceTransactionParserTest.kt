package org.example.project.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class VoiceTransactionParserTest {

    private val paymentModes = listOf("Gcash", "Maya", "Cash", "BPI", "Security Bank")
    private val categories = listOf("Food", "Grab")

    @Test
    fun matchesAPaymentModeSpokenAnywhereInTheSentence() {
        val parsed = VoiceTransactionParser.parse(
            "250 for groceries paid with gcash",
            categoryOptions = categories,
            paymentModeOptions = paymentModes,
        )
        assertEquals("Gcash", parsed.modeOfPayment)
    }

    @Test
    fun matchesAMultiWordPaymentModeByTokenOverlap() {
        val parsed = VoiceTransactionParser.parse(
            "1000 security bank bill payment",
            categoryOptions = categories,
            paymentModeOptions = paymentModes,
        )
        assertEquals("Security Bank", parsed.modeOfPayment)
    }

    @Test
    fun nullWhenNoPaymentModeIsSpoken() {
        val parsed = VoiceTransactionParser.parse(
            "250 for groceries",
            categoryOptions = categories,
            paymentModeOptions = paymentModes,
        )
        assertNull(parsed.modeOfPayment)
    }

    @Test
    fun emptyPaymentModeOptionsNeverMatch() {
        val parsed = VoiceTransactionParser.parse(
            "250 paid with gcash",
            categoryOptions = categories,
            paymentModeOptions = emptyList(),
        )
        assertNull(parsed.modeOfPayment)
    }
}
