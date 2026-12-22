package io.liquidsoftware.impossible.jackson

import arrow.core.raise.either
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.fromTrusted
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.map
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.serialization.decodeValidated
import io.liquidsoftware.impossible.serialization.impossibleSerializersModule
import io.liquidsoftware.impossible.toProblemDetails
import io.liquidsoftware.impossible.within
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.jacksonMapperBuilder
import tools.jackson.module.kotlin.kotlinModule
import java.util.Optional
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue
import io.liquidsoftware.impossible.jackson.decodeValidated as decodeWithJackson

@Serializable
private data class Totals(val count: Int, @Contextual val n: PositiveInt, val big: Long = 0, val parts: List<Int> = emptyList())

@Serializable
private data class Keyed(
    val countries: Map<@Contextual CountryCode, Int> = emptyMap(),
    val people: Map<@Contextual Email, Int> = emptyMap(),
    val prices: Map<@Contextual Decimal, @Contextual PositiveInt> = emptyMap(),
    val seats: Map<@Contextual PositiveInt, Int> = emptyMap(),
)

@Serializable
private data class Row(val values: List<@Contextual PositiveInt>, val more: List<@Contextual PositiveInt> = emptyList())

@Serializable
private data class Tree(@Contextual val n: PositiveInt, val children: List<Tree> = emptyList())

private data class Loose(
    val n: PositiveInt,
    val meta: JsonNode,
    val nickname: Optional<String>,
    val tags: List<String>,
)

@JvmInline
internal value class Shelf private constructor(val number: Int) {
    companion object : ValueFactory<Int, ValidationError, Shelf> by (within(1..9).map { Shelf(it) })
}

internal data class Book(val shelf: Shelf, val email: Email)

/** Documents made to cost more than they should, or to be read in an unusual way. */
class HostileJsonTest {
    private val mapper = jacksonMapperBuilder().addModule(ImpossibleModule()).build()
    private val json = Json { serializersModule = impossibleSerializersModule }

    private fun DecodingError?.lines(): List<String> =
        assertIs<DecodingError.InvalidValue>(this, "$this").toProblemDetails().errors.map { "${it.pointer} ${it.code}" }

    private inline fun <reified A : Any> errors(body: String, mapper: JsonMapper = this.mapper): List<String> =
        either { mapper.decodeWithJackson<A>(body) }.leftOrNull().lines()

    private inline fun <reified A : Any> bothFind(body: String, vararg expected: String) {
        assertEquals(expected.toList(), errors<A>(body), "Jackson: $body")
        assertEquals(expected.toList(), either { json.decodeValidated<A>(body) }.leftOrNull().lines(), "kotlinx: $body")
    }

    private fun <A> quickly(work: () -> A): A {
        val (result, duration) = measureTimedValue(work)
        assertTrue(duration < 5.seconds, "Took $duration")
        return result
    }

    @Test
    fun `a number that does not fit its type has the wrong form wherever it is`() {
        val tooLarge = "/count wire.wrong_form"
        val rejected = "/n positive_int.non_positive"
        bothFind<Totals>("""{"count":3000000000,"n":1}""", tooLarge)
        bothFind<Totals>("""{"count":3000000000,"n":0}""", tooLarge, rejected)
        bothFind<Totals>("""{"n":0,"count":3000000000}""", tooLarge, rejected)
        bothFind<Totals>("""{"n":1,"count":1,"big":99999999999999999999}""", "/big wire.wrong_form")
        bothFind<Totals>("""{"n":1,"count":1,"parts":[1,3000000000,"x"]}""", "/parts/1 wire.wrong_form", "/parts/2 wire.wrong_form")
        bothFind<List<Int>>("[3000000000]", "/0 wire.wrong_form")
        bothFind<Int>("3000000000", " wire.wrong_form")
        bothFind<Totals>("""{"n":0,"count":1e400}""", tooLarge, rejected)
    }

    @Test
    fun `map keys are validated like values`() {
        bothFind<Keyed>("""{"countries":{"GB":1,"xx":2}}""", "/countries/xx country_code.unsupported")
        bothFind<Keyed>("""{"people":{"nope":1}}""", "/people/nope email.invalid_format")
        bothFind<Keyed>("""{"prices":{"x":1}}""", "/prices/x decimal.invalid_format")
        bothFind<Keyed>("""{"seats":{"0":1,"x":1}}""", "/seats/0 positive_int.non_positive", "/seats/x wire.wrong_form")
        val body = """{"countries":{"GB":1},"people":{"ann@example.com":2},"prices":{"1.50":3},"seats":{"4":5}}"""
        val expected = Keyed(
            mapOf(CountryCode.fromTrusted("GB") to 1),
            mapOf(Email.fromTrusted("ann@example.com") to 2),
            mapOf(Decimal.fromTrusted("1.50") to PositiveInt.fromTrusted(3)),
            mapOf(PositiveInt.fromTrusted(4) to 5),
        )
        assertEquals(expected, either { json.decodeValidated<Keyed>(body) }.getOrNull())
        // Spring registers modules in an order of its own.
        val kotlinFirst = JsonMapper.builder().addModule(kotlinModule()).addModule(ImpossibleModule()).build()
        val kotlinLast = JsonMapper.builder().addModule(ImpossibleModule()).addModule(kotlinModule()).build()
        for (each in listOf(kotlinFirst, kotlinLast)) {
            assertEquals(expected, either { each.decodeWithJackson<Keyed>(body) }.getOrNull())
            assertEquals(body, each.writeValueAsString(expected))
            assertEquals(listOf("/countries/xx country_code.unsupported"), errors<Keyed>("""{"countries":{"xx":1}}""", each))
            assertEquals(listOf("/seats/0 positive_int.non_positive"), errors<Keyed>("""{"seats":{"0":1}}""", each))
            assertEquals(listOf("/n positive_int.non_positive"), errors<Tree>("""{"n":0}""", each))
        }
    }

    @Test
    fun `value classes are validated whatever the order of the modules`() {
        fun own() = ImpossibleModule().addDeserializer(Shelf::class.java, Shelf.asJacksonDeserializer("Shelf", Int::class.java))
        val kotlinFirst = JsonMapper.builder().addModule(kotlinModule()).addModule(own()).build()
        val kotlinLast = JsonMapper.builder().addModule(own()).addModule(kotlinModule()).build()
        for (each in listOf(kotlinFirst, kotlinLast)) {
            assertEquals(
                listOf("/shelf range.outside", "/email email.invalid_format"),
                errors<Book>("""{"shelf":10,"email":"nope"}""", each),
            )
            assertEquals(listOf(" email.invalid_format"), errors<Email>(""""nope"""", each))
        }
    }

    @Test
    fun `only the first hundred failures are reported`() {
        val zeros = List(150) { 0 }.joinToString()
        val limit = DecodingError.InvalidValue.MAX_ERRORS
        val expected = Array(limit) { "/values/$it positive_int.non_positive" }
        bothFind<Row>("""{"values":[$zeros],"more":[$zeros]}""", *expected)
        val many = List(200_000) { 0 }.joinToString()
        assertEquals(limit, quickly { errors<Row>("""{"values":[$many]}""") }.size)
        val unknown = List(150) { """"u$it":1""" }.joinToString()
        val strict = mapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
        assertEquals(limit, errors<Tree>("""{"n":0,$unknown}""", strict).size)
    }

    @Test
    fun `a deeply nested document does not exhaust the stack`() {
        fun nested(levels: Int) = """{"n":0,"children":[""" + """{"n":1,"children":[""".repeat(levels - 1) + """{"n":0}""" + "]}".repeat(
            levels,
        )
        bothFind<Tree>(nested(20), "/n positive_int.non_positive", "/children/0".repeat(20) + "/n positive_int.non_positive")
        for (levels in listOf(50, 100, 150)) {
            assertEquals(
                listOf("/n positive_int.non_positive", "/children/0".repeat(levels) + "/n positive_int.non_positive"),
                errors<Tree>(nested(levels)),
            )
        }
    }

    @Test
    fun `a field that has a value for null is never reported as missing`() {
        val emptyLists = jacksonMapperBuilder().addModule(ImpossibleModule())
            .withConfigOverride(List::class.java) { it.setNullHandling(JsonSetter.Value.forValueNulls(Nulls.AS_EMPTY)) }
            .build()
        val rejected = listOf("/n positive_int.non_positive")
        assertEquals(rejected, errors<Loose>("""{"n":0,"meta":null,"nickname":null,"tags":null}""", emptyLists))
        assertEquals(rejected, errors<Loose>("""{"n":0,"meta":{},"tags":[]}"""))
        assertEquals(rejected + "/tags required.missing", errors<Loose>("""{"n":0,"meta":null,"nickname":null,"tags":null}"""))
        assertEquals(listOf("/n positive_int.non_positive", "/meta required.missing"), errors<Loose>("""{"n":0}""", emptyLists))
    }

    @Test
    fun `a repeated key that the mapper rejects does not escape as an exception`() {
        val strict = mapper.rebuild().enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build()
        assertEquals(listOf("/n positive_int.non_positive"), errors<Tree>("""{"n":0,"n":1}""", strict))
    }
}
