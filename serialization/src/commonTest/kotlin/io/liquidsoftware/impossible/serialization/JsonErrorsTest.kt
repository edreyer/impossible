package io.liquidsoftware.impossible.serialization

import arrow.core.raise.either
import io.liquidsoftware.impossible.Composite
import io.liquidsoftware.impossible.CompositeScope
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.collections.UniqueList
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.list
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.text.NonBlankString
import io.liquidsoftware.impossible.time.DateRange
import io.liquidsoftware.impossible.toProblemDetails
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Contextual
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonBuilder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlin.coroutines.cancellation.CancellationException
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Instant

private enum class Wrapping {
    @SerialName("plain")
    PLAIN,

    @SerialName("gift")
    GIFT,
}

@JvmInline
@Serializable
private value class Note(val text: String)

@Serializable
private data class ShipTo(@Contextual val city: NonBlankString, @Contextual val country: CountryCode)

@Serializable
private data class Item(@Contextual val name: NonBlankString, @Contextual val quantity: PositiveInt)

@Serializable
private data class Checkout(
    @Contextual val email: Email,
    @SerialName("ship_to") val shipTo: ShipTo,
    val items: List<Item>,
    @Contextual val total: Money,
    val wrapping: Wrapping = Wrapping.PLAIN,
    val note: Note? = null,
    val copies: Int = 1,
)

@Serializable
private sealed interface Payment {
    @Serializable
    @SerialName("card")
    data class Card(@Contextual val holder: NonBlankString, @Contextual val limit: PositiveInt) : Payment

    @Serializable
    @SerialName("cash")
    data object Cash : Payment
}

@Serializable
private data class Basket(val payment: Payment, val stock: Map<String, @Contextual PositiveInt>)

@Serializable
private data class Stay(val from: LocalDate, val until: LocalDate?, val bookedAt: Instant, @Contextual val nights: DateRange)

@Serializable
private data class Numbers(
    val byte: Byte,
    val short: Short,
    val int: Int,
    val long: Long,
    val float: Float,
    val double: Double,
    val boolean: Boolean,
    val char: Char,
    val string: String,
    val unsigned: UInt,
)

@Serializable
private data class Guarded(@Contextual val low: PositiveInt, @Contextual val high: PositiveInt) {
    init {
        constructed += 1
        require(low.value <= high.value) { "programmer error" }
    }

    companion object {
        var constructed = 0
    }
}

@OptIn(ExperimentalSerializationApi::class)
class JsonErrorsTest {
    private fun json(configure: JsonBuilder.() -> Unit = {}) = Json {
        serializersModule = impossibleSerializersModule
        configure()
    }

    private fun <A> errors(deserializer: DeserializationStrategy<A>, body: String, json: Json = json()): List<String> {
        val failure = either { json.decodeValidated(deserializer, body) }.leftOrNull()
        return assertIs<DecodingError.InvalidValue>(failure, "$failure").toProblemDetails().errors.map {
            "${it.pointer} ${it.code}"
        }
    }

    private val order = """{"email":"ann@example.com","ship_to":{"city":"Leeds","country":"GB"},""" +
        """"items":[{"name":"Dune","quantity":1}],"total":{"amount":"12.99","currency":"EUR"}}"""

    @Test
    fun `a rejected value and a value of the wrong form are both reported`() {
        val body = order.replace("ann@example.com", "nope").replace(""""quantity":1""", """"quantity":"one"""")
        assertEquals(listOf("/email email.invalid_format", "/items/0/quantity wire.wrong_form"), errors(Checkout.serializer(), body))
    }

    @Test
    fun `every field of nested objects and lists is checked and missing ones are reported`() {
        val body = """{"total":{"amount":"12.999","currency":"EUR"},"email":"nope","ship_to":{"country":"gb"},""" +
            """"items":[{"name":"Dune","quantity":1},{"name":" ","quantity":0},{"quantity":2},7],""" +
            """"wrapping":"box","note":5,"copies":"x"}"""
        assertEquals(
            listOf(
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
            ),
            errors(Checkout.serializer(), body),
        )
    }

    @Test
    fun `exactly the fields that are wrong are reported in every combination`() {
        // Each field of the order with a good and a bad value, in the order the class declares them.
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
            assertEquals(expected, errors(Checkout.serializer(), body).map { it.substringBefore(' ') }, body)
        }
    }

    @Test
    fun `an object without fields and one with null fields report what is missing`() {
        val missing = listOf("/email", "/ship_to", "/items", "/total").map { "$it required.missing" }
        assertEquals(missing, errors(Checkout.serializer(), "{}"))
        assertEquals(
            missing + "/copies required.missing",
            errors(Checkout.serializer(), """{"email":null,"ship_to":null,"items":null,"total":null,"note":null,"copies":null}"""),
        )
        assertEquals(missing, errors(Checkout.serializer(), "{}", json { explicitNulls = false }))
    }

    @Test
    fun `the root itself can have the wrong form`() {
        for (body in listOf("[]", "7", "\"text\"")) assertEquals(listOf(" wire.wrong_form"), errors(Checkout.serializer(), body))
        assertEquals(listOf(" wire.wrong_form"), errors(ListSerializer(Item.serializer()), "{}"))
    }

    @Test
    fun `sealed types are checked inside the chosen subclass`() {
        val body = """{"payment":{"type":"card","holder":"","limit":0},"stock":{"a/b":1,"c":0,"d":null}}"""
        assertEquals(
            listOf(
                "/payment/holder non_blank_string.blank",
                "/payment/limit positive_int.non_positive",
                "/stock/c positive_int.non_positive",
                "/stock/d required.missing",
            ),
            errors(Basket.serializer(), body),
        )
        assertEquals(
            listOf("/payment/type parse.unknown_option"),
            errors(Basket.serializer(), """{"payment":{"type":"iou"},"stock":{}}"""),
        )
        val unknown = either {
            json().decodeValidated(Basket.serializer(), """{"payment":{"type":"iou"},"stock":{}}""")
        }.leftOrNull()
        assertEquals("Choose one of: card, cash.", assertIs<DecodingError.InvalidValue>(unknown).messages.single().text)
        assertEquals(listOf("/payment/type required.missing"), errors(Basket.serializer(), """{"payment":{},"stock":{}}"""))
        for (payment in listOf("[]", "\"card\"")) {
            assertEquals(listOf("/payment wire.wrong_form"), errors(Basket.serializer(), """{"payment":$payment,"stock":{}}"""))
        }
        assertEquals(
            listOf("/payment/extra wire.unknown_field"),
            errors(Basket.serializer(), """{"payment":{"type":"cash","extra":1},"stock":{}}"""),
        )
    }

    @Test
    fun `sealed types written as arrays are checked too`() {
        val arrays = json { useArrayPolymorphism = true }
        assertEquals(
            listOf("/payment/1/limit positive_int.non_positive", "/stock/a positive_int.non_positive"),
            errors(Basket.serializer(), """{"payment":["card",{"holder":"Ann","limit":0}],"stock":{"a":0}}""", arrays),
        )
        assertEquals(listOf("/payment/0 wire.wrong_form"), errors(Basket.serializer(), """{"payment":[1,{}],"stock":{}}""", arrays))
    }

    @Test
    fun `unknown fields are reported only when the format rejects them`() {
        val body = order.replace("""{"email":"ann@example.com"""", """{"a":1,"email":"nope","b":2""")
        assertEquals(
            listOf("/email email.invalid_format", "/a wire.unknown_field", "/b wire.unknown_field"),
            errors(Checkout.serializer(), body),
        )
        assertEquals(
            listOf("/email email.invalid_format"),
            errors(
                Checkout.serializer(),
                body,
                json {
                    ignoreUnknownKeys = true
                },
            ),
        )
    }

    @Test
    fun `pointers use the names in the document`() {
        @Serializable
        data class Renamed(@JsonNames("mail") @Contextual val email: Email, @Contextual val firstName: NonBlankString)

        val body = """{"mail":"nope","firstName":""}"""
        assertEquals(
            listOf("/mail email.invalid_format", "/firstName non_blank_string.blank"),
            errors(Renamed.serializer(), body),
        )
        val snake = json { namingStrategy = JsonNamingStrategy.SnakeCase }
        assertEquals(
            listOf("/mail email.invalid_format", "/first_name required.missing"),
            errors(Renamed.serializer(), """{"mail":""}""", snake),
        )
    }

    @Test
    fun `dates and instants say what they expect`() {
        val body = """{"from":"31/01/2026","until":"x","bookedAt":"now","nights":{"start":"2026-02-30","endInclusive":7}}"""
        assertEquals(
            listOf(
                "/from parse.not_a_date",
                "/until parse.not_a_date",
                "/bookedAt parse.not_an_instant",
                "/nights/start parse.not_a_date",
                "/nights/endInclusive wire.wrong_form",
            ),
            errors(Stay.serializer(), body),
        )
        // The standard serializer throws a plain IllegalArgumentException for this text.
        assertEquals(listOf(" parse.not_a_date"), errors(LocalDate.serializer(), "\"x\""))
    }

    @Test
    fun `every primitive of the wrong form is reported`() {
        val body = """{"byte":300,"short":"x","int":1.5,"long":true,"float":[],"double":"x",""" +
            """"boolean":1,"char":"ab","string":1,"unsigned":-1}"""
        val fields = listOf("byte", "short", "int", "long", "float", "double", "boolean", "char", "string", "unsigned")
        assertEquals(fields.map { "/$it wire.wrong_form" }, errors(Numbers.serializer(), body))
        assertEquals(listOf("/1 wire.wrong_form"), errors(kotlinx.serialization.serializer<IntArray>(), """[1,"x",3]"""))
    }

    @Test
    fun `an object is not constructed when one of its fields failed`() {
        Guarded.constructed = 0
        assertEquals(listOf("/low positive_int.non_positive"), errors(Guarded.serializer(), """{"low":0,"high":1}"""))
        assertEquals(0, Guarded.constructed)
        // The first failure in a list stands. A failed `require` in a later element does not replace it.
        val list = ListSerializer(Guarded.serializer())
        assertEquals(listOf("/0/low positive_int.non_positive"), errors(list, """[{"low":0,"high":1},{"low":2,"high":1}]"""))
        assertFailsWith<IllegalArgumentException> {
            either { json().decodeValidated(list, """[{"low":2,"high":1}]""") }
        }
    }

    @Test
    fun `lists of the library and maps with typed keys report every element`() {
        val unique = UniqueListSerializer(PositiveIntSerializer)
        assertEquals(listOf("/0 positive_int.non_positive", "/2 required.missing"), errors(unique, "[0,1,null]"))
        assertEquals(listOf(" unique_list.duplicate"), errors(unique, "[1,1]"))
        val map = kotlinx.serialization.builtins.MapSerializer(CountryCodeSerializer, PositiveIntSerializer)
        assertEquals(
            listOf("/xx country_code.unsupported", "/xx positive_int.non_positive", "/GB positive_int.non_positive"),
            errors(map, """{"xx":0,"DE":1,"GB":0}"""),
        )
    }

    @Test
    fun `cancellation passes through the second reading`() {
        val cancelling = object : KSerializer<String> by String.serializer() {
            override fun deserialize(decoder: Decoder): String = throw SerializationException("wrapped", CancellationException("stop"))
        }
        val map = kotlinx.serialization.builtins.MapSerializer(PositiveIntSerializer, cancelling)
        assertFailsWith<CancellationException> { either { json().decodeValidated(map, """{"0":"a"}""") } }
    }

    /** Reads its fields by hand, as the kotlinx.serialization guide shows, and checks them before the structure ends. */
    private object ColorSerializer : KSerializer<List<Int>> by ListSerializer(Int.serializer()) {
        override val descriptor = buildClassSerialDescriptor("Color") {
            element<Int>("red")
            element<Int>("green")
        }

        override fun deserialize(decoder: Decoder): List<Int> = decoder.decodeStructure(descriptor) {
            var red = -1
            var green = -1
            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    0 -> red = decodeIntElement(descriptor, 0)
                    1 -> green = decodeIntElement(descriptor, 1)
                    CompositeDecoder.DECODE_DONE -> break
                    else -> error("Unexpected index: $index")
                }
            }
            require(red in 0..255 && green in 0..255)
            listOf(red, green)
        }
    }

    @Test
    fun `a serializer written by hand never sees a field that failed`() {
        assertEquals(listOf("/red wire.wrong_form", "/green wire.wrong_form"), errors(ColorSerializer, """{"red":"x","green":[]}"""))
    }

    @Test
    fun `a serializer that reads the element itself is one value`() {
        val transforming = object : JsonTransformingSerializer<Item>(Item.serializer()) {
            override fun transformDeserialize(element: JsonElement): JsonElement = element
        }
        assertEquals(
            listOf("/0 non_blank_string.blank", "/1 required.missing"),
            errors(ListSerializer(transforming), """[{"name":"","quantity":1},null]"""),
        )
    }

    @Test
    fun `a repeated key that only the text reader rejects is still an error`() {
        assertEquals(listOf(" positive_int.non_positive"), errors(Item.serializer(), """{"name":"a","quantity":0,"quantity":1}"""))
    }

    private data class Party(val host: Email, val guests: List<Email>) {
        @Serializable
        data class Input(val host: String?, val guests: List<String>)

        companion object : Composite<Input, Party> {
            override fun CompositeScope.build(input: Input): Party {
                val host by Email.field(input.host)
                val guests by Email.list().field(input.guests)
                return Party(host, guests)
            }
        }
    }

    @Test
    fun `a composite is read from its input class with every failure at its field`() {
        val serializer = Party.asSerializer("example.Party", Party.Input.serializer()) { party ->
            Party.Input(party.host.toString(), party.guests.map { it.toString() })
        }
        val list = ListSerializer(serializer)
        assertEquals(
            listOf("/0/host required.missing", "/0/guests/1 email.invalid_format", "/1/guests required.missing"),
            errors(list, """[{"host":null,"guests":["a@example.com","x"]},{"host":"x"}]"""),
        )
        val valid = """[{"host":"a@example.com","guests":[]}]"""
        assertEquals(valid, json().encodeToString(list, either { json().decodeValidated(list, valid) }.getOrNull().orEmpty()))
    }

    @Test
    fun `a problem is written as problem json and read back`() {
        val failure = either { json().decodeValidated(ShipTo.serializer(), """{"city":"","country":"GB"}""") }.leftOrNull()
        val problem = assertIs<DecodingError.InvalidValue>(failure).toProblemDetails()
        val text = json().encodeToString(ProblemDetailsSerializer, problem)
        assertEquals(
            """{"type":"about:blank","title":"The request is not valid.","status":422,"detail":"The request has 1 problem.",""" +
                """"errors":[{"pointer":"/city","code":"non_blank_string.blank","detail":"Enter some text."}]}""",
            text,
        )
        assertEquals(problem, json().decodeFromString(ProblemDetailsSerializer, text))
    }
}
