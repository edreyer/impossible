package io.liquidsoftware.safedomain.numeric

import arrow.core.Either
import arrow.core.raise.either
import io.liquidsoftware.safedomain.fromTrusted
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class DecimalTest {
    @Test
    fun `parsing keeps the written scale and rejects anything outside BigDecimal syntax`() {
        assertEquals("12.30", Decimal.fromTrusted("12.30").toString())
        assertEquals(2, Decimal.fromTrusted("-12.30").scale)
        assertEquals(-4, Decimal.fromTrusted("1E+4").scale)
        assertEquals("0.5", Decimal.fromTrusted(".5").toString())
        assertEquals("5", Decimal.fromTrusted("5.").toString())
        for (raw in listOf("", "-", ".", "NaN", "Infinity", " 1", "1 ", "1,0", "1e", "1e+", "1..0", "1e2147483649", "١")) {
            assertNull(Decimal.parseOrNull(raw), raw)
        }
        assertEquals(Decimal.Error.InvalidFormat, either { Decimal.parse("oops") }.leftOrNull())
        assertEquals(Decimal.of(1230, 2), either { Decimal.from("12.30") }.getOrNull())
    }

    @Test
    fun `equality includes scale while comparison is numeric`() {
        assertNotEquals(Decimal.fromTrusted("1.0"), Decimal.fromTrusted("1.00"))
        assertEquals(0, Decimal.fromTrusted("1.0").compareTo(Decimal.fromTrusted("1.00")))
        assertEquals(Decimal.fromTrusted("1.0").numericHashCode(), Decimal.fromTrusted("1.00").numericHashCode())
        assertEquals(-1, Decimal.fromTrusted("-2").compareTo(Decimal.fromTrusted("-1.5")))
        assertEquals(1, Decimal.fromTrusted("1E+3").compareTo(Decimal.fromTrusted("999.999")))
    }

    @Test
    fun `arithmetic is exact and rounding is explicit`() {
        val exact = either {
            assertEquals(Decimal.fromTrusted("0.30"), Decimal.fromTrusted("0.10") + Decimal.fromTrusted("0.2"))
            assertEquals(Decimal.fromTrusted("0.0150"), Decimal.fromTrusted("0.10") * Decimal.fromTrusted("0.15"))
            assertEquals(Decimal.fromTrusted("0.33"), Decimal.ONE.divide(Decimal.of(3), 2, RoundingMode.DOWN))
            assertEquals(Decimal.fromTrusted("1.00"), Decimal.fromTrusted("1.005").setScale(2, RoundingMode.HALF_EVEN))
        }
        assertIs<Either.Right<Unit>>(exact)
    }

    @Test
    fun `division and rounding failures remain distinct`() {
        val zero = either { Decimal.ONE.divide(Decimal.ZERO, 2, RoundingMode.DOWN) }
        assertEquals(Decimal.ArithmeticError.DivisionByZero, zero.leftOrNull())
        val rounded = either { Decimal.fromTrusted("1.005").setScale(2, RoundingMode.UNNECESSARY) }
        assertEquals(Decimal.ArithmeticError.RoundingRequired, rounded.leftOrNull())
        val tiny = either { Decimal.of(1, Int.MAX_VALUE).setScale(0, RoundingMode.UNNECESSARY) }
        assertEquals(Decimal.ArithmeticError.RoundingRequired, tiny.leftOrNull())
    }

    @Test
    fun `scale overflow reaches callers through multiplication and percentage ratios`() {
        val tiny = Decimal.of(1, Int.MAX_VALUE)
        val large = Decimal.of(1, Int.MIN_VALUE)
        val overflow = Decimal.ArithmeticError.ScaleOverflow
        assertEquals(overflow, either { tiny * Decimal.of(1, 1) }.leftOrNull())
        assertEquals(overflow, either { large.movePointLeft(-1) }.leftOrNull())
        assertEquals(overflow, either { Percentage.fromTrusted(tiny).ratio }.leftOrNull())
        assertEquals(Int.MAX_VALUE, either { Decimal.of(0, Int.MAX_VALUE).movePointLeft(1) }.getOrNull()?.scale)
    }

    @Test
    fun `expansion limit applies to all arithmetic paths including signed sums`() {
        val limit = Decimal.MAX_EXPANSION_DIGITS
        val tiny = Decimal.of(1, limit + 1)
        val expansion = Decimal.ArithmeticError.ExpansionLimitExceeded
        assertEquals(expansion, either { Decimal.ONE + tiny }.leftOrNull())
        assertEquals(expansion, either { Decimal.ONE - tiny }.leftOrNull())
        assertEquals(expansion, either { Decimal.ONE.setScale(limit + 1, RoundingMode.DOWN) }.leftOrNull())
        assertEquals(expansion, either { Decimal.ONE.divide(tiny, 0, RoundingMode.DOWN) }.leftOrNull())
        val positive = PositiveDecimal.fromTrusted(tiny)
        val one = PositiveDecimal.fromTrusted(Decimal.ONE)
        assertEquals(expansion, either { one + positive }.leftOrNull())
        assertEquals(expansion, either { -one + -positive }.leftOrNull())
        val unsigned = either { one.toNonNegativeDecimal() + positive.toNonNegativeDecimal() }
        assertEquals(expansion, unsigned.leftOrNull())
        assertEquals(limit, either { Decimal.ONE.setScale(limit, RoundingMode.DOWN) }.getOrNull()?.scale)
    }
}
