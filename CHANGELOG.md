# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the
project follows [Semantic Versioning](https://semver.org/). Until 1.0.0, a minor
version may change the public API.

## [Unreleased]

## [0.5.0] - 2026-12-22

Every type is easier to define, combine and send. A type of your own takes a few lines and
no error classes, and one call reports everything that is wrong with a JSON body. The
[upgrade guide](docs/upgrading-to-0.5.md) takes you from 0.4 step by step.

### Breaking changes

- The package is now `io.liquidsoftware.impossible` in every module, matching the
  artifact names. Replace `io.liquidsoftware.safedomain` with it across your imports, and
  `safeDomainSerializersModule` with `impossibleSerializersModule`. The JSON is unchanged.
- `Decimal` accepts scales from -1,000 to 1,000 (`Decimal.MAX_SCALE`). Text beyond that
  raises the new `Decimal.Error.OutOfRange` (`decimal.out_of_range`), and so does a number
  with more than 2,001 digits (`Decimal.MAX_DIGITS`). `Decimal.of(unscaled, scale)` throws
  for a scale out of range, and `BigDecimal.toDecimal()` needs a `Raise<Decimal.Error>`.
- Decimal `+` and `-`, sums of refined decimals and `Percentage.ratio` always succeed, so
  they no longer need `Raise<Decimal.ArithmeticError>`. `ExpansionLimitExceeded` and
  `MAX_EXPANSION_DIGITS` are gone; a result beyond the limit is `ScaleOverflow`. A
  `Percentage` holds at most 998 decimal places.
- `Currency` rejects the 15 ISO codes without a minor unit, such as XAU and XXX.
  `Currency.minorUnits` is not nullable, `Money.ofMinor`, `Money.zero` and
  `NonNegativeMoney.zero` need no `Raise`, and `Money.Error.NoMinorUnits` is gone. In
  impossible-testing, `Currency.arb()` has no `monetaryOnly` parameter.
- `NegativeInt` and `NegativeLong` are gone, with their serializers and generators. Wrap
  `BoundedInt` or your own type if you stored one. `PositiveInt` and `PositiveLong` no
  longer have unary `-`.
- `toString` of a type that wraps one value returns that value: `Email` prints
  `ada@example.com` instead of `Email(value=ada@example.com)`, and `Money` prints
  `12.30 EUR`. `Secret` still prints no text.
- `DecodingError.InvalidValue.errors` holds every failure with its path, as the `Invalid`
  that a `Composite` raises, instead of the errors of one value. `DecodingError.pointer` is
  gone, and `typeName` is always the requested type. Read `errors.first().path`, or keep
  using `toProblemDetails()`. Both `InvalidValueException` classes changed in the same way.
- JSON with a value of the wrong form, such as a number for an email address, is now
  `InvalidValue` (422, `wire.wrong_form` at the field). It was `Malformed` (400,
  `decoding.malformed`), which now means only that the text is not JSON.
- `fieldAt`, `eachFieldAt`, `flatFieldAt` and `nestedFieldAt` without `onError` are gone.
  Build the type with `Composite` instead. The forms with `onError` stay.
- `add`, `subtract`, `negate` and `multiply(quantity)` on money are gone. Use `+`, `-`,
  unary `-` and `*`.
- `NonBlankString.bounded` takes the length as an `Int`, not a `PositiveInt`.
- The `linuxX64` target is no longer published. Projects that build a Linux native binary
  against impossible stay on 0.4.0 or open an issue.

### Added

- A short style that needs no error classes. `Composite<Input, Value>`
  builds a type from its fields with one verb, `field`, for values, lists, other
  composites, nullable input and computed fields, and reports `Invalid`: every failure
  with its path. `composite { }` is the same as a function. The new
  [quick start](docs/tutorial/00-quick-start.md) teaches it on one page.
- Rules for your own types: `text(maxLength, trim)`, `within(range)` for any ordered type,
  `ensure(code, text) { }`, `list(size)` and `nonEmptyList(size)`. `within` reports
  `range.outside`.
- `Parse.int`, `long`, `boolean`, `date`, `instant` and `enum<E>()` read plain values from
  text with typed errors, so `Parse.int.andThen(PositiveInt)` checks a query parameter.
- `decodeValidated` reports everything that is wrong with a JSON document: each rejected,
  missing, unknown or wrongly typed field, with its JSON Pointer, through nested objects,
  lists, maps and sealed types, up to 100 (`DecodingError.InvalidValue.MAX_ERRORS`).
  Unknown enum and subclass names list the accepted ones.
  kotlinx.serialization and Jackson report the same failures, and
  `decodeValidated<Signup>(body)` finds the serializer or Java type itself.
- `asSerializer` and `asJacksonDeserializer` for a `Composite`, which read its input class
  and report each failure at its field.
- `application/problem+json` bodies: `ProblemDetailsSerializer` for kotlinx.serialization,
  and `ImpossibleModule` for Jackson.
- `WireError` (`wire.wrong_form` and `wire.unknown_field`), for a field that never reached
  its factory.
- `ImpossibleModule` reads and writes every type with a text or integer form as the key of a
  map, such as `Map<CountryCode, Int>`.
- `ErrorMessage` implements `ValidationError`, so a code and a sentence are enough for an
  error of your own.
- `NonNegativeInt` and `NonNegativeLong`, for counts where zero is valid, with JSON support
  and generators like every other type.
- Operators on `Money` and its sign refinements: `+`, `-`, unary `-` and `* PositiveInt`.
- `PositiveMoney.parser`, `NonNegativeMoney.parser` and `NegativeMoney.parser` go straight
  from text to the refined type.
- `Currency.USD`, `EUR`, `JPY`, `GBP`, `CNY`, `CHF`, `AUD`, `CAD`, `HKD` and `SGD`.

### Fixed

- Short decimal text with a huge exponent, such as `1E+2000000000`, can no longer crash or
  exhaust memory when the value is printed.
- Long numbers no longer take seconds. Comparing or printing 8,000 digits took up to 15
  seconds, and so did a short list of amounts such as `1E+999`.
- Jackson no longer skips validation of value classes such as `Email` and `PositiveInt` when
  jackson-module-kotlin is registered after `ImpossibleModule`, or when they are the key of a
  map. The Kotlin module called their constructors directly.
- Jackson's `decodeValidated` reports a number outside the range of its type, such as
  3000000000 for an `Int`, as `wire.wrong_form` at its field.
- `decodeValidated` returns a typed error for a malformed `LocalDate`, `Instant`, `Duration`
  or `Uuid`. The standard serializers throw a plain `IllegalArgumentException`, which used
  to reach the caller.
- `validate` reports every failure whatever the order of its fields. A dependent
  `field { }` or `fieldAt { }` that read a failed field used to end the whole block, so the
  fields declared after it were never checked. Now only that dependent field is skipped.

### Changed

- A path-aware field that is created without `by` throws `IllegalStateException` when its
  `Composite`, `composite { }` or `validate { }` ends. Its input used to go unchecked, silently.
- The `toString` of every error that keeps rejected text redacts it, not only those of
  `Email`, `Phone` and `IpAddress`. The property, such as `value`, still has the text.
- `validate` no longer uses Arrow's experimental accumulation API.
- The README is a short start page. The full description of every type, rule and error is
  in the new [reference](docs/reference.md), and the build is in `CONTRIBUTING.md`.
- Only the root artifact of each module (and `impossible-jackson`) carries the Dokka HTML
  docs in its javadoc jar; each per-target javadoc jar holds a short README that points to
  them. Releases no longer include `.sha256` and `.sha512` checksum files; `.md5` and `.sha1`
  remain. Both changes keep releases within Maven Central's monthly limits.

## [0.4.0] - 2026-12-17

### Breaking changes

- Decimal binary `+`, `-`, `*`, `setScale`, `divide` and `movePointLeft`, refined
  decimal sums and `Percentage.ratio` now require `Raise<Decimal.ArithmeticError>`.
  Recompile callers. Replace `catch (ArithmeticException)` with `either { ... }` or
  propagate the context. Handle `DivisionByZero`, `ScaleOverflow`, `RoundingRequired`
  and `ExpansionLimitExceeded`. Money retains its own typed errors.
- `Decimal.parse` now requires `Raise<Decimal.Error>`. Use
  `either { Decimal.parse(text) }`, `Decimal.fromEither(text)` or, for known valid
  literals, `Decimal.fromTrusted("12.30")`. The `decimal.invalid_format` code is unchanged.
- Recompile custom serializers and Jackson deserializers. Replace
  the `describe` callback with `errors` returning `NonEmptyList<ValidationError>`
  or omit it for a single validation error.
  Both `InvalidValueException` constructors changed. Replace `error: Any?` with
  `errors` or `errors.single()`. The `messages` property remains available.

### Added

- `impossible-testing`: `Decimal.arithmeticErrorArb()` generates all four arithmetic failures using the real operations.
- Both JSON adapters provide `decodeValidated` with `Raise<DecodingError>`. Handle
  malformed input separately from the ordered validation errors of a rejected value.
  Both adapters report required null roots as missing and retain available JSON
  pointers. Use `DecodingError.toProblemDetails()` for a 400 or 422 response.
- Single-error factories implementing `ValidationError` need no error mapper when
  creating a serializer or Jackson deserializer.

### Changed

- `impossible-serialization` now depends on `kotlinx-serialization-json` (1.13.0) at
  runtime, to report the JSON location of a decoding failure.

## [0.3.0] - 2026-12-15

### Breaking changes

- `TimeWindow.starting` requires `Raise<TimeWindow.Error>`. Recompile callers and
  provide the context or wrap the call in `either { ... }`. Handle the new
  `EndOutOfRange` case in exhaustive matches. A duration extending beyond the last
  instant now fails with `time_window.end_out_of_range` instead of shortening the window.

### Added

- `safeDomainSerializersModule` registers `TypedId`, so `@Contextual val id: TypedId<Order>`
  works for consumers on Kotlin 2.5. Kotlin 2.4's serialization plugin still crashes on it;
  keep `@Serializable(with = TypedIdSerializer::class)` there.
- Consumers on Kotlin 2.5 or later get a warning when they ignore a result of the
  library, such as `total.add(shipping)` on its own line. The library is built with the
  return value checker in full mode; Kotlin 2.4 consumers see no change.

### Changed

- Jackson now rejects null elements in `UniqueList` and `BoundedList`, including
  lists declared with nullable elements. The failure identifies the missing index.
- Built with Kotlin 2.5.0 (was 2.4.21). Consumers still need Kotlin 2.4 or later.
- Dependencies: Arrow 2.3.0.1 (was 2.2.3), kotlinx-serialization 1.13.0 (was 1.11.0),
  bignum 0.4.0 (was 0.3.10) and, in `impossible-jackson`, Jackson 3.3.0 (was 3.2.4).

### Fixed

- Malformed input to the kotlinx `DecimalSerializer` no longer appears in decoding errors.
- `Money.subtract`, `multiply` and `divide` stay exact at the edges of the `Long` range.
  Subtracting `Long.MIN_VALUE` minor units no longer fails when the result fits, tiny
  factors and percentages round correctly, and results too large for a `Long` raise
  `ArithmeticError.Overflow` instead of being rounded.
- `Decimal.compareTo` compares values with very different scales without expanding them.
- `DateRange.days` no longer saturates at `Int.MAX_VALUE` for very long ranges.
- `Slug` validates very long slugs without a stack overflow on the JVM.
- `HttpUrl` rejects IPv6 hosts with an embedded IPv4 address before `::` compression,
  such as `[1.2.3.4::]`.

## [0.2.0] - 2026-10-28

### Changed

- `impossible-jackson` targets Jackson 3 (`tools.jackson`), the version Spring Boot 4
  uses, instead of Jackson 2. Register it with
  `JsonMapper.builder().addModule(ImpossibleModule()).build()`. `asJacksonDeserializer`
  and `jacksonSerializer` return Jackson 3's `ValueDeserializer` and `ValueSerializer`,
  and `InvalidValueException` is now a `DatabindException`. Following Jackson 3's
  defaults, unknown fields in money, range and point objects are accepted unless the
  mapper enables `FAIL_ON_UNKNOWN_PROPERTIES`. Spring Boot 3 and other Jackson 2 users
  stay on 0.1.0.

## [0.1.0] - 2026-10-27

The first release, to Maven Central as `io.liquidsoftware:impossible`,
`io.liquidsoftware:impossible-serialization`, `io.liquidsoftware:impossible-jackson` and
`io.liquidsoftware:impossible-testing`.

### Added

- Validated value types for text, contact details, numbers, money, dates and time
  zones, locales, identifiers, web addresses, network names, geographic points and
  collections, each built through a `ValueFactory` that returns typed errors through
  Arrow's `Raise`.
- Factory combinators (`map`, `mapError`, `andThen`, `ensure`), `optional()` and
  `required()`, and the `validate { }` DSL for accumulating composites.
- Field paths, error messages and RFC 9457 problem details for validation failures.
- `impossible-serialization`: kotlinx.serialization serializers that decode through
  the validating factories.
- `impossible-jackson`: a Jackson 2 module for the JVM with the same wire form, also
  decoding through the validating factories.
- `ValueFactory` entry points without `Raise` (`fromEither`, `fromOrNull`, `fromOrElse`),
  the `ValidationError` marker for boundary mode, and recipes for Ktor, Spring and
  persistence.
- `impossible-testing`: kotest generators for every type and its errors.
- Targets: JVM (Java 17 and later), JS, Wasm (JS), Linux x64, macOS arm64, iOS arm64
  and the iOS arm64 simulator.
