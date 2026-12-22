package io.liquidsoftware.impossible.serialization

import arrow.core.NonEmptyList
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ValidationError
import kotlinx.serialization.SerializationException

/** kotlinx.serialization bridge for a factory rejection. Use [decodeValidated] for typed decoding. */
public class InvalidValueException(public val failure: DecodingError.InvalidValue) : SerializationException(failure.toString()) {
    public val serialName: String get() = failure.typeName
    public val errors: NonEmptyList<ValidationError> get() = failure.errors
    public val messages: List<ErrorMessage> get() = failure.messages
}
