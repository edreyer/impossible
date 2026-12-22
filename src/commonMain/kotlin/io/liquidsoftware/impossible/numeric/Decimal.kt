// Digit ranges and exponent thresholds follow java.math.BigDecimal and read best inline.
@file:Suppress("MagicNumber")

package io.liquidsoftware.impossible.numeric

import arrow.core.raise.Raise
import arrow.core.raise.ensure
import com.ionspin.kotlin.bignum.integer.BigInteger
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.fromOrNull

/**
 * An immutable, arbitrary-precision decimal: an unscaled integer and a [scale], so the
 * value is `unscaled × 10^-scale`. It behaves like `java.math.BigDecimal` on every
 * platform: [equals] and [hashCode] include scale (1.0 is not 1.00), while [compareTo]
 * is numeric. Operations never round implicitly; [divide] and [setScale] take an
 * explicit [RoundingMode].
 *
 * Every value has a scale from -[MAX_SCALE] to [MAX_SCALE], so short hostile text such as
 * `1E+2000000000` is rejected when it is read and can never expand into gigabytes later.
 * Text and `BigDecimal` values with more than [MAX_DIGITS] digits are rejected as well.
 * That also makes addition and subtraction always succeed. The other operations raise
 * [ArithmeticError] on division by zero, a result scale outside that range, or when
 * [RoundingMode.UNNECESSARY] would have to round.
 */
public class Decimal private constructor(
    internal val unscaled: BigInteger,
    public val scale: Int,
) : Comparable<Decimal> {
    /** -1, 0 or 1 for negative, zero or positive values. */
    public val sign: Int get() = unscaled.signum()

    /** The number of digits in the unscaled value; 1 for zero. */
    public val precision: Int get() = unscaledDigits.length

    private val unscaledDigits: String by lazy { digitsOf(unscaled.abs()) }

    /** The unscaled value with its sign, such as "-1234". */
    internal val unscaledText: String get() = if (sign < 0) "-$unscaledDigits" else unscaledDigits

    /** The exponent of the leading digit in scientific notation. */
    private val adjustedExponent: Long get() = precision.toLong() - 1 - scale

    /** Failures of exact arithmetic and explicit rounding. */
    public sealed interface ArithmeticError : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data object DivisionByZero : ArithmeticError

        /** The result needs a scale outside -[MAX_SCALE]..[MAX_SCALE]. */
        public data object ScaleOverflow : ArithmeticError
        public data object RoundingRequired : ArithmeticError
    }

    public operator fun plus(other: Decimal): Decimal = when {
        scale == other.scale -> Decimal(unscaled + other.unscaled, scale)
        scale < other.scale -> Decimal(upscale(other.scale) + other.unscaled, other.scale)
        else -> Decimal(unscaled + other.upscale(scale), scale)
    }

    public operator fun minus(other: Decimal): Decimal = this + (-other)

    context(raise: Raise<ArithmeticError>)
    public operator fun times(other: Decimal): Decimal {
        val resultScale = checkScale(scale.toLong() + other.scale, isZero = sign == 0 || other.sign == 0)
        return Decimal(unscaled * other.unscaled, resultScale)
    }

    public operator fun unaryMinus(): Decimal = Decimal(unscaled.negate(), scale)

    /** This value divided by 10^[places], exactly; only the scale changes. */
    context(raise: Raise<ArithmeticError>)
    public fun movePointLeft(places: Int): Decimal =
        Decimal(unscaled, checkScale(scale.toLong() + places, isZero = sign == 0))

    /** This value divided by 100, for a [Percentage] whose scale leaves room for two more digits. */
    internal fun hundredth(): Decimal = Decimal(unscaled, scale + PERCENT_DIGITS)

    public fun abs(): Decimal = if (sign < 0) -this else this

    /** Divides and rounds the quotient to [scale] digits after the point. */
    context(raise: Raise<ArithmeticError>)
    public fun divide(divisor: Decimal, scale: Int, roundingMode: RoundingMode): Decimal {
        raise.ensure(divisor.sign != 0) { ArithmeticError.DivisionByZero }
        raise.ensure(scale in scales) { ArithmeticError.ScaleOverflow }
        // quotient = unscaled * 10^shift / divisor.unscaled, rounded to an integer.
        val shift = scale - this.scale + divisor.scale
        val quotient = if (shift >= 0) {
            roundedQuotient(unscaled * powerOfTen(shift), divisor.unscaled, roundingMode)
        } else {
            roundedQuotient(unscaled, divisor.unscaled * powerOfTen(-shift), roundingMode)
        }
        return Decimal(quotient, scale)
    }

    /** Returns this value with [scale] digits after the point, rounding only as [roundingMode] allows. */
    context(raise: Raise<ArithmeticError>)
    public fun setScale(scale: Int, roundingMode: RoundingMode): Decimal {
        raise.ensure(scale in scales) { ArithmeticError.ScaleOverflow }
        return when {
            scale == this.scale -> this
            scale > this.scale -> Decimal(upscale(scale), scale)
            else -> Decimal(roundedQuotient(unscaled, powerOfTen(this.scale - scale), roundingMode), scale)
        }
    }

    override fun compareTo(other: Decimal): Int {
        if (sign != other.sign) return sign.compareTo(other.sign)
        if (sign == 0) return 0
        val magnitude = adjustedExponent.compareTo(other.adjustedExponent).takeIf { it != 0 }
            ?: compareSignificands(other)
        return sign * magnitude
    }

    // Equal leading exponents align the first digits. Compare with implicit trailing
    // zeros so different scales need no arithmetic.
    private fun compareSignificands(other: Decimal): Int {
        val left = unscaledDigits
        val right = other.unscaledDigits
        for (index in 0 until maxOf(left.length, right.length)) {
            val a = left.getOrNull(index) ?: '0'
            val b = right.getOrNull(index) ?: '0'
            if (a != b) return if (a < b) -1 else 1
        }
        return 0
    }

    override fun equals(other: Any?): Boolean =
        other is Decimal && scale == other.scale && unscaled == other.unscaled

    override fun hashCode(): Int = 31 * unscaledText.hashCode() + scale

    /** The same text as `java.math.BigDecimal.toString()`, using scientific notation for extreme scales. */
    override fun toString(): String {
        val adjusted = adjustedExponent
        if (scale >= 0 && adjusted >= -6) return toPlainString()
        val digits = unscaledDigits
        return buildString {
            if (sign < 0) append('-')
            append(digits[0])
            if (digits.length > 1) append('.').append(digits, 1, digits.length)
            append('E')
            if (adjusted > 0) append('+')
            append(adjusted)
        }
    }

    /** The value without an exponent, like `java.math.BigDecimal.toPlainString()`. */
    public fun toPlainString(): String {
        if (scale < 0) {
            if (sign == 0) return "0"
            return unscaledText + "0".repeat(-scale)
        }
        if (scale == 0) return unscaledText
        val digits = unscaledDigits.padStart(scale + 1, '0')
        val point = digits.length - scale
        return buildString {
            if (sign < 0) append('-')
            append(digits, 0, point).append('.').append(digits, point, digits.length)
        }
    }

    /** The unscaled value as a [Long], or null when it does not fit. */
    internal fun unscaledLongOrNull(): Long? =
        if (unscaled in longRange) unscaled.longValue(exactRequired = true) else null

    /** A scale-independent hash matching numeric comparison, including extreme scales. */
    internal fun numericHashCode(): Int {
        if (sign == 0) return 0
        val digits = unscaledText
        val significant = digits.trimEnd('0')
        val normalizedScale = scale.toLong() - (digits.length - significant.length)
        return 31 * significant.hashCode() + normalizedScale.hashCode()
    }

    private fun upscale(newScale: Int): BigInteger = unscaled * powerOfTen(newScale - scale)

    /** Why text is not a decimal. */
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        public data object InvalidFormat : Error

        /** The number has more decimal places or a larger exponent than [MAX_SCALE] allows, or more than [MAX_DIGITS] digits. */
        public data object OutOfRange : Error
    }

    public companion object : ValueFactory<String, Error, Decimal> {
        /** The most digits after the point, and the most zeros an exponent may add before it. */
        public const val MAX_SCALE: Int = 1_000

        /** The most digits a number may have when it is read: all those between 10^[MAX_SCALE] and 10^-[MAX_SCALE]. */
        public const val MAX_DIGITS: Int = 2 * MAX_SCALE + 1

        /** A percentage has two fewer digits after the point than its ratio. */
        internal const val PERCENT_DIGITS: Int = 2

        /** Any number of this many digits fits a [Long]. */
        private const val LONG_DIGITS = 18

        private val scales = -MAX_SCALE..MAX_SCALE
        private val longRange = BigInteger.fromLong(Long.MIN_VALUE)..BigInteger.fromLong(Long.MAX_VALUE)

        public val ZERO: Decimal = Decimal(BigInteger.ZERO, 0)
        public val ONE: Decimal = Decimal(BigInteger.ONE, 0)

        /** [value] with scale 0. */
        public fun of(value: Long): Decimal = Decimal(BigInteger.fromLong(value), 0)

        /**
         * `unscaled × 10^-scale`, so `of(1234, 2)` is 12.34. The scale is programmer
         * configuration: one outside -[MAX_SCALE]..[MAX_SCALE] throws [IllegalArgumentException].
         */
        public fun of(unscaled: Long, scale: Int): Decimal {
            require(scale in scales) { "Scale must be in $scales: $scale" }
            return Decimal(BigInteger.fromLong(unscaled), scale)
        }

        /** The value of [text] read as [parse] does, or null when it is not a decimal within range. */
        public fun parseOrNull(text: String): Decimal? = fromOrNull(text)

        /**
         * Parses `java.math.BigDecimal` syntax: an optional sign, digits with an optional
         * point, and an optional exponent (`-12.30`, `1E+4`, `.5`). Digits must be ASCII.
         * Whitespace, `NaN` and `Infinity` raise [Error.InvalidFormat], and a scale outside
         * -[MAX_SCALE]..[MAX_SCALE] or more than [MAX_DIGITS] digits raises [Error.OutOfRange].
         * Leading zeros do not count.
         */
        context(raise: Raise<Error>)
        public fun parse(text: String): Decimal {
            var index = 0
            val negative = text.startsWith('-')
            if (negative || text.startsWith('+')) index++
            val digits = StringBuilder()
            var fractionDigits = 0
            var seenPoint = false
            while (index < text.length) {
                val char = text[index]
                when {
                    char in '0'..'9' -> {
                        digits.append(char)
                        if (seenPoint) fractionDigits++
                    }
                    char == '.' && !seenPoint -> seenPoint = true
                    else -> break
                }
                index++
            }
            raise.ensure(digits.isNotEmpty()) { Error.InvalidFormat }
            val exponent = if (index < text.length) parseExponent(text, index) else 0L
            return ofUnscaled((if (negative) "-" else "") + digits, fractionDigits - exponent)
        }

        context(raise: Raise<Error>)
        override fun from(value: String): Decimal = parse(value)

        /** Builds a value from a base-10 unscaled integer such as "-1234". */
        context(raise: Raise<Error>)
        internal fun ofUnscaled(digits: String, scale: Long): Decimal {
            raise.ensure(scale in scales) { Error.OutOfRange }
            val negative = digits.startsWith('-')
            val magnitude = digits.trimStart('-', '+').trimStart('0')
            raise.ensure(magnitude.length <= MAX_DIGITS) { Error.OutOfRange }
            val unscaled = when {
                magnitude.isEmpty() -> BigInteger.ZERO
                negative -> BigInteger.parseString("-$magnitude", 10)
                else -> BigInteger.parseString(magnitude, 10)
            }
            return Decimal(unscaled, scale.toInt())
        }

        /** Reads `e` or `E`, an optional sign and digits, from [start] to the end of [text]. */
        context(raise: Raise<Error>)
        private fun parseExponent(text: String, start: Int): Long {
            raise.ensure(text[start] == 'e' || text[start] == 'E') { Error.InvalidFormat }
            var index = start + 1
            val negative = index < text.length && text[index] == '-'
            if (index < text.length && (text[index] == '-' || text[index] == '+')) index++
            raise.ensure(index < text.length) { Error.InvalidFormat }
            var value = 0L
            while (index < text.length) {
                val char = text[index++]
                raise.ensure(char in '0'..'9') { Error.InvalidFormat }
                // Stop growing once no fraction can bring the scale back into range.
                if (value <= Int.MAX_VALUE) value = value * 10 + (char - '0')
            }
            return if (negative) -value else value
        }

        /**
         * The digits of [magnitude], which is not negative. `BigInteger.toString` takes time that
         * grows with the cube of the length, so this halves the number until each part fits a [Long].
         */
        private fun digitsOf(magnitude: BigInteger): String {
            if (magnitude in longRange) return magnitude.longValue(exactRequired = true).toString()
            // powers[i] is 10^(LONG_DIGITS * 2^i), up to the first one larger than the number.
            val powers = mutableListOf(powerOfTen(LONG_DIGITS))
            while (powers.last() <= magnitude) powers += powers.last() * powers.last()
            return buildString { appendDigits(magnitude, powers, powers.lastIndex) }.trimStart('0')
        }

        /** Appends [value], which is less than `powers[level]`, padded with zeros to the length of that power. */
        private fun StringBuilder.appendDigits(value: BigInteger, powers: List<BigInteger>, level: Int) {
            if (level == 0) {
                append(value.longValue(exactRequired = true).toString().padStart(LONG_DIGITS, '0'))
            } else {
                val (high, low) = value.divideAndRemainder(powers[level - 1])
                appendDigits(high, powers, level - 1)
                appendDigits(low, powers, level - 1)
            }
        }

        /** 10^[exponent]; aligning two scales in range never needs more than a few thousand digits. */
        private fun powerOfTen(exponent: Int): BigInteger = BigInteger.TEN.pow(exponent)

        /** The scale of a product or shift; zero keeps the nearest scale in range. */
        context(raise: Raise<ArithmeticError>)
        private fun checkScale(scale: Long, isZero: Boolean): Int = when {
            scale in scales -> scale.toInt()
            isZero -> if (scale > 0) MAX_SCALE else -MAX_SCALE
            else -> raise.raise(ArithmeticError.ScaleOverflow)
        }

        private val two = BigInteger.fromInt(2)

        /** Integer division rounded by [mode]. */
        context(raise: Raise<ArithmeticError>)
        private fun roundedQuotient(numerator: BigInteger, divisor: BigInteger, mode: RoundingMode): BigInteger {
            val (quotient, remainder) = numerator.divideAndRemainder(divisor)
            if (remainder.isZero()) return quotient
            val direction = numerator.signum() * divisor.signum()
            val half = (remainder.abs() * two).compareTo(divisor.abs())
            return if (roundsAway(mode, direction, half, quotientIsOdd = !quotient.remainder(two).isZero())) {
                quotient + BigInteger.fromInt(direction)
            } else {
                quotient
            }
        }

        /**
         * Whether an inexact quotient moves one unit away from zero. [direction] is the sign of
         * the exact result and [half] compares twice the remainder with the divisor.
         */
        context(raise: Raise<ArithmeticError>)
        private fun roundsAway(mode: RoundingMode, direction: Int, half: Int, quotientIsOdd: Boolean): Boolean =
            when (mode) {
                RoundingMode.UP -> true
                RoundingMode.DOWN -> false
                RoundingMode.CEILING -> direction > 0
                RoundingMode.FLOOR -> direction < 0
                RoundingMode.HALF_UP -> half >= 0
                RoundingMode.HALF_DOWN -> half > 0
                RoundingMode.HALF_EVEN -> half > 0 || (half == 0 && quotientIsOdd)
                RoundingMode.UNNECESSARY -> raise.raise(ArithmeticError.RoundingRequired)
            }
    }
}

/** How [Decimal.divide] and [Decimal.setScale] discard digits, with `java.math.RoundingMode` semantics. */
public enum class RoundingMode { UP, DOWN, CEILING, FLOOR, HALF_UP, HALF_DOWN, HALF_EVEN, UNNECESSARY }
