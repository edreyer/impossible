# Spring

> Not compiled: this recipe is checked by reading, not by the build. It targets Spring
> Boot 4 (Spring Framework 7, Jackson 3). On Spring Boot 3, which uses Jackson 2, use
> `impossible-jackson` 0.1.0 and register the module as a `com.fasterxml.jackson.databind.Module`
> bean instead.

The shape: read the body as text, decode it straight into a domain type, and answer with
RFC 9457 problem details that list everything wrong with it.

## The mapper

`ImpossibleModule` reads and writes every library type with the same JSON as
`impossible-serialization`. Spring Boot registers every `JacksonModule` bean, and
jackson-module-kotlin when it is on the classpath, with the `JsonMapper` it builds:

```kotlin
@Configuration
class JacksonConfig {
    @Bean
    fun impossibleModule(): JacksonModule = ImpossibleModule()
        .addDeserializer(Sku::class.java, Sku.asJacksonDeserializer("com.example.Sku", String::class.java))
        .addSerializer(Sku::class.java, jacksonSerializer(Sku::value))
}
```

Add each value class of your own here, as `Sku` is above. jackson-module-kotlin calls the
constructor of a value class that has no deserializer, even a private one, and so skips its
rules. The order of the modules does not matter.

## The request

```kotlin
data class Signup(val email: Email, val name: NonBlankString, val country: CountryCode, val seats: PositiveInt)
```

## The response to a bad request

The module writes `ProblemDetails` as an RFC 9457 body:

```kotlin
fun ProblemDetails.toResponse(): ResponseEntity<Any> =
    ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(this)
```

## The controller

```kotlin
@RestController
class SignupController(private val mapper: JsonMapper, private val service: SignupService) {
    @PostMapping("/signups")
    fun signup(@RequestBody body: String): ResponseEntity<Any> {
        val signup = either { mapper.decodeValidated<Signup>(body) }
            .getOrElse { failure -> return failure.toProblemDetails().toResponse() }
        return ResponseEntity.status(HttpStatus.CREATED).body(service.register(signup))
    }
}
```

A body that is not JSON gets a 400. A body with rejected, missing or wrongly typed fields
gets a 422 with a JSON Pointer and a code for each one.

Prefer this to `@RequestBody signup: Signup`, which stops at the first failure.

## When Spring reads the body itself

Where a handler does take a domain type as its `@RequestBody`, a rejected value arrives as
an `HttpMessageNotReadableException`. Its cause is the module's `InvalidValueException`,
which has the first rejected value and its JSON Pointer:

```kotlin
@RestControllerAdvice
class ProblemAdvice {
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(exception: HttpMessageNotReadableException): ResponseEntity<Any> {
        val invalid = generateSequence<Throwable>(exception) { it.cause }.filterIsInstance<InvalidValueException>().firstOrNull()
            ?: return ResponseEntity.badRequest().build()
        return invalid.failure.toProblemDetails().toResponse()
    }
}
```

## A rule across fields

When a rule needs several fields, give the type an input class and a `Composite`, and read
the one through the other. The controller stays the same:

```kotlin
data class BookingInput(val guest: String, val from: LocalDate, val until: LocalDate)

data class Booking(val guest: Email, val nights: DateRange) {
    companion object : Composite<BookingInput, Booking> {
        override fun CompositeScope.build(input: BookingInput): Booking {
            val guest by Email.field(input.guest)
            val nights by DateRange.field(DateRange.Input(input.from.toKotlinLocalDate(), input.until.toKotlinLocalDate()))
            return Booking(guest, nights)
        }
    }
}

@Bean
fun bookingModule(): JacksonModule = SimpleModule("booking").addDeserializer(
    Booking::class.java,
    Booking.asJacksonDeserializer("com.example.Booking", BookingInput::class.java),
)
```

Here `LocalDate` is the one of `java.time`, which Jackson reads.

## Validation deeper in the application

When a service finds the failure, raise an exception that carries it and render it in the
same advice:

```kotlin
class InvalidRequest(val failures: Invalid) : RuntimeException("Invalid request")

@ExceptionHandler(InvalidRequest::class)
fun invalid(exception: InvalidRequest): ResponseEntity<Any> = exception.failures.toProblemDetails().toResponse()
```
