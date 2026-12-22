package io.liquidsoftware.impossible.serialization

import arrow.core.raise.either
import io.liquidsoftware.impossible.Composite
import io.liquidsoftware.impossible.CompositeScope
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.toProblemDetails
import kotlinx.serialization.Contextual
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.buildSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

@Serializable
private data class Recipients(val to: List<@Contextual Email>, val counts: Map<String, Int> = emptyMap())

@Serializable
private data class Tree(@Contextual val n: PositiveInt, val children: List<Tree> = emptyList())

@Serializable
private data class Scores(val first: List<@Contextual PositiveInt>, val second: List<@Contextual PositiveInt>, val name: String)

@Serializable
internal sealed interface Event {
    @Serializable
    @SerialName("plain")
    data class Plain(@Contextual val n: PositiveInt) : Event

    @Serializable(with = CheckedEventSerializer::class)
    data class Checked(val n: PositiveInt) : Event {
        @Serializable
        @SerialName("input")
        data class Input(val n: Int)

        companion object : Composite<Input, Checked> {
            override fun CompositeScope.build(input: Input): Checked {
                val n by PositiveInt.field(input.n)
                return Checked(n)
            }
        }
    }

    @Serializable(with = RenamedEventSerializer::class)
    @SerialName("renamed")
    data class Renamed(val n: Int) : Event
}

@Serializable
@SerialName("renamed")
private data class RenamedForm(val n: Int)

private object RenamedFormSerializer : KSerializer<Event.Renamed> {
    private val form = RenamedForm.serializer()
    override val descriptor: SerialDescriptor = form.descriptor
    override fun deserialize(decoder: Decoder): Event.Renamed = Event.Renamed(decoder.decodeSerializableValue(form).n)
    override fun serialize(encoder: Encoder, value: Event.Renamed) = error("Not used")
}

/** Reads `count` as `n`. */
internal object RenamedEventSerializer : JsonTransformingSerializer<Event.Renamed>(RenamedFormSerializer) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        JsonObject(element.jsonObject.mapKeys { (key, _) -> if (key == "count") "n" else key })
}

internal object CheckedEventSerializer : KSerializer<Event.Checked> by Event.Checked.asSerializer(
    "checked",
    Event.Checked.Input.serializer(),
    { Event.Checked.Input(it.n.value) },
)

/** A serializer written by hand, which uses what it reads as soon as it has it. */
private class ByHand<T>(
    override val descriptor: SerialDescriptor,
    private val read: CompositeDecoder.(SerialDescriptor) -> T,
) : KSerializer<T> {
    override fun deserialize(decoder: Decoder): T = decoder.decodeStructure(descriptor) { read(descriptor) }
    override fun serialize(encoder: Encoder, value: T) = error("Not used")
}

private inline fun CompositeDecoder.forEachIndex(descriptor: SerialDescriptor, use: (Int) -> Unit) {
    while (true) {
        val index = decodeElementIndex(descriptor)
        if (index == CompositeDecoder.DECODE_DONE) return
        use(index)
    }
}

/** Documents made to cost more than they should, or to break a serializer. */
class HostileJsonTest {
    private val json = Json { serializersModule = impossibleSerializersModule }

    private fun <A> errors(deserializer: DeserializationStrategy<A>, body: String): List<String> {
        val failure = either { json.decodeValidated(deserializer, body) }.leftOrNull()
        return assertIs<DecodingError.InvalidValue>(failure, "$failure").toProblemDetails().errors.map {
            "${it.pointer} ${it.code}"
        }
    }

    // The limit is many times what the work takes, so only a cost that grows faster than the document can pass it.
    private fun <A> quickly(work: () -> A): A {
        val (result, duration) = measureTimedValue(work)
        assertTrue(duration < 5.seconds, "Took $duration")
        return result
    }

    @Test
    fun `a long list of bad values is read in time that fits its size`() {
        val list = quickly { errors(Recipients.serializer(), """{"to":[${List(40_000) { 1 }.joinToString()}]}""") }
        assertEquals("/to/0 wire.wrong_form", list.first())
        val values = List(40_000) { """"$it":"x"""" }.joinToString()
        val map = quickly { errors(Recipients.serializer(), """{"to":[],"counts":{$values}}""") }
        assertEquals("/counts/0 wire.wrong_form", map.first())
    }

    @Test
    fun `only the first hundred failures are reported`() {
        val zeros = List(150) { 0 }.joinToString()
        val limit = DecodingError.InvalidValue.MAX_ERRORS
        assertEquals(100, limit)
        val body = """{"first":[$zeros],"second":[$zeros]}"""
        assertEquals(List(limit) { "/first/$it positive_int.non_positive" }, errors(Scores.serializer(), body))
        val mixed = errors(Scores.serializer(), """{"first":[0,1,0],"second":[$zeros]}""")
        assertEquals(
            listOf("/first/0", "/first/2", "/second/0", "/second/1"),
            mixed.take(4).map {
                it.substringBefore(' ')
            },
        )
        assertEquals(limit, mixed.size)
        val unknown = List(150) { """"u$it":1""" }.joinToString()
        assertEquals(limit, errors(Tree.serializer(), """{"n":0,$unknown}""").size)
    }

    @Test
    fun `a deeply nested document does not exhaust the stack`() {
        fun nested(levels: Int, leaf: Int) = """{"n":1,"children":[""".repeat(levels) + """{"n":$leaf}""" + "]}".repeat(levels)
        assertEquals(listOf("/children/0".repeat(20) + "/n positive_int.non_positive"), errors(Tree.serializer(), nested(20, 0)))
        for (levels in listOf(50, 100, 150)) {
            val deep = nested(levels, 0)
            // Beyond 32 levels of a list in an object, a failure is reported at the value around it.
            assertEquals(
                listOf("/n positive_int.non_positive", "/children/0".repeat(32) + " positive_int.non_positive"),
                errors(Tree.serializer(), deep.replaceFirst("\"n\":1", "\"n\":0")),
            )
        }
    }

    @Test
    fun `a composite as a subclass is checked like any other subclass`() {
        assertEquals(
            Event.Checked(PositiveInt.ONE),
            either { json.decodeValidated(Event.serializer(), """{"type":"checked","n":1}""") }.getOrNull(),
        )
        assertEquals(listOf("/n positive_int.non_positive"), errors(Event.serializer(), """{"type":"checked","n":0}"""))
        assertEquals(listOf("/n positive_int.non_positive"), errors(Event.serializer(), """{"type":"plain","n":0}"""))
        assertEquals(listOf("/n required.missing", "/m wire.unknown_field"), errors(Event.serializer(), """{"type":"checked","m":0}"""))
    }

    @Test
    fun `a subclass that transforms its element is one value`() {
        val events = ListSerializer(Event.serializer())
        val good = """{"type":"renamed","count":1}"""
        assertEquals(listOf("/1/n positive_int.non_positive"), errors(events, """[$good,{"type":"plain","n":0}]"""))
        assertEquals(
            listOf("/0 wire.wrong_form", "/1/n positive_int.non_positive"),
            errors(events, """[{"type":"renamed","count":"x"},{"type":"plain","n":0}]"""),
        )
    }

    @Test
    fun `a serializer that uses each element at once still reports every failure`() {
        val seen = mutableListOf<Any?>()
        val sum = ByHand(ListSerializer(PositiveIntSerializer).descriptor) { list ->
            var sum = 0
            forEachIndex(list) { index ->
                val element = decodeSerializableElement(list, index, PositiveIntSerializer)
                seen += element
                sum += element.value
            }
            sum
        }
        assertEquals(6, either { json.decodeValidated(sum, "[1,2,3]") }.getOrNull())
        seen.clear()
        assertEquals(listOf("/1 positive_int.non_positive", "/3 positive_int.non_positive"), errors(sum, "[1,0,3,-1]"))
        // Without a check, native code that uses a null in place of the element crashes.
        assertEquals(emptyList(), seen.filterNot { it is PositiveInt })
    }

    @Test
    fun `an element that a serializer tolerates is no failure`() {
        val lenient = ByHand(ListSerializer(PositiveIntSerializer).descriptor) { list ->
            buildList {
                forEachIndex(list) { index ->
                    try {
                        add(decodeSerializableElement(list, index, PositiveIntSerializer))
                    } catch (_: SerializationException) {
                        // Leaves it out.
                    }
                }
            }
        }
        val both = MapSerializer(String.serializer(), lenient)
        assertEquals(
            listOf(1, 3),
            either { json.decodeValidated(both, """{"a":[1,0,3]}""") }.getOrNull()?.get("a")?.map {
                it.value
            },
        )
        assertEquals(listOf("/b wire.wrong_form"), errors(both, """{"a":[1,0,3],"b":7}"""))
    }

    @OptIn(InternalSerializationApi::class)
    @Test
    fun `a list with a type for each place reports each by its own type`() {
        val pair = ByHand(
            buildSerialDescriptor("pair", StructureKind.LIST) {
                element("0", PositiveIntSerializer.descriptor)
                element("1", EmailSerializer.descriptor)
            },
        ) { list ->
            var count: PositiveInt? = null
            var email: Email? = null
            forEachIndex(list) { index ->
                when (index) {
                    0 -> count = decodeSerializableElement(list, index, PositiveIntSerializer)
                    1 -> email = decodeSerializableElement(list, index, EmailSerializer)
                    else -> throw SerializationException("Too long")
                }
            }
            count!! to email!!
        }
        assertEquals(PositiveInt.ONE, either { json.decodeValidated(pair, """[1,"a@example.com"]""") }.getOrNull()?.first)
        assertEquals(listOf("/0 positive_int.non_positive"), errors(pair, """[0,"a@example.com"]"""))
        assertEquals(listOf("/0 positive_int.non_positive", "/1 email.invalid_format"), errors(pair, """[0,"nope"]"""))
        assertEquals(listOf("/2 wire.wrong_form"), errors(pair, """[1,"a@example.com",3]"""))
    }

    @Test
    fun `a serializer that needs one field to read another reports the first`() {
        val measure = ByHand(
            buildClassSerialDescriptor("measure") {
                element("limit", PositiveIntSerializer.descriptor)
                element("size", PositiveIntSerializer.descriptor)
            },
        ) { fields ->
            var limit: PositiveInt? = null
            var size = 0
            forEachIndex(fields) { index ->
                if (index == 0) {
                    limit = decodeSerializableElement(fields, index, PositiveIntSerializer)
                } else {
                    size = minOf(limit!!.value, decodeSerializableElement(fields, index, PositiveIntSerializer).value)
                }
            }
            size
        }
        assertEquals(2, either { json.decodeValidated(measure, """{"limit":2,"size":3}""") }.getOrNull())
        assertEquals(listOf("/limit positive_int.non_positive"), errors(measure, """{"limit":0,"size":3}"""))
    }

    @Test
    fun `the keys and the values of a map are both checked after the first failure`() {
        val map = MapSerializer(CountryCodeSerializer, PositiveIntSerializer)
        assertEquals(
            listOf("/xx country_code.unsupported", "/xx positive_int.non_positive", "/NL positive_int.non_positive"),
            errors(map, """{"xx":0,"NL":-1,"DE":1}"""),
        )
    }
}
