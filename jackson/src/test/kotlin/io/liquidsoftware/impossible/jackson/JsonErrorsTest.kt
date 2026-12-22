package io.liquidsoftware.impossible.jackson

import arrow.core.raise.either
import com.fasterxml.jackson.annotation.JsonAlias
import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonIdentityInfo
import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import com.fasterxml.jackson.annotation.JsonTypeName
import com.fasterxml.jackson.annotation.JsonUnwrapped
import com.fasterxml.jackson.annotation.JsonValue
import com.fasterxml.jackson.annotation.ObjectIdGenerators
import io.liquidsoftware.impossible.Composite
import io.liquidsoftware.impossible.CompositeScope
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.collections.UniqueList
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.list
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.serialization.ProblemDetailsSerializer
import io.liquidsoftware.impossible.serialization.decodeValidated
import io.liquidsoftware.impossible.serialization.impossibleSerializersModule
import io.liquidsoftware.impossible.text.NonBlankString
import io.liquidsoftware.impossible.time.DateRange
import io.liquidsoftware.impossible.toProblemDetails
import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.DatabindException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.module.SimpleModule
import tools.jackson.module.kotlin.jacksonMapperBuilder
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import io.liquidsoftware.impossible.jackson.decodeValidated as decodeWithJackson

@Serializable
enum class Wrapping {
    @SerialName("plain")
    @JsonProperty("plain")
    PLAIN,

    @SerialName("gift")
    @JsonProperty("gift")
    GIFT,
}

@Serializable
data class ShipTo(@Contextual val city: NonBlankString, @Contextual val country: CountryCode)

@Serializable
data class Item(@Contextual val name: NonBlankString, @Contextual val quantity: PositiveInt)

@Serializable
data class Checkout(
    @Contextual val email: Email,
    @SerialName("ship_to") @get:JsonProperty("ship_to") val shipTo: ShipTo,
    val items: List<Item>,
    @Contextual val total: Money,
    val wrapping: Wrapping = Wrapping.PLAIN,
    @Contextual val note: NonBlankString? = null,
    val copies: Int = 1,
    @Contextual val nights: DateRange? = null,
)

@Serializable
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(JsonSubTypes.Type(Payment.Card::class), JsonSubTypes.Type(Payment.Transfer::class))
sealed interface Payment {
    @Serializable
    @SerialName("card")
    @JsonTypeName("card")
    data class Card(@Contextual val holder: NonBlankString, @Contextual val limit: PositiveInt) : Payment

    @Serializable
    @SerialName("transfer")
    @JsonTypeName("transfer")
    data class Transfer(@Contextual val limit: PositiveInt) : Payment
}

@Serializable
data class Basket(val payment: Payment, val stock: Map<String, @Contextual PositiveInt>)

data class Stay(val from: LocalDate, val until: LocalDate?, val bookedAt: Instant)

data class Renamed(@get:JsonAlias("mail") val email: Email, val tags: UniqueList<PositiveInt>)

data class Range(val low: PositiveInt, val high: PositiveInt) {
    init {
        require(low.value <= high.value) { "programmer error" }
    }
}

class PlainBean {
    var count: Int = 0
    var email: Email? = null
}

data class Paid(val payments: List<Payment>, val wrapping: Wrapping = Wrapping.PLAIN, val last: Payment)

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(JsonSubTypes.Type(Shape.Unit::class, name = "unit"))
sealed interface Shape {
    data class Unit(val size: PositiveInt? = null) : Shape
}

data class Shapes(val shapes: List<Shape>, val wrapping: Wrapping = Wrapping.PLAIN)

data class Ignoring(val low: PositiveInt, @get:JsonIgnore val secret: Int = 0) {
    val next get() = low.value + 1
    val stored = low.value + 2
}

class IgnoringHolder {
    @set:JsonIgnoreProperties("noise")
    var inner: Item? = null
}

data class Extensible(val low: PositiveInt) {
    @JsonAnySetter
    val others: MutableMap<String, PositiveInt> = mutableMapOf()
}

class Wrapper {
    @JsonUnwrapped
    var item: PlainBean? = null
    var low: PositiveInt? = null
}

class Parcel {
    var kind: String? = null

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXTERNAL_PROPERTY, property = "kind")
    @JsonSubTypes(JsonSubTypes.Type(Item::class, name = "item"))
    var content: Any? = null
    var low: PositiveInt? = null
}

@JsonIdentityInfo(generator = ObjectIdGenerators.PropertyGenerator::class, property = "id")
class Employee {
    var id: Int = 0
    var boss: Employee? = null
    var level: PositiveInt? = null
}

data class Wrapped
@JsonCreator(mode = JsonCreator.Mode.DELEGATING)
constructor(@get:JsonValue val items: List<Item>)

data class Chosen(@field:JsonProperty(required = true) @param:JsonProperty(required = true) val low: PositiveInt?, val high: PositiveInt)

data class Party(val host: Email, val guests: List<Email>) {
    data class Input(val host: String?, val guests: List<String>)

    companion object : Composite<Input, Party> {
        override fun CompositeScope.build(input: Input): Party {
            val host by Email.field(input.host)
            val guests by Email.list().field(input.guests)
            return Party(host, guests)
        }
    }
}

/** `decodeValidated` finds every failure, and the same ones as impossible-serialization does. */
class JsonErrorsTest {
    private val mapper = jacksonMapperBuilder().addModule(ImpossibleModule()).build()
    private val strict = mapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
    private val json = Json { serializersModule = impossibleSerializersModule }

    private fun DecodingError?.lines(): List<String> =
        assertIs<DecodingError.InvalidValue>(this).toProblemDetails().errors.map { "${it.pointer} ${it.code}" }

    private inline fun <reified A : Any> errors(body: String): List<String> =
        either { mapper.decodeWithJackson<A>(body) }.leftOrNull().lines()

    private inline fun <reified A : Any> bothFind(body: String, vararg expected: String) {
        assertEquals(expected.toList(), either { strict.decodeWithJackson<A>(body) }.leftOrNull().lines(), "Jackson: $body")
        assertEquals(expected.toList(), either { json.decodeValidated<A>(body) }.leftOrNull().lines(), "kotlinx: $body")
    }

    @Test
    fun `both modules find every failure of nested objects and lists`() {
        bothFind<Checkout>(
            """{"total":{"amount":"12.999","currency":"EUR"},"email":"nope","ship_to":{"country":"gb"},""" +
                """"items":[{"name":"Dune","quantity":1},{"name":" ","quantity":0},{"quantity":2},7],""" +
                """"wrapping":"box","note":5,"copies":"x","nights":{"start":"2026-02-30","endInclusive":7}}""",
            "/email email.invalid_format",
            "/ship_to/city required.missing",
            "/ship_to/country country_code.unsupported",
            "/items/1/name non_blank_string.blank",
            "/items/1/quantity positive_int.non_positive",
            "/items/2/name required.missing",
            "/items/3 wire.wrong_form",
            "/total money.not_in_minor_units",
            "/wrapping parse.unknown_option",
            "/note wire.wrong_form",
            "/copies wire.wrong_form",
            "/nights/start parse.not_a_date",
            "/nights/endInclusive wire.wrong_form",
        )
    }

    @Test
    fun `both modules agree on missing and null fields`() {
        val missing = arrayOf("/email", "/ship_to", "/items", "/total").map { "$it required.missing" }.toTypedArray()
        bothFind<Checkout>("{}", *missing)
        bothFind<Checkout>(
            """{"email":null,"ship_to":null,"items":null,"total":null,"note":null,"copies":null}""",
            *missing,
            "/copies required.missing",
        )
        bothFind<Item>("""{"name":"a","quantity":0,"extra":1}""", "/quantity positive_int.non_positive", "/extra wire.unknown_field")
        bothFind<Item>("null", " required.missing")
        bothFind<Item>("[]", " wire.wrong_form")
        bothFind<List<Item>>("{}", " wire.wrong_form")
        bothFind<List<Item>>(
            """[{"name":"a","quantity":0},{"quantity":1}]""",
            "/0/quantity positive_int.non_positive",
            "/1/name required.missing",
        )
    }

    @Test
    fun `both modules look inside sealed types and maps`() {
        bothFind<Basket>(
            """{"payment":{"type":"card","holder":"","limit":0},"stock":{"a/b":1,"c":0,"d":"x"}}""",
            "/payment/holder non_blank_string.blank",
            "/payment/limit positive_int.non_positive",
            "/stock/c positive_int.non_positive",
            "/stock/d wire.wrong_form",
        )
        bothFind<Basket>(
            """{"payment":{"limit":0,"type":"card"},"stock":{"c":0}}""",
            *arrayOf(
                "/payment/holder required.missing",
                "/payment/limit positive_int.non_positive",
                "/stock/c positive_int.non_positive",
            ),
        )
        bothFind<Basket>("""{"payment":{"type":"iou"},"stock":{}}""", "/payment/type parse.unknown_option")
        bothFind<Basket>("""{"payment":{},"stock":{}}""", "/payment/type required.missing")
    }

    @Test
    fun `both modules find exactly the fields that are wrong in every combination`() {
        val fields = listOf(
            Triple("/email", "\"ann@example.com\"", "\"nope\""),
            Triple("/ship_to/city", "\"Leeds\"", "\"\""),
            Triple("/ship_to/country", "\"GB\"", "17"),
            Triple("/items/0/name", "\"Dune\"", "null"),
            Triple("/items/1/quantity", "2", "0"),
            Triple("/total", """{"amount":"1.00","currency":"EUR"}""", """{"amount":"x","currency":"EUR"}"""),
            Triple("/copies", "1", "{}"),
        )
        val template = """{"copies":/copies,"items":[{"quantity":1,"name":/items/0/name},{"name":"X","quantity":/items/1/quantity}],""" +
            """"email":/email,"ship_to":{"country":/ship_to/country,"city":/ship_to/city},"total":/total}"""
        for (chosen in 1 until (1 shl fields.size)) {
            val isBad = List(fields.size) { chosen shr it and 1 == 1 }
            val body =
                fields.foldIndexed(template) { index, text, (path, good, bad) ->
                    text.replace(path, if (isBad[index]) bad else good)
                }
            val expected = fields.filterIndexed { index, _ -> isBad[index] }.map { it.first }
            assertEquals(expected, errors<Checkout>(body).map { it.substringBefore(' ') }, body)
        }
    }

    @Test
    fun `text that is not JSON is malformed even after a rejected value`() {
        for (body in listOf("", " ", "{", """{"name":"","quantity":0""", """{"name":"","quantity":0} x""")) {
            assertIs<DecodingError.Malformed>(either { mapper.decodeWithJackson<Item>(body) }.leftOrNull(), body)
            assertIs<DecodingError.Malformed>(either { json.decodeValidated<Item>(body) }.leftOrNull(), body)
        }
    }

    @Test
    fun `an unknown option lists the names in the document`() {
        fun texts(
            body: String,
        ) = assertIs<DecodingError.InvalidValue>(either { mapper.decodeWithJackson<Basket>(body) }.leftOrNull()).messages.map {
            it.text
        }
        assertEquals(listOf("Choose one of: card, transfer."), texts("""{"payment":{"type":"iou"},"stock":{}}"""))
        val wrapping = either { mapper.decodeWithJackson<Wrapping>("\"box\"") }.leftOrNull()
        assertEquals("Choose one of: plain, gift.", assertIs<DecodingError.InvalidValue>(wrapping).messages.single().text)
    }

    @Test
    fun `dates and instants of the JDK say what they expect`() {
        assertEquals(
            listOf("/from parse.not_a_date", "/until parse.not_a_date", "/bookedAt parse.not_an_instant"),
            errors<Stay>("""{"from":"31/01/2026","until":"x","bookedAt":"now"}"""),
        )
    }

    @Test
    fun `aliases keep the name in the document and library lists check every element`() {
        assertEquals(
            listOf("/mail email.invalid_format", "/tags/0 positive_int.non_positive", "/tags/2 wire.wrong_form"),
            errors<Renamed>("""{"tags":[0,1,"x"],"mail":"nope"}"""),
        )
        assertEquals(listOf("/tags/1 required.missing"), errors<Renamed>("""{"mail":"a@example.com","tags":[1,null]}"""))
        assertEquals(listOf("/tags unique_list.duplicate"), errors<Renamed>("""{"mail":"a@example.com","tags":[1,1]}"""))
    }

    @Test
    fun `a failure of the whole object is found when every part of it is good`() {
        val card = """{"type":"card","holder":"Ann","limit":1}"""
        val transfer = """{"limit":1,"type":"transfer"}"""
        assertEquals(
            listOf("/0/wrapping required.missing", "/1/wrapping required.missing"),
            errors<List<Paid>>(
                """[{"payments":[$card,$transfer,$card],"last":$transfer,"wrapping":null},{"payments":[],"last":$card,"wrapping":null}]""",
            ),
        )
        assertEquals(
            listOf("/wrapping required.missing"),
            errors<Shapes>("""{"shapes":[{"type":"unit"},{"type":"unit","size":1},{"type":"unit"}],"wrapping":null}"""),
        )
    }

    /** Decodes [bad] and expects [errors], which must not include a field that Jackson accepts in [good]. */
    private inline fun <reified A : Any> strictFinds(good: String, bad: String, vararg errors: String) {
        val _ = strict.readValue(good, object : TypeReference<A>() {})
        assertEquals(errors.toList(), either { strict.decodeWithJackson<A>(bad) }.leftOrNull().lines(), bad)
    }

    @Test
    fun `fields that Jackson ignores or collects are not reported as unknown`() {
        strictFinds<IgnoringHolder>(
            """{"inner":{"name":"a","quantity":1,"noise":1}}""",
            """{"inner":{"name":"a","quantity":0,"noise":1}}""",
            "/inner/quantity positive_int.non_positive",
        )
        strictFinds<Ignoring>(
            """{"low":1,"secret":1}""",
            """{"low":0,"secret":1,"next":2,"other":3}""",
            "/low positive_int.non_positive",
            "/next wire.unknown_field",
            "/other wire.unknown_field",
        )
        strictFinds<Extensible>(
            """{"low":1,"a":1,"b":2}""",
            """{"low":0,"a":0,"b":2}""",
            "/low positive_int.non_positive",
            "/a positive_int.non_positive",
        )
    }

    @Test
    fun `a class whose fields depend on each other is read as a whole`() {
        strictFinds<Wrapper>(
            """{"count":1,"email":"a@example.com","low":1}""",
            """{"count":1,"email":"x","low":1}""",
            "/email email.invalid_format",
        )
        // Jackson leaves the name of a field whose type is named by another field out of its path.
        strictFinds<List<Parcel>>(
            """[{"content":{"name":"a","quantity":1},"kind":"item"}]""",
            """[{"content":{"name":"","quantity":0},"kind":"item","low":1},{"low":0}]""",
            "/0/name non_blank_string.blank",
            "/0/quantity positive_int.non_positive",
            "/1/low positive_int.non_positive",
        )
        strictFinds<List<Employee>>(
            """[{"id":1,"level":1},{"id":2,"boss":1}]""",
            """[{"id":1,"level":0}]""",
            "/0/level positive_int.non_positive",
        )
        strictFinds<Wrapped>(
            """[{"name":"a","quantity":1}]""",
            """[{"name":"","quantity":0},{"name":"a","quantity":0}]""",
            "/0/name non_blank_string.blank",
            "/0/quantity positive_int.non_positive",
            "/1/quantity positive_int.non_positive",
        )
    }

    @Test
    fun `a required field that may be null is only missing when it is absent`() {
        strictFinds<Chosen>("""{"low":null,"high":1}""", """{"low":null,"high":0}""", "/high positive_int.non_positive")
        strictFinds<Chosen>("""{"low":1,"high":1}""", """{"high":0}""", "/low required.missing", "/high positive_int.non_positive")
    }

    @Test
    fun `a class with setters is checked too`() {
        assertEquals(listOf("/count wire.wrong_form", "/email email.invalid_format"), errors<PlainBean>("""{"email":"x","count":"x"}"""))
    }

    @Test
    fun `a failed require is a programmer error unless a field was rejected first`() {
        assertFailsWith<DatabindException> { either { mapper.decodeWithJackson<Range>("""{"low":2,"high":1}""") } }
        assertEquals(
            listOf("/0/low positive_int.non_positive"),
            errors<List<Range>>("""[{"low":0,"high":1},{"low":2,"high":1}]"""),
        )
    }

    @Test
    fun `a composite is read from its input class with every failure at its field`() {
        val module = SimpleModule().addDeserializer(
            Party::class.java,
            Party.asJacksonDeserializer("example.Party", Party.Input::class.java),
        )
        val parties = mapper.rebuild().addModule(module).build()
        val body = """[{"host":null,"guests":["a@example.com","x"]},{"host":"x"}]"""
        assertEquals(
            listOf("/0/host required.missing", "/0/guests/1 email.invalid_format", "/1/guests required.missing"),
            either { parties.decodeWithJackson<List<Party>>(body) }.leftOrNull().lines(),
        )
    }

    @Test
    fun `problem details are written in the same form by both modules`() {
        val found = either {
            mapper.decodeWithJackson<Checkout>("""{"email":"x","copies":"x","nights":{"start":"x"}}""")
        }.leftOrNull()!!
        val malformed = either { mapper.decodeWithJackson<Checkout>("{") }.leftOrNull()!!
        for (problem in listOf(
            found.toProblemDetails(instance = "/orders/1"),
            found.toProblemDetails(detail = null),
            malformed.toProblemDetails(),
        )) {
            val expected = json.encodeToString(ProblemDetailsSerializer, problem)
            assertEquals(mapper.readTree(expected), mapper.readTree(mapper.writeValueAsString(problem)))
        }
    }

    @Test
    fun `both modules report a null in a list or map whose type excludes it`() {
        bothFind<Checkout>(
            """{"email":"a@example.com","ship_to":{"city":"a","country":"GB"},"items":[null],"total":{"amount":"1.00","currency":"EUR"}}""",
            "/items/0 required.missing",
        )
        bothFind<Basket>(
            """{"payment":{"type":"transfer","limit":0},"stock":{"a":null}}""",
            "/payment/limit positive_int.non_positive",
            "/stock/a required.missing",
        )
    }

    @Test
    fun `a scalar in quotes is still a number for a plain Int`() {
        val body = """{"count":"3"}"""
        assertEquals(3, either { mapper.decodeWithJackson<PlainBean>(body) }.getOrNull()?.count)
        val strictScalars = mapper.rebuild().disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build()
        assertEquals(
            listOf("/count wire.wrong_form"),
            either {
                strictScalars.decodeWithJackson<PlainBean>(body)
            }.leftOrNull().lines(),
        )
    }

    @Test
    fun `direct calls report the first failure with its place in the document`() {
        val failure = assertFailsWith<InvalidValueException> {
            mapper.readValue("""{"payment":{"type":"card","holder":"","limit":0}}""", Basket::class.java)
        }
        assertEquals("/payment/holder", failure.errors.single().path.toJsonPointer())
    }
}
