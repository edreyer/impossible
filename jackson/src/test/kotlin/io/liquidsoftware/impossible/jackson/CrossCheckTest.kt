package io.liquidsoftware.impossible.jackson

import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.checkAll
import io.liquidsoftware.impossible.collections.BoundedList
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
import io.liquidsoftware.impossible.serialization.BoundedIntSerializer
import io.liquidsoftware.impossible.serialization.BoundedListSerializer
import io.liquidsoftware.impossible.serialization.CountryCodeSerializer
import io.liquidsoftware.impossible.serialization.CurrencySerializer
import io.liquidsoftware.impossible.serialization.DateRangeSerializer
import io.liquidsoftware.impossible.serialization.DecimalSerializer
import io.liquidsoftware.impossible.serialization.DomainNameSerializer
import io.liquidsoftware.impossible.serialization.EmailSerializer
import io.liquidsoftware.impossible.serialization.GeoPointSerializer
import io.liquidsoftware.impossible.serialization.HttpUrlSerializer
import io.liquidsoftware.impossible.serialization.IpAddressSerializer
import io.liquidsoftware.impossible.serialization.Ipv4AddressSerializer
import io.liquidsoftware.impossible.serialization.Ipv6AddressSerializer
import io.liquidsoftware.impossible.serialization.LanguageTagSerializer
import io.liquidsoftware.impossible.serialization.MoneySerializer
import io.liquidsoftware.impossible.serialization.NegativeDecimalSerializer
import io.liquidsoftware.impossible.serialization.NegativeMoneySerializer
import io.liquidsoftware.impossible.serialization.NonBlankStringSerializer
import io.liquidsoftware.impossible.serialization.NonNegativeDecimalSerializer
import io.liquidsoftware.impossible.serialization.NonNegativeIntSerializer
import io.liquidsoftware.impossible.serialization.NonNegativeLongSerializer
import io.liquidsoftware.impossible.serialization.NonNegativeMoneySerializer
import io.liquidsoftware.impossible.serialization.PercentageSerializer
import io.liquidsoftware.impossible.serialization.PhoneSerializer
import io.liquidsoftware.impossible.serialization.PositiveDecimalSerializer
import io.liquidsoftware.impossible.serialization.PositiveDurationSerializer
import io.liquidsoftware.impossible.serialization.PositiveIntSerializer
import io.liquidsoftware.impossible.serialization.PositiveLongSerializer
import io.liquidsoftware.impossible.serialization.PositiveMoneySerializer
import io.liquidsoftware.impossible.serialization.SlugSerializer
import io.liquidsoftware.impossible.serialization.TimeWindowSerializer
import io.liquidsoftware.impossible.serialization.TimeZoneIdSerializer
import io.liquidsoftware.impossible.serialization.TypedIdSerializer
import io.liquidsoftware.impossible.serialization.UniqueListSerializer
import io.liquidsoftware.impossible.testing.arb
import io.liquidsoftware.impossible.text.NonBlankString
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
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tools.jackson.databind.JacksonModule
import tools.jackson.databind.JavaType
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.module.SimpleModule
import tools.jackson.module.kotlin.kotlinModule
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * For every type's generator, this module and impossible-serialization write the same
 * JSON, and each reads what the other wrote back to an equal value.
 */
class CrossCheckTest {
    @Suppress("UNCHECKED_CAST")
    private fun mapper(vararg modules: JacksonModule) = JsonMapper.builder()
        .addModules(*modules)
        .addModule(
            SimpleModule()
                .addDeserializer(BoundedInt::class.java, BoundedIntDeserializer(-3..7))
                .addDeserializer(BoundedList::class.java as Class<BoundedList<Any?>>, BoundedListDeserializer(1..4)),
        )
        .build()

    private val mapper = mapper(ImpossibleModule())
    private val mappers = listOf(
        mapper,
        mapper(kotlinModule(), ImpossibleModule()),
        mapper(ImpossibleModule(), kotlinModule()),
    )

    private fun type(raw: Class<*>, vararg parameters: Class<*>): JavaType =
        if (parameters.isEmpty()) mapper.constructType(raw) else mapper.typeFactory.constructParametricType(raw, *parameters)

    /** Numbers compare by value, so `1.0E10` and `10000000000.0` count as the same JSON. */
    private fun normalized(element: JsonElement): Any? = when (element) {
        is JsonObject -> element.mapValues { normalized(it.value) }
        is JsonArray -> element.map { normalized(it) }
        is JsonPrimitive -> if (element.isString) {
            "s:${element.content}"
        } else {
            element.content.toBigDecimalOrNull()?.stripTrailingZeros()
                ?: element.content
        }
    }

    @OptIn(ExperimentalKotest::class)
    private suspend fun <A> agree(serializer: KSerializer<A>, arb: Arb<A>, type: JavaType, iterations: Int = 100) {
        checkAll(PropTestConfig(seed = 20_261_011L, iterations = iterations), arb) { value ->
            val kotlinx = Json.encodeToString(serializer, value)
            val isKey = Json.parseToJsonElement(kotlinx) is JsonPrimitive && type.rawClass != BoundedInt::class.java
            for (mapper in mappers) {
                val jackson = mapper.writeValueAsString(value)
                assertEquals(normalized(Json.parseToJsonElement(kotlinx)), normalized(Json.parseToJsonElement(jackson)), jackson)
                assertEquals(value, mapper.readValue<A>(kotlinx, type), kotlinx)
                assertEquals(value, Json.decodeFromString(serializer, jackson), jackson)
                if (isKey) mapper.agreeAsKey(serializer, value, type)
            }
        }
    }

    /** Every value that is written as a single text or number can be the key of a map. */
    private fun <A> JsonMapper.agreeAsKey(serializer: KSerializer<A>, value: A, type: JavaType) {
        val map = mapOf(value to 1)
        val kotlinx = Json.encodeToString(MapSerializer(serializer, Int.serializer()), map)
        assertEquals(kotlinx, writeValueAsString(map))
        val mapType = typeFactory.constructMapType(Map::class.java, type, constructType(Int::class.java))
        assertEquals(map, readValue<Map<A, Int>>(kotlinx, mapType), kotlinx)
        assertEquals(map, Json.decodeFromString(MapSerializer(serializer, Int.serializer()), kotlinx), kotlinx)
    }

    @Test
    fun `text contact and locale values agree`() = runTest {
        agree(NonBlankStringSerializer, NonBlankString.arb(), type(NonBlankString::class.java))
        agree(SlugSerializer, Slug.arb(), type(Slug::class.java))
        agree(EmailSerializer, Email.arb(), type(Email::class.java))
        agree(PhoneSerializer, Phone.arb(), type(Phone::class.java))
        agree(CountryCodeSerializer, CountryCode.arb(), type(CountryCode::class.java))
        agree(LanguageTagSerializer, LanguageTag.arb(), type(LanguageTag::class.java))
        agree(TypedIdSerializer<Unit>(), TypedId.arb<Unit>(), type(TypedId::class.java))
    }

    @Test
    fun `numeric values agree exactly`() = runTest {
        agree(DecimalSerializer, Decimal.arb(), type(Decimal::class.java))
        agree(PositiveIntSerializer, PositiveInt.arb(), type(PositiveInt::class.java))
        agree(NonNegativeIntSerializer, NonNegativeInt.arb(), type(NonNegativeInt::class.java))
        agree(PositiveLongSerializer, PositiveLong.arb(), type(PositiveLong::class.java))
        agree(NonNegativeLongSerializer, NonNegativeLong.arb(), type(NonNegativeLong::class.java))
        agree(PositiveDecimalSerializer, PositiveDecimal.arb(), type(PositiveDecimal::class.java))
        agree(NonNegativeDecimalSerializer, NonNegativeDecimal.arb(), type(NonNegativeDecimal::class.java))
        agree(NegativeDecimalSerializer, NegativeDecimal.arb(), type(NegativeDecimal::class.java))
        agree(PercentageSerializer, Percentage.arb(), type(Percentage::class.java))
        agree(BoundedIntSerializer(-3..7), BoundedInt.arb(-3..7), type(BoundedInt::class.java))
    }

    @Test
    fun `money values agree`() = runTest {
        agree(CurrencySerializer, Currency.arb(), type(Currency::class.java))
        agree(MoneySerializer, Money.arb(), type(Money::class.java))
        agree(PositiveMoneySerializer, PositiveMoney.arb(), type(PositiveMoney::class.java))
        agree(NonNegativeMoneySerializer, NonNegativeMoney.arb(), type(NonNegativeMoney::class.java))
        agree(NegativeMoneySerializer, NegativeMoney.arb(), type(NegativeMoney::class.java))
    }

    @Test
    fun `time web geo and collection values agree`() = runTest {
        agree(DateRangeSerializer, DateRange.arb(), type(DateRange::class.java))
        agree(TimeWindowSerializer, TimeWindow.arb(), type(TimeWindow::class.java))
        agree(PositiveDurationSerializer, PositiveDuration.arb(), type(PositiveDuration::class.java))
        agree(TimeZoneIdSerializer, TimeZoneId.arb(), type(TimeZoneId::class.java))
        agree(DomainNameSerializer, DomainName.arb(), type(DomainName::class.java))
        agree(HttpUrlSerializer, HttpUrl.arb(), type(HttpUrl::class.java))
        agree(IpAddressSerializer, IpAddress.arb(), type(IpAddress::class.java))
        agree(Ipv4AddressSerializer, IpAddress.V4.arb(), type(IpAddress.V4::class.java))
        agree(Ipv6AddressSerializer, IpAddress.V6.arb(), type(IpAddress.V6::class.java))
        agree(GeoPointSerializer, GeoPoint.arb(), type(GeoPoint::class.java))
        agree(
            UniqueListSerializer(PositiveIntSerializer),
            UniqueList.arb(PositiveInt.arb()),
            type(UniqueList::class.java, PositiveInt::class.java),
        )
        agree(
            BoundedListSerializer(SlugSerializer, 1..4),
            BoundedList.arb(Slug.arb(), 1..4),
            type(BoundedList::class.java, Slug::class.java),
        )
    }
}

private fun String.toBigDecimalOrNull(): BigDecimal? = try {
    BigDecimal(this)
} catch (_: NumberFormatException) {
    null
}
