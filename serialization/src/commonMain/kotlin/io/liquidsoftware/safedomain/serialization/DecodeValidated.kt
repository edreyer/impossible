package io.liquidsoftware.safedomain.serialization

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import io.liquidsoftware.safedomain.DecodingError
import io.liquidsoftware.safedomain.RequiredError
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.StringFormat
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlin.coroutines.cancellation.CancellationException

/**
 * Decodes [input] using this format's configuration. Factory rejections retain their typed
 * errors. Null is accepted only for nullable descriptors. Custom serializers should report
 * malformed input with [SerializationException]. Programmer errors propagate unchanged.
 */
context(raise: Raise<DecodingError>)
public fun <A> StringFormat.decodeValidated(deserializer: DeserializationStrategy<A>, input: String): A = try {
    if (deserializer.descriptor.isNullable) {
        decodeFromString(deserializer, input)
    } else {
        decodeFromString(NullableRoot(deserializer), input)
            ?: raise.raise(DecodingError.InvalidValue(deserializer.descriptor.serialName, nonEmptyListOf(RequiredError.Missing), ""))
    }
} catch (invalid: InvalidValueException) {
    raise.raise(invalid.failure)
} catch (failure: SerializationException) {
    failure.rethrowCancellation()
    raise.raise(DecodingError.Malformed(deserializer.descriptor.serialName, failure.jsonPointer()))
}

// Read the entire document before reporting a missing root, so trailing garbage stays malformed.
@OptIn(ExperimentalSerializationApi::class)
private class NullableRoot<A>(private val inner: DeserializationStrategy<A>) : DeserializationStrategy<A?> {
    override val descriptor: SerialDescriptor = inner.descriptor.nullable
    override fun deserialize(decoder: Decoder): A? =
        if (decoder.decodeNotNullMark()) decoder.decodeSerializableValue(inner) else decoder.decodeNull()
}

// Json can wrap a serializer's cancellation in a decoding exception. Check before discarding the cause.
internal fun SerializationException.rethrowCancellation() {
    generateSequence(cause) { it.cause }.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
}
