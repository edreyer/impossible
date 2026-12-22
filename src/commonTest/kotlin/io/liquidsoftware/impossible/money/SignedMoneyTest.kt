package io.liquidsoftware.impossible.money

import arrow.core.Either
import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.either
import io.liquidsoftware.impossible.fromEither
import io.liquidsoftware.impossible.fromTrusted
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.Percentage
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.numeric.RoundingMode
import kotlin.test.Test
import kotlin.test.assertEquals

class SignedMoneyTest {
    private val usd = Currency.fromTrusted("USD")
    private val eur = Currency.fromTrusted("EUR")

    private fun minor(value: Long, currency: Currency = usd): Money =
        Money.ofMinor(value, currency)

    private fun <A> calc(block: Raise<Money.ArithmeticError>.() -> A): Either<Money.ArithmeticError, A> =
        either { block() }

    @Test
    fun `each refinement accepts exactly its sign`() {
        val (negative, zero, positive) = Triple(minor(-1), minor(0), minor(1))
        assertEquals(
            Either.Left(PositiveMoney.Error.NonPositive(zero)),
            either<PositiveMoney.Error, PositiveMoney> { PositiveMoney.from(zero) },
        )
        assertEquals(positive, PositiveMoney.fromTrusted(positive).money)
        assertEquals(
            Either.Left(NonNegativeMoney.Error.Negative(negative)),
            either<NonNegativeMoney.Error, NonNegativeMoney> { NonNegativeMoney.from(negative) },
        )
        assertEquals(zero, NonNegativeMoney.fromTrusted(zero).money)
        assertEquals(
            Either.Left(NegativeMoney.Error.NonNegative(zero)),
            either<NegativeMoney.Error, NegativeMoney> { NegativeMoney.from(zero) },
        )
        assertEquals(negative, NegativeMoney.fromTrusted(negative).money)
    }

    @Test
    fun `refinements convert between each other without revalidating`() {
        val price = PositiveMoney.fromTrusted(minor(500))
        assertEquals(NonNegativeMoney.fromTrusted(minor(500)), price.toNonNegativeMoney())
        assertEquals(NegativeMoney.fromTrusted(minor(-500)), -price)
        assertEquals(Either.Right(price), calc { -(-price) })
        assertEquals(
            Either.Left(Money.ArithmeticError.Overflow),
            calc {
                -NegativeMoney.fromTrusted(minor(Long.MIN_VALUE))
            },
        )
    }

    @Test
    fun `arithmetic keeps the sign and still checks currency and overflow`() {
        val one = PositiveMoney.fromTrusted(minor(100))
        assertEquals(Either.Right(PositiveMoney.fromTrusted(minor(300))), calc { one + one + one })
        assertEquals(
            Either.Right(PositiveMoney.fromTrusted(minor(300))),
            calc {
                one * PositiveInt.fromTrusted(3)
            },
        )
        assertEquals(
            Either.Left(Money.ArithmeticError.Overflow),
            calc {
                PositiveMoney.fromTrusted(minor(Long.MAX_VALUE)) + one
            },
        )
        assertEquals(
            Either.Left(Money.ArithmeticError.CurrencyMismatch(usd, eur)),
            calc { one + PositiveMoney.fromTrusted(minor(100, eur)) },
        )
        val refund = NegativeMoney.fromTrusted(minor(-100))
        assertEquals(Either.Right(NegativeMoney.fromTrusted(minor(-200))), calc { refund + refund })
        assertEquals(
            Either.Left(Money.ArithmeticError.Overflow),
            calc {
                NegativeMoney.fromTrusted(minor(Long.MIN_VALUE)) + refund
            },
        )
        assertEquals(Either.Right(-1), calc { refund.compare(NegativeMoney.fromTrusted(minor(-50))) })
    }

    @Test
    fun `non-negative amounts start at zero take shares and allocate`() {
        val zero = NonNegativeMoney.zero(usd)
        val total = calc { zero + NonNegativeMoney.fromTrusted(minor(1000)) }.getOrNull()!!
        assertEquals(NonNegativeMoney.fromTrusted(minor(1000)), total)
        assertEquals(
            Either.Right(NonNegativeMoney.fromTrusted(minor(83))),
            calc { total.multiply(Percentage.fromTrusted(Decimal.fromTrusted("8.25")), RoundingMode.HALF_UP) },
        )
        assertEquals(listOf(334L, 333L, 333L), total.split(PositiveInt.fromTrusted(3)).map { it.money.minor })
        assertEquals(
            listOf(1L, 0L),
            NonNegativeMoney.fromTrusted(minor(1)).allocate(nonEmptyListOf(PositiveInt.ONE, PositiveInt.ONE)).map {
                it.money.minor
            },
        )
    }

    @Test
    fun `refined money parses straight from text and reports amount and currency together`() {
        val price = Money.Text("12.30", "EUR")
        assertEquals("12.30 EUR", PositiveMoney.parser.fromTrusted(price).toString())
        assertEquals("0.00 EUR", NonNegativeMoney.parser.fromTrusted(Money.Text("0", "EUR")).toString())
        assertEquals("-12.30 EUR", NegativeMoney.parser.fromTrusted(Money.Text("-12.30", "EUR")).toString())
        val expected = mapOf(
            Money.Text("abc", "ZZZ") to listOf("money.invalid_amount", "currency.unsupported"),
            Money.Text("0", "EUR") to listOf("positive_money.non_positive"),
            Money.Text("0.001", "EUR") to listOf("money.not_in_minor_units"),
        )
        for ((text, codes) in expected) {
            assertEquals(codes, PositiveMoney.parser.fromEither(text).leftOrNull().orEmpty().map { it.describe().code }, "$text")
        }
        assertEquals(
            listOf("non_negative_money.negative"),
            NonNegativeMoney.parser.fromEither(Money.Text("-1", "EUR")).leftOrNull().orEmpty().map {
                it.describe().code
            },
        )
        assertEquals(
            listOf("negative_money.non_negative"),
            NegativeMoney.parser.fromEither(price).leftOrNull().orEmpty().map { it.describe().code },
        )
    }

    @Test
    @Suppress("DEPRECATION")
    fun `the named operations still work and equal the operators`() {
        val price = PositiveMoney.fromTrusted(minor(500))
        val refund = NegativeMoney.fromTrusted(minor(-500))
        val total = NonNegativeMoney.fromTrusted(minor(500))
        val two = PositiveInt.fromTrusted(2)
        assertEquals(calc { price + price }, calc { price.add(price) })
        assertEquals(calc { price * two }, calc { price.multiply(two) })
        assertEquals(-price, price.negate())
        assertEquals(calc { refund + refund }, calc { refund.add(refund) })
        assertEquals(calc { refund * two }, calc { refund.multiply(two) })
        assertEquals(calc { -refund }, calc { refund.negate() })
        assertEquals(calc { total + total }, calc { total.add(total) })
        assertEquals(calc { total * two }, calc { total.multiply(two) })
        val money = minor(500)
        assertEquals(calc { money + money }, calc { money.add(money) })
        assertEquals(calc { money - minor(1) }, calc { money.subtract(minor(1)) })
        assertEquals(calc { -money }, calc { money.negate() })
        assertEquals(calc { money * two }, calc { money.multiply(two) })
    }
}
