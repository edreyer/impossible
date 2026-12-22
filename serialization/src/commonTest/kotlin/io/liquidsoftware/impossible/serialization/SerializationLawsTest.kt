package io.liquidsoftware.impossible.serialization

import arrow.core.raise.either
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.collections.BoundedList
import io.liquidsoftware.impossible.collections.UniqueList
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.contact.Phone
import io.liquidsoftware.impossible.fromTrusted
import io.liquidsoftware.impossible.geo.GeoPoint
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
import io.liquidsoftware.impossible.testing.arb
import io.liquidsoftware.impossible.testing.untrustedText
import io.liquidsoftware.impossible.text.NonBlankString
import io.liquidsoftware.impossible.text.Secret
import io.liquidsoftware.impossible.text.Slug
import io.liquidsoftware.impossible.time.DateRange
import io.liquidsoftware.impossible.time.PositiveDuration
import io.liquidsoftware.impossible.time.TimeWindow
import io.liquidsoftware.impossible.time.TimeZoneId
import io.liquidsoftware.impossible.web.DomainName
import io.liquidsoftware.impossible.web.HttpUrl
import io.liquidsoftware.impossible.web.IpAddress
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.fail

/** Every serializer writes what it reads, and reads any input without an unexpected exception. */
class SerializationLawsTest {
    private val json = Json

    @OptIn(ExperimentalKotest::class)
    private suspend fun <A> roundTrips(serializer: KSerializer<A>, arb: Arb<A>, iterations: Int = 200) {
        checkAll(PropTestConfig(seed = 20_261_011L, iterations = iterations), arb) { value ->
            val text = json.encodeToString(serializer, value)
            assertEquals(value, json.decodeFromString(serializer, text), text)
        }
    }

    @OptIn(ExperimentalKotest::class)
    private suspend fun <A> neverThrowsUnexpectedly(serializer: KSerializer<A>) {
        val texts = Arb.choice(Arb.untrustedText(), Arb.string(0..20))
        checkAll(PropTestConfig(seed = 20_261_011L, iterations = 200), texts) { text ->
            val encoded = json.encodeToString(String.serializer(), text)
            try {
                val _ = json.decodeFromString(serializer, encoded)
            } catch (invalid: InvalidValueException) {
                val result = either { json.decodeValidated(serializer, encoded) }
                val failure = assertIs<DecodingError.InvalidValue>(result.leftOrNull())
                assertEquals(invalid.messages, failure.messages)
            } catch (e: Throwable) {
                fail("${serializer.descriptor.serialName} threw ${e::class.simpleName} instead of InvalidValueException")
            }
        }
    }

    @Test
    fun `text contact and locale values round trip`() = runTest {
        roundTrips(NonBlankStringSerializer, NonBlankString.arb())
        roundTrips(SlugSerializer, Slug.arb())
        roundTrips(EmailSerializer, Email.arb())
        roundTrips(PhoneSerializer, Phone.arb())
        roundTrips(CountryCodeSerializer, CountryCode.arb())
        roundTrips(LanguageTagSerializer, LanguageTag.arb())
        roundTrips(TypedIdSerializer<Unit>(), TypedId.arb())
    }

    @Test
    fun `numeric values round trip exactly`() = runTest {
        roundTrips(DecimalSerializer, Decimal.arb())
        roundTrips(PositiveIntSerializer, PositiveInt.arb())
        roundTrips(NonNegativeIntSerializer, NonNegativeInt.arb())
        roundTrips(PositiveLongSerializer, PositiveLong.arb())
        roundTrips(NonNegativeLongSerializer, NonNegativeLong.arb())
        roundTrips(PositiveDecimalSerializer, PositiveDecimal.arb())
        roundTrips(NonNegativeDecimalSerializer, NonNegativeDecimal.arb())
        roundTrips(NegativeDecimalSerializer, NegativeDecimal.arb())
        roundTrips(PercentageSerializer, Percentage.arb())
        roundTrips(BoundedIntSerializer(-3..7), BoundedInt.arb(-3..7))
    }

    @Test
    fun `money values round trip`() = runTest {
        roundTrips(CurrencySerializer, Currency.arb())
        roundTrips(MoneySerializer, Money.arb())
        roundTrips(PositiveMoneySerializer, PositiveMoney.arb())
        roundTrips(NonNegativeMoneySerializer, NonNegativeMoney.arb())
        roundTrips(NegativeMoneySerializer, NegativeMoney.arb())
    }

    @Test
    fun `time web geo and collection values round trip`() = runTest {
        roundTrips(DateRangeSerializer, DateRange.arb())
        roundTrips(TimeWindowSerializer, TimeWindow.arb())
        roundTrips(PositiveDurationSerializer, PositiveDuration.arb())
        roundTrips(TimeZoneIdSerializer, TimeZoneId.arb())
        roundTrips(DomainNameSerializer, DomainName.arb())
        roundTrips(HttpUrlSerializer, HttpUrl.arb())
        roundTrips(IpAddressSerializer, IpAddress.arb())
        roundTrips(Ipv4AddressSerializer, IpAddress.V4.arb())
        roundTrips(Ipv6AddressSerializer, IpAddress.V6.arb())
        roundTrips(GeoPointSerializer, GeoPoint.arb())
        roundTrips(UniqueListSerializer(PositiveIntSerializer), UniqueList.arb(PositiveInt.arb()))
        roundTrips(BoundedListSerializer(SlugSerializer, 1..4), BoundedList.arb(Slug.arb(), 1..4))
    }

    @Test
    fun `text serializers reject any bad input with InvalidValueException`() = runTest {
        listOf<KSerializer<*>>(
            NonBlankStringSerializer, SlugSerializer, SecretSerializer, EmailSerializer, PhoneSerializer,
            CountryCodeSerializer, LanguageTagSerializer, TypedIdSerializer<Unit>(), DecimalSerializer,
            PositiveDecimalSerializer, NonNegativeDecimalSerializer, NegativeDecimalSerializer, PercentageSerializer,
            CurrencySerializer, TimeZoneIdSerializer, DomainNameSerializer, HttpUrlSerializer,
            IpAddressSerializer, Ipv4AddressSerializer, Ipv6AddressSerializer,
        ).forEach { neverThrowsUnexpectedly(it) }
    }

    @Test
    fun `a secret is never written`() = runTest {
        val secret = Secret.fromTrusted("hunter2")
        try {
            val _ = json.encodeToString(SecretSerializer, secret)
            fail("a Secret was serialized")
        } catch (_: SerializationException) {
        }
    }
}
