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

/** [Money] strictly less than zero, such as a refund, credit, or adjustment. */
@JvmInline
public value class NegativeMoney private constructor(public val money: Money) {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data class NonNegative(val money: Money) : Error
    }

    /** The sum of two negative amounts is negative; fails only on currency mismatch or overflow. */
    context(raise: Raise<Money.ArithmeticError>)
    public operator fun plus(other: NegativeMoney): NegativeMoney = NegativeMoney(money + other.money)

    context(raise: Raise<Money.ArithmeticError>)
    public operator fun times(quantity: PositiveInt): NegativeMoney = NegativeMoney(money * quantity)

    /** The positive magnitude; fails with [Money.ArithmeticError.Overflow] only for [Long.MIN_VALUE] minor units. */
    context(raise: Raise<Money.ArithmeticError>)
    public operator fun unaryMinus(): PositiveMoney = PositiveMoney.fromTrustedMoney(-money)

    /** Ordering within one currency, as [Money.compare]. */
    context(raise: Raise<Money.ArithmeticError>)
    public fun compare(other: NegativeMoney): Int = money.compare(other.money)

    @Deprecated("Use the + operator.", ReplaceWith("this + other"))
    context(raise: Raise<Money.ArithmeticError>)
    public fun add(other: NegativeMoney): NegativeMoney = this + other

    @Deprecated("Use the * operator.", ReplaceWith("this * quantity"))
    context(raise: Raise<Money.ArithmeticError>)
    public fun multiply(quantity: PositiveInt): NegativeMoney = this * quantity

    @Deprecated("Use the unary - operator.", ReplaceWith("-this"))
    context(raise: Raise<Money.ArithmeticError>)
    public fun negate(): PositiveMoney = -this

    /** As [Money.toString], such as `-12.30 EUR`. */
    override fun toString(): String = money.toString()

    public companion object : ValueFactory<Money, Error, NegativeMoney> {
        /**
         * [Money.parser], then this type's own check, so text goes straight to [NegativeMoney].
         * Both an unusable amount and an unknown currency are reported.
         */
        public val parser: ValueFactory<Money.Text, NonEmptyList<ValidationError>, NegativeMoney> =
            Money.parser.andThen(mapError { nonEmptyListOf(it) })

        context(raise: Raise<Error>)
        override fun from(value: Money): NegativeMoney {
            raise.ensure(value.sign < 0) { Error.NonNegative(value) }
            return NegativeMoney(value)
        }

        internal fun fromTrustedMoney(value: Money): NegativeMoney = NegativeMoney(value)
    }
}
