package io.liquidsoftware.safedomain.serialization

import arrow.core.raise.Raise
import io.liquidsoftware.safedomain.DecodingError
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.StringFormat

/**
 * Decodes [input] using this format's configuration. Factory rejections retain their typed
 * errors. Other input errors reported by [StringFormat.decodeFromString] are redacted.
 */
context(raise: Raise<DecodingError>)
public fun <A> StringFormat.decodeValidated(deserializer: DeserializationStrategy<A>, input: String): A = try {
    decodeFromString(deserializer, input)
} catch (invalid: InvalidValueException) {
    raise.raise(invalid.failure)
} catch (_: IllegalArgumentException) {
    raise.raise(DecodingError.Malformed(deserializer.descriptor.serialName))
}
