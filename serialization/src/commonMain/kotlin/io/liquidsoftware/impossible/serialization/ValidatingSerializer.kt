package io.liquidsoftware.impossible.serialization

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import io.liquidsoftware.impossible.Composite
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.Invalid
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.jvm.JvmName

/** Adapts a factory that reports a single validation error. */
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.asSerializer(
    serialName: String,
    input: KSerializer<Input>,
    render: (Value) -> Input,
): KSerializer<Value> = asSerializer(serialName, input, render) { nonEmptyListOf(it) }

/**
 * Adapts a [Composite] or a list, which places each failure at a field. A document is read
 * as the [input], a class of plain values, and [decodeValidated] reports a failure at the
 * composite's path below the value: `/lines/1/price`.
 */
@JvmName("compositeAsSerializer")
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<FieldError<Error>>, Value>.asSerializer(
    serialName: String,
    input: KSerializer<Input>,
    render: (Value) -> Input,
): KSerializer<Value> = ValidatingSerializer(serialName, this, input, render) { it }

/**
 * A serializer that writes [render] of a value with [input] and reads by running the
 * decoded input through this factory, so invalid data never becomes a value. A failure
 * throws [InvalidValueException] carrying the validation failures returned by [errors].
 * Input the wire format itself cannot read, such as a malformed date, throws a plain
 * [SerializationException] that does not quote it.
 *
 * Use it to serialize your own refined types:
 * `object SkuSerializer : KSerializer<Sku> by Sku.asSerializer("com.example.Sku", String.serializer(), Sku::value)`.
 */
public fun <Input, Error, Value> ValueFactory<Input, Error, Value>.asSerializer(
    serialName: String,
    input: KSerializer<Input>,
    render: (Value) -> Input,
    errors: (Error) -> NonEmptyList<ValidationError>,
): KSerializer<Value> = ValidatingSerializer(serialName, this, input, render) { error ->
    errors(error).map { FieldError(FieldPath.ROOT, it) }
}

private class ValidatingSerializer<Input, Error, Value>(
    private val serialName: String,
    private val factory: ValueFactory<Input, Error, Value>,
    private val input: KSerializer<Input>,
    private val render: (Value) -> Input,
    private val errors: (Error) -> Invalid,
) : KSerializer<Value> {
    override val descriptor: SerialDescriptor = input.descriptor.let { original ->
        when (val kind = original.kind) {
            is PrimitiveKind -> PrimitiveSerialDescriptor(serialName, kind)
            else -> SerialDescriptor(serialName, original)
        }
    }

    override fun serialize(encoder: Encoder, value: Value) {
        encoder.encodeSerializableValue(input, render(value))
    }

    override fun deserialize(decoder: Decoder): Value = when (
        val result = either {
            factory.from(decodeInput(decoder))
        }
    ) {
        is Either.Right -> result.value
        is Either.Left -> throw InvalidValueException(DecodingError.InvalidValue(serialName, errors(result.value)))
    }

    private fun decodeInput(decoder: Decoder): Input = try {
        decoder.decodeSerializableValue(input)
    } catch (e: InvalidValueException) {
        throw e
    } catch (failure: SerializationException) {
        failure.rethrowCancellation()
        // The parser's message can quote the document.
        throw SerializationException("Malformed $serialName")
    }
}

/** Reads and writes [A] as [B]'s wire form, for surrogates that are plain data. */
internal fun <A, B> KSerializer<A>.mapped(serialName: String, decode: (A) -> B, encode: (B) -> A): KSerializer<B> {
    val inner = this
    return object : KSerializer<B> {
        override val descriptor: SerialDescriptor = SerialDescriptor(serialName, inner.descriptor)
        override fun serialize(encoder: Encoder, value: B) = encoder.encodeSerializableValue(inner, encode(value))
        override fun deserialize(decoder: Decoder): B = decode(decoder.decodeSerializableValue(inner))
    }
}
