package io.liquidsoftware.impossible

import io.liquidsoftware.impossible.money.Currency
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.Percentage
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/**
 * Short text must not cost much time to read. Each limit is many times what the work takes,
 * so only a cost that grows faster than the input can pass it.
 */
class HostileInputTest {
    private fun <A> quickly(work: () -> A): A {
        val (result, duration) = measureTimedValue(work)
        assertTrue(duration < 5.seconds, "Took $duration")
        return result
    }

    private val digits = "7".repeat(Decimal.MAX_DIGITS)

    @Test
    fun `amounts far out of range are rejected without being written out`() {
        for ((text, error) in listOf<Pair<String, (Decimal) -> Money.Error>>(
            "1E+999" to { Money.Error.OutOfRange(it) },
            "-1E+19" to { Money.Error.OutOfRange(it) },
            "1E-1000" to { Money.Error.NotInMinorUnits(it, 2) },
            "-0.001" to { Money.Error.NotInMinorUnits(it, 2) },
        )) {
            val amount = Decimal.fromTrusted(text)
            val rejected = quickly { List(2_000) { Money.parser.fromEither(Money.Text(text, "EUR")) } }
            assertEquals(error(amount), rejected.last().leftOrNull()?.single(), text)
        }
    }

    @Test
    fun `numbers with many digits are read compared and printed quickly`() {
        quickly {
            repeat(50) {
                val number = Decimal.fromTrusted(digits)
                assertEquals(digits, number.toString())
                assertEquals(Percentage.Error.OutOfRange(number), Percentage.fromEither(number).leftOrNull())
                assertEquals(BigDecimal(digits).add(BigDecimal.ONE).toString(), (number + Decimal.ONE).toString())
            }
        }
    }

    @Test
    fun `a number with more digits than a decimal can hold is out of range`() {
        assertEquals(Decimal.Error.OutOfRange, Decimal.fromEither(digits + "7").leftOrNull())
        assertEquals(Decimal.Error.OutOfRange, quickly { Decimal.fromEither("7".repeat(5_000_000)) }.leftOrNull())
        assertEquals(Decimal.fromTrusted("7"), Decimal.fromEither("0".repeat(5_000) + "7").getOrNull())
        assertEquals("7E+1000", Decimal.fromTrusted("7E+1000").toString())
    }

    @Test
    fun `the largest and smallest amounts are still accepted`() {
        for (minor in listOf(Long.MIN_VALUE, Long.MIN_VALUE + 1, -1, 0, 1, Long.MAX_VALUE)) {
            val money = Money.ofMinor(minor, Currency.EUR)
            assertEquals(money, Money.fromEither(Money.Input(money.amount, "EUR")).getOrNull())
        }
        for (text in listOf("92233720368547758.08", "-92233720368547758.09")) {
            assertEquals(
                Money.Error.OutOfRange(Decimal.fromTrusted(text)),
                Money.parser.fromEither(Money.Text(text, "EUR")).leftOrNull()?.single(),
            )
        }
    }
}
