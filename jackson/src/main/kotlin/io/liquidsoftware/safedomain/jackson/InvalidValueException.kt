package io.liquidsoftware.safedomain.jackson

import arrow.core.NonEmptyList
import io.liquidsoftware.safedomain.DecodingError
import io.liquidsoftware.safedomain.ErrorMessage
import io.liquidsoftware.safedomain.ValidationError
import tools.jackson.core.JsonParser
import tools.jackson.databind.DatabindException

/** Jackson bridge for a factory rejection. Use [decodeValidated] for typed decoding. */
public class InvalidValueException private constructor(
    parser: JsonParser?,
    public val failure: DecodingError.InvalidValue,
    public val pointer: String,
) : DatabindException(parser, failure.toString()) {
    public constructor(
        parser: JsonParser?,
        typeName: String,
        errors: NonEmptyList<ValidationError>,
        pointer: String,
    ) : this(parser, DecodingError.InvalidValue(typeName, errors, pointer), pointer)

    public val typeName: String get() = failure.typeName
    public val errors: NonEmptyList<ValidationError> get() = failure.errors
    public val messages: List<ErrorMessage> get() = failure.messages
}
