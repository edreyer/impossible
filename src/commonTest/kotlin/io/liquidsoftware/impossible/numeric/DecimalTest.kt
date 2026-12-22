package io.liquidsoftware.impossible.numeric

import arrow.core.Either
import arrow.core.raise.either
import io.liquidsoftware.impossible.fromEither
import io.liquidsoftware.impossible.fromTrusted
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        val tiny = either { Decimal.of(1, Decimal.MAX_SCALE).setScale(0, RoundingMode.UNNECESSARY) }
        assertEquals(Decimal.ArithmeticError.RoundingRequired, tiny.leftOrNull())
    }

    @Test
    fun `text beyond the scale limit is rejected so no value can expand without bound`() {
        val limit = Decimal.MAX_SCALE
        val rejected = listOf(
            "1E+2147483648",
            "1E+2000000000",
            "1E-2000000000",
            "1E+99999999999999999999",
            "1E+${limit + 1}",
            "1E-${limit + 1}",
            "0E+${limit + 1}",
            "0." + "0".repeat(limit) + "1",
        )
        for (text in rejected) {
            assertEquals(Decimal.Error.OutOfRange, Decimal.fromEither(text).leftOrNull(), text)
            assertNull(Decimal.parseOrNull(text), text)
        }
        assertEquals("1" + "0".repeat(limit), Decimal.fromTrusted("1E+$limit").toPlainString())
        assertEquals("0." + "0".repeat(limit - 1) + "1", Decimal.fromTrusted("1E-$limit").toPlainString())
        assertEquals("-1" + "0".repeat(limit), Decimal.fromTrusted("-1E+$limit").toPlainString())
        for (text in listOf("1E", "1E+", "1Ex", "1E+99999999999x", "1F5")) {
            assertEquals(Decimal.Error.InvalidFormat, Decimal.fromEither(text).leftOrNull(), text)
        }
        assertFailsWith<IllegalArgumentException> { Decimal.of(1, limit + 1) }
        assertFailsWith<IllegalArgumentException> { Decimal.of(1, -limit - 1) }
    }

    @Test
    fun `sums never fail even between the smallest and largest scales`() {
        val limit = Decimal.MAX_SCALE
        val large = Decimal.of(1, -limit)
        val tiny = Decimal.of(1, limit)
        assertEquals("1" + "0".repeat(limit) + "." + "0".repeat(limit - 1) + "1", (large + tiny).toPlainString())
        assertEquals(large.setScaleTrusted(limit), large + tiny - tiny)
        val positive = PositiveDecimal.fromTrusted(large) + PositiveDecimal.fromTrusted(tiny)
        assertEquals(large + tiny, positive.value)
        assertEquals(-(large + tiny), (-PositiveDecimal.fromTrusted(large) + -PositiveDecimal.fromTrusted(tiny)).value)
    }

    @Test
    fun `a result beyond the scale limit is a typed failure`() {
        val limit = Decimal.MAX_SCALE
        val tiny = Decimal.of(1, limit)
        val large = Decimal.of(1, -limit)
        val overflow = Decimal.ArithmeticError.ScaleOverflow
        assertEquals(overflow, either { tiny * Decimal.of(1, 1) }.leftOrNull())
        assertEquals(overflow, either { large.movePointLeft(-1) }.leftOrNull())
        assertEquals(overflow, either { Decimal.ONE.setScale(limit + 1, RoundingMode.DOWN) }.leftOrNull())
        assertEquals(overflow, either { Decimal.ONE.divide(Decimal.of(3), limit + 1, RoundingMode.DOWN) }.leftOrNull())
        assertEquals(limit, either { Decimal.of(0, limit).movePointLeft(1) }.getOrNull()?.scale)
        assertEquals(large, either { large.setScale(limit, RoundingMode.DOWN).setScale(-limit, RoundingMode.DOWN) }.getOrNull())
        assertEquals(large.setScaleTrusted(limit), either { Decimal.ONE.divide(tiny, limit, RoundingMode.DOWN) }.getOrNull())
    }

    @Test
    fun `a percentage always has a ratio`() {
        val longest = Decimal.MAX_SCALE - 2
        assertEquals(Decimal.MAX_SCALE, Percentage.fromTrusted(Decimal.of(1, longest)).ratio.scale)
        val longer = Decimal.of(1, longest + 1)
        assertEquals(Percentage.Error.OutOfRange(longer), Percentage.fromEither(longer).leftOrNull())
    }

    private fun Decimal.setScaleTrusted(scale: Int): Decimal =
        either { setScale(scale, RoundingMode.UNNECESSARY) }.getOrNull()!!
}
