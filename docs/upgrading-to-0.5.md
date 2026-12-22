# Upgrading from 0.4 to 0.5

Most of the work is one search and replace. The compiler finds the rest, except for the
changes [at the end of this page](#changes-the-compiler-does-not-find), which are about what
your code and your clients see at run time. The [changelog](../CHANGELOG.md) lists everything
that is new.

## 1. Rename the package

Replace these across your project, then run "Optimize imports":

| 0.4 | 0.5 |
| --- | --- |
| `io.liquidsoftware.safedomain` | `io.liquidsoftware.impossible` |
| `safeDomainSerializersModule` | `impossibleSerializersModule` |

The artifact names and the JSON are the same as before.

## 2. Fix what no longer compiles

| 0.4 | 0.5 |
| --- | --- |
| `BigDecimal.toDecimal()` | It needs a `Raise<Decimal.Error>`: `either { price.toDecimal() }`. A scale beyond 1,000 raises `Decimal.Error.OutOfRange`. |
| `when` over `Decimal.Error` | Add `OutOfRange`. |
| `when` over `Decimal.ArithmeticError` | Remove `ExpansionLimitExceeded`. A result beyond the limit is `ScaleOverflow`. |
| `when` over `Money.Error` | Remove `NoMinorUnits`. |
| `currency.minorUnits ?: ...` | `currency.minorUnits` is never null. |
| `NegativeInt`, `NegativeLong`, `-positiveInt` | Use `within(Int.MIN_VALUE..-1)`, or a type of your own built on it. |
| `Currency.arb(monetaryOnly = ...)` | `Currency.arb()` |
| `failure.pointer` on a `DecodingError` or on Jackson's `InvalidValueException` | `failure.errors.first().path.toJsonPointer()`, or `failure.toProblemDetails()`, which has the pointer of every failure |
| `failure.errors` as a list of errors | Each entry is a `FieldError`: its `path`, and its `error` |
| `InvalidValueException(...)` in a serializer of your own | Use `asSerializer` or `asJacksonDeserializer`, or pass `Invalid`: each error with its path below the value |

You can drop a `Raise` that is no longer needed. Decimal `+` and `-`, sums of refined
decimals, `Percentage.ratio`, `Money.ofMinor`, `Money.zero` and `NonNegativeMoney.zero`
always succeed now.

## 3. Replace the functions that are gone

Nothing is kept as deprecated, so each of these is a compile error until you change it:

| 0.4 | 0.5 |
| --- | --- |
| `price.add(other)`, `price.subtract(other)`, `price.negate()`, `price.multiply(quantity)` | `price + other`, `price - other`, `-price`, `price * quantity`. They need `Raise<Money.ArithmeticError>` as before. `multiply` with a decimal or a percentage stays. |
| `NonBlankString.bounded(PositiveInt.fromTrusted(80))` | `NonBlankString.bounded(80)` |
| `fieldAt`, `eachFieldAt`, `flatFieldAt` and `nestedFieldAt` without `onError` | [`Composite`](reference.md#building-a-type-from-fields), with one verb for all of them. The forms with `onError` stay. |

The last one, before and after:

```kotlin
// 0.4
companion object : ValueFactory<Input, NonEmptyList<FieldError<ValidationError>>, Signup> {
    context(raise: Raise<NonEmptyList<FieldError<ValidationError>>>)
    override fun from(value: Input): Signup = validate {
        val email by Email.required().fieldAt(value.email)
        val address by Address.nestedFieldAt(value.address)
        val seats by PositiveInt.eachFieldAt(value.seats)
        Signup(email, address, seats)
    }
}

// 0.5
companion object : Composite<Input, Signup> {
    override fun CompositeScope.build(input: Input): Signup {
        val email by Email.field(input.email)
        val address by Address.field(input.address)
        val seats by PositiveInt.list().field(input.seats)
        return Signup(email, address, seats)
    }
}
```

A function that takes several inputs or a context, such as a clock, uses
`composite { }` in place of `validate { }`, with the same `field` lines inside.

## Changes the compiler does not find

- **A bad JSON body answers differently.** `decodeValidated` used to stop at the first
  failure. Now the response lists every failure. A field that is absent, of the wrong form
  or unknown is a 422 with a pointer to it (`required.missing`, `wire.wrong_form`,
  `wire.unknown_field`), where it was a 400 with `decoding.malformed`. That code and the 400
  now mean only that the text is not JSON. Tell your clients if they look at either. A
  response lists at most 100 failures.
- **Jackson checks values that it used to let through.** jackson-module-kotlin called the
  constructor of types such as `Email` and `PositiveInt`, and so skipped their rules, when it
  was registered after `ImpossibleModule`. As the keys of a map they were never checked. In
  that order it also wrote some types in another form, such as `PositiveDuration` as a plain
  number. Now the order does not matter. Check JSON that you stored with such a mapper.
- **`toString` of a type that wraps one value is that value.** `"$email"` is
  `ada@example.com`, where it was `Email(value=ada@example.com)`, and `"$price"` is
  `12.30 EUR`. Check code that parses or compares such text, and logs that should not
  hold an address. `Secret` still prints no text.
- **Fifteen currency codes are rejected**, such as `XAU` and `XXX`, because no amount can
  be written in them. Check stored data that may hold one.
- **Very large and very small decimals are rejected** when they are read: more than 1,000
  decimal places, an exponent beyond 1,000, or more than 2,001 digits. `Decimal.of(unscaled, scale)` throws for such
  a scale, because a scale in code is a programmer error. A `Percentage` holds at most 998 decimal
  places.
- **A field without `by` throws.** `Email.fieldAt(...)` on its own line, without
  `val email by`, was never checked, and nothing said so. Now the block throws
  `IllegalStateException` when it ends, whatever the input. Add the `by`.
- **Errors no longer print rejected text.** The `toString` of every error that keeps it shows
  `<redacted>`, as it did for `Email`, `Phone` and `IpAddress`. Read the property, such as
  `value`, where you need the text. The exception of `fromTrusted` changes with it.
- **`validate` reports more.** A `field { }` that read a failed field used to hide the
  failures of every field after it. Tests that expect the shorter list need the full one.

Linux native (`linuxX64`) is no longer published. If you need it, stay on 0.4 and open an
issue.
