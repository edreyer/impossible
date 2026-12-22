package io.liquidsoftware.impossible.money

import arrow.core.Either
import arrow.core.raise.either
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CurrencyTest {
    @Test
    fun `accepts ISO codes that have a minor unit`() {
        for (raw in listOf("USD", "EUR", "JPY", "KWD", "XOF")) {
            assertEquals(raw, assertIs<Either.Right<Currency>>(either { Currency.from(raw) }).value.code)
        }
    }

    @Test
    fun `rejects unsupported codes without trimming or changing case`() {
        for (raw in listOf("", "usd", " USD", "USD ", "ZZZ", "US", "USDD", "XAU", "XDR", "XXX")) {
            val result: Either<Currency.Error, Currency> = either { Currency.from(raw) }
            assertEquals(Either.Left(Currency.Error.UnsupportedCode(raw)), result)
        }
    }

    @Test
    fun `currency values behave as collection keys`() {
        val result = either {
            val usd = Currency.from("USD")
            assertEquals(2, setOf(usd, Currency.from("USD"), Currency.from("EUR")).size)
            assertEquals("dollar", mapOf(usd to "dollar")[Currency.from("USD")])
        }
        assertEquals(Either.Right(Unit), result)
    }

    @Test
    fun `the named currencies are the codes they are named after`() {
        val named = mapOf(
            "USD" to Currency.USD, "EUR" to Currency.EUR, "JPY" to Currency.JPY, "GBP" to Currency.GBP,
            "CNY" to Currency.CNY, "CHF" to Currency.CHF, "AUD" to Currency.AUD, "CAD" to Currency.CAD,
            "HKD" to Currency.HKD, "SGD" to Currency.SGD,
        )
        for ((code, currency) in named) {
            assertEquals(Either.Right(currency), either<Currency.Error, Currency> { Currency.from(code) })
            assertEquals(if (code == "JPY") 0 else 2, currency.minorUnits, code)
        }
    }
}
