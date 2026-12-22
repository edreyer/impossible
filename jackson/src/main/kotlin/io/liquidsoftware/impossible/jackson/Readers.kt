package io.liquidsoftware.impossible.jackson

import io.liquidsoftware.impossible.FieldPath
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.exc.MismatchedInputException

// Strict readers for the library's own wire forms, matching impossible-serialization:
// text only from JSON strings, integers only from JSON integers in range, and no
// silent coercion (a float is never truncated to an integer). Their failures name the
// expected shape, never the input.

internal class WireMismatch(p: JsonParser, message: String, val pointer: String) :
    MismatchedInputException(p, message, Any::class.java)

internal fun mismatch(p: JsonParser, message: String): Nothing = throw WireMismatch(p, message, pointerOf(p))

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
 * The named fields of a JSON object, each required. Unknown fields fail only when the mapper
 * enables `FAIL_ON_UNKNOWN_PROPERTIES`, which Jackson 3 leaves off by default.
 */
internal class Fields(private val p: JsonParser, private val node: JsonNode, private val pointer: String) {
    private fun malformed(name: String): Nothing =
        throw WireMismatch(p, "Malformed field $name", pointer + FieldPath.of(name).toJsonPointer())

    fun string(name: String): String {
        val value = field(name)
        return if (value.isString) value.stringValue() else malformed(name)
    }

    fun double(name: String): Double {
        val value = field(name)
        return if (value.isNumber) value.doubleValue() else malformed(name)
    }

    fun <A> parsed(name: String, what: String, parse: (String) -> A): A = try {
        parse(string(name))
    } catch (_: IllegalArgumentException) {
        throw WireMismatch(p, "Malformed $what in field $name", pointer + FieldPath.of(name).toJsonPointer())
    }

    private fun field(name: String): JsonNode = node.get(name) ?: malformed(name)
}

internal fun <A> readObject(vararg names: String, build: Fields.() -> A): Reader<A> = { p, ctxt ->
    if (p.currentToken() != JsonToken.START_OBJECT) mismatch(p, "Expected a JSON object")
    val pointer = pointerOf(p)
    val node: JsonNode = ctxt.readTree(p)
    if (ctxt.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)) {
        val unknown = node.propertyNames().asSequence().firstOrNull { it !in names }
        if (unknown != null) throw WireMismatch(p, "Unexpected field", pointer)
    }
    Fields(p, node, pointer).build()
}
