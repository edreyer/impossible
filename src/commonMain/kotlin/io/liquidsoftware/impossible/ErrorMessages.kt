package io.liquidsoftware.impossible

import io.liquidsoftware.impossible.collections.BoundedList
import io.liquidsoftware.impossible.collections.DistinctError
import io.liquidsoftware.impossible.collections.NonEmptyError
import io.liquidsoftware.impossible.collections.UniqueList
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.contact.Phone
import io.liquidsoftware.impossible.geo.GeoPoint
import io.liquidsoftware.impossible.identity.TypedId
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.locale.LanguageTag
import io.liquidsoftware.impossible.money.Currency
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.money.NegativeMoney
import io.liquidsoftware.impossible.money.NonNegativeMoney
import io.liquidsoftware.impossible.money.PositiveMoney
import io.liquidsoftware.impossible.numeric.BoundedInt
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.NegativeDecimal
import io.liquidsoftware.impossible.numeric.NonNegativeDecimal
import io.liquidsoftware.impossible.numeric.NonNegativeInt
import io.liquidsoftware.impossible.numeric.NonNegativeLong
import io.liquidsoftware.impossible.numeric.Percentage
import io.liquidsoftware.impossible.numeric.PositiveDecimal
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.numeric.PositiveLong
import io.liquidsoftware.impossible.text.NonBlankString
import io.liquidsoftware.impossible.text.Secret
import io.liquidsoftware.impossible.text.Slug
import io.liquidsoftware.impossible.time.DateChecks
import io.liquidsoftware.impossible.time.DateRange
import io.liquidsoftware.impossible.time.PositiveDuration
import io.liquidsoftware.impossible.time.TimeWindow
import io.liquidsoftware.impossible.time.TimeZoneId
import io.liquidsoftware.impossible.web.DomainName
import io.liquidsoftware.impossible.web.HttpUrl
import io.liquidsoftware.impossible.web.IpAddress

/**
 * A failure described for people and machines. [code] is stable, such as
 * `email.invalid_format`, so clients can branch on it and translators can key on it;
 * [text] is a default English sentence; [arguments] holds the values the sentence uses,
 * so a translation can place them itself.
 *
 * Descriptions never quote rejected text: it may be personal data, a secret, or text an
 * attacker chose, and the caller already has it. They may mention values that passed
 * validation or are not free text, such as a currency code, a length, or a date.
 */
public data class ErrorMessage(
    val code: String,
    val text: String,
    val arguments: Map<String, String> = emptyMap(),
) : ValidationError {
    /** This message itself, so a code and a sentence are enough for an error of your own. */
    override fun describe(): ErrorMessage = this
}

/**
 * Default English descriptions of each validation error, one overload per
 * error type. Describe a composite's own errors by delegating to these:
 *
 * ```kotlin
 * fun describe(error: OrderError): ErrorMessage = when (error) {
 *     is OrderError.Email -> ErrorMessages.describe(error.cause)
 *     is OrderError.TooManyItems -> ErrorMessage("order.too_many_items", "An order holds at most 50 items.")
 * }
 * ```
 *
 * To localize, look the [ErrorMessage.code] up in your own catalog and format its
 * [ErrorMessage.arguments]; fall back to [ErrorMessage.text].
 */
public object ErrorMessages {
    public fun <Error> describe(error: RequiredError<Error>, describeCause: (Error) -> ErrorMessage): ErrorMessage =
        when (error) {
            RequiredError.Missing -> missing()
            is RequiredError.Invalid -> describeCause(error.cause)
        }

    /**
     * Describes any [ValidationError] by its own [ValidationError.describe], which every
     * library error delegates to its overload here. Kept for callers that pass
     * `ErrorMessages::describe` as a describe function.
     */
    public fun describe(error: ValidationError): ErrorMessage = error.describe()

    // text

    public fun describe(error: NonBlankString.Error): ErrorMessage = when (error) {
        NonBlankString.Error.Blank -> ErrorMessage("non_blank_string.blank", "Enter some text.")
        is NonBlankString.Error.TooLong -> ErrorMessage(
            "non_blank_string.too_long",
            "Use at most ${error.maximum} characters; this has ${error.actual}.",
            mapOf("maximum" to "${error.maximum}", "actual" to "${error.actual}"),
        )
    }

    public fun describe(error: Slug.Error): ErrorMessage = when (error) {
        is Slug.Error.InvalidFormat -> ErrorMessage(
            "slug.invalid_format",
            "Use lowercase letters and digits, joined by single hyphens.",
        )
    }

    public fun describe(error: Secret.Error): ErrorMessage = when (error) {
        Secret.Error.Blank -> ErrorMessage("secret.blank", "Enter a value.")
    }

    // contact

    public fun describe(error: Email.Error): ErrorMessage = when (error) {
        is Email.Error.InvalidFormat -> ErrorMessage("email.invalid_format", "Enter an email address such as name@example.com.")
    }

    public fun describe(error: Phone.Error): ErrorMessage = when (error) {
        is Phone.Error.InvalidFormat -> ErrorMessage(
            "phone.invalid_format",
            "Enter an international phone number: + and the country code, then up to 15 digits, without spaces.",
        )
    }

    // locale

    public fun describe(error: CountryCode.Error): ErrorMessage = when (error) {
        is CountryCode.Error.UnsupportedCode -> ErrorMessage(
            "country_code.unsupported",
            "Enter a two-letter ISO country code in capitals, such as DE or US.",
        )
    }

    public fun describe(error: LanguageTag.Error): ErrorMessage = when (error) {
        is LanguageTag.Error.InvalidFormat -> ErrorMessage(
            "language_tag.invalid_format",
            "Enter a language tag such as en, en-US or zh-Hant-TW.",
        )
    }

    // identity

    public fun describe(error: TypedId.Error): ErrorMessage = when (error) {
        is TypedId.Error.InvalidFormat -> ErrorMessage("typed_id.invalid_format", "Enter an identifier in UUID form.")
    }

    // numeric

    public fun describe(error: PositiveInt.Error): ErrorMessage = when (error) {
        is PositiveInt.Error.NonPositive -> greaterThanZero("positive_int.non_positive")
    }

    public fun describe(error: PositiveLong.Error): ErrorMessage = when (error) {
        is PositiveLong.Error.NonPositive -> greaterThanZero("positive_long.non_positive")
    }

    public fun describe(error: Decimal.ArithmeticError): ErrorMessage = when (error) {
        Decimal.ArithmeticError.DivisionByZero -> ErrorMessage("decimal.division_by_zero", "A number cannot be divided by zero.")
        Decimal.ArithmeticError.ScaleOverflow -> ErrorMessage("decimal.scale_overflow", "The result scale is out of range.")
        Decimal.ArithmeticError.RoundingRequired -> ErrorMessage("decimal.rounding_required", "The result requires rounding.")
    }

    public fun describe(error: Decimal.Error): ErrorMessage = when (error) {
        Decimal.Error.InvalidFormat -> ErrorMessage("decimal.invalid_format", "The value is not a decimal number.")
        Decimal.Error.OutOfRange -> ErrorMessage(
            "decimal.out_of_range",
            "Enter a number with at most ${Decimal.MAX_SCALE} decimal places, and no exponent above ${Decimal.MAX_SCALE}.",
            mapOf("maximum" to "${Decimal.MAX_SCALE}"),
        )
    }

    public fun describe(error: PositiveDecimal.Error): ErrorMessage = when (error) {
        is PositiveDecimal.Error.NonPositive -> greaterThanZero("positive_decimal.non_positive")
    }

    public fun describe(error: NonNegativeInt.Error): ErrorMessage = when (error) {
        is NonNegativeInt.Error.Negative -> zeroOrGreater("non_negative_int.negative")
    }

    public fun describe(error: NonNegativeLong.Error): ErrorMessage = when (error) {
        is NonNegativeLong.Error.Negative -> zeroOrGreater("non_negative_long.negative")
    }

    public fun describe(error: NegativeDecimal.Error): ErrorMessage = when (error) {
        is NegativeDecimal.Error.NonNegative -> lessThanZero("negative_decimal.non_negative")
    }

    public fun describe(error: PositiveInt.Overflow): ErrorMessage = when (error) {
        PositiveInt.Overflow -> outOfRange("positive_int.overflow")
    }

    public fun describe(error: PositiveLong.Overflow): ErrorMessage = when (error) {
        PositiveLong.Overflow -> outOfRange("positive_long.overflow")
    }

    public fun describe(error: NonNegativeInt.Overflow): ErrorMessage = when (error) {
        NonNegativeInt.Overflow -> outOfRange("non_negative_int.overflow")
    }

    public fun describe(error: NonNegativeLong.Overflow): ErrorMessage = when (error) {
        NonNegativeLong.Overflow -> outOfRange("non_negative_long.overflow")
    }

    public fun describe(error: NonNegativeDecimal.Error): ErrorMessage = when (error) {
        is NonNegativeDecimal.Error.Negative -> zeroOrGreater("non_negative_decimal.negative")
    }

    public fun describe(error: BoundedInt.Error): ErrorMessage = when (error) {
        is BoundedInt.Error.OutOfRange -> ErrorMessage(
            "bounded_int.out_of_range",
            "Enter a whole number from ${error.bounds.first} to ${error.bounds.last}.",
            mapOf("minimum" to "${error.bounds.first}", "maximum" to "${error.bounds.last}"),
        )
    }

    public fun describe(error: Percentage.Error): ErrorMessage = when (error) {
        is Percentage.Error.OutOfRange -> ErrorMessage("percentage.out_of_range", "Enter a percentage from 0 to 100.")
    }

    // money

    public fun describe(error: Currency.Error): ErrorMessage = when (error) {
        is Currency.Error.UnsupportedCode -> ErrorMessage(
            "currency.unsupported",
            "Enter a three-letter ISO currency code in capitals, such as EUR or USD.",
        )
    }

    public fun describe(error: Money.Error): ErrorMessage = when (error) {
        is Money.Error.InvalidAmount -> ErrorMessage("money.invalid_amount", "Enter an amount such as 12.34.")
        is Money.Error.InvalidCurrency -> describe(error.cause)
        is Money.Error.NotInMinorUnits -> ErrorMessage(
            "money.not_in_minor_units",
            if (error.minorUnits == 0) {
                "Enter a whole amount, without decimal places."
            } else {
                "Enter an amount with at most ${error.minorUnits} decimal places."
            },
            mapOf("decimal_places" to "${error.minorUnits}"),
        )
        is Money.Error.OutOfRange -> ErrorMessage("money.out_of_range", "Enter a smaller amount.")
    }

    public fun describe(error: Money.ArithmeticError): ErrorMessage = when (error) {
        is Money.ArithmeticError.CurrencyMismatch -> ErrorMessage(
            "money.currency_mismatch",
            "Amounts in ${error.expected.code} and ${error.actual.code} cannot be combined.",
            mapOf("expected" to error.expected.code, "actual" to error.actual.code),
        )
        Money.ArithmeticError.DivisionByZero -> ErrorMessage("money.division_by_zero", "An amount cannot be divided by zero.")
        Money.ArithmeticError.Overflow -> ErrorMessage("money.overflow", "The result is too large to represent.")
        Money.ArithmeticError.RoundingRequired ->
            ErrorMessage("money.rounding_required", "The result cannot be represented without rounding.")
    }

    public fun describe(error: PositiveMoney.Error): ErrorMessage = when (error) {
        is PositiveMoney.Error.NonPositive -> ErrorMessage("positive_money.non_positive", "Enter an amount greater than zero.")
    }

    public fun describe(error: NonNegativeMoney.Error): ErrorMessage = when (error) {
        is NonNegativeMoney.Error.Negative -> ErrorMessage("non_negative_money.negative", "Enter zero or a positive amount.")
    }

    public fun describe(error: NegativeMoney.Error): ErrorMessage = when (error) {
        is NegativeMoney.Error.NonNegative -> ErrorMessage("negative_money.non_negative", "Enter an amount less than zero.")
    }

    // time

    public fun describe(error: DateRange.Error): ErrorMessage = when (error) {
        is DateRange.Error.EndBeforeStart -> ErrorMessage(
            "date_range.end_before_start",
            "The end date must not be before the start date.",
            mapOf("start" to "${error.start}", "end" to "${error.endInclusive}"),
        )
    }

    public fun describe(error: DateChecks.Error): ErrorMessage = when (error) {
        is DateChecks.Error.NotPast ->
            ErrorMessage("date.not_past", "Enter a date before today.", mapOf("today" to "${error.today}"))
        is DateChecks.Error.NotFuture ->
            ErrorMessage("date.not_future", "Enter a date after today.", mapOf("today" to "${error.today}"))
    }

    public fun describe(error: TimeWindow.Error): ErrorMessage = when (error) {
        TimeWindow.Error.EndOutOfRange -> ErrorMessage(
            "time_window.end_out_of_range",
            "Choose an earlier start or a shorter duration.",
        )
        is TimeWindow.Error.NotAfterStart -> ErrorMessage(
            "time_window.not_after_start",
            "The end time must be after the start time.",
            mapOf("start" to "${error.start}", "end" to "${error.endExclusive}"),
        )
    }

    public fun describe(error: PositiveDuration.Error): ErrorMessage = when (error) {
        is PositiveDuration.Error.NonPositive ->
            ErrorMessage("positive_duration.non_positive", "Enter a duration longer than zero.")
        PositiveDuration.Error.Infinite -> ErrorMessage("positive_duration.infinite", "Enter a finite duration.")
    }

    public fun describe(error: TimeZoneId.Error): ErrorMessage = when (error) {
        is TimeZoneId.Error.UnknownZone -> ErrorMessage(
            "time_zone.unknown",
            "Enter a time zone such as Europe/Berlin or UTC, spelled exactly as in the IANA database.",
        )
    }

    // web

    public fun describe(error: DomainName.Error): ErrorMessage = when (error) {
        is DomainName.Error.InvalidFormat -> ErrorMessage("domain_name.invalid_format", "Enter a domain name such as example.com.")
    }

    public fun describe(error: IpAddress.Error): ErrorMessage = when (error) {
        is IpAddress.Error.InvalidFormat ->
            ErrorMessage("ip_address.invalid_format", "Enter an IPv4 address such as 192.0.2.1 or an IPv6 address.")
    }

    public fun describe(error: HttpUrl.Error): ErrorMessage = when (error) {
        is HttpUrl.Error.InvalidSyntax -> ErrorMessage("http_url.invalid_syntax", "Enter a web address such as https://example.com.")
        is HttpUrl.Error.NotAbsolute -> ErrorMessage("http_url.not_absolute", "Enter a full web address, starting with https://.")
        is HttpUrl.Error.UnsupportedScheme -> ErrorMessage(
            "http_url.unsupported_scheme",
            "Enter a web address starting with http:// or https://.",
        )
        is HttpUrl.Error.MissingHost -> ErrorMessage("http_url.missing_host", "Enter a web address that includes a host name.")
        is HttpUrl.Error.InvalidPort -> ErrorMessage(
            "http_url.invalid_port",
            "Use a port from 1 to 65535.",
            mapOf("port" to "${error.port}"),
        )
    }

    // geo

    public fun describe(error: GeoPoint.Error): ErrorMessage = when (error) {
        is GeoPoint.Error.LatitudeOutOfRange ->
            ErrorMessage("geo_point.latitude_out_of_range", "Enter a latitude from -90 to 90 degrees.")
        is GeoPoint.Error.LongitudeOutOfRange ->
            ErrorMessage("geo_point.longitude_out_of_range", "Enter a longitude from -180 to 180 degrees.")
    }

    // collections

    public fun describe(error: BoundedList.Error): ErrorMessage = when (error) {
        is BoundedList.Error.TooSmall -> ErrorMessage(
            "bounded_list.too_small",
            "Add at least ${error.minimum} ${items(error.minimum)}; there ${are(error.actual)}.",
            mapOf("minimum" to "${error.minimum}", "actual" to "${error.actual}"),
        )
        is BoundedList.Error.TooLarge -> ErrorMessage(
            "bounded_list.too_large",
            "Use at most ${error.maximum} ${items(error.maximum)}; there ${are(error.actual)}.",
            mapOf("maximum" to "${error.maximum}", "actual" to "${error.actual}"),
        )
    }

    public fun describe(error: UniqueList.Error): ErrorMessage = when (error) {
        is UniqueList.Error.Duplicate -> duplicate("unique_list.duplicate", error.firstIndex, error.duplicateIndex)
    }

    public fun describe(error: NonEmptyError): ErrorMessage = when (error) {
        NonEmptyError.Empty -> ErrorMessage("collection.empty", "Add at least one item.")
    }

    public fun describe(error: DistinctError): ErrorMessage = when (error) {
        DistinctError.Empty -> ErrorMessage("collection.empty", "Add at least one item.")
        is DistinctError.Duplicate -> duplicate("collection.duplicate", error.firstIndex, error.duplicateIndex)
    }

    // text

    public fun describe(error: Parse.Error): ErrorMessage = when (error) {
        Parse.Error.NotAnInteger -> ErrorMessage("parse.not_an_integer", "Enter a whole number, using only digits.")
        is Parse.Error.IntegerOutOfRange -> ErrorMessage(
            "parse.integer_out_of_range",
            "Enter a whole number from ${error.minimum} to ${error.maximum}.",
            mapOf("minimum" to "${error.minimum}", "maximum" to "${error.maximum}"),
        )
        Parse.Error.NotABoolean -> ErrorMessage("parse.not_a_boolean", "Enter true or false.")
        Parse.Error.NotADate -> ErrorMessage("parse.not_a_date", "Enter a date such as 2026-12-31.")
        Parse.Error.NotAnInstant -> ErrorMessage(
            "parse.not_an_instant",
            "Enter a date and time with an offset, such as 2026-12-31T10:00:00Z.",
        )
        is Parse.Error.UnknownOption -> ErrorMessage(
            "parse.unknown_option",
            "Choose one of: ${error.options.joinToString()}.",
            mapOf("options" to error.options.joinToString()),
        )
    }

    /** Describes a [WireError]. */
    public fun describe(error: WireError): ErrorMessage = when (error) {
        WireError.WrongForm -> ErrorMessage("wire.wrong_form", "The value has the wrong form.")
        WireError.UnknownField -> ErrorMessage("wire.unknown_field", "This field is not expected here.")
    }

    internal fun malformed(): ErrorMessage = ErrorMessage("decoding.malformed", "The request could not be decoded.")

    internal fun outside(minimum: String, maximum: String): ErrorMessage = ErrorMessage(
        "range.outside",
        "Enter a value from $minimum to $maximum.",
        mapOf("minimum" to minimum, "maximum" to maximum),
    )

    internal fun missing(): ErrorMessage = ErrorMessage("required.missing", "A value is required.")

    private fun greaterThanZero(code: String) = ErrorMessage(code, "Enter a number greater than zero.")

    private fun zeroOrGreater(code: String) = ErrorMessage(code, "Enter zero or a number greater than zero.")

    private fun lessThanZero(code: String) = ErrorMessage(code, "Enter a number less than zero.")

    private fun outOfRange(code: String) = ErrorMessage(code, "The result is outside the range that can be represented.")

    private fun duplicate(code: String, firstIndex: Int, duplicateIndex: Int) = ErrorMessage(
        code,
        "Item ${duplicateIndex + 1} repeats item ${firstIndex + 1}.",
        mapOf("first_index" to "$firstIndex", "duplicate_index" to "$duplicateIndex"),
    )

    private fun items(count: Int) = if (count == 1) "item" else "items"

    private fun are(count: Int) = if (count == 1) "is 1" else "are $count"
}
