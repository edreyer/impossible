package io.liquidsoftware.impossible.tutorial.step00

import arrow.core.NonEmptyList
import io.liquidsoftware.impossible.Composite
import io.liquidsoftware.impossible.CompositeScope
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.Parse
import io.liquidsoftware.impossible.ProblemDetails
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.andThen
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.ensure
import io.liquidsoftware.impossible.fromEither
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.map
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.money.PositiveMoney
import io.liquidsoftware.impossible.nonEmptyList
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.optional
import io.liquidsoftware.impossible.text
import io.liquidsoftware.impossible.toProblemDetails
import io.liquidsoftware.impossible.within
import kotlinx.datetime.LocalDate
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals

// Code for docs/tutorial/00-quick-start.md. Keep the two in step: TutorialSnippetsTest
// checks that every snippet in the chapter appears here.

fun greeting(raw: String): String = Email.fromEither(raw).fold(
    ifLeft = { error -> error.describe().text },
    ifRight = { email -> "Welcome, $email" },
)

@JvmInline
value class City private constructor(val value: String) {
    companion object : ValueFactory<String, ValidationError, City> by (text(80, trim = true).map { City(it) })
}

/** An ISBN-13: thirteen digits whose check digit is correct. */
@JvmInline
value class Isbn private constructor(val value: String) {
    companion object : ValueFactory<String, ValidationError, Isbn> by (
        text(13)
            .ensure("isbn.digits", "Enter all 13 digits of the ISBN.") {
                it.length == 13 && it.all { char -> char in '0'..'9' }
            }
            .ensure("isbn.check_digit", "Check the ISBN for a typing mistake.") { hasValidCheckDigit(it) }
            .map { Isbn(it) }
        )
}

fun hasValidCheckDigit(digits: String): Boolean =
    digits.mapIndexed { index, digit -> (digit - '0') * if (index % 2 == 0) 1 else 3 }.sum() % 10 == 0

data class AddressInput(val street: String, val city: String, val country: String)

data class LineInput(val isbn: String, val copies: Int)

data class OrderInput(
    val email: String?,
    val invoiceEmail: String?,
    val shipTo: AddressInput,
    val lines: List<LineInput>,
    val total: Money.Text,
)

data class Address(val street: String, val city: City, val country: CountryCode) {
    companion object : Composite<AddressInput, Address> {
        override fun CompositeScope.build(input: AddressInput): Address {
            val street by text(120).field(input.street)
            val city by City.field(input.city)
            val country by CountryCode.field(input.country)
            return Address(street, city, country)
        }
    }
}

data class Line(val isbn: Isbn, val copies: Int) {
    companion object : Composite<LineInput, Line> {
        override fun CompositeScope.build(input: LineInput): Line {
            val isbn by Isbn.field(input.isbn)
            val copies by within(1..10).field(input.copies)
            return Line(isbn, copies)
        }
    }
}

data class Order(
    val email: Email,
    val invoiceEmail: Email?,
    val shipTo: Address,
    val lines: NonEmptyList<Line>,
    val copies: Int,
    val total: PositiveMoney,
) {
    companion object : Composite<OrderInput, Order> {
        override fun CompositeScope.build(input: OrderInput): Order {
            val email by Email.field(input.email)
            val invoiceEmail by Email.optional().field(input.invoiceEmail)
            val shipTo by Address.field(input.shipTo, name = "ship_to")
            val lines by Line.nonEmptyList().field(input.lines)
            val total by PositiveMoney.parser.field(input.total)
            val copies by field(name = "lines") {
                val sum = lines.sumOf { it.copies }
                ensure(sum <= 20) { ErrorMessage("order.too_many_copies", "An order holds at most 20 copies.") }
                sum
            }
            return Order(email, invoiceEmail, shipTo, lines, copies, total)
        }
    }
}

enum class Sort { TITLE, PRICE }

data class Search(val page: PositiveInt, val sort: Sort?, val publishedAfter: LocalDate?) {
    companion object : Composite<Map<String, String>, Search> {
        override fun CompositeScope.build(input: Map<String, String>): Search {
            val page by Parse.int.andThen(PositiveInt).field(input["page"])
            val sort by Parse.enum<Sort> { it.name.lowercase() }.optional().field(input["sort"])
            val publishedAfter by Parse.date.optional().field(input["published_after"], name = "published_after")
            return Search(page, sort, publishedAfter)
        }
    }
}

fun problemOf(input: OrderInput): ProblemDetails? = Order.fromEither(input).leftOrNull()?.toProblemDetails()

class Step00QuickStartTest {
    private val valid = OrderInput(
        email = "reader@example.com",
        invoiceEmail = null,
        shipTo = AddressInput("1 Library Lane", " Leeds ", "GB"),
        lines = listOf(LineInput("9780306406157", 2)),
        total = Money.Text("24.00", "GBP"),
    )

    @Test
    fun `a value prints as itself and an error describes itself`() {
        assertEquals("Welcome, ada@example.com", greeting("ada@example.com"))
        assertEquals("Enter an email address such as name@example.com.", greeting("nope"))
    }

    @Test
    fun `an own type reports the first rule that fails`() {
        fun code(raw: String) = Isbn.fromEither(raw).leftOrNull()?.describe()?.code
        assertEquals("non_blank_string.blank", code(""))
        assertEquals("isbn.digits", code("978-030640615"))
        assertEquals("isbn.check_digit", code("9780306406158"))
        assertEquals(null, code("9780306406157"))
    }

    @Test
    fun `valid input builds the order`() {
        val order = Order.fromEither(valid).getOrNull()!!
        assertEquals("Leeds", order.shipTo.city.value)
        assertEquals("24.00 GBP", order.total.toString())
        assertEquals(1, order.lines.size)
    }

    @Test
    fun `every mistake is reported at its field`() {
        val input = OrderInput(
            email = null,
            invoiceEmail = "nope",
            shipTo = AddressInput("1 Library Lane", "Leeds", "gb"),
            lines = listOf(LineInput("9780306406157", 2), LineInput("123", 11)),
            total = Money.Text("0.00", "GBP"),
        )
        assertEquals(
            listOf(
                "/email" to "required.missing",
                "/invoiceEmail" to "email.invalid_format",
                "/ship_to/country" to "country_code.unsupported",
                "/lines/1/isbn" to "isbn.digits",
                "/lines/1/copies" to "range.outside",
                "/total" to "positive_money.non_positive",
            ),
            problemOf(input)?.errors?.map { it.pointer to it.code },
        )
    }

    @Test
    fun `query parameters become values`() {
        val search = Search.fromEither(mapOf("page" to "2", "sort" to "price", "published_after" to "2026-01-31"))
        assertEquals("Search(page=2, sort=PRICE, publishedAfter=2026-01-31)", search.getOrNull().toString())
        val failures = Search.fromEither(mapOf("page" to "zero", "sort" to "size", "published_after" to "31/01/2026")).leftOrNull()
        assertEquals(
            listOf("parse.not_an_integer", "parse.unknown_option", "parse.not_a_date"),
            failures.orEmpty().map { it.error.describe().code },
        )
    }

    @Test
    fun `rules about all lines are reported at the lines`() {
        fun codes(lines: List<LineInput>) = problemOf(valid.copy(lines = lines))?.errors?.map { it.pointer to it.code }
        assertEquals(listOf("/lines" to "collection.empty"), codes(emptyList()))
        assertEquals(listOf("/lines" to "order.too_many_copies"), codes(List(3) { LineInput("9780306406157", 7) }))
        assertEquals(null, codes(List(2) { LineInput("9780306406157", 10) }))
    }
}
