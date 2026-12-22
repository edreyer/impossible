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
import io.liquidsoftware.impossible.numeric.PositiveInt
import kotlin.jvm.JvmInline

/**
 * [Money] strictly greater than zero, for amounts that must actually be charged or
 * paid. Use [NonNegativeMoney] where zero is valid, such as prices and totals.
 */
@JvmInline
public value class PositiveMoney private constructor(public val money: Money) {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data class NonPositive(val money: Money) : Error
    }

    /** The sum of two positive amounts is positive; fails only on currency mismatch or overflow. */
    context(raise: Raise<Money.ArithmeticError>)
    public operator fun plus(other: PositiveMoney): PositiveMoney = PositiveMoney(money + other.money)

    context(raise: Raise<Money.ArithmeticError>)
    public operator fun times(quantity: PositiveInt): PositiveMoney = PositiveMoney(money * quantity)

    /** The negation of a positive amount always fits. */
    public operator fun unaryMinus(): NegativeMoney = NegativeMoney.fromTrustedMoney(money.negateUnchecked())

    public fun toNonNegativeMoney(): NonNegativeMoney = NonNegativeMoney.fromTrustedMoney(money)

    /** Ordering within one currency, as [Money.compare]. */
    context(raise: Raise<Money.ArithmeticError>)
    public fun compare(other: PositiveMoney): Int = money.compare(other.money)

    @Deprecated("Use the + operator.", ReplaceWith("this + other"))
    context(raise: Raise<Money.ArithmeticError>)
    public fun add(other: PositiveMoney): PositiveMoney = this + other

    @Deprecated("Use the * operator.", ReplaceWith("this * quantity"))
    context(raise: Raise<Money.ArithmeticError>)
    public fun multiply(quantity: PositiveInt): PositiveMoney = this * quantity

    @Deprecated("Use the unary - operator.", ReplaceWith("-this"))
    public fun negate(): NegativeMoney = -this

    /** As [Money.toString], such as `12.30 EUR`. */
    override fun toString(): String = money.toString()

    public companion object : ValueFactory<Money, Error, PositiveMoney> {
        /**
         * [Money.parser], then this type's own check, so text goes straight to [PositiveMoney].
         * Both an unusable amount and an unknown currency are reported.
         */
        public val parser: ValueFactory<Money.Text, NonEmptyList<ValidationError>, PositiveMoney> =
            Money.parser.andThen(mapError { nonEmptyListOf(it) })

        context(raise: Raise<Error>)
        override fun from(value: Money): PositiveMoney {
            raise.ensure(value.sign > 0) { Error.NonPositive(value) }
            return PositiveMoney(value)
        }

        internal fun fromTrustedMoney(value: Money): PositiveMoney = PositiveMoney(value)
    }
}
