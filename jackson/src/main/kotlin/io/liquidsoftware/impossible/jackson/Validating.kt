package io.liquidsoftware.impossible.jackson

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.core.TokenStreamContext
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.ValueSerializer

/** Adapts a factory that reports a single validation error. */
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.asJacksonDeserializer(
    typeName: String,
    input: Class<Input>,
): ValueDeserializer<Value> = asJacksonDeserializer(typeName, input) { nonEmptyListOf(it) }

/**
 * A deserializer that reads [input] with Jackson's usual rules and runs it through this
 * factory, so invalid data never becomes a value. A failure throws
 * [InvalidValueException] carrying the validation failures returned by [errors].
 *
 * Use it for your own refined types, next to [jacksonSerializer]:
 * `module.addDeserializer(Sku::class.java, Sku.asJacksonDeserializer("com.example.Sku", String::class.java))`.
 */
public fun <Input, Error, Value> ValueFactory<Input, Error, Value>.asJacksonDeserializer(
    typeName: String,
    input: Class<Input>,
    errors: (Error) -> NonEmptyList<ValidationError>,
): ValueDeserializer<Value> = ValidatingDeserializer(typeName, this, { parser, context ->
    context.readValue(parser, input)
}, errors)

/** A serializer that writes [render] of a value with whatever serializer Jackson has for the result. */
public fun <Value, Output> jacksonSerializer(render: (Value) -> Output): ValueSerializer<Value> =
    object : ValueSerializer<Value>() {
        override fun serialize(value: Value, gen: JsonGenerator, serializers: SerializationContext) {
            serializers.writeValue(gen, render(value))
        }
    }

/** Reads a factory's input from the parser's current token. */
internal typealias Reader<Input> = (JsonParser, DeserializationContext) -> Input

internal fun <Input, Error : ValidationError, Value> validating(
    typeName: String,
    factory: ValueFactory<Input, Error, Value>,
    read: Reader<Input>,
): ValueDeserializer<Value> = ValidatingDeserializer(typeName, factory, read) { nonEmptyListOf(it) }

internal class ValidatingDeserializer<Input, Error, Value>(
    private val typeName: String,
    private val factory: ValueFactory<Input, Error, Value>,
    private val read: Reader<Input>,
    private val errors: (Error) -> NonEmptyList<ValidationError>,
) : ValueDeserializer<Value>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Value {
        // Take the pointer before reading: an object or array has already opened its own context.
        val location = locationOf(p)
        val raw = read(p, ctxt)
        return when (val result = either { factory.from(raw) }) {
            is Either.Right -> result.value
            is Either.Left -> {
                val located = errors(result.value).map { FieldError(location, it) }
                throw InvalidValueException(p, DecodingError.InvalidValue(typeName, located))
            }
        }
    }
}

/** Where the value at the parser's current token is in the document. */
internal fun locationOf(p: JsonParser): FieldPath {
    val context = p.streamReadContext()
    return pathOf(if (p.currentToken()?.isStructStart == true) context.parent ?: context else context)
}

private fun pathOf(context: TokenStreamContext): FieldPath {
    val outer = context.parent?.let(::pathOf) ?: FieldPath.ROOT
    val name = context.currentName()
    return when {
        context.inObject() && name != null -> outer.child(name)
        context.inArray() && context.hasCurrentIndex() -> outer.index(context.currentIndex)
        else -> outer
    }
}
