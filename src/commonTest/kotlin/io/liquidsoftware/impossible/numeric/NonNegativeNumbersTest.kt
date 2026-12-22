package io.liquidsoftware.impossible.numeric

import arrow.core.Either
import arrow.core.raise.either
import io.liquidsoftware.impossible.fromEither
import io.liquidsoftware.impossible.fromTrusted
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NonNegativeNumbersTest {
    @Test
    fun `non-negative integers accept zero and reject anything below it`() {
        for (value in listOf(0, 1, Int.MAX_VALUE)) assertEquals(value, NonNegativeInt.fromTrusted(value).value)
        for (value in listOf(-1, Int.MIN_VALUE)) {
            assertEquals(Either.Left(NonNegativeInt.Error.Negative(value)), NonNegativeInt.fromEither(value))
        }
        for (value in listOf(0L, 1L, Long.MAX_VALUE)) assertEquals(value, NonNegativeLong.fromTrusted(value).value)
        for (value in listOf(-1L, Long.MIN_VALUE)) {
            assertEquals(Either.Left(NonNegativeLong.Error.Negative(value)), NonNegativeLong.fromEither(value))
        }
        assertTrue(NonNegativeInt.ZERO < NonNegativeInt.fromTrusted(1))
        assertTrue(NonNegativeLong.ZERO < NonNegativeLong.fromTrusted(1))
    }

    @Test
    fun `sums of non-negative integers overflow as a typed failure`() {
        val three = NonNegativeInt.fromTrusted(3)
        assertEquals(
            Either.Right(three),
            either<NonNegativeInt.Overflow, NonNegativeInt> {
                three + NonNegativeInt.ZERO
            },
        )
        assertEquals(
            Either.Left(NonNegativeInt.Overflow),
            either<NonNegativeInt.Overflow, NonNegativeInt> { NonNegativeInt.fromTrusted(Int.MAX_VALUE) + three },
        )
        val four = NonNegativeLong.fromTrusted(4)
        assertEquals(
            Either.Right(four),
            either<NonNegativeLong.Overflow, NonNegativeLong> {
                NonNegativeLong.ZERO + four
            },
        )
        assertEquals(
            Either.Left(NonNegativeLong.Overflow),
            either<NonNegativeLong.Overflow, NonNegativeLong> { four + NonNegativeLong.fromTrusted(Long.MAX_VALUE) },
        )
    }

    @Test
    fun `wider conversions keep the value`() {
        val five = PositiveInt.fromTrusted(5)
        assertEquals(NonNegativeInt.fromTrusted(5), five.toNonNegativeInt())
        assertEquals(NonNegativeLong.fromTrusted(5), five.toPositiveLong().toNonNegativeLong())
        assertEquals(NonNegativeLong.fromTrusted(5), five.toNonNegativeInt().toNonNegativeLong())
        assertEquals(NonNegativeDecimal.fromTrusted(Decimal.of(5)), five.toNonNegativeInt().toNonNegativeDecimal())
        assertEquals(NonNegativeDecimal.ZERO, NonNegativeLong.ZERO.toNonNegativeDecimal())
    }
}
