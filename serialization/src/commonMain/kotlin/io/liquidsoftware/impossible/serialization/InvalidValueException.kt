package io.liquidsoftware.impossible.serialization

import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.Invalid
import kotlinx.serialization.SerializationException

/**
 * How a serializer reports a rejected value to kotlinx.serialization. [serialName] is the
 * rejected type, and the paths in [errors] start at the rejected value, not at the document.
 * Use [decodeValidated] for typed errors with their place in the document.
 */
public class InvalidValueException(public val failure: DecodingError.InvalidValue) : SerializationException(failure.toString()) {
    public val serialName: String get() = failure.typeName
    public val errors: Invalid get() = failure.errors
    public val messages: List<ErrorMessage> get() = failure.messages
}
