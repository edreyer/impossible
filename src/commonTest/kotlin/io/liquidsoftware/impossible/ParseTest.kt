package io.liquidsoftware.impossible

import arrow.core.Either
import io.liquidsoftware.impossible.numeric.PositiveInt
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

private enum class Sort { NEWEST, PRICE_UP }

private data class Search(val page: PositiveInt, val sort: Sort?, val from: LocalDate) {
    companion object : Composite<Map<String, String>, Search> {
        override fun CompositeScope.build(input: Map<String, String>): Search {
            val page by Parse.int.andThen(PositiveInt).field(input["page"])
            val sort by Parse.enum<Sort> { it.name.lowercase() }.optional().field(input["sort"])
            val from by Parse.date.field(input["from"])
            return Search(page, sort, from)
        }
    }
}

class ParseTest {
    private fun <A> rejects(factory: ValueFactory<String, Parse.Error, A>, error: Parse.Error, vararg texts: String) {
        for (text in texts) assertEquals(Either.Left(error), factory.fromEither(text), "'$text'")
    }

    @Test
    fun `integers are an optional sign and ASCII digits within range`() {
        for ((text, value) in mapOf("0" to 0, "42" to 42, "-7" to -7, "+7" to 7, "007" to 7)) {
            assertEquals(Either.Right(value), Parse.int.fromEither(text))
            assertEquals(Either.Right(value.toLong()), Parse.long.fromEither(text))
        }
        for (limit in listOf(Int.MIN_VALUE, Int.MAX_VALUE)) assertEquals(Either.Right(limit), Parse.int.fromEither("$limit"))
        for (limit in listOf(Long.MIN_VALUE, Long.MAX_VALUE)) assertEquals(Either.Right(limit), Parse.long.fromEither("$limit"))
        val malformed = arrayOf("", "-", "+", "--1", " 1", "1 ", "1.0", "1e3", "1_000", "1,000", "0x1F", "١٢", "１", "abc")
        rejects(Parse.int, Parse.Error.NotAnInteger, *malformed)
        rejects(Parse.long, Parse.Error.NotAnInteger, *malformed)
        rejects(
            Parse.int,
            Parse.Error.IntegerOutOfRange(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()),
            "2147483648",
            "-2147483649",
            "9223372036854775808",
            "9".repeat(5_000),
        )
        rejects(
            Parse.long,
            Parse.Error.IntegerOutOfRange(Long.MIN_VALUE, Long.MAX_VALUE),
            "9223372036854775808",
            "-9223372036854775809",
            "9".repeat(5_000),
        )
    }

    @Test
    fun `booleans are exactly true or false`() {
        assertEquals(Either.Right(true), Parse.boolean.fromEither("true"))
        assertEquals(Either.Right(false), Parse.boolean.fromEither("false"))
        rejects(Parse.boolean, Parse.Error.NotABoolean, "", "TRUE", "yes", "1", " true")
    }

    @Test
    fun `dates are real calendar dates in ISO form`() {
        assertEquals(Either.Right(LocalDate(2028, 2, 29)), Parse.date.fromEither("2028-02-29"))
        rejects(
            Parse.date,
            Parse.Error.NotADate,
            "", "2026-02-29", "2026-13-01", "2026-1-1", "20260101", "01-01-2026", "2026-01-01T00:00", " 2026-01-01", "٢٠٢٦-٠١-٠١",
        )
    }

    @Test
    fun `instants need an offset`() {
        val expected = Either.Right(Instant.parse("2026-12-31T10:00:00Z"))
        assertEquals(expected, Parse.instant.fromEither("2026-12-31T10:00:00Z"))
        assertEquals(expected, Parse.instant.fromEither("2026-12-31T11:00:00+01:00"))
        rejects(
            Parse.instant,
            Parse.Error.NotAnInstant,
            "",
            "2026-12-31",
            "2026-12-31T10:00:00",
            "2026-02-30T10:00:00Z",
            "1767175200",
            "2026-12-31 10:00:00Z",
        )
    }

    @Test
    fun `enums match their declared name or the given text exactly`() {
        assertEquals(Either.Right(Sort.PRICE_UP), Parse.enum<Sort>().fromEither("PRICE_UP"))
        rejects(Parse.enum<Sort>(), Parse.Error.UnknownOption(listOf("NEWEST", "PRICE_UP")), "", "newest", "0")
        val wire = Parse.enum<Sort> { it.name.lowercase().replace('_', '-') }
        assertEquals(Either.Right(Sort.PRICE_UP), wire.fromEither("price-up"))
        assertEquals("Choose one of: newest, price-up.", wire.fromEither("x").leftOrNull()?.describe()?.text)
        assertFailsWith<IllegalArgumentException> { Parse.enum<Sort> { "same" } }
    }

    @Test
    fun `query parameters become domain values with every mistake reported`() {
        val valid = mapOf("page" to "2", "sort" to "newest", "from" to "2026-12-01")
        assertEquals(Search(PositiveInt.fromTrusted(2), Sort.NEWEST, LocalDate(2026, 12, 1)), Search.fromTrusted(valid))
        assertEquals(null, Search.fromTrusted(valid - "sort").sort)
        fun codes(parameters: Map<String, String>) =
            Search.fromEither(parameters).leftOrNull().orEmpty().map { "${it.path} ${it.error.describe().code}" }
        assertEquals(
            listOf("page parse.not_an_integer", "sort parse.unknown_option", "from required.missing"),
            codes(mapOf("page" to "two", "sort" to "oldest")),
        )
        assertEquals(listOf("page positive_int.non_positive"), codes(valid + ("page" to "0")))
    }
}
