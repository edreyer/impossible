package io.liquidsoftware.impossible.tutorial.step07

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.either
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.field
import io.liquidsoftware.impossible.flatField
import io.liquidsoftware.impossible.fromTrusted
import io.liquidsoftware.impossible.money.Currency
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.money.PositiveMoney
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.Percentage
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.numeric.RoundingMode
import io.liquidsoftware.impossible.optional
import io.liquidsoftware.impossible.validate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

// Code for docs/tutorial/07-decimals-and-money.md. Keep the two in step: TutorialSnippetsTest
// checks that every snippet in the chapter appears here.

context(raise: Raise<Decimal.ArithmeticError>)
fun perUnit(total: Decimal, count: Decimal): Decimal =
    total.divide(count, 2, RoundingMode.HALF_EVEN)

val usd: Currency = Currency.fromTrusted("USD")

fun dollars(amount: String): Money = Money.fromTrusted(Money.Input(Decimal.fromTrusted(amount), "USD"))

context(raise: Raise<Money.Error>)
fun price(amount: String, currency: Currency): Money =
    Money.of(Decimal.from(amount) { Money.Error.InvalidAmount(amount) }, currency)

data class PriceTagInput(val price: Money.Text, val discount: Decimal?)

class PriceTag private constructor(val price: PositiveMoney, val discount: Percentage?) {
    sealed interface Error {
        data class InvalidPrice(val cause: Money.Error) : Error
        data class NotPositive(val cause: PositiveMoney.Error) : Error
        data class InvalidDiscount(val cause: Percentage.Error) : Error
    }

    companion object : ValueFactory<PriceTagInput, NonEmptyList<Error>, PriceTag> {
        context(raise: Raise<NonEmptyList<Error>>)
        override fun from(value: PriceTagInput): PriceTag = validate {
            val price by field {
                val money by Money.parser.flatField(value.price, Error::InvalidPrice)
                PositiveMoney.from(money, Error::NotPositive)
            }
            val discount by Percentage.optional().field(value.discount, Error::InvalidDiscount)
            PriceTag(price, discount)
        }
    }
}

context(raise: Raise<Money.ArithmeticError>)
fun lineTotal(unitPrice: Money, copies: PositiveInt, discount: Percentage): Money {
    val gross = unitPrice.multiply(copies)
    return gross.subtract(gross.multiply(discount, RoundingMode.HALF_EVEN))
}

class Step07MoneyTest {
    @Test
    fun `per unit prices handle zero counts explicitly`() {
        val price = either { perUnit(Decimal.ONE, Decimal.of(3)) }
        assertEquals(Decimal.of(33, 2), price.getOrNull())
        val missing = either { perUnit(Decimal.ONE, Decimal.ZERO) }
        assertEquals(Decimal.ArithmeticError.DivisionByZero, missing.leftOrNull())
    }

    private fun tag(input: PriceTagInput): Either<NonEmptyList<PriceTag.Error>, PriceTag> =
        either { PriceTag.from(input) }

    @Test
    fun `decimals keep their scale and compare by value`() {
        val a = Decimal.fromTrusted("12.30")
        val b = Decimal.fromTrusted("12.3")
        assertEquals("12.30", a.toString())
        assertNotEquals(a, b)
        assertEquals(0, a.compareTo(b))
        val percent = Percentage.fromTrusted(Decimal.fromTrusted("12.5"))
        assertEquals(Decimal.fromTrusted("0.125"), either { percent.ratio }.getOrNull())
    }

    @Test
    fun `money is exact in minor units and never rounds on the way in`() {
        assertEquals(1299L, either<Money.Error, Money> { price("12.99", usd) }.getOrNull()?.minor)
        assertEquals(
            Either.Left(Money.Error.NotInMinorUnits(Decimal.fromTrusted("12.995"), 2)),
            either<Money.Error, Money> { price("12.995", usd) },
        )
    }

    @Test
    fun `flatField merges a nested batch into the parent list`() {
        assertEquals(
            Either.Left(
                nonEmptyListOf(
                    PriceTag.Error.InvalidPrice(Money.Error.InvalidAmount("twelve")),
                    PriceTag.Error.InvalidPrice(Money.Error.InvalidCurrency(Currency.Error.UnsupportedCode("usd"))),
                    PriceTag.Error.InvalidDiscount(Percentage.Error.OutOfRange(Decimal.fromTrusted("150"))),
                ),
            ),
            tag(PriceTagInput(Money.Text("twelve", "usd"), Decimal.fromTrusted("150"))),
        )
    }

    @Test
    fun `a sign refinement is checked once the money is valid`() {
        assertEquals(
            Either.Left(nonEmptyListOf(PriceTag.Error.NotPositive(PositiveMoney.Error.NonPositive(dollars("0.00"))))),
            tag(PriceTagInput(Money.Text("0.00", "USD"), null)),
        )
        assertEquals(dollars("12.99"), tag(PriceTagInput(Money.Text("12.99", "USD"), null)).getOrNull()?.price?.money)
    }

    @Test
    fun `arithmetic rounds only where you say so`() {
        val total: Either<Money.ArithmeticError, Money> =
            either {
                lineTotal(dollars("12.99"), PositiveInt.fromTrusted(3), Percentage.fromTrusted(Decimal.fromTrusted("10")))
            }
        assertEquals(Either.Right(dollars("35.07")), total)
    }

    @Test
    fun `currencies never mix`() {
        val euros = Money.fromTrusted(Money.Input(Decimal.fromTrusted("1.00"), "EUR"))
        val mixed: Either<Money.ArithmeticError, Money> = either { dollars("1.00").add(euros) }
        assertEquals(Either.Left(Money.ArithmeticError.CurrencyMismatch(expected = usd, actual = euros.currency)), mixed)
    }

    @Test
    fun `splitting never loses a cent`() {
        val shares = dollars("10.00").split(PositiveInt.fromTrusted(3))
        assertEquals(listOf(dollars("3.34"), dollars("3.33"), dollars("3.33")), shares.toList())
    }
}
