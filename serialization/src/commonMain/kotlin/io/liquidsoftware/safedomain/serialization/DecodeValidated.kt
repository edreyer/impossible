package io.liquidsoftware.safedomain.serialization

import arrow.core.raise.Raise
import io.liquidsoftware.safedomain.DecodingError
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.StringFormat
import kotlin.coroutines.cancellation.CancellationException

/**
 * Decodes [input] using this format's configuration. Factory rejections retain their typed
 * errors. Other input errors reported by [StringFormat.decodeFromString] are redacted.
 */
context(raise: Raise<DecodingError>)
public fun <A> StringFormat.decodeValidated(deserializer: DeserializationStrategy<A>, input: String): A = try {
    decodeFromString(deserializer, input)
} catch (invalid: InvalidValueException) {
    raise.raise(invalid.failure)
} catch (failure: IllegalArgumentException) {
    failure.rethrowCancellation()
    raise.raise(DecodingError.Malformed(deserializer.descriptor.serialName))
}

// Json can wrap a serializer's cancellation in a decoding exception. Check before discarding the cause.
internal fun IllegalArgumentException.rethrowCancellation() {
    generateSequence(cause) { it.cause }.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
}
