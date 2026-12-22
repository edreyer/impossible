# Ktor

> Not compiled: this recipe is checked by reading, not by the build. It targets Ktor 3
> and kotlinx.serialization, with the `impossible-serialization` module.

The shape: read the body as text, decode it straight into a domain type, and answer with
RFC 9457 problem details that list everything wrong with it. Nothing invalid reaches the
handler's happy path.

## The request

```kotlin
val json = Json { serializersModule = impossibleSerializersModule }

@Serializable
data class Signup(
    @Contextual val email: Email,
    @Contextual val name: NonBlankString,
    @Contextual val country: CountryCode,
    @Contextual val seats: PositiveInt,
)
```

## The response to a bad request

```kotlin
suspend fun ApplicationCall.respondProblem(problem: ProblemDetails) = respondText(
    json.encodeToString(ProblemDetailsSerializer, problem),
    ContentType.parse("application/problem+json"),
    HttpStatusCode.fromValue(problem.status),
)
```

## The route

```kotlin
post("/signups") {
    val body = call.receiveText()
    val signup = either { json.decodeValidated<Signup>(body) }
        .getOrElse { failure -> return@post call.respondProblem(failure.toProblemDetails()) }
    call.respond(HttpStatusCode.Created, service.register(signup))
}
```

A body that is not JSON gets a 400. A body with rejected, missing or wrongly typed fields
gets a 422 with a JSON Pointer and a code for each one.

Prefer this to `call.receive<Signup>()`, which stops at the first failure and throws a
`BadRequestException` that does not say which field it was.

## A rule across fields

When a rule needs several fields, give the type an input class and a `Composite`, and make
its serializer from the two. The route stays the same:

```kotlin
@Serializable
data class BookingInput(val guest: String, val from: LocalDate, val until: LocalDate)

data class Booking(val guest: Email, val nights: DateRange) {
    companion object : Composite<BookingInput, Booking> {
        override fun CompositeScope.build(input: BookingInput): Booking {
            val guest by Email.field(input.guest)
            val nights by DateRange.field(DateRange.Input(input.from, input.until))
            return Booking(guest, nights)
        }
    }
}

object BookingSerializer : KSerializer<Booking> by Booking.asSerializer(
    serialName = "com.example.Booking",
    input = BookingInput.serializer(),
    render = { booking -> BookingInput(booking.guest.toString(), booking.nights.start, booking.nights.endInclusive) },
)
```

## Query parameters

A query is a composite too. `Parse` reads text, and a parameter that is absent is reported
as missing unless its factory is `optional()`:

```kotlin
data class Page(val number: PositiveInt, val size: Int) {
    companion object : Composite<Parameters, Page> {
        override fun CompositeScope.build(input: Parameters): Page {
            val number by Parse.int.andThen(PositiveInt).field(input["page"], name = "page")
            val size by Parse.int.andThen(within(1..100)).field(input["size"] ?: "20")
            return Page(number, size)
        }
    }
}
```
