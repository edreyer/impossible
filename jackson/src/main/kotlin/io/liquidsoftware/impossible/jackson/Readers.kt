package io.liquidsoftware.impossible.jackson

import arrow.core.getOrElse
import arrow.core.raise.Raise
import arrow.core.raise.either
import arrow.core.raise.ensureNotNull
import arrow.core.toNonEmptyListOrNull
import io.liquidsoftware.impossible.CompositeScope
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.WireError
import io.liquidsoftware.impossible.composite
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

// Strict readers for the library's own wire forms, matching impossible-serialization:
// text only from JSON strings, integers only from JSON integers in range, and no
// silent coercion (a float is never truncated to an integer). Their failures name the
// expected shape, never the input.

internal fun mismatch(p: JsonParser, message: String): Nothing = throw WireMismatch(p, message, invalidRoot(WireError.WrongForm))

internal val readString: Reader<String> = { p, _ ->
    if (p.currentToken() == JsonToken.VALUE_STRING) p.string else mismatch(p, "Expected a JSON string")
}

internal val readInt: Reader<Int> = { p, _ ->
    if (p.currentToken() == JsonToken.VALUE_NUMBER_INT && p.numberType == JsonParser.NumberType.INT) {
        p.intValue
    } else {
        mismatch(p, "Expected a JSON integer in the Int range")
    }
}

internal val readLong: Reader<Long> = { p, _ ->
    val type = p.numberType
    if (p.currentToken() == JsonToken.VALUE_NUMBER_INT && (type == JsonParser.NumberType.INT || type == JsonParser.NumberType.LONG)) {
        p.longValue
    } else {
        mismatch(p, "Expected a JSON integer in the Long range")
    }
}

/** Reads text with [parse], reporting a parse failure as malformed input without quoting it. */
internal fun <A> readParsed(what: String, parse: (String) -> A): Reader<A> = { p, ctxt ->
    val text = readString(p, ctxt)
    try {
        parse(text)
    } catch (_: IllegalArgumentException) {
        mismatch(p, "Malformed $what")
    }
}

/**
 * Reads a JSON object that has the fields [names], each of them required. Every field is
 * checked. Unknown fields fail only when the mapper enables `FAIL_ON_UNKNOWN_PROPERTIES`,
 * which Jackson 3 leaves off by default.
 */
internal fun <A> readObject(vararg names: String, build: CompositeScope.(ObjectNode) -> A): Reader<A> = { p, ctxt ->
    val node = ctxt.readTree(p) as? ObjectNode ?: mismatch(p, "Expected a JSON object")
    val unknown = if (ctxt.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)) {
        node.propertyNames().filter { it !in names }.map { FieldError(FieldPath.of(it), WireError.UnknownField) }
    } else {
        emptyList()
    }
    val result = either { composite { build(node) } }
    val errors = (result.leftOrNull().orEmpty() + unknown).toNonEmptyListOrNull()
    if (errors != null) throw WireMismatch(p, "Expected an object with the fields ${names.joinToString()}", errors)
    result.getOrElse { error("Unreachable: a failed object has errors") }
}

/** The field [name], where an explicit null counts as absent. */
internal fun ObjectNode.field(name: String): JsonNode? = get(name)?.takeUnless { it.isNull }

/** Text from a JSON string. */
internal val text: ValueFactory<JsonNode, WireError, String> = wireForm { if (it.isString) it.stringValue() else null }

/** A number from a JSON number. */
internal val number: ValueFactory<JsonNode, WireError, Double> = wireForm {
    if (it.isNumber) it.doubleValue() else null
}

private fun <A : Any> wireForm(read: (JsonNode) -> A?): ValueFactory<JsonNode, WireError, A> =
    object : ValueFactory<JsonNode, WireError, A> {
        context(raise: Raise<WireError>)
        override fun from(value: JsonNode): A = raise.ensureNotNull(read(value)) { WireError.WrongForm }
    }
