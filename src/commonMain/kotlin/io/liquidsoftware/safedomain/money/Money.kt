package io.liquidsoftware.safedomain.money

import arrow.core.NonEmptyList
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import arrow.core.raise.withError
import com.ionspin.kotlin.bignum.integer.BigInteger
import io.liquidsoftware.safedomain.ErrorMessage
import io.liquidsoftware.safedomain.ErrorMessages
import io.liquidsoftware.safedomain.ValidationError
import io.liquidsoftware.safedomain.ValueFactory
import io.liquidsoftware.safedomain.field
import io.liquidsoftware.safedomain.numeric.Decimal
import io.liquidsoftware.safedomain.numeric.Percentage
import io.liquidsoftware.safedomain.numeric.PositiveInt
import io.liquidsoftware.safedomain.numeric.RoundingMode
import io.liquidsoftware.safedomain.validate

/**
 * A signed whole number of a currency's minor units ([minor]), such as 1234 cents for
 * USD 12.34 or 1234 yen for JPY 1234. An amount finer than the minor unit cannot be
 * represented, and currencies without a minor unit (XAU, XXX) cannot be money.
 * Equality and hashing use [minor] and [currency]. Exact operations raise only on
 * currency mismatch or [Long] overflow; operations that can produce a fraction of a
 * minor unit take an explicit [RoundingMode]. Keep sub-minor values such as unit
 * prices and rates as [Decimal] and round into money once.
 */
public class Money private constructor(public val minor: Long, public val currency: Currency, private val scale: Int) {
    /** An already parsed amount and a currency code to validate. */
    public data class Input(val amount: Decimal, val currency: String)

    /** Amount and currency as text, for [parser]. */
    public data class Text(val amount: String, val currency: String)

    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data class InvalidAmount(val value: String) : Error
        public data class InvalidCurrency(val cause: Currency.Error) : Error

        /** The currency has no minor unit (such as XAU or XXX). */
        public data class NoMinorUnits(val currency: Currency) : Error

        /** The amount has more decimal places than the currency's minor unit. */
        public data class NotInMinorUnits(val amount: Decimal, val minorUnits: Int) : Error

        /** The amount in minor units does not fit in a [Long]. */
        public data class OutOfRange(val amount: Decimal) : Error
    }

    public sealed interface ArithmeticError : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data class CurrencyMismatch(val expected: Currency, val actual: Currency) : ArithmeticError
        public data object DivisionByZero : ArithmeticError

        /** The result in minor units does not fit in a [Long]. */
        public data object Overflow : ArithmeticError

        /** The result needed rounding but [RoundingMode.UNNECESSARY] was requested. */
        public data object RoundingRequired : ArithmeticError
    }

    /** The amount in major units, at the currency's scale: USD 12.34, JPY 1234. */
    public val amount: Decimal get() = Decimal.of(minor, scale)

    /** -1, 0 or 1 for negative, zero or positive amounts. */
    public val sign: Int get() = minor.compareTo(0L)

    context(raise: Raise<ArithmeticError>)
    public fun add(other: Money): Money {
        requireSameCurrency(other)
        val sum = minor + other.minor
        // Overflow occurred when both operands share a sign the result lacks.
        raise.ensure(((minor xor sum) and (other.minor xor sum)) >= 0) { ArithmeticError.Overflow }
        return Money(sum, currency, scale)
    }

    context(raise: Raise<ArithmeticError>)
    public fun subtract(other: Money): Money {
        requireSameCurrency(other)
        val difference = minor - other.minor
        // Opposite signs overflow exactly when the result changes the minuend's sign.
        raise.ensure(((minor xor other.minor) and (minor xor difference)) >= 0) { ArithmeticError.Overflow }
        return Money(difference, currency, scale)
    }

    /** The same amount with the opposite sign. */
    context(raise: Raise<ArithmeticError>)
    public fun negate(): Money {
        raise.ensure(minor != Long.MIN_VALUE) { ArithmeticError.Overflow }
        return Money(-minor, currency, scale)
    }

    /** [negate] for callers that know [minor] is not [Long.MIN_VALUE]. */
    internal fun negateUnchecked(): Money = Money(-minor, currency, scale)

    /** Unit price times quantity, exactly. */
    context(raise: Raise<ArithmeticError>)
    public fun multiply(quantity: PositiveInt): Money =
        multiply(Decimal.of(quantity.value.toLong()), RoundingMode.UNNECESSARY)

    /** This amount times [factor], rounded to minor units with [roundingMode]. */
    context(raise: Raise<ArithmeticError>)
    public fun multiply(factor: Decimal, roundingMode: RoundingMode): Money =
        calculate {
            // Multiplying minor units keeps the factor's scale, even at Int.MAX_VALUE.
            val product = Decimal.of(minor) * factor
            raise.ensure(!product.wouldOverflowOnExpansion(0)) { ArithmeticError.Overflow }
            product.setScale(0, roundingMode)
        }

    /** The given share of this amount, rounded to minor units: 10% of USD 50.00 is USD 5.00. */
    context(raise: Raise<ArithmeticError>)
    public fun multiply(percentage: Percentage, roundingMode: RoundingMode): Money =
        calculate {
            // Rounding to hundreds gives the rounded minor-unit count as the unscaled integer.
            (Decimal.of(minor) * percentage.value).setScale(PERCENT_PRODUCT_SCALE, roundingMode)
        }

    context(raise: Raise<ArithmeticError>)
    public fun divide(divisor: Decimal, roundingMode: RoundingMode): Money {
        raise.ensure(divisor.sign != 0) { ArithmeticError.DivisionByZero }
        // Even a single minor unit divided by less than 10^-19 cannot fit in a Long.
        raise.ensure(minor == 0L || divisor.scale.toLong() - divisor.precision < MAX_MINOR_DIGITS) {
            ArithmeticError.Overflow
        }
        return calculate { Decimal.of(minor).divide(divisor, 0, roundingMode) }
    }

    /**
     * Splits this amount into parts proportional to [ratios], so the parts always sum
     * exactly to this amount. Each part gets its share truncated toward zero, then the
     * remaining minor units go one each to the first parts, in order: `USD 10.00`
     * allocated `1:1:1` is `3.34, 3.33, 3.33`. Never fails.
     */
    public fun allocate(ratios: NonEmptyList<PositiveInt>): NonEmptyList<Money> {
        val ratioSum = BigInteger.fromLong(ratios.sumOf { it.value.toLong() })
        val total = BigInteger.fromLong(minor)
        val shares = ratios.map { ratio ->
            // Positive weights give a nonzero sum and |share| <= |minor|. Integer division
            // truncates toward zero without scale expansion or overflow in the product.
            val share = total * BigInteger.fromInt(ratio.value) / ratioSum
            share.longValue(exactRequired = true)
        }.toMutableList()
        // Truncation leaves fewer than ratios.size units, with the total's sign.
        var remainder = minor - shares.sum()
        val step = if (remainder < 0) -1L else 1L
        var index = 0
        while (remainder != 0L) {
            shares[index] += step
            remainder -= step
            index++
        }
        val parts = shares.map { Money(it, currency, scale) }
        return NonEmptyList(parts.first(), parts.drop(1))
    }

    /** Splits this amount into [parts] equal parts, as [allocate] does. */
    public fun split(parts: PositiveInt): NonEmptyList<Money> =
        allocate(NonEmptyList(PositiveInt.ONE, List(parts.value - 1) { PositiveInt.ONE }))

    /** Numeric ordering, defined only within the same currency; there is no ordering across currencies. */
    context(raise: Raise<ArithmeticError>)
    public fun compare(other: Money): Int {
        requireSameCurrency(other)
        return minor.compareTo(other.minor)
    }

    context(raise: Raise<ArithmeticError>)
    private fun requireSameCurrency(other: Money) {
        raise.ensure(currency == other.currency) { ArithmeticError.CurrencyMismatch(currency, other.currency) }
    }

    /** The unscaled integer returned by [operation] is a count of minor units. */
    context(raise: Raise<ArithmeticError>)
    private inline fun calculate(operation: Raise<Decimal.ArithmeticError>.() -> Decimal): Money {
        val result = raise.withError({ error: Decimal.ArithmeticError ->
            when (error) {
                Decimal.ArithmeticError.DivisionByZero -> ArithmeticError.DivisionByZero
                Decimal.ArithmeticError.RoundingRequired -> ArithmeticError.RoundingRequired
                Decimal.ArithmeticError.ScaleOverflow, Decimal.ArithmeticError.ExpansionLimitExceeded -> ArithmeticError.Overflow
            }
        }) { operation() }
        val minorUnits = raise.ensureNotNull(result.unscaledLongOrNull()) { ArithmeticError.Overflow }
        return Money(minorUnits, currency, scale)
    }

    override fun equals(other: Any?): Boolean = other is Money && minor == other.minor && currency == other.currency

    override fun hashCode(): Int = 31 * minor.hashCode() + currency.hashCode()

    override fun toString(): String = "Money(amount=${amount.toPlainString()}, currency=${currency.code})"

    public companion object : ValueFactory<Input, Error, Money> {
        private const val MAX_MINOR_DIGITS = 19
        private const val PERCENT_PRODUCT_SCALE = -2

        // Detect definite overflow before asking Decimal to expand a very large power of ten.
        private fun Decimal.wouldOverflowOnExpansion(targetScale: Int): Boolean =
            sign != 0 && targetScale.toLong() - scale >= MAX_MINOR_DIGITS

        /** Validates the currency, then requires the amount to be exact in its minor units. */
        context(raise: Raise<Error>)
        override fun from(value: Input): Money =
            of(value.amount, Currency.from(value.currency) { Error.InvalidCurrency(it) })

        /**
         * Parses decimal text and validates the currency independently, accumulating both
         * failures, then requires the amount to be exact in the currency's minor units.
         */
        public val parser: ValueFactory<Text, NonEmptyList<Error>, Money> =
            object : ValueFactory<Text, NonEmptyList<Error>, Money> {
                context(raise: Raise<NonEmptyList<Error>>)
                override fun from(value: Text): Money = validate {
                    val amount by field { parseAmount(value.amount) }
                    val currency by Currency.field(value.currency, Error::InvalidCurrency)
                    val money by field { of(amount, currency) }
                    money
                }
            }

        /** An amount in major units, such as `12.34` USD; `12.345` USD is rejected, not rounded. */
        context(raise: Raise<Error>)
        public fun of(amount: Decimal, currency: Currency): Money {
            val scale = minorUnitsOf(currency)
            raise.ensure(!amount.wouldOverflowOnExpansion(scale)) { Error.OutOfRange(amount) }
            val exact = raise.withError({ error: Decimal.ArithmeticError ->
                when (error) {
                    Decimal.ArithmeticError.RoundingRequired -> Error.NotInMinorUnits(amount, scale)
                    Decimal.ArithmeticError.ExpansionLimitExceeded,
                    Decimal.ArithmeticError.ScaleOverflow,
                    Decimal.ArithmeticError.DivisionByZero,
                    -> Error.OutOfRange(amount)
                }
            }) { amount.setScale(scale, RoundingMode.UNNECESSARY) }
            val minor = raise.ensureNotNull(exact.unscaledLongOrNull()) { Error.OutOfRange(amount) }
            return Money(minor, currency, scale)
        }

        /** An amount in minor units, such as 1234 cents. */
        context(raise: Raise<Error>)
        public fun ofMinor(minor: Long, currency: Currency): Money = Money(minor, currency, minorUnitsOf(currency))

        /** Zero in [currency]. */
        context(raise: Raise<Error>)
        public fun zero(currency: Currency): Money = ofMinor(0, currency)

        /** The sum of [values], which must all share one currency. */
        context(raise: Raise<ArithmeticError>)
        public fun sum(values: NonEmptyList<Money>): Money =
            values.tail.fold(values.head) { total, next -> total.add(next) }

        context(raise: Raise<Error>)
        private fun minorUnitsOf(currency: Currency): Int =
            raise.ensureNotNull(currency.minorUnits) { Error.NoMinorUnits(currency) }

        context(raise: Raise<Error>)
        private fun parseAmount(value: String): Decimal =
            Decimal.from(value) { Error.InvalidAmount(value) }
    }
}
