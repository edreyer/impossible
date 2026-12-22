package io.liquidsoftware.impossible

import arrow.core.raise.Raise
import arrow.core.raise.ensureNotNull
import kotlinx.datetime.LocalDate
import kotlin.enums.enumEntries
import kotlin.time.Instant

/**
 * Factories that read a plain Kotlin value from text, such as a query parameter, a form
 * field or a CSV cell. Refine one with [andThen]:
 *
 * ```kotlin
 * val page by Parse.int.andThen(PositiveInt).field(parameters["page"])
 * val from by Parse.date.field(parameters["from"])
 * val sort by Parse.enum<Sort> { it.name.lowercase() }.field(parameters["sort"])
 * ```
 *
 * Text is read exactly: surrounding spaces, grouping separators and digits outside ASCII
 * are rejected, the same on every platform. Types that are made from text, such as
 * `Decimal`, `Email` and `TypedId`, need no parser; use their own factory.
 */
public object Parse {
    /** Why text could not be read. No error holds the text itself. */
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        /** The text is not an optional sign followed by digits. */
        public data object NotAnInteger : Error

        /** The text is an integer that does not fit from [minimum] to [maximum]. */
        public data class IntegerOutOfRange(val minimum: Long, val maximum: Long) : Error

        /** The text is not `true` or `false`. */
        public data object NotABoolean : Error

        /** The text is not a calendar date such as `2026-12-31`. */
        public data object NotADate : Error

        /** The text is not a date and time with an offset, such as `2026-12-31T10:00:00Z`. */
        public data object NotAnInstant : Error

        /** The text is not one of [options]. */
        public data class UnknownOption(val options: List<String>) : Error
    }

    /** An integer such as `42` or `-7`. */
    public val int: ValueFactory<String, Error, Int> = integer(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).map {
        it.toInt()
    }

    /** An integer such as `42` or `-7`, up to the limits of a [Long]. */
    public val long: ValueFactory<String, Error, Long> = integer(Long.MIN_VALUE, Long.MAX_VALUE)

    /** Exactly `true` or `false`. */
    public val boolean: ValueFactory<String, Error, Boolean> = reading(Error.NotABoolean) { it.toBooleanStrictOrNull() }

    /** An ISO 8601 calendar date such as `2026-12-31`. */
    public val date: ValueFactory<String, Error, LocalDate> = reading(Error.NotADate) {
        LocalDate.Formats.ISO.parseOrNull(it)
    }

    /** An ISO 8601 date and time with an offset, such as `2026-12-31T10:00:00Z` or `2026-12-31T11:00:00+01:00`. */
    public val instant: ValueFactory<String, Error, Instant> = reading(Error.NotAnInstant) { Instant.parseOrNull(it) }

    /**
     * A constant of the enum [E], by the text that [name] gives it: its declared name, or
     * your wire format, such as `Parse.enum<Sort> { it.name.lowercase() }`. Matching is
     * exact. Two constants with the same text throw [IllegalArgumentException].
     */
    public inline fun <reified E : Enum<E>> enum(
        noinline name: (E) -> String = { constant -> constant.name },
    ): ValueFactory<String, Error, E> = oneOf(enumEntries<E>().toList(), name)

    @PublishedApi
    internal fun <E : Any> oneOf(values: List<E>, name: (E) -> String): ValueFactory<String, Error, E> {
        val options = values.associateBy(name)
        require(options.size == values.size) { "Two options have the same text: ${values.map(name)}" }
        return reading(Error.UnknownOption(options.keys.toList())) { options[it] }
    }

    private fun integer(minimum: Long, maximum: Long): ValueFactory<String, Error, Long> =
        object : ValueFactory<String, Error, Long> {
            context(raise: Raise<Error>)
            override fun from(value: String): Long {
                val digits = if (value.startsWith('-') || value.startsWith('+')) value.drop(1) else value
                if (digits.isEmpty() || digits.any { it !in '0'..'9' }) raise.raise(Error.NotAnInteger)
                return raise.ensureNotNull(value.toLongOrNull()?.takeIf { it in minimum..maximum }) {
                    Error.IntegerOutOfRange(minimum, maximum)
                }
            }
        }

    private fun <A : Any> reading(error: Error, read: (String) -> A?): ValueFactory<String, Error, A> =
        object : ValueFactory<String, Error, A> {
            context(raise: Raise<Error>)
            override fun from(value: String): A = raise.ensureNotNull(read(value)) { error }
        }
}
