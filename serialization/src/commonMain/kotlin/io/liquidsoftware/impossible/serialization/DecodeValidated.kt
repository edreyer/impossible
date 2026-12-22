package io.liquidsoftware.impossible.serialization

import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.DecodingError.InvalidValue.Companion.MAX_ERRORS
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.Invalid
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.ValidationError
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.StringFormat
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.coroutines.cancellation.CancellationException

/** Decodes [input] as an [A], as the overload that takes a deserializer does. */
context(raise: Raise<DecodingError>)
public inline fun <reified A> StringFormat.decodeValidated(input: String): A = decodeValidated(serializersModule.serializer<A>(), input)

/**
 * Decodes [input] with this format's configuration, and reports everything that is wrong
 * with it as typed errors.
 *
 * With [Json], every field is checked: [DecodingError.InvalidValue] has each value that was
 * rejected, missing or of the wrong form, with its place in the document, up to
 * [DecodingError.InvalidValue.MAX_ERRORS]. Only text that is not JSON is
 * [DecodingError.Malformed]. Other formats stop at the first failure and do not say where it is.
 *
 * Null is accepted only for nullable descriptors. A custom serializer should report bad input
 * with [SerializationException]. Any other exception is a programmer error and is not caught.
 */
context(raise: Raise<DecodingError>)
public fun <A> StringFormat.decodeValidated(deserializer: DeserializationStrategy<A>, input: String): A {
    val typeName = deserializer.descriptor.serialName
    return try {
        if (deserializer.descriptor.isNullable) {
            decodeFromString(deserializer, input)
        } else {
            decodeFromString(NullableRoot(deserializer), input)
                ?: raise.raise(DecodingError.InvalidValue(typeName, invalidRoot(RequiredError.Missing)))
        }
    } catch (failure: IllegalArgumentException) {
        // SerializationException is one, and the standard library's own serializers throw it for bad text.
        raise.raise(failureOf(deserializer, input, failure))
    }
}

/** Reads a rejected document once more to find everything that is wrong with it. */
private fun StringFormat.failureOf(
    deserializer: DeserializationStrategy<*>,
    input: String,
    failure: IllegalArgumentException,
): DecodingError {
    failure.rethrowCancellation()
    val typeName = deserializer.descriptor.serialName
    if (this is Json) {
        val document = try {
            parseToJsonElement(input)
        } catch (_: SerializationException) {
            return DecodingError.Malformed(typeName)
        }
        val errors = errorsIn(document, deserializer)
        if (errors != null) return DecodingError.InvalidValue(typeName, errors.reported())
    }
    return when (failure) {
        is InvalidValueException -> DecodingError.InvalidValue(typeName, failure.errors.reported())
        is SerializationException -> DecodingError.Malformed(typeName)
        else -> throw failure
    }
}

/** The failures that are reported: the first [MAX_ERRORS]. */
private fun Invalid.reported(): Invalid = if (size <= MAX_ERRORS) this else NonEmptyList(head, tail.take(MAX_ERRORS - 1))

internal fun invalidRoot(error: ValidationError): Invalid = nonEmptyListOf(FieldError(FieldPath.ROOT, error))

// Read the entire document before reporting a missing root, so trailing garbage stays malformed.
@OptIn(ExperimentalSerializationApi::class)
private class NullableRoot<A>(private val inner: DeserializationStrategy<A>) : DeserializationStrategy<A?> {
    override val descriptor: SerialDescriptor = inner.descriptor.nullable
    override fun deserialize(decoder: Decoder): A? =
        if (decoder.decodeNotNullMark()) decoder.decodeSerializableValue(inner) else decoder.decodeNull()
}

// Json can wrap a serializer's cancellation in a decoding exception. Check before discarding the cause.
internal fun Throwable.rethrowCancellation() {
    generateSequence(cause) { it.cause }.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
}
