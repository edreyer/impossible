package io.liquidsoftware.impossible.testing

import arrow.core.Either
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.contact.Phone
import io.liquidsoftware.impossible.geo.GeoPoint
import io.liquidsoftware.impossible.identity.TypedId
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.locale.LanguageTag
import io.liquidsoftware.impossible.money.Currency
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.NonNegativeInt
import io.liquidsoftware.impossible.numeric.NonNegativeLong
import io.liquidsoftware.impossible.numeric.Percentage
import io.liquidsoftware.impossible.numeric.PositiveDecimal
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.numeric.PositiveLong
import io.liquidsoftware.impossible.text.NonBlankString
import io.liquidsoftware.impossible.text.Secret
import io.liquidsoftware.impossible.text.Slug
import io.liquidsoftware.impossible.time.DateRange
import io.liquidsoftware.impossible.time.TimeWindow
import io.liquidsoftware.impossible.time.TimeZoneId
import io.liquidsoftware.impossible.web.DomainName
import io.liquidsoftware.impossible.web.HttpUrl
import io.liquidsoftware.impossible.web.IpAddress
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Rendering a valid value and parsing it again gives back an equal value, with the same
 * hash and, where the type preserves input, the same text.
 */
class RoundTripLawsTest {
    private fun <A> assertRoundTrip(original: A, reparsed: Either<*, A>) {
        assertEquals(Either.Right(original), reparsed)
        assertEquals(original.hashCode(), reparsed.getOrNull().hashCode())
    }

    @Test
    fun `text types preserve their input exactly`() = runTest {
        forAll(NonBlankString.arb()) { assertRoundTrip(it, attempt { NonBlankString.from(it.value) }) }
        forAll(Slug.arb()) { assertRoundTrip(it, attempt { Slug.from(it.value) }) }
        forAll(Secret.arb()) { assertRoundTrip(it, attempt { Secret.from(it.reveal()) }) }
    }

    @Test
    fun `contact and locale types preserve their input exactly`() = runTest {
        forAll(Email.arb()) { assertRoundTrip(it, attempt { Email.from(it.value) }) }
        forAll(Phone.arb()) { assertRoundTrip(it, attempt { Phone.from(it.value) }) }
        forAll(CountryCode.arb()) { assertRoundTrip(it, attempt { CountryCode.from(it.value) }) }
        forAll(LanguageTag.arb()) { assertRoundTrip(it, attempt { LanguageTag.from(it.value) }) }
        forAll(Currency.arb()) { assertRoundTrip(it, attempt { Currency.from(it.code) }) }
    }

    @Test
    fun `network types survive rendering and reparsing`() = runTest {
        forAll(DomainName.arb()) { assertRoundTrip(it, attempt { DomainName.from(it.value) }) }
        forAll(HttpUrl.arb()) { assertRoundTrip(it, attempt { HttpUrl.from(it.value) }) }
        forAll(IpAddress.arb()) { assertRoundTrip(it, attempt { IpAddress.from(it.toString()) }) }
    }

    @Test
    fun `identifiers and time zones survive rendering and reparsing`() = runTest {
        forAll(TypedId.arb<Unit>()) {
            assertRoundTrip(it, attempt { TypedId.factory<Unit>().from(it.value.toString()) })
        }
        forAll(TimeZoneId.arb()) { assertRoundTrip(it, attempt { TimeZoneId.from(it.value) }) }
    }

    @Test
    fun `decimal text round trips exactly including scale`() = runTest {
        forAll(Decimal.arb()) { decimal ->
            assertRoundTrip(decimal, attempt { Decimal.parse(decimal.toString()) })
            assertEquals(0, valid { Decimal.parse(decimal.toPlainString()) }.compareTo(decimal))
        }
    }

    @Test
    fun `numeric refinements accept their own values`() = runTest {
        forAll(PositiveInt.arb()) { assertRoundTrip(it, attempt { PositiveInt.from(it.value) }) }
        forAll(NonNegativeInt.arb()) { assertRoundTrip(it, attempt { NonNegativeInt.from(it.value) }) }
        forAll(PositiveLong.arb()) { assertRoundTrip(it, attempt { PositiveLong.from(it.value) }) }
        forAll(NonNegativeLong.arb()) { assertRoundTrip(it, attempt { NonNegativeLong.from(it.value) }) }
        forAll(PositiveDecimal.arb()) { assertRoundTrip(it, attempt { PositiveDecimal.from(it.value) }) }
        forAll(Percentage.arb()) { assertRoundTrip(it, attempt { Percentage.from(it.value) }) }
    }

    @Test
    fun `money round trips through both its factory and its text parser`() = runTest {
        forAll(Money.arb()) { money ->
            assertRoundTrip(money, attempt { Money.from(Money.Input(money.amount, money.currency.code)) })
            assertRoundTrip(
                money,
                attempt { Money.parser.from(Money.Text(money.amount.toPlainString(), money.currency.code)) },
            )
        }
    }

    @Test
    fun `composite inputs round trip`() = runTest {
        forAll(GeoPoint.arb()) {
            assertRoundTrip(it, attempt { GeoPoint.from(GeoPoint.Input(it.latitude, it.longitude)) })
        }
        forAll(DateRange.arb()) {
            assertRoundTrip(it, attempt { DateRange.from(DateRange.Input(it.start, it.endInclusive)) })
        }
        forAll(TimeWindow.arb()) {
            assertRoundTrip(it, attempt { TimeWindow.from(TimeWindow.Input(it.start, it.endExclusive)) })
        }
    }
}
