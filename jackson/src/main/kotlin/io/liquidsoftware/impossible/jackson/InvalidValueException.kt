package io.liquidsoftware.impossible.jackson

import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.Invalid
import tools.jackson.core.JsonParser
import tools.jackson.databind.DatabindException
import tools.jackson.databind.exc.MismatchedInputException

/**
 * How a deserializer reports a rejected value to Jackson. [typeName] is the rejected type. A
 * deserializer gives the failures in [found] with paths that start at the value, and [errors]
 * has them with their place in the document. Use [decodeValidated] for typed decoding.
 */
public class InvalidValueException(parser: JsonParser?, public val typeName: String, private val found: Invalid) :
    DatabindException(parser, DecodingError.InvalidValue(typeName, found).toString()) {
    /** Every failure of the value, with the path that Jackson had when it was read. */
    public val errors: Invalid get() = found.under(location())
    public val failure: DecodingError.InvalidValue get() = DecodingError.InvalidValue(typeName, errors)
    public val messages: List<ErrorMessage> get() = failure.messages
}

/** A value of the wrong form. The paths in [found] start at the value. */
internal class WireMismatch(p: JsonParser, message: String, val found: Invalid) : MismatchedInputException(p, message, Any::class.java)
