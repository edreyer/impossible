package io.liquidsoftware.impossible.numeric

import arrow.core.raise.Raise
import arrow.core.raise.ensure
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import kotlin.jvm.JvmInline

/**
 * An integer in the inclusive range 0..[Long.MAX_VALUE], for counts where zero is valid,
 * such as stock on hand. Use [PositiveLong] where there must be at least one.
 */
@JvmInline
public value class NonNegativeLong private constructor(public val value: Long) : Comparable<NonNegativeLong> {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data class Negative(val value: Long) : Error
    }

    /** The sum exceeded [Long.MAX_VALUE]. */
    public data object Overflow : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)
    }

    override fun compareTo(other: NonNegativeLong): Int = value.compareTo(other.value)

    /** The sum of two non-negative integers is non-negative unless it overflows. */
    context(raise: Raise<Overflow>)
    public operator fun plus(other: NonNegativeLong): NonNegativeLong {
        val sum = value + other.value
        raise.ensure(sum >= 0) { Overflow }
        return NonNegativeLong(sum)
    }

    public fun toNonNegativeDecimal(): NonNegativeDecimal =
        NonNegativeDecimal.fromTrustedDecimal(Decimal.of(value))

    /** The number itself, such as `3`. */
    override fun toString(): String = value.toString()

    public companion object : ValueFactory<Long, Error, NonNegativeLong> {
        public val ZERO: NonNegativeLong = NonNegativeLong(0)

        /** Returns the wrapped [value], or raises [Error.Negative] if it is below zero. */
        context(raise: Raise<Error>)
        override fun from(value: Long): NonNegativeLong {
            raise.ensure(value >= 0) { Error.Negative(value) }
            return NonNegativeLong(value)
        }

        internal fun fromTrustedLong(value: Long): NonNegativeLong = NonNegativeLong(value)
    }
}
