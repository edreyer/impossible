package io.liquidsoftware.impossible.time

import arrow.core.raise.Raise
import arrow.core.raise.ensure
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone

/**
 * An IANA time zone region id such as `Europe/Berlin`, or `UTC`. The id must be written
 * exactly as the time zone database spells it (it is case-sensitive) and must resolve in
 * the platform's database: the JDK's on JVM, the system's on native targets, and the
 * bundled `@js-joda/timezone` data on JS. Databases of different ages can disagree on
 * recently added zones. Fixed offsets such as `+02:00` are rejected; use `UtcOffset`.
 * Equality and hashing use [value].
 */
public class TimeZoneId private constructor(public val value: String, public val timeZone: TimeZone) {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        /** [toString] redacts [value], which can hold anything a caller sent. */
        public data class UnknownZone(val value: String) : Error {
            override fun toString(): String = "UnknownZone(value=<redacted>)"
        }
    }

    override fun equals(other: Any?): Boolean = other is TimeZoneId && value == other.value

    override fun hashCode(): Int = value.hashCode()

    /** The zone ID itself, such as `Europe/Amsterdam`. */
    override fun toString(): String = value

    public companion object : ValueFactory<String, Error, TimeZoneId> {
        private val regionId = Regex("[A-Za-z][A-Za-z0-9_+-]*(?:/[A-Za-z0-9_+-]+)+")

        // Resolving alone does not enforce spelling: on Apple targets the zone files live
        // on a case-insensitive file system, so TimeZone.of("europe/berlin") succeeds there.
        // Listed ids map their lowercase form to the correct spelling. The list is not used
        // as the whole check, because some platforms resolve ids they do not list.
        private val spellingByLowercase: Map<String, String> by lazy {
            loadTimeZoneDatabase()
            TimeZone.availableZoneIds.associateBy { it.lowercase() }
        }

        context(raise: Raise<Error>)
        override fun from(value: String): TimeZoneId {
            raise.ensure(value == "UTC" || regionId.matches(value)) { Error.UnknownZone(value) }
            raise.ensure(spellingByLowercase[value.lowercase()].let { it == null || it == value }) {
                Error.UnknownZone(value)
            }
            val zone = try {
                TimeZone.of(value)
            } catch (_: IllegalTimeZoneException) {
                raise.raise(Error.UnknownZone(value))
            }
            raise.ensure(zone.id == value) { Error.UnknownZone(value) }
            return TimeZoneId(value, zone)
        }
    }
}

/** Makes the full time zone database available; only JS needs to load one. */
internal expect fun loadTimeZoneDatabase()
