package com.kyuri.vault.setup

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SetupContractTest {
    @Test
    fun `every validation is reachable in an exhaustive when`() {
        val results: List<PinValidation> =
            listOf(PinValidation.Valid, PinValidation.Incomplete, PinValidation.Trivial(TrivialPinReason.COMMON))
        val names =
            results.map { result ->
                when (result) {
                    PinValidation.Valid -> "Valid"
                    PinValidation.Incomplete -> "Incomplete"
                    is PinValidation.Trivial -> "Trivial"
                }
            }
        assertEquals(results.size, names.toSet().size)
    }

    @Test
    fun `every trivial reason is reachable in an exhaustive when`() {
        val names =
            TrivialPinReason.entries.map { reason ->
                when (reason) {
                    TrivialPinReason.ALL_SAME -> "same"
                    TrivialPinReason.SEQUENCE -> "sequence"
                    TrivialPinReason.REPETITION -> "repetition"
                    TrivialPinReason.COMMON -> "common"
                }
            }
        assertEquals(4, names.toSet().size)
    }

    @Test
    fun `a trivial validation prints only its reason`() {
        assertEquals("Trivial(reason=ALL_SAME)", PinValidation.Trivial(TrivialPinReason.ALL_SAME).toString())
    }
}
