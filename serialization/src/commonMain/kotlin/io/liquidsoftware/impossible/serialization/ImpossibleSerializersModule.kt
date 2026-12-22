package io.liquidsoftware.impossible.serialization

import io.liquidsoftware.impossible.ProblemDetails
import io.liquidsoftware.impossible.collections.UniqueList
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.contact.Phone
import io.liquidsoftware.impossible.geo.GeoPoint
import io.liquidsoftware.impossible.identity.TypedId
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.locale.LanguageTag
import io.liquidsoftware.impossible.money.Currency
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.money.NegativeMoney
import io.liquidsoftware.impossible.money.NonNegativeMoney
import io.liquidsoftware.impossible.money.PositiveMoney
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
import io.liquidsoftware.impossible.text.Secret
import io.liquidsoftware.impossible.text.Slug
import io.liquidsoftware.impossible.time.DateRange
import io.liquidsoftware.impossible.time.PositiveDuration
import io.liquidsoftware.impossible.time.TimeWindow
import io.liquidsoftware.impossible.time.TimeZoneId
import io.liquidsoftware.impossible.web.DomainName
import io.liquidsoftware.impossible.web.HttpUrl
import io.liquidsoftware.impossible.web.IpAddress
import kotlinx.serialization.modules.SerializersModule

/**
 * Contextual serializers for every type whose wire form needs no configuration, so a
 * class can mark fields `@Contextual val email: Email` and a format built with
 * `Json { serializersModule = impossibleSerializersModule }` validates them on decode.
 * [io.liquidsoftware.impossible.numeric.BoundedInt] and
 * [io.liquidsoftware.impossible.collections.BoundedList] need bounds, so they are not included; register
 * your own [BoundedIntSerializer] or [BoundedListSerializer] for each use.
 * [io.liquidsoftware.impossible.identity.TypedId] is included for every tag. Kotlin 2.4's
 * serialization plugin crashes on `@Contextual` for a generic value class, so on Kotlin
 * 2.4 mark those fields `@Serializable(with = TypedIdSerializer::class)` instead; Kotlin
 * 2.5 accepts `@Contextual`.
 */
public val impossibleSerializersModule: SerializersModule = SerializersModule {
    contextual(ProblemDetails::class, ProblemDetailsSerializer)
    contextual(NonBlankString::class, NonBlankStringSerializer)
    contextual(Slug::class, SlugSerializer)
    contextual(Secret::class, SecretSerializer)
    contextual(Email::class, EmailSerializer)
    contextual(Phone::class, PhoneSerializer)
    contextual(CountryCode::class, CountryCodeSerializer)
    contextual(LanguageTag::class, LanguageTagSerializer)
    contextual(Decimal::class, DecimalSerializer)
    contextual(PositiveInt::class, PositiveIntSerializer)
    contextual(NonNegativeInt::class, NonNegativeIntSerializer)
    contextual(PositiveLong::class, PositiveLongSerializer)
    contextual(NonNegativeLong::class, NonNegativeLongSerializer)
    contextual(PositiveDecimal::class, PositiveDecimalSerializer)
    contextual(NonNegativeDecimal::class, NonNegativeDecimalSerializer)
    contextual(NegativeDecimal::class, NegativeDecimalSerializer)
    contextual(Percentage::class, PercentageSerializer)
    contextual(Currency::class, CurrencySerializer)
    contextual(Money::class, MoneySerializer)
    contextual(PositiveMoney::class, PositiveMoneySerializer)
    contextual(NonNegativeMoney::class, NonNegativeMoneySerializer)
    contextual(NegativeMoney::class, NegativeMoneySerializer)
    contextual(DateRange::class, DateRangeSerializer)
    contextual(TimeWindow::class, TimeWindowSerializer)
    contextual(PositiveDuration::class, PositiveDurationSerializer)
    contextual(TimeZoneId::class, TimeZoneIdSerializer)
    contextual(DomainName::class, DomainNameSerializer)
    contextual(HttpUrl::class, HttpUrlSerializer)
    contextual(IpAddress::class, IpAddressSerializer)
    contextual(IpAddress.V4::class, Ipv4AddressSerializer)
    contextual(IpAddress.V6::class, Ipv6AddressSerializer)
    contextual(GeoPoint::class, GeoPointSerializer)
    contextual(TypedId::class) { _ -> TypedIdSerializer<Any?>() }
    contextual(UniqueList::class) { args -> UniqueListSerializer(args[0]) }
}
