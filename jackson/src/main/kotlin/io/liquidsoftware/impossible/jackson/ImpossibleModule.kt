package io.liquidsoftware.impossible.jackson

import arrow.core.toNonEmptyListOrNull
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.Parse
import io.liquidsoftware.impossible.ProblemDetails
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.andThen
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
import kotlinx.datetime.LocalDate
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.databind.BeanDescription
import tools.jackson.databind.BeanProperty
import tools.jackson.databind.DatabindException
import tools.jackson.databind.DeserializationConfig
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.JavaType
import tools.jackson.databind.KeyDeserializer
import tools.jackson.databind.SerializationConfig
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.ValueSerializer
import tools.jackson.databind.deser.ValueDeserializerModifier
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.ser.ValueSerializerModifier
import tools.jackson.databind.ser.std.StdDelegatingSerializer
import kotlin.time.Duration
import kotlin.time.Instant

private const val PACKAGE = "io.liquidsoftware.impossible"

/**
 * Jackson support for every library type, with the same JSON as `impossible-serialization`:
 * text types as strings, integers as numbers, decimals as decimal strings such as `"12.30"`,
 * money as `{"amount": "12.30", "currency": "EUR"}`, ranges and windows as objects with
 * ISO 8601 text, a `GeoPoint` as `{"latitude": .., "longitude": ..}`, and lists as arrays.
 * A type written as text or as an integer can also be the key of a map.
 * Every value is read through its type's factory, so invalid JSON data never becomes a
 * value; a rejection throws [InvalidValueException].
 *
 * A `Secret` is read but never written: serializing one throws. `BoundedInt` and
 * `BoundedList` need bounds, so they are written here but read only through a
 * [BoundedIntDeserializer] or [BoundedListDeserializer] you declare per use. `TypedId`'s
 * tag exists only at compile time, so one deserializer serves every tag.
 *
 * A `ProblemDetails` is written as an `application/problem+json` body, without the members
 * that have no value.
 *
 * Register it once: `JsonMapper.builder().addModule(ImpossibleModule()).build()`. Kotlin value
 * classes held in Kotlin classes also need jackson-module-kotlin, which maps them to
 * these (de)serializers.
 *
 * Add a deserializer for each value class of your own to this module as well, with
 * [asJacksonDeserializer]. Without one, jackson-module-kotlin calls the constructor and skips
 * the checks of your factory. For types added here the order of the two modules does not matter.
 */
public class ImpossibleModule : SimpleModule("impossible") {
    private val deserializers = mutableMapOf<Class<*>, ValueDeserializer<*>>()
    private val serializers = mutableMapOf<Class<*>, ValueSerializer<*>>()
    private val keyDeserializers = mutableMapOf<Class<*>, KeyDeserializer>()
    private val keySerializers = mutableMapOf<Class<*>, ValueSerializer<*>>()

    init {
        text()
        numbers()
        money()
        time()
        webAndGeo()
        collections()
        problemDetails()
        setDeserializerModifier(OwnDeserializers(deserializers, keyDeserializers))
        setSerializerModifier(OwnSerializers(serializers, keySerializers))
    }

    override fun <T> addDeserializer(type: Class<T>, deser: ValueDeserializer<out T>): SimpleModule {
        deserializers[type] = deser
        return super.addDeserializer(type, deser)
    }

    override fun <T> addSerializer(type: Class<out T>, ser: ValueSerializer<T>): SimpleModule {
        serializers[type] = ser
        return super.addSerializer(type, ser)
    }

    override fun addKeyDeserializer(type: Class<*>, deser: KeyDeserializer): SimpleModule {
        keyDeserializers[type] = deser
        return super.addKeyDeserializer(type, deser)
    }

    override fun <T> addKeySerializer(type: Class<out T>, ser: ValueSerializer<T>): SimpleModule {
        keySerializers[type] = ser
        return super.addKeySerializer(type, ser)
    }

    private fun <A : Any> add(type: Class<A>, deserializer: ValueDeserializer<out A>?, serializer: ValueSerializer<A>) {
        if (deserializer != null) addDeserializer(type, deserializer)
        addSerializer(type, serializer)
    }

    /** A type written as a single text, so it can be the key of a map as well. */
    private fun <A : Any> scalar(type: Class<A>, deserializer: ValueDeserializer<A>, render: (A) -> String) {
        add(type, deserializer, writeString(render))
        key(type, ValidatingKeyDeserializer(type.name, deserializer, isInteger = false), render)
    }

    /** A type written as a number, which is text when it is the key of a map. */
    private fun <A : Any> integer(type: Class<A>, deserializer: ValueDeserializer<A>, serializer: ValueSerializer<A>) {
        add(type, deserializer, serializer)
        key(type, ValidatingKeyDeserializer(type.name, deserializer, isInteger = true)) { it.toString() }
    }

    private fun <A : Any> key(type: Class<A>, deserializer: KeyDeserializer, render: (A) -> String) {
        val serializer = object : ValueSerializer<A>() {
            override fun serialize(value: A, gen: JsonGenerator, serializers: SerializationContext) {
                gen.writeName(render(value))
            }
        }
        addKeyDeserializer(type, deserializer)
        addKeySerializer(type, serializer)
    }

    private fun <A : Any, Error : ValidationError> string(
        type: Class<A>,
        name: String,
        factory: ValueFactory<String, Error, A>,
        render: (A) -> String,
    ) = scalar(type, validating(name, factory, readString), render)

    private fun text() {
        string(NonBlankString::class.java, "$PACKAGE.text.NonBlankString", NonBlankString, {
            it.value
        })
        string(Slug::class.java, "$PACKAGE.text.Slug", Slug, { it.value })
        add(
            Secret::class.java,
            validating("$PACKAGE.text.Secret", Secret, readString),
            object : ValueSerializer<Secret>() {
                override fun serialize(value: Secret, gen: JsonGenerator, serializers: SerializationContext): Unit =
                    throw DatabindException.from(gen, "A Secret is never serialized; map it to a safe form first")
            },
        )
        string(Email::class.java, "$PACKAGE.contact.Email", Email, { it.value })
        string(Phone::class.java, "$PACKAGE.contact.Phone", Phone, { it.value })
        string(CountryCode::class.java, "$PACKAGE.locale.CountryCode", CountryCode, {
            it.value
        })
        string(LanguageTag::class.java, "$PACKAGE.locale.LanguageTag", LanguageTag, {
            it.value
        })
        @Suppress("UNCHECKED_CAST") // The tag is a compile-time phantom; every TypedId has the same runtime class.
        string(
            TypedId::class.java as Class<TypedId<Any?>>,
            "$PACKAGE.identity.TypedId",
            TypedId.factory<Any?>(),
            { it.value.toString() },
        )
    }

    private fun numbers() {
        scalar(Decimal::class.java, decimalDeserializer) { it.toString() }
        integer(
            PositiveInt::class.java,
            validating("$PACKAGE.numeric.PositiveInt", PositiveInt, readInt),
            writeInt { it.value },
        )
        integer(
            NonNegativeInt::class.java,
            validating("$PACKAGE.numeric.NonNegativeInt", NonNegativeInt, readInt),
            writeInt { it.value },
        )
        integer(
            PositiveLong::class.java,
            validating("$PACKAGE.numeric.PositiveLong", PositiveLong, readLong),
            writeLong { it.value },
        )
        integer(
            NonNegativeLong::class.java,
            validating("$PACKAGE.numeric.NonNegativeLong", NonNegativeLong, readLong),
            writeLong { it.value },
        )
        decimal(PositiveDecimal::class.java, "$PACKAGE.numeric.PositiveDecimal", PositiveDecimal, {
            it.value
        })
        decimal(
            NonNegativeDecimal::class.java,
            "$PACKAGE.numeric.NonNegativeDecimal",
            NonNegativeDecimal,
            { it.value },
        )
        decimal(NegativeDecimal::class.java, "$PACKAGE.numeric.NegativeDecimal", NegativeDecimal, {
            it.value
        })
        decimal(Percentage::class.java, "$PACKAGE.numeric.Percentage", Percentage, {
            it.value
        })
        add(BoundedInt::class.java, null, writeInt { it.value })
    }

    private fun <A : Any, Error : ValidationError> decimal(
        type: Class<A>,
        name: String,
        factory: ValueFactory<Decimal, Error, A>,
        render: (A) -> Decimal,
    ) = scalar(type, validating(name, factory, readDecimal)) { render(it).toString() }

    private fun money() {
        string(Currency::class.java, "$PACKAGE.money.Currency", Currency, { it.code })
        add(
            Money::class.java,
            moneyDeserializer,
            writeMoney { it },
        )
        add(
            PositiveMoney::class.java,
            refinedMoney("$PACKAGE.money.PositiveMoney", PositiveMoney),
            writeMoney { it.money },
        )
        add(
            NonNegativeMoney::class.java,
            refinedMoney("$PACKAGE.money.NonNegativeMoney", NonNegativeMoney),
            writeMoney { it.money },
        )
        add(
            NegativeMoney::class.java,
            refinedMoney("$PACKAGE.money.NegativeMoney", NegativeMoney),
            writeMoney { it.money },
        )
    }

    private fun time() {
        add(
            DateRange::class.java,
            validating(
                "$PACKAGE.time.DateRange",
                DateRange,
                readObject("start", "endInclusive") { node ->
                    val start by text.andThen(Parse.date).field(node.field("start"))
                    val endInclusive by text.andThen(Parse.date).field(node.field("endInclusive"))
                    DateRange.Input(start, endInclusive)
                },
            ),
            writeObject { range, gen ->
                gen.writeStringProperty("start", range.start.toString())
                gen.writeStringProperty("endInclusive", range.endInclusive.toString())
            },
        )
        add(
            TimeWindow::class.java,
            validating(
                "$PACKAGE.time.TimeWindow",
                TimeWindow,
                readObject("start", "endExclusive") { node ->
                    val start by text.andThen(Parse.instant).field(node.field("start"))
                    val endExclusive by text.andThen(Parse.instant).field(node.field("endExclusive"))
                    TimeWindow.Input(start, endExclusive)
                },
            ),
            writeObject { window, gen ->
                gen.writeStringProperty("start", window.start.toString())
                gen.writeStringProperty("endExclusive", window.endExclusive.toString())
            },
        )
        scalar(
            PositiveDuration::class.java,
            validating(
                "$PACKAGE.time.PositiveDuration",
                PositiveDuration,
                readParsed("duration", Duration::parseIsoString),
            ),
        ) { it.value.toIsoString() }
        string(TimeZoneId::class.java, "$PACKAGE.time.TimeZoneId", TimeZoneId, { it.value })
    }

    private fun webAndGeo() {
        string(DomainName::class.java, "$PACKAGE.web.DomainName", DomainName, { it.value })
        string(HttpUrl::class.java, "$PACKAGE.web.HttpUrl", HttpUrl, { it.value })
        string(IpAddress::class.java, "$PACKAGE.web.IpAddress", IpAddress, { it.toString() })
        string(IpAddress.V4::class.java, "$PACKAGE.web.IpAddress.V4", IpAddress.V4, {
            it.toString()
        })
        string(IpAddress.V6::class.java, "$PACKAGE.web.IpAddress.V6", IpAddress.V6, {
            it.toString()
        })
        add(
            GeoPoint::class.java,
            validatingAll(
                "$PACKAGE.geo.GeoPoint",
                GeoPoint,
                readObject("latitude", "longitude") { node ->
                    val latitude by number.field(node.field("latitude"))
                    val longitude by number.field(node.field("longitude"))
                    GeoPoint.Input(latitude, longitude)
                },
            ),
            writeObject { point, gen ->
                gen.writeNumberProperty("latitude", point.latitude)
                gen.writeNumberProperty("longitude", point.longitude)
            },
        )
    }

    private fun problemDetails() {
        val _ = addSerializer(
            ProblemDetails::class.java,
            writeObject { problem, gen ->
                gen.writeStringProperty("type", problem.type)
                gen.writeStringProperty("title", problem.title)
                gen.writeNumberProperty("status", problem.status)
                problem.detail?.let { gen.writeStringProperty("detail", it) }
                problem.instance?.let { gen.writeStringProperty("instance", it) }
                gen.writeArrayPropertyStart("errors")
                problem.errors.forEach { writeInvalidField(it, gen) }
                gen.writeEndArray()
            },
        )
    }

    private fun writeInvalidField(field: ProblemDetails.InvalidField, gen: JsonGenerator) {
        gen.writeStartObject()
        gen.writeStringProperty("pointer", field.pointer)
        gen.writeStringProperty("code", field.code)
        gen.writeStringProperty("detail", field.detail)
        if (field.arguments.isNotEmpty()) {
            gen.writeObjectPropertyStart("arguments")
            field.arguments.forEach { (name, value) -> gen.writeStringProperty(name, value) }
            gen.writeEndObject()
        }
        gen.writeEndObject()
    }

    @Suppress("UNCHECKED_CAST") // Element types are erased; the list classes are the same for every element type.
    private fun collections() {
        add(
            UniqueList::class.java as Class<UniqueList<Any?>>,
            UniqueListDeserializer(null),
            jacksonSerializer { list: UniqueList<Any?> -> list.value },
        )
        add(
            BoundedList::class.java as Class<BoundedList<Any?>>,
            null,
            jacksonSerializer { list: BoundedList<Any?> ->
                list.value
            },
        )
    }
}

// jackson-module-kotlin reads a value class through its constructor, which skips the factory
// and so every check. Of two modules the one registered last wins, and the order is often not
// ours to choose. So these take back the types that ImpossibleModule has something for.

private class OwnDeserializers(
    private val values: Map<Class<*>, ValueDeserializer<*>>,
    private val keys: Map<Class<*>, KeyDeserializer>,
) : ValueDeserializerModifier() {
    override fun modifyDeserializer(
        config: DeserializationConfig,
        beanDescRef: BeanDescription.Supplier,
        deserializer: ValueDeserializer<*>,
    ): ValueDeserializer<*> = values[beanDescRef.beanClass].takeIf { deserializer.isFromKotlinModule() } ?: deserializer

    override fun modifyKeyDeserializer(config: DeserializationConfig, type: JavaType, deserializer: KeyDeserializer): KeyDeserializer =
        keys[type.rawClass].takeIf { deserializer.isFromKotlinModule() } ?: deserializer
}

private class OwnSerializers(
    private val values: Map<Class<*>, ValueSerializer<*>>,
    private val keys: Map<Class<*>, ValueSerializer<*>>,
) : ValueSerializerModifier() {
    override fun modifySerializer(
        config: SerializationConfig,
        beanDescRef: BeanDescription.Supplier,
        serializer: ValueSerializer<*>,
    ): ValueSerializer<*> = values[beanDescRef.beanClass].takeIf { serializer.isFromKotlinModule() } ?: serializer

    override fun modifyKeySerializer(
        config: SerializationConfig,
        valueType: JavaType,
        beanDescRef: BeanDescription.Supplier,
        serializer: ValueSerializer<*>,
    ): ValueSerializer<*> = keys[valueType.rawClass].takeIf { serializer.isFromKotlinModule() } ?: serializer
}

/** The Kotlin module writes some value classes with this serializer of Jackson's own. Its new name needs Jackson 3.3. */
@Suppress("DEPRECATION")
private fun Any.isFromKotlinModule() = this is StdDelegatingSerializer || javaClass.name.startsWith("tools.jackson.module.kotlin.")

/**
 * Reads a [BoundedInt] within [bounds]. The bounds are configuration, not data, so declare
 * one subclass per use and name it on the property:
 * `class RatingDeserializer : BoundedIntDeserializer(1..5)` with
 * `@JsonDeserialize(using = RatingDeserializer::class)`.
 */
public open class BoundedIntDeserializer(bounds: IntRange) : ValueDeserializer<BoundedInt>() {
    private val delegate = validating(
        "$PACKAGE.numeric.BoundedInt",
        BoundedInt.factory(bounds),
        readInt,
    )

    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): BoundedInt = delegate.deserialize(p, ctxt)
}

/**
 * Reads a [BoundedList] whose size is within [bounds], with elements of the property's
 * declared element type. Null elements fail with [RequiredError.Missing].
 * Like [BoundedIntDeserializer], declare one subclass per use.
 */
public open class BoundedListDeserializer(private val bounds: IntRange) :
    ValueDeserializer<BoundedList<Any?>>() {
    override fun createContextual(ctxt: DeserializationContext, property: BeanProperty?): ValueDeserializer<*> =
        ElementsOf(elementType(ctxt, property)) { elements ->
            validating(
                "$PACKAGE.collections.BoundedList",
                BoundedList.factory<Any?>(bounds),
                elements,
            )
        }

    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): BoundedList<Any?> =
        validating(
            "$PACKAGE.collections.BoundedList",
            BoundedList.factory<Any?>(bounds),
            readList(null),
        ).deserialize(p, ctxt)
}

internal class UniqueListDeserializer(private val element: JavaType?) :
    ValueDeserializer<UniqueList<Any?>>() {
    override fun createContextual(ctxt: DeserializationContext, property: BeanProperty?): ValueDeserializer<*> =
        UniqueListDeserializer(elementType(ctxt, property))

    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): UniqueList<Any?> =
        validatingAll("$PACKAGE.collections.UniqueList", UniqueList.factory<Any?>(), readList(element))
            .deserialize(p, ctxt)
}

/** A list deserializer fixed to one element type, built when Jackson knows the property. */
private class ElementsOf<A>(element: JavaType?, build: (Reader<List<Any?>>) -> ValueDeserializer<A>) : ValueDeserializer<A>() {
    private val delegate = build(readList(element))

    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): A = delegate.deserialize(p, ctxt)
}

private fun elementType(ctxt: DeserializationContext, property: BeanProperty?): JavaType? =
    (ctxt.contextualType ?: property?.type)?.containedType(0)

private fun readList(element: JavaType?): Reader<List<Any?>> = { p, ctxt ->
    if (p.currentToken() != tools.jackson.core.JsonToken.START_ARRAY) mismatch(p, "Expected a JSON array")
    val type = ctxt.typeFactory.constructCollectionType(List::class.java, element ?: ctxt.constructType(Any::class.java))
    val values: List<Any?> = ctxt.readValue(p, type)
    // Jackson bypasses element deserializers for null and erases Kotlin nullability.
    val missing = values.indices.filter { values[it] == null }.map {
        FieldError(FieldPath.ROOT.index(it), RequiredError.Missing)
    }
    missing.toNonEmptyListOrNull()?.let { throw InvalidValueException(p, type.contentType.rawClass.name, it) }
    values
}

private val decimalDeserializer =
    validating("$PACKAGE.numeric.Decimal", Decimal, readString)

private val readDecimal: Reader<Decimal> = { p, ctxt -> decimalDeserializer.deserialize(p, ctxt) }

private val readMoneyText: Reader<Money.Text> = readObject("amount", "currency") { node ->
    val amount by text.field(node.field("amount"))
    val currency by text.field(node.field("currency"))
    Money.Text(amount, currency)
}

private fun <A, Error : ValidationError> refinedMoney(name: String, factory: ValueFactory<Money, Error, A>) =
    validating(name, factory, readMoney)

private val moneyDeserializer =
    validatingAll("$PACKAGE.money.Money", Money.parser, readMoneyText)

private val readMoney: Reader<Money> = { p, ctxt -> moneyDeserializer.deserialize(p, ctxt) }

private fun <A> writeString(render: (A) -> String): ValueSerializer<A> = object : ValueSerializer<A>() {
    override fun serialize(value: A, gen: JsonGenerator, serializers: SerializationContext) {
        gen.writeString(render(value))
    }
}

private fun <A> writeInt(render: (A) -> Int): ValueSerializer<A> = object : ValueSerializer<A>() {
    override fun serialize(value: A, gen: JsonGenerator, serializers: SerializationContext) {
        gen.writeNumber(render(value))
    }
}

private fun <A> writeLong(render: (A) -> Long): ValueSerializer<A> = object : ValueSerializer<A>() {
    override fun serialize(value: A, gen: JsonGenerator, serializers: SerializationContext) {
        gen.writeNumber(render(value))
    }
}

private fun <A> writeObject(fields: (A, JsonGenerator) -> Unit): ValueSerializer<A> = object : ValueSerializer<A>() {
    override fun serialize(value: A, gen: JsonGenerator, serializers: SerializationContext) {
        gen.writeStartObject()
        fields(value, gen)
        gen.writeEndObject()
    }
}

private fun <A> writeMoney(money: (A) -> Money): ValueSerializer<A> = writeObject { value, gen ->
    val amount = money(value)
    gen.writeStringProperty("amount", amount.amount.toPlainString())
    gen.writeStringProperty("currency", amount.currency.code)
}
