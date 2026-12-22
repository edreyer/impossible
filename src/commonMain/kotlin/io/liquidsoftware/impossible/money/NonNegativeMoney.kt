package io.liquidsoftware.impossible.money

import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.andThen
import io.liquidsoftware.impossible.mapError
import io.liquidsoftware.impossible.numeric.Percentage
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.numeric.RoundingMode
import kotlin.jvm.JvmInline

/**
 * [Money] greater than or equal to zero: prices, fees, discounts, and totals, where a
 * free item or an empty cart is valid.
 */
@JvmInline
public value class NonNegativeMoney private constructor(public val money: Money) {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data class Negative(val money: Money) : Error
    }

    /** The sum of two non-negative amounts is non-negative; fails only on currency mismatch or overflow. */
    context(raise: Raise<Money.ArithmeticError>)
    public operator fun plus(other: NonNegativeMoney): NonNegativeMoney = NonNegativeMoney(money + other.money)

    context(raise: Raise<Money.ArithmeticError>)
    public operator fun times(quantity: PositiveInt): NonNegativeMoney = NonNegativeMoney(money * quantity)

    /** A share of this amount, such as a discount or tax; rounding never makes it negative. */
    context(raise: Raise<Money.ArithmeticError>)
    public fun multiply(percentage: Percentage, roundingMode: RoundingMode): NonNegativeMoney =
        NonNegativeMoney(money.multiply(percentage, roundingMode))

    /** [Money.allocate]; every part of a non-negative amount is non-negative. */
    public fun allocate(ratios: NonEmptyList<PositiveInt>): NonEmptyList<NonNegativeMoney> =
        money.allocate(ratios).map(::NonNegativeMoney)

    /** [Money.split]; every part of a non-negative amount is non-negative. */
    public fun split(parts: PositiveInt): NonEmptyList<NonNegativeMoney> = money.split(parts).map(::NonNegativeMoney)

    /** Ordering within one currency, as [Money.compare]. */
    context(raise: Raise<Money.ArithmeticError>)
    public fun compare(other: NonNegativeMoney): Int = money.compare(other.money)

    @Deprecated("Use the + operator.", ReplaceWith("this + other"))
    context(raise: Raise<Money.ArithmeticError>)
    public fun add(other: NonNegativeMoney): NonNegativeMoney = this + other

    @Deprecated("Use the * operator.", ReplaceWith("this * quantity"))
    context(raise: Raise<Money.ArithmeticError>)
    public fun multiply(quantity: PositiveInt): NonNegativeMoney = this * quantity

    /** As [Money.toString], such as `12.30 EUR`. */
    override fun toString(): String = money.toString()

    public companion object : ValueFactory<Money, Error, NonNegativeMoney> {
        /**
         * [Money.parser], then this type's own check, so text goes straight to [NonNegativeMoney].
         * Both an unusable amount and an unknown currency are reported.
         */
        public val parser: ValueFactory<Money.Text, NonEmptyList<ValidationError>, NonNegativeMoney> =
            Money.parser.andThen(mapError { nonEmptyListOf(it) })

        context(raise: Raise<Error>)
        override fun from(value: Money): NonNegativeMoney {
            raise.ensure(value.sign >= 0) { Error.Negative(value) }
            return NonNegativeMoney(value)
        }

        /** Zero in [currency], such as an empty cart's total. */
        public fun zero(currency: Currency): NonNegativeMoney = NonNegativeMoney(Money.zero(currency))

        internal fun fromTrustedMoney(value: Money): NonNegativeMoney = NonNegativeMoney(value)
    }
}
