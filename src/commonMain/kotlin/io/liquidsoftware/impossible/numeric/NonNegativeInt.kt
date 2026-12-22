package io.liquidsoftware.impossible.numeric

import arrow.core.raise.Raise
import arrow.core.raise.ensure
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import kotlin.jvm.JvmInline

/**
 * An integer in the inclusive range 0..[Int.MAX_VALUE], for counts where zero is valid,
 * such as stock on hand. Use [PositiveInt] where there must be at least one.
 */
@JvmInline
public value class NonNegativeInt private constructor(public val value: Int) : Comparable<NonNegativeInt> {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data class Negative(val value: Int) : Error
    }

    /** The sum exceeded [Int.MAX_VALUE]. */
    public data object Overflow : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)
    }

    override fun compareTo(other: NonNegativeInt): Int = value.compareTo(other.value)

    /** The sum of two non-negative integers is non-negative unless it overflows. */
    context(raise: Raise<Overflow>)
    public operator fun plus(other: NonNegativeInt): NonNegativeInt {
        val sum = value + other.value
        raise.ensure(sum >= 0) { Overflow }
        return NonNegativeInt(sum)
    }

    public fun toNonNegativeLong(): NonNegativeLong = NonNegativeLong.fromTrustedLong(value.toLong())

    public fun toNonNegativeDecimal(): NonNegativeDecimal =
        NonNegativeDecimal.fromTrustedDecimal(Decimal.of(value.toLong()))

    /** The number itself, such as `3`. */
    override fun toString(): String = value.toString()

    public companion object : ValueFactory<Int, Error, NonNegativeInt> {
        public val ZERO: NonNegativeInt = NonNegativeInt(0)

        /** Returns the wrapped [value], or raises [Error.Negative] if it is below zero. */
        context(raise: Raise<Error>)
        override fun from(value: Int): NonNegativeInt {
            raise.ensure(value >= 0) { Error.Negative(value) }
            return NonNegativeInt(value)
        }

        internal fun fromTrustedInt(value: Int): NonNegativeInt = NonNegativeInt(value)
    }
}
