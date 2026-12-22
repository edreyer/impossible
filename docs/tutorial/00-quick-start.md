# Quick start: a request in one page

**You will learn** the short way to use the library: define your own types, build an
order from untrusted input, and answer with every mistake at once. It is all many
projects need. The numbered steps after this page build the same shop with more
precise errors.

Imports for this page: `Composite`, `ErrorMessage`, `Parse`, `ValidationError`,
`ValueFactory`, `andThen`, `ensure`, `fromEither`, `map`, `nonEmptyList`, `optional`, `text`, `toProblemDetails` and
`within` from `io.liquidsoftware.impossible`, `arrow.core.NonEmptyList`, and the types
used below from their packages, such as `io.liquidsoftware.impossible.contact.Email`.

## A value that cannot be wrong

An `Email` always holds a valid address, because the only way to get one is through its
factory. `fromEither` gives you the value or the reason it was rejected:

```kotlin
fun greeting(raw: String): String = Email.fromEither(raw).fold(
    ifLeft = { error -> error.describe().text },
    ifRight = { email -> "Welcome, $email" },
)
```

Every library error describes itself: `describe()` gives a stable `code` for your client,
an English `text`, and the arguments a translation needs. It never repeats the rejected
input.

## Your own types

Start from a rule, add checks, and wrap the result. The constructor is private, so the
rules are the only way in:

```kotlin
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
```

- `text(maxLength)` is text that is not blank. `trim = true` removes surrounding spaces first.
- `within(1..5)` is a value inside a range: numbers, decimals, dates, anything with an order.
- `ensure(code, text) { }` adds a check with a code and a sentence of your own.
- Every library type works as a start too, such as `Email.ensure(...)`.

## A type made of fields

Input arrives as plain strings and numbers. A `Composite` turns it into your type. Each
field is one line, whatever kind of field it is:

```kotlin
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
```

What each line does:

- **A value.** `Email.field(input.email)` checks one value. The input may be null; a null
  is reported as missing. When null is fine, write `Email.optional()`.
- **Another composite.** `Address.field(...)` puts its mistakes under this field:
  `ship_to.country`.
- **A list.** `Line.nonEmptyList()` checks every element and reports each mistake at its
  position: `lines[1].isbn`. `Line.list(0..50)` allows an empty list and limits the size.
- **A rule across fields.** `field { }` computes a field from others. `ensure` reports its
  error at that field. The block is skipped when a field it reads has failed.

The property's name is the name in the report. Pass `name =` when your JSON uses another.
Treat these names as part of your API: renaming the property in your editor also renames the
field that clients see. Pass `name =`, or test the paths, where a client depends on them.

Write every field with `by`. A field without it would never be checked, so the block throws an
`IllegalStateException` the first time it runs, whatever the input.

Every field is checked, whatever the order you write them in.

These are data classes for brevity. Every part is always valid, but the public
constructor and `copy()` skip a rule across fields, such as the limit of 20 copies. When
a type has such a rule, make its constructor private. Then use a plain class, or add
`@ConsistentCopyVisibility` to the data class, which makes `copy()` private too.

## Text from a URL or a form

Query parameters and form fields arrive as text. `Parse` reads numbers, dates and enums
from it, and `andThen` continues with the rule you need:

```kotlin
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
```

`Parse` has `int`, `long`, `boolean`, `date`, `instant` and `enum`. Types that are made
from text, such as `Email`, `Decimal` and `TypedId`, read it themselves.

## One call to a response

`Order.fromEither(input)` gives the order, or `Invalid`: a list of every failure with its
path. One call turns that into an RFC 9457 problem, ready to send as
`application/problem+json`:

```kotlin
fun problemOf(input: OrderInput): ProblemDetails? = Order.fromEither(input).leftOrNull()?.toProblemDetails()
```

A request with six mistakes answers all six:

| Pointer | Code |
| --- | --- |
| `/email` | `required.missing` |
| `/invoiceEmail` | `email.invalid_format` |
| `/ship_to/country` | `country_code.unsupported` |
| `/lines/1/isbn` | `isbn.digits` |
| `/lines/1/copies` | `range.outside` |
| `/total` | `positive_money.non_positive` |

JSON can also be read straight into these types, with the same answers. See
[kotlinx.serialization](../reference.md#kotlinxserialization) and
[Jackson](../reference.md#jackson). Each type of your own needs one line there: without it,
Jackson's Kotlin module calls the constructor of a value class such as `Isbn` and skips its
rules.

## When to go further

This style keeps one kind of error, `ValidationError`: something to show to a person or a
client. When your own code has to branch on what went wrong, for example to offer another
address but refuse a bad total, give the type its own sealed error. The next steps
show how, starting with [step 1](01-first-values.md). The two styles mix freely: any
factory whose errors implement `ValidationError` can be a field of a `Composite`.

The code and its tests are in
[Step00QuickStartTest.kt](../../src/commonTest/kotlin/io/liquidsoftware/impossible/tutorial/step00/Step00QuickStartTest.kt).
