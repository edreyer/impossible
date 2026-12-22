# impossible

Make invalid domain states impossible to represent.

impossible is a Kotlin Multiplatform construction kit for domain types. You replace the
plain strings, numbers, dates, ids and lists in your model with types that can only hold
valid values, and the compiler does the checking that scattered `if`s and tests used to
do. When input is wrong, you get every mistake at once, each with its field, a stable
code and a message.

- **Over 30 ready types**: email, money, percentages, typed ids, date ranges, URLs, and more.
- **Your own types** from short rules, such as `text(80)` or `within(1..5)`.
- **One verb, `field`,** to build a type from its parts: values, lists, other types, and
  rules across fields.
- **One call to a response**: every failure becomes an RFC 9457 problem with a JSON Pointer
  and a code your client can translate.
- **JSON straight into domain types**, with kotlinx.serialization or Jackson, reporting
  everything that is wrong with a document.
- **The same answers everywhere**: JVM, JS, Wasm, iOS and macOS. Failures are values,
  built on [Arrow](https://arrow-kt.io)'s `Raise`, never exceptions.

## Before and after

The usual way: checks scattered in `init` blocks, the first failure thrown as an
exception, and the raw input echoed into the message.

<!-- checked -->
```kotlin
data class Order(val email: String, val quantity: Int, val total: BigDecimal) {
    init {
        require("@" in email) { "Invalid email: $email" }
        require(quantity > 0) { "Quantity must be positive" }
        require(total.signum() > 0) { "Total must be positive" }
    }
}
```

With impossible: each field is a type that cannot hold an invalid value, every failure
is collected against the field that caused it, and the error path is one line.

<!-- checked -->
```kotlin
data class OrderInput(val email: String?, val quantity: Int, val total: Money.Text)

data class Order(val email: Email, val quantity: PositiveInt, val total: PositiveMoney) {
    companion object : Composite<OrderInput, Order> {
        override fun CompositeScope.build(input: OrderInput): Order {
            val email by Email.field(input.email)
            val quantity by PositiveInt.field(input.quantity)
            val total by PositiveMoney.parser.field(input.total)
            return Order(email, quantity, total)
        }
    }
}

fun accept(input: OrderInput): String = Order.fromEither(input).fold(
    ifLeft = { failures -> render(failures.toProblemDetails()) }, // 422 application/problem+json
    ifRight = { order -> "accepted ${order.quantity.value}" },
)
```

`OrderInput("nope", 0, Money.Text("0.00", "EUR"))` yields one problem with three
entries, `/email` `email.invalid_format`, `/quantity` `positive_int.non_positive` and
`/total` `positive_money.non_positive`, each with an English message and the arguments
a translation needs. The rejected email address never appears in it.

## From JSON to a domain type

A request body can go straight into your type. The rejected fields all come back at once:

<!-- checked -->
```kotlin
@Serializable
data class Booking(@Contextual val guest: Email, @Contextual val seats: PositiveInt, val room: Room)

val json = Json { serializersModule = impossibleSerializersModule }

fun problemWith(body: String): ProblemDetails? =
    either { json.decodeValidated<Booking>(body) }.leftOrNull()?.toProblemDetails()
```

`{"seats": 0, "room": "attic"}` answers with `/guest` `required.missing`, `/seats`
`positive_int.non_positive` and `/room` `parse.unknown_option`, whose text lists the rooms
there are. Jackson does the same:
`mapper.decodeValidated<Booking>(body)`.

## Installation

The library is on Maven Central. In a multiplatform project, add it to `commonMain`; in a
JVM project, to `dependencies`:

```kotlin
dependencies {
  implementation("io.liquidsoftware:impossible:0.5.0")
  // One of these for JSON:
  implementation("io.liquidsoftware:impossible-serialization:0.5.0") // kotlinx.serialization
  implementation("io.liquidsoftware:impossible-jackson:0.5.0")       // Jackson 3, JVM only
  // kotest generators for property tests:
  testImplementation("io.liquidsoftware:impossible-testing:0.5.0")
}
```

`impossible-serialization` works with the serialization plugin and
`kotlinx-serialization-json` that your project already uses.

In a project with several modules, use `api` instead of `implementation` in a module whose
own types other modules construct. Calling `CustomerId.from(...)` needs `ValueFactory` on the
caller's compile classpath, and without it the compiler reports "Cannot access
'ValueFactory' which is a supertype of ...". Modules that only pass the values around don't need it.

You need:

- **Kotlin 2.4 or later**, because the API uses context parameters. Kotlin 2.5 adds
  [a few extras](docs/reference.md#kotlin-25-extras).
- **JVM 17 or later**, or JS, Wasm, macOS or iOS (arm64 and simulator).
- **Arrow 2**, which comes with the library. You need only `either`, `Raise` and
  `NonEmptyList`, and the quick start introduces them.

The version is 0.x: the API may still change between minor versions. Coming from 0.4,
follow the [upgrade guide](docs/upgrading-to-0.5.md).

## Types at a glance

| Kind | Types |
| --- | --- |
| Text | `NonBlankString`, `Slug`, `Secret` |
| Contact | `Email`, `Phone` |
| Numbers | `PositiveInt`, `NonNegativeInt`, `PositiveLong`, `NonNegativeLong`, `BoundedInt`, `Decimal`, `PositiveDecimal`, `NonNegativeDecimal`, `NegativeDecimal`, `Percentage` |
| Money | `Currency`, `Money`, `PositiveMoney`, `NonNegativeMoney`, `NegativeMoney` |
| Dates and time | `DateRange`, `EffectivePeriod`, `TimeWindow`, `PositiveDuration`, `TimeZoneId`, checks for past and future dates |
| Ids and addresses | `TypedId`, `HttpUrl`, `DomainName`, `IpAddress`, `GeoPoint` |
| Countries and languages | `CountryCode`, `LanguageTag` |
| Collections | `UniqueList`, `BoundedList`, factories for Arrow's `NonEmptyList` and `NonEmptySet` |

The [reference](docs/reference.md#types) has each type's exact rule and errors.

## Where next

- The [quick start](docs/tutorial/00-quick-start.md) shows on one page how to define your
  own types, check a request and answer with every mistake. It may be all you need.
- The [recipes](docs/recipes/README.md) show the library in Ktor, Spring, Exposed and
  JPA, and how to accept friendly input such as spaced phone numbers.
- The [tutorial](docs/tutorial/README.md) builds a small bookshop step by step, with
  precise errors that your code can branch on.
- The [reference](docs/reference.md) covers every type, rule and error.
- [CONTRIBUTING.md](CONTRIBUTING.md) explains the build, and [CHANGELOG.md](CHANGELOG.md)
  has the history.

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
