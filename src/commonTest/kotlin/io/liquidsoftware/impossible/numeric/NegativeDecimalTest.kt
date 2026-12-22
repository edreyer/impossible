package io.liquidsoftware.impossible.numeric

import arrow.core.Either
import arrow.core.raise.either
import io.liquidsoftware.impossible.fromTrusted
import kotlin.test.Test
import kotlin.test.assertEquals

class NegativeDecimalTest {
    @Test
    fun `negative decimals reject zero and negate to positive`() {
        assertEquals(
            Either.Left(NegativeDecimal.Error.NonNegative(Decimal.fromTrusted("0.00"))),
            either<NegativeDecimal.Error, NegativeDecimal> { NegativeDecimal.from(Decimal.fromTrusted("0.00")) },
        )
        val minusHalf = NegativeDecimal.fromTrusted(Decimal.fromTrusted("-0.5"))
        assertEquals(NegativeDecimal.fromTrusted(Decimal.fromTrusted("-1.00")), minusHalf + minusHalf)
        assertEquals(PositiveDecimal.fromTrusted(Decimal.fromTrusted("0.5")), -minusHalf)
        assertEquals(minusHalf, -PositiveDecimal.fromTrusted(Decimal.fromTrusted("0.50")))
    }
}
