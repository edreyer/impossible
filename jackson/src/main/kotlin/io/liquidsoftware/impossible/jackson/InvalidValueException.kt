package io.liquidsoftware.impossible.jackson

import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.Invalid
import tools.jackson.core.JsonParser
import tools.jackson.databind.DatabindException

/**
 * How a deserializer reports a rejected value to Jackson. [typeName] is the rejected type, and
 * the paths in [errors] start at the document. Use [decodeValidated] for typed decoding.
 */
public class InvalidValueException(parser: JsonParser?, public val failure: DecodingError.InvalidValue) :
    DatabindException(parser, failure.toString()) {
    public val typeName: String get() = failure.typeName
    public val errors: Invalid get() = failure.errors
    public val messages: List<ErrorMessage> get() = failure.messages
}
