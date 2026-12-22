package io.liquidsoftware.impossible.jackson

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import io.liquidsoftware.impossible.Composite
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.Invalid
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.databind.DatabindException
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.KeyDeserializer
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.ValueSerializer
import tools.jackson.databind.node.TreeTraversingParser

/** Adapts a factory that reports a single validation error. */
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.asJacksonDeserializer(
    typeName: String,
    input: Class<Input>,
): ValueDeserializer<Value> = asJacksonDeserializer(typeName, input) { nonEmptyListOf(it) }

/**
 * Adapts a [Composite] or a list, which places each failure at a field. A document is read
 * as the [input], a class of plain values, and [decodeValidated] reports a failure at the
 * composite's path below the value: `/lines/1/price`.
 */
@JvmName("compositeAsJacksonDeserializer")
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<FieldError<Error>>, Value>.asJacksonDeserializer(
    typeName: String,
    input: Class<Input>,
): ValueDeserializer<Value> = ValidatingDeserializer(typeName, this, read(input)) { it }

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
): ValueDeserializer<Value> = ValidatingDeserializer(typeName, this, read(input)) { atRoot(errors(it)) }

private fun <Input> read(input: Class<Input>): Reader<Input> = { parser, context -> context.readValue(parser, input) }

/** Reads the key of a map as [deserializer] reads the same text, or the same integer, as a value. */
internal class ValidatingKeyDeserializer(
    private val typeName: String,
    private val deserializer: ValueDeserializer<*>,
    private val isInteger: Boolean,
) : KeyDeserializer() {
    override fun deserializeKey(key: String, ctxt: DeserializationContext): Any? {
        val nodes = ctxt.nodeFactory
        val integer = key.toLongOrNull()?.takeIf { isInteger && it.toString() == key }
        val node = when {
            integer == null -> nodes.stringNode(key)
            integer in Int.MIN_VALUE..Int.MAX_VALUE -> nodes.numberNode(integer.toInt())
            else -> nodes.numberNode(integer)
        }
        return TreeTraversingParser(node, ctxt).use { parser ->
            val _ = parser.nextToken()
            try {
                deserializer.deserialize(parser, ctxt)
            } catch (failure: DatabindException) {
                // Jackson does not say which key it was reading.
                val errors = failure.inputErrors(ctxt.config) ?: throw failure
                throw InvalidValueException(ctxt.parser, typeName, errors.under(FieldPath.of(key)))
            }
        }
    }
}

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
): ValueDeserializer<Value> = ValidatingDeserializer(typeName, factory, read) { invalidRoot(it) }

/** For a factory that reports several errors of the whole value. */
internal fun <Input, Error : ValidationError, Value> validatingAll(
    typeName: String,
    factory: ValueFactory<Input, NonEmptyList<Error>, Value>,
    read: Reader<Input>,
): ValueDeserializer<Value> = ValidatingDeserializer(typeName, factory, read, ::atRoot)

private fun atRoot(errors: NonEmptyList<ValidationError>): Invalid = errors.map { FieldError(FieldPath.ROOT, it) }

private class ValidatingDeserializer<Input, Error, Value>(
    private val typeName: String,
    private val factory: ValueFactory<Input, Error, Value>,
    private val read: Reader<Input>,
    private val errors: (Error) -> Invalid,
) : ValueDeserializer<Value>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Value {
        val raw = read(p, ctxt)
        return when (val result = either { factory.from(raw) }) {
            is Either.Right -> result.value
            is Either.Left -> throw InvalidValueException(p, typeName, errors(result.value))
        }
    }
}
