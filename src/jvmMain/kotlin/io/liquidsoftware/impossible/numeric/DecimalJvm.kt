package io.liquidsoftware.impossible.numeric

import arrow.core.raise.Raise
import java.math.BigDecimal
import java.math.BigInteger

/** The same value and scale as a `java.math.BigDecimal`. */
public fun Decimal.toJavaBigDecimal(): BigDecimal = BigDecimal(BigInteger(unscaledText), scale)

/**
 * The same value and scale as a [Decimal]. A scale beyond [Decimal.MAX_SCALE] or more than
 * [Decimal.MAX_DIGITS] digits raises [Decimal.Error.OutOfRange].
 */
context(raise: Raise<Decimal.Error>)
public fun BigDecimal.toDecimal(): Decimal = Decimal.ofUnscaled(unscaledValue().toString(), scale().toLong())

public fun RoundingMode.toJavaRoundingMode(): java.math.RoundingMode = java.math.RoundingMode.valueOf(name)

public fun java.math.RoundingMode.toDecimalRoundingMode(): RoundingMode = RoundingMode.valueOf(name)
