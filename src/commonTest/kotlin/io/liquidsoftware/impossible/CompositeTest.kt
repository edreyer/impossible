package io.liquidsoftware.impossible

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.raise.Raise
import arrow.core.raise.either
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.geo.GeoPoint
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.money.PositiveMoney
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.text.NonBlankString
import io.liquidsoftware.impossible.time.DateChecks
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private data class PlaceInput(val street: String, val country: String)

private data class Place(val street: NonBlankString, val country: CountryCode) {
    companion object : Composite<PlaceInput, Place> {
        override fun CompositeScope.build(input: PlaceInput): Place {
            val street by NonBlankString.field(input.street)
            val country by CountryCode.field(input.country)
            return Place(street, country)
        }
    }
}

/** Accepts null itself, so null input is not a missing field. */
private object OptionalNickname : ValueFactory<String?, NonBlankString.Error, String> {
    context(raise: Raise<NonBlankString.Error>)
    override fun from(value: String?): String = value?.let { NonBlankString.from(it).value } ?: "anonymous"
}

private data class ParcelInput(
    val contact: String? = "ada@example.com",
    val backup: String? = null,
    val nickname: String? = null,
    val address: PlaceInput? = PlaceInput("1 Main St", "GB"),
    val stops: List<PlaceInput>? = emptyList(),
    val price: Money.Text? = Money.Text("9.99", "EUR"),
    val place: GeoPoint.Input = GeoPoint.Input(52.0, 4.0),
    val minimum: Int = 1,
    val maximum: Int = 2,
    val seats: Int? = 1,
)

private data class Parcel(
    val contact: Email,
    val backup: Email?,
    val nickname: String,
    val address: Place,
    val stops: List<Place>,
    val price: PositiveMoney,
    val place: GeoPoint,
    val limits: IntRange,
    val seats: PositiveInt,
) {
    companion object : Composite<ParcelInput, Parcel> {
        override fun CompositeScope.build(input: ParcelInput): Parcel {
            // A computed field first, so nothing depends on the order of declaration.
            val limits by field {
                val minimum by PositiveInt.field(input.minimum)
                val maximum by PositiveInt.field(input.maximum)
                ensure(minimum <= maximum) {
                    ErrorMessage("limits.order", "The maximum must not be below the minimum.")
                }
                minimum.value..maximum.value
            }
            val contact by Email.field(input.contact)
            val backup by Email.optional().field(input.backup)
            val nickname by OptionalNickname.field(input.nickname)
            val address by Place.field(input.address)
            val stops by Place.list(0..2).field(input.stops)
            val amount by Money.parser.field(input.price, name = "unit_price")
            val price by field(name = "unit_price") { PositiveMoney.from(amount) }
            val place by GeoPoint.field(input.place)
            val seats by PositiveInt.required().field(input.seats)
            return Parcel(contact, backup, nickname, address, stops, price, place, limits, seats)
        }
    }
}

private abstract class Entity(val label: String)

private abstract class Registry {
    var built = 0
        protected set
}

/** The class and its companion each have a superclass, and the companion keeps its own rule. */
private class Table(val seats: PositiveInt) : Entity("table") {
    companion object : Registry(), Composite<Int, Table> {
        private const val MAX_SEATS = 8
        private val seatRule = PositiveInt.ensure("table.seats", "Seat at most $MAX_SEATS.") { it.value <= MAX_SEATS }

        override fun CompositeScope.build(input: Int): Table {
            val seats by seatRule.field(input)
            return Table(seats).also { built++ }
        }
    }
}

private data class NightStay(val guest: Email, val night: LocalDate)

context(_: Raise<Invalid>, _: Clock, _: TimeZone)
private fun nightStay(guest: String, night: LocalDate): NightStay = composite {
    val email by Email.field(guest, name = "guest")
    val date by DateChecks.future().field(night, name = "night")
    NightStay(email, date)
}

class CompositeTest {
    private fun errors(input: ParcelInput): List<String> = codes(Parcel.fromEither(input))

    private fun codes(result: Either<Invalid, *>): List<String> =
        result.leftOrNull().orEmpty().map { "${it.path} ${it.error.describe().code}" }

    @Test
    fun `valid input builds the value and null stays null only where it is allowed`() {
        val shipment = Parcel.fromEither(ParcelInput(stops = listOf(PlaceInput("2 Side St", "NL")))).getOrNull()!!
        assertEquals("ada@example.com", shipment.contact.value)
        assertEquals(null, shipment.backup)
        assertEquals("anonymous", shipment.nickname)
        assertEquals("NL", shipment.stops.single().country.value)
        assertEquals("9.99 EUR", shipment.price.toString())
        assertEquals(1..2, shipment.limits)
    }

    @Test
    fun `every failure is reported at its field in declaration order`() {
        val input = ParcelInput(
            contact = "nope",
            backup = "",
            nickname = " ",
            address = PlaceInput("", "gb"),
            stops = listOf(PlaceInput("2 Side St", "NL"), PlaceInput(" ", "ZZ")),
            price = Money.Text("abc", "zzz"),
            place = GeoPoint.Input(91.0, 181.0),
            minimum = 0,
            maximum = -1,
            seats = 0,
        )
        assertEquals(
            listOf(
                "minimum positive_int.non_positive",
                "maximum positive_int.non_positive",
                "contact email.invalid_format",
                "backup email.invalid_format",
                "nickname non_blank_string.blank",
                "address.street non_blank_string.blank",
                "address.country country_code.unsupported",
                "stops[1].street non_blank_string.blank",
                "stops[1].country country_code.unsupported",
                "unit_price money.invalid_amount",
                "unit_price currency.unsupported",
                "place geo_point.latitude_out_of_range",
                "place geo_point.longitude_out_of_range",
                "seats positive_int.non_positive",
            ),
            errors(input),
        )
    }

    @Test
    fun `null input is reported as missing by every kind of factory`() {
        val input = ParcelInput(contact = null, address = null, stops = null, price = null, seats = null)
        assertEquals(
            listOf("contact", "address", "stops", "unit_price", "seats").map { "$it required.missing" },
            errors(input),
        )
    }

    @Test
    fun `a computed field reports its own check and is skipped when an input failed`() {
        assertEquals(listOf("limits limits.order"), errors(ParcelInput(minimum = 3)))
        assertEquals(listOf("unit_price positive_money.non_positive"), errors(ParcelInput(price = Money.Text("0", "EUR"))))
        assertEquals(listOf("minimum positive_int.non_positive"), errors(ParcelInput(minimum = 0)))
    }

    @Test
    fun `an error raised outside a field belongs to the whole value`() {
        val passwords = object : Composite<Pair<String, String>, NonBlankString> {
            override fun CompositeScope.build(input: Pair<String, String>): NonBlankString {
                val (first, second) = input
                val password by NonBlankString.field(first)
                ensure(first == second) { ErrorMessage("signup.passwords_differ", "Enter the same password twice.") }
                return password
            }
        }
        assertEquals(listOf(" signup.passwords_differ"), codes(passwords.fromEither("a" to "b")))
        assertEquals(
            listOf("password non_blank_string.blank", " signup.passwords_differ"),
            codes(passwords.fromEither("" to "b")),
        )
        assertEquals("a", passwords.fromTrusted("a" to "a").value)
    }

    @Test
    fun `a composite leaves the superclass and the members of its companion free`() {
        assertEquals(listOf("[1].seats table.seats"), codes(Table.list().fromEither(listOf(2, 9))))
        assertEquals("table", Table.fromTrusted(8).label)
        assertEquals(2, Table.built)
    }

    @Test
    fun `ensure tells the compiler what it checked`() {
        val name = object : Composite<String?, String> {
            override fun CompositeScope.build(input: String?): String {
                val length by field {
                    ensure(input != null) { RequiredError.Missing }
                    input.length
                }
                return "$length"
            }
        }
        assertEquals(Either.Right("3"), name.fromEither("abc"))
        assertEquals(listOf("length required.missing"), codes(name.fromEither(null)))
    }

    @Test
    fun `a field that is never read still fails the value`() {
        val composite = object : Composite<Int, String> {
            override fun CompositeScope.build(input: Int): String {
                val unread by PositiveInt.field(input)
                return "built"
            }
        }
        assertEquals(listOf("unread positive_int.non_positive"), codes(composite.fromEither(0)))
        assertEquals(Either.Right("built"), composite.fromEither(1))
    }

    @Test
    fun `the function form takes several inputs and a clock`() {
        val clock = object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-22T10:00:00Z")
        }
        fun book(guest: String, night: LocalDate): Either<Invalid, NightStay> =
            context(clock, TimeZone.UTC) { either { nightStay(guest, night) } }

        assertEquals(
            listOf("guest email.invalid_format", "night date.not_future"),
            codes(book("nope", LocalDate(2026, 12, 22))),
        )
        assertEquals(LocalDate(2026, 12, 23), book("ada@example.com", LocalDate(2026, 12, 23)).getOrNull()?.night)
    }

    @Test
    fun `an unexpected exception is not turned into a validation error`() {
        val broken = object : Composite<Int, Int> {
            override fun CompositeScope.build(input: Int): Int {
                val computed by field { check(input > 0) { "bug" } }
                computed
                return input
            }
        }
        assertFailsWith<IllegalStateException> { broken.fromEither(0) }
    }

    @Test
    fun `a composite with precise errors can be a field when its errors describe themselves`() {
        val precise = object : ValueFactory<Int, NonEmptyList<FieldError<PositiveInt.Error>>, PositiveInt> {
            context(raise: Raise<NonEmptyList<FieldError<PositiveInt.Error>>>)
            override fun from(value: Int): PositiveInt = validate {
                val inner by PositiveInt.fieldAt(value) { it }
                inner
            }
        }
        val outer = object : Composite<Int, PositiveInt> {
            override fun CompositeScope.build(input: Int): PositiveInt {
                val count by precise.field(input)
                return count
            }
        }
        assertEquals(listOf("count.inner positive_int.non_positive"), codes(outer.fromEither(-1)))
    }

    private fun build(block: CompositeScope.() -> Any): Either<Invalid, Any> = either { composite { block() } }

    @Test
    fun `a field without by throws whatever the input is`() {
        for (email in listOf("ada@example.com", "nope")) {
            for (seats in listOf(1, 0)) {
                val failure = assertFailsWith<IllegalStateException> {
                    build {
                        val contact by Email.field(email)
                        val _ = PositiveInt.field(seats)
                        contact
                    }
                }
                assertTrue("'contact'" in failure.message.orEmpty(), failure.message)
            }
        }
    }

    @Test
    fun `every kind of field needs by at any depth`() {
        val undeclared = listOf<CompositeScope.() -> Any>(
            { Email.field(null as String?) },
            { Email.optional().field(null) },
            { Email.required().field("ada@example.com") },
            { Money.parser.field(Money.Text("1.00", "EUR")) },
            { Place.field(PlaceInput("1 Main St", "GB")) },
            { PositiveInt.list().field(listOf(1)) },
            { field { ensure(false) { ErrorMessage("rule.broken", "Broken.") } } },
        )
        for (create in undeclared) {
            assertFailsWith<IllegalStateException> { build(create) }
            assertFailsWith<IllegalStateException> {
                build {
                    val outer by field {
                        val _ = create()
                        1
                    }
                    outer
                }
            }
        }
    }

    @Test
    fun `a field may be created first and declared later`() {
        fun CompositeScope.contact(raw: String) = Email.field(raw, name = "contact_email")
        val built = build {
            val stored = PositiveInt.field(3)
            val seats by stored
            val contact by contact("nope")
            listOf(seats, contact)
        }
        assertEquals(listOf("contact_email email.invalid_format"), codes(built))
    }
}
