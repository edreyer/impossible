# Normalize, then parse

The library's types never normalize input. `Phone.from("020 7946 0000")` fails, because
the type's invariant is E.164 syntax and repairing text silently would hide what the
user actually typed. When your product wants to accept friendlier input, write the
normalization yourself, as a separate, visible step, and hand the result to the factory.
The factory still has the last word on validity.

This recipe is compiled: its code lives in
[NormalizeThenParseTest.kt](../../src/commonTest/kotlin/io/liquidsoftware/impossible/recipes/NormalizeThenParseTest.kt)
and runs on every target.

## Phone numbers

People type spaces, parentheses, dots, hyphens, a `00` international prefix, or a
national number with no country code at all. Rewrite those, then parse:

```kotlin
fun normalizePhone(raw: String, defaultCountryCode: String): String {
    val compact = raw.trim().filterNot { it == ' ' || it == '(' || it == ')' || it == '.' || it == '-' }
    return when {
        compact.startsWith("+") -> compact
        compact.startsWith("00") -> "+" + compact.drop(2)
        else -> "+" + defaultCountryCode + compact.removePrefix("0")
    }
}

context(raise: Raise<Phone.Error>)
fun phoneFromForm(raw: String): Phone = Phone.from(normalizePhone(raw, defaultCountryCode = "44"))
```

`"020 7946 0000"` becomes `+442079460000`, `"0049 30 123456"` becomes `+4930123456`,
and `"call me"` still fails with `Phone.Error.InvalidFormat`. Wrap the policy in a
factory and it composes like any library type, in `validate { }`, with `fieldAt`, or
through `fromEither`:

```kotlin
val formPhone: ValueFactory<String, Phone.Error, Phone> = object : ValueFactory<String, Phone.Error, Phone> {
    context(raise: Raise<Phone.Error>)
    override fun from(value: String): Phone = phoneFromForm(value)
}
```

`Phone` checks syntax only: not that the country code exists, that the number is
assigned, or that it can receive calls. A JVM team that needs real numbering-plan
rules can run Google's [libphonenumber](https://github.com/google/libphonenumber) as the
normalization step (format to E.164) and still finish with `Phone.from`.

## Email addresses

Trim, then parse. Don't lowercase an address you send mail to: the local part is
case-sensitive by the standard, and `Email` keeps it as typed. The domain is already
compared without regard to case, so `Ann@Example.COM` equals `Ann@example.com`:

```kotlin
context(raise: Raise<Email.Error>)
fun emailFromForm(raw: String): Email = Email.from(raw.trim())
```

### An address that identifies an account

For a sign-in name or a unique index you want the opposite: `Ann@x.co` and `ann@x.co` should
be one account. As `Email` they are two different values. Even `ann@X.co` and `ann@x.co`,
which are equal as `Email`, are different text to a database. Give the key a type of its own,
so the compiler keeps it apart from an address as typed:

```kotlin
@JvmInline
value class AccountEmail private constructor(val value: String) {
    companion object : ValueFactory<String, ValidationError, AccountEmail> by (
        text(254, trim = true)
            .andThen(Email)
            .ensure("account_email.no_dot", "Enter a full address, such as ann@example.com.") { '.' in it.domain }
            .map { AccountEmail(it.value.lowercase()) }
        )
}
```

`" Ann@Example.COM "` becomes `ann@example.com`. The `ensure` is a policy of this product:
`Email` accepts `user@localhost`, which is valid on an internal network. Keep the `Email` too
if you send mail, because a few servers do tell `Ann` from `ann`. Before you add the key to
existing accounts, look for addresses that differ only in case.

## Text with surrounding whitespace

`NonBlankString.bounded(maxLength, trim = true)` is the one normalization the library
offers, and it is opt-in: leading and trailing whitespace is removed before the blank
and length checks, and the stored value is the trimmed text:

```kotlin
val displayName: ValueFactory<String, NonBlankString.Error, NonBlankString> =
    NonBlankString.bounded(80, trim = true)
```
