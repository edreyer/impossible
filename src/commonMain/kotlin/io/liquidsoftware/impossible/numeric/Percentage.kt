package io.liquidsoftware.impossible.numeric

import arrow.core.raise.Raise
import arrow.core.raise.ensure
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory

/**
 * An exact percentage in the inclusive range 0..100, in whole percentage units:
 * 12.5 means 12.5%, not a ratio of 12.5. Preserves input scale without rounding;
 * equality, hashing, and ordering use numeric value. Growth rates outside this
 * range require a different consuming-domain type. The value may have at most 998
 * decimal places, so that [ratio] is always a [Decimal].
 */
public class Percentage private constructor(public val value: Decimal) : Comparable<Percentage> {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data class OutOfRange(val value: Decimal) : Error
    }

    /** The same value as a ratio, exactly: 12.5% is 0.125. */
    public val ratio: Decimal get() = value.hundredth()

    override fun compareTo(other: Percentage): Int = value.compareTo(other.value)

    override fun equals(other: Any?): Boolean =
        other is Percentage && value.compareTo(other.value) == 0

    override fun hashCode(): Int = value.numericHashCode()

    /** The number of percent itself, such as `12.5`. */
    override fun toString(): String = value.toString()

    public companion object : ValueFactory<Decimal, Error, Percentage> {
        private val maximum = Decimal.of(100)
        private const val MAX_PERCENT_SCALE = Decimal.MAX_SCALE - Decimal.PERCENT_DIGITS

        context(raise: Raise<Error>)
        override fun from(value: Decimal): Percentage {
            raise.ensure(value.sign >= 0 && value <= maximum && value.scale <= MAX_PERCENT_SCALE) {
                Error.OutOfRange(value)
            }
            return Percentage(value)
        }
    }
}
