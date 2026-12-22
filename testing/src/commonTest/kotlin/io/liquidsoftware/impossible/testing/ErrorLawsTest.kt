package io.liquidsoftware.impossible.testing

import io.kotest.property.Arb
import io.kotest.property.arbitrary.map
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.Parse
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.WireError
import io.liquidsoftware.impossible.collections.BoundedList
import io.liquidsoftware.impossible.collections.UniqueList
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.contact.Phone
import io.liquidsoftware.impossible.fromEither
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
import io.liquidsoftware.impossible.within
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every error the library defines has a well-formed, stable description. */
class ErrorLawsTest {
    private val code = Regex("[a-z]+(?:_[a-z]+)*\\.[a-z]+(?:_[a-z]+)*")
    private val argumentName = Regex("[a-z]+(?:_[a-z]+)*")

    /** Every error generator, paired with the description of its errors. */
    private val described: List<Arb<ErrorMessage>> = listOf(
        NonBlankString.errorArb().map(ErrorMessages::describe),
        Slug.errorArb().map(ErrorMessages::describe),
        Secret.errorArb().map(ErrorMessages::describe),
        Email.errorArb().map(ErrorMessages::describe),
        Phone.errorArb().map(ErrorMessages::describe),
        CountryCode.errorArb().map(ErrorMessages::describe),
        LanguageTag.errorArb().map(ErrorMessages::describe),
        TypedId.errorArb().map(ErrorMessages::describe),
        PositiveInt.errorArb().map(ErrorMessages::describe),
        NonNegativeInt.errorArb().map(ErrorMessages::describe),
        PositiveLong.errorArb().map(ErrorMessages::describe),
        NonNegativeLong.errorArb().map(ErrorMessages::describe),
        Decimal.errorArb().map(ErrorMessages::describe),
        Decimal.arithmeticErrorArb().map(ErrorMessages::describe),
        PositiveDecimal.errorArb().map(ErrorMessages::describe),
        NegativeDecimal.errorArb().map(ErrorMessages::describe),
        NonNegativeDecimal.errorArb().map(ErrorMessages::describe),
        BoundedInt.errorArb(1..10).map(ErrorMessages::describe),
        Percentage.errorArb().map(ErrorMessages::describe),
        Currency.errorArb().map(ErrorMessages::describe),
        Money.errorArb().map(ErrorMessages::describe),
        Money.arithmeticErrorArb().map(ErrorMessages::describe),
        PositiveMoney.errorArb().map(ErrorMessages::describe),
        NonNegativeMoney.errorArb().map(ErrorMessages::describe),
        NegativeMoney.errorArb().map(ErrorMessages::describe),
        DateRange.errorArb().map(ErrorMessages::describe),
        DateChecks.errorArb().map(ErrorMessages::describe),
        TimeWindow.errorArb().map(ErrorMessages::describe),
        PositiveDuration.errorArb().map(ErrorMessages::describe),
        TimeZoneId.errorArb().map(ErrorMessages::describe),
        DomainName.errorArb().map(ErrorMessages::describe),
        IpAddress.errorArb().map(ErrorMessages::describe),
        HttpUrl.errorArb().map(ErrorMessages::describe),
        GeoPoint.errorArb().map(ErrorMessages::describe),
        BoundedList.errorArb(1..10).map(ErrorMessages::describe),
        UniqueList.errorArb().map(ErrorMessages::describe),
        Arb.nonEmptyError().map(ErrorMessages::describe),
        Arb.distinctError().map(ErrorMessages::describe),
        PositiveInt.errorArb().map { ErrorMessages.describe(RequiredError.Invalid(it), ErrorMessages::describe) },
    )

    /** Errors no generator yields: the arithmetic overflows, a missing value, and rules without a type. */
    private val fixed: List<ErrorMessage> = listOf(
        ErrorMessages.describe(PositiveInt.Overflow),
        ErrorMessages.describe(PositiveLong.Overflow),
        ErrorMessages.describe(NonNegativeInt.Overflow),
        ErrorMessages.describe(NonNegativeLong.Overflow),
        ErrorMessages.describe(RequiredError.Missing) { error: Nothing -> error },
        within(1..5).fromEither(6).leftOrNull()!!.describe(),
        ErrorMessages.describe(WireError.WrongForm),
        ErrorMessages.describe(WireError.UnknownField),
        ErrorMessages.describe(Parse.Error.NotAnInteger),
        ErrorMessages.describe(Parse.Error.IntegerOutOfRange(-1, 1)),
        ErrorMessages.describe(Parse.Error.NotABoolean),
        ErrorMessages.describe(Parse.Error.NotADate),
        ErrorMessages.describe(Parse.Error.NotAnInstant),
        ErrorMessages.describe(Parse.Error.UnknownOption(listOf("a", "b"))),
    )

    /**
     * Every code the library publishes. Codes are public API: clients branch on them and
     * translations key on them, so this list only grows. Renaming or removing one is a
     * breaking change.
     */
    private val publishedCodes = setOf(
        "required.missing", "range.outside", "wire.wrong_form", "wire.unknown_field",
        "parse.not_an_integer", "parse.integer_out_of_range", "parse.not_a_boolean",
        "parse.not_a_date", "parse.not_an_instant", "parse.unknown_option",
        "non_blank_string.blank", "non_blank_string.too_long",
        "slug.invalid_format",
        "secret.blank",
        "email.invalid_format",
        "phone.invalid_format",
        "country_code.unsupported",
        "language_tag.invalid_format",
        "typed_id.invalid_format",
        "positive_int.non_positive", "positive_int.overflow",
        "positive_long.non_positive", "positive_long.overflow",
        "decimal.invalid_format", "decimal.out_of_range", "decimal.division_by_zero", "decimal.scale_overflow",
        "decimal.rounding_required",
        "positive_decimal.non_positive",
        "non_negative_int.negative", "non_negative_int.overflow",
        "non_negative_long.negative", "non_negative_long.overflow",
        "negative_decimal.non_negative",
        "non_negative_decimal.negative",
        "bounded_int.out_of_range",
        "percentage.out_of_range",
        "currency.unsupported",
        "money.invalid_amount", "money.not_in_minor_units", "money.out_of_range",
        "money.currency_mismatch", "money.division_by_zero", "money.overflow", "money.rounding_required",
        "positive_money.non_positive",
        "non_negative_money.negative",
        "negative_money.non_negative",
        "date_range.end_before_start",
        "date.not_past", "date.not_future",
        "time_window.not_after_start", "time_window.end_out_of_range",
        "positive_duration.non_positive", "positive_duration.infinite",
        "time_zone.unknown",
        "domain_name.invalid_format",
        "ip_address.invalid_format",
        "http_url.invalid_syntax", "http_url.not_absolute", "http_url.unsupported_scheme",
        "http_url.missing_host", "http_url.invalid_port",
        "geo_point.latitude_out_of_range", "geo_point.longitude_out_of_range",
        "bounded_list.too_small", "bounded_list.too_large",
        "unique_list.duplicate",
        "collection.empty", "collection.duplicate",
    )

    private fun assertWellFormed(message: ErrorMessage) {
        assertTrue(code.matches(message.code), "bad code ${message.code}")
        assertTrue(message.text.isNotBlank(), "${message.code} has no text")
        for ((name, value) in message.arguments) {
            assertTrue(argumentName.matches(name), "${message.code} has a bad argument name $name")
            assertTrue(value.isNotBlank(), "${message.code} has a blank argument $name")
        }
    }

    @Test
    fun `every error has a well formed description and every published code occurs`() = runTest {
        val seen = mutableSetOf<String>()
        fixed.forEach { message ->
            assertWellFormed(message)
            seen += message.code
        }
        for (messages in described) {
            forAll(messages, iterations = 100) { message ->
                assertWellFormed(message)
                seen += message.code
            }
        }
        assertEquals(publishedCodes, seen)
    }

    /** Each generator's errors, described by their own overload and by [ValidationError.describe]. */
    private val dispatched: List<Arb<Pair<ErrorMessage, ErrorMessage>>> = listOf(
        agreement(NonBlankString.errorArb()) { ErrorMessages.describe(it) },
        agreement(Slug.errorArb()) { ErrorMessages.describe(it) },
        agreement(Secret.errorArb()) { ErrorMessages.describe(it) },
        agreement(Email.errorArb()) { ErrorMessages.describe(it) },
        agreement(Phone.errorArb()) { ErrorMessages.describe(it) },
        agreement(CountryCode.errorArb()) { ErrorMessages.describe(it) },
        agreement(LanguageTag.errorArb()) { ErrorMessages.describe(it) },
        agreement(TypedId.errorArb()) { ErrorMessages.describe(it) },
        agreement(PositiveInt.errorArb()) { ErrorMessages.describe(it) },
        agreement(NonNegativeInt.errorArb()) { ErrorMessages.describe(it) },
        agreement(PositiveLong.errorArb()) { ErrorMessages.describe(it) },
        agreement(NonNegativeLong.errorArb()) { ErrorMessages.describe(it) },
        agreement(Decimal.errorArb()) { ErrorMessages.describe(it) },
        agreement(Decimal.arithmeticErrorArb()) { ErrorMessages.describe(it) },
        agreement(PositiveDecimal.errorArb()) { ErrorMessages.describe(it) },
        agreement(NegativeDecimal.errorArb()) { ErrorMessages.describe(it) },
        agreement(NonNegativeDecimal.errorArb()) { ErrorMessages.describe(it) },
        agreement(BoundedInt.errorArb(1..10)) { ErrorMessages.describe(it) },
        agreement(Percentage.errorArb()) { ErrorMessages.describe(it) },
        agreement(Currency.errorArb()) { ErrorMessages.describe(it) },
        agreement(Money.errorArb()) { ErrorMessages.describe(it) },
        agreement(Money.arithmeticErrorArb()) { ErrorMessages.describe(it) },
        agreement(PositiveMoney.errorArb()) { ErrorMessages.describe(it) },
        agreement(NonNegativeMoney.errorArb()) { ErrorMessages.describe(it) },
        agreement(NegativeMoney.errorArb()) { ErrorMessages.describe(it) },
        agreement(DateRange.errorArb()) { ErrorMessages.describe(it) },
        agreement(DateChecks.errorArb()) { ErrorMessages.describe(it) },
        agreement(TimeWindow.errorArb()) { ErrorMessages.describe(it) },
        agreement(PositiveDuration.errorArb()) { ErrorMessages.describe(it) },
        agreement(TimeZoneId.errorArb()) { ErrorMessages.describe(it) },
        agreement(DomainName.errorArb()) { ErrorMessages.describe(it) },
        agreement(IpAddress.errorArb()) { ErrorMessages.describe(it) },
        agreement(HttpUrl.errorArb()) { ErrorMessages.describe(it) },
        agreement(GeoPoint.errorArb()) { ErrorMessages.describe(it) },
        agreement(BoundedList.errorArb(1..10)) { ErrorMessages.describe(it) },
        agreement(UniqueList.errorArb()) { ErrorMessages.describe(it) },
        agreement(Arb.nonEmptyError()) { ErrorMessages.describe(it) },
        agreement(Arb.distinctError()) { ErrorMessages.describe(it) },
    )

    private fun <E : ValidationError> agreement(errors: Arb<E>, describe: (E) -> ErrorMessage): Arb<Pair<ErrorMessage, ErrorMessage>> =
        errors.map { describe(it) to it.describe() }

    @Test
    fun `every error describes itself as its own overload does`() = runTest {
        for (pairs in dispatched) {
            forAll(pairs, iterations = 50) { (specific, dispatched) -> assertEquals(specific, dispatched) }
        }
        val overflows: List<ValidationError> =
            listOf(PositiveInt.Overflow, PositiveLong.Overflow, NonNegativeInt.Overflow, NonNegativeLong.Overflow)
        assertEquals(
            listOf("positive_int.overflow", "positive_long.overflow", "non_negative_int.overflow", "non_negative_long.overflow"),
            overflows.map { it.describe().code },
        )
        assertEquals("required.missing", RequiredError.Missing.describe().code)
    }
}
