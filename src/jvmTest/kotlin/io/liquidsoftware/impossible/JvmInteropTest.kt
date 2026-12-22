package io.liquidsoftware.impossible

import arrow.core.Either
import arrow.core.raise.either
import io.liquidsoftware.impossible.money.Currency
import io.liquidsoftware.impossible.money.toJavaCurrencyOrNull
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.RoundingMode
import io.liquidsoftware.impossible.numeric.toDecimal
import io.liquidsoftware.impossible.numeric.toDecimalRoundingMode
import io.liquidsoftware.impossible.numeric.toJavaBigDecimal
import io.liquidsoftware.impossible.numeric.toJavaRoundingMode
import io.liquidsoftware.impossible.time.DateRange
import io.liquidsoftware.impossible.web.HttpUrl
import io.liquidsoftware.impossible.web.toJavaUri
import kotlinx.datetime.LocalDate
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class JvmInteropTest {
    @Test
    fun `decimals convert to and from BigDecimal without losing scale`() {
        for (raw in listOf("0", "0.00", "-12.30", "1E+4", "123456789012345678901234567890.5")) {
            assertEquals(BigDecimal(raw), Decimal.fromTrusted(raw).toJavaBigDecimal())
            assertEquals(
                Either.Right(Decimal.fromTrusted(raw)),
                either<Decimal.Error, Decimal> {
                    BigDecimal(raw).toDecimal()
                },
            )
        }
        val largest = BigDecimal(BigInteger.TEN, -Decimal.MAX_SCALE)
        assertEquals(Either.Right(largest), either<Decimal.Error, BigDecimal> { largest.toDecimal().toJavaBigDecimal() })
        for (mode in RoundingMode.entries) assertEquals(mode, mode.toJavaRoundingMode().toDecimalRoundingMode())
    }

    @Test
    fun `currencies and urls convert to their JDK types`() {
        val usd = assertIs<Either.Right<Currency>>(either { Currency.from("USD") }).value
        assertEquals(java.util.Currency.getInstance("USD"), usd.toJavaCurrencyOrNull())
        val url = assertIs<Either.Right<HttpUrl>>(either { HttpUrl.from("https://example.com/a?b#c") }).value
        assertEquals(URI("https://example.com/a?b#c"), url.toJavaUri())
    }

    @Test
    fun `ranges count more than Int max days on the JVM`() {
        val start = LocalDate.fromEpochDays(0L)
        val end = LocalDate.fromEpochDays(Int.MAX_VALUE.toLong() + 1)
        assertEquals(Int.MAX_VALUE.toLong() + 2, DateRange.fromTrusted(DateRange.Input(start, end)).days)
    }
}
