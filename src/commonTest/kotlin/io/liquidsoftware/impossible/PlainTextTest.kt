package io.liquidsoftware.impossible

import arrow.core.nonEmptyListOf
import io.liquidsoftware.impossible.collections.BoundedList
import io.liquidsoftware.impossible.collections.UniqueList
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.contact.Phone
import io.liquidsoftware.impossible.identity.TypedId
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.locale.LanguageTag
import io.liquidsoftware.impossible.money.Currency
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.money.NegativeMoney
import io.liquidsoftware.impossible.money.NonNegativeMoney
import io.liquidsoftware.impossible.money.PositiveMoney
import io.liquidsoftware.impossible.numeric.BoundedInt
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.NegativeDecimal
import io.liquidsoftware.impossible.numeric.NonNegativeDecimal
import io.liquidsoftware.impossible.numeric.NonNegativeInt
import io.liquidsoftware.impossible.numeric.NonNegativeLong
import io.liquidsoftware.impossible.numeric.Percentage
import io.liquidsoftware.impossible.numeric.PositiveDecimal
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.numeric.PositiveLong
import io.liquidsoftware.impossible.text.NonBlankString
import io.liquidsoftware.impossible.text.Slug
import io.liquidsoftware.impossible.time.PositiveDuration
import io.liquidsoftware.impossible.time.TimeZoneId
import io.liquidsoftware.impossible.web.DomainName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/** A value prints as the value, so it can go straight into a message or a template. */
class PlainTextTest {
    private data class Line(val product: NonBlankString, val quantity: PositiveInt, val price: PositiveMoney)

    @Test
    fun `text and identity types print their text`() {
        val id = "6f1c2c4e-8b1d-4a8e-9f6a-0c2b1e3d4f5a"
        assertEquals("Dune", NonBlankString.fromTrusted("Dune").toString())
        assertEquals("the-fifth-season", Slug.fromTrusted("the-fifth-season").toString())
        assertEquals("ada@example.com", Email.fromTrusted("ada@example.com").toString())
        assertEquals("+31201234567", Phone.fromTrusted("+31201234567").toString())
        assertEquals("NL", CountryCode.fromTrusted("NL").toString())
        assertEquals("en-GB", LanguageTag.fromTrusted("en-GB").toString())
        assertEquals("example.com", DomainName.fromTrusted("example.com").toString())
        assertEquals("Europe/Amsterdam", TimeZoneId.fromTrusted("Europe/Amsterdam").toString())
        assertEquals(id, TypedId.factory<Unit>().fromTrusted(id).toString())
    }

    @Test
    fun `numeric types print their number`() {
        assertEquals("3", PositiveInt.fromTrusted(3).toString())
        assertEquals("3", PositiveLong.fromTrusted(3).toString())
        assertEquals("0", NonNegativeInt.ZERO.toString())
        assertEquals("0", NonNegativeLong.ZERO.toString())
        assertEquals("7", BoundedInt.factory(1..10).fromTrusted(7).toString())
        assertEquals("1.50", PositiveDecimal.fromTrusted(Decimal.fromTrusted("1.50")).toString())
        assertEquals("0.0", NonNegativeDecimal.fromTrusted(Decimal.fromTrusted("0.0")).toString())
        assertEquals("-1.5", NegativeDecimal.fromTrusted(Decimal.fromTrusted("-1.5")).toString())
        assertEquals("12.5", Percentage.fromTrusted(Decimal.fromTrusted("12.5")).toString())
        assertEquals("1h 30m", PositiveDuration.fromTrusted(90.minutes).toString())
    }

    @Test
    fun `money prints the amount and the currency`() {
        val price = Money.ofMinor(1230, Currency.EUR)
        assertEquals("EUR", Currency.EUR.toString())
        assertEquals("12.30 EUR", price.toString())
        assertEquals("12.30 EUR", PositiveMoney.fromTrusted(price).toString())
        assertEquals("12.30 EUR", NonNegativeMoney.fromTrusted(price).toString())
        assertEquals("-12.30 EUR", (-PositiveMoney.fromTrusted(price)).toString())
        assertEquals("-5 JPY", NegativeMoney.fromTrusted(Money.ofMinor(-5, Currency.JPY)).toString())
    }

    @Test
    fun `lists and composites print their parts plainly`() {
        assertEquals("[1, 2]", BoundedList.factory<Int>(1..3).fromTrusted(listOf(1, 2)).toString())
        assertEquals("[1, 2]", UniqueList.factory<Int>().fromTrusted(listOf(1, 2)).toString())
        val line = Line(
            NonBlankString.fromTrusted("Dune"),
            PositiveInt.fromTrusted(2),
            PositiveMoney.parser.fromTrusted(Money.Text("12.30", "EUR")),
        )
        assertEquals("[Line(product=Dune, quantity=2, price=12.30 EUR)]", nonEmptyListOf(line).toList().toString())
    }
}
