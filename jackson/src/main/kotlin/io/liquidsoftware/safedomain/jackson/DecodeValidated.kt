package io.liquidsoftware.safedomain.jackson

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import io.liquidsoftware.safedomain.DecodingError
import io.liquidsoftware.safedomain.RequiredError
import tools.jackson.core.exc.StreamConstraintsException
import tools.jackson.core.exc.StreamReadException
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.exc.MismatchedInputException

/** Decodes a required value using this mapper's modules and settings. Register [ImpossibleModule] first. */
context(raise: Raise<DecodingError>)
public fun <A : Any> ObjectMapper.decodeValidated(type: Class<A>, input: String): A =
    decodeRequired(type.name) { readValue(input, type) }

/** Like [decodeValidated] for a parameterized type, retaining the declared element types. */
context(raise: Raise<DecodingError>)
public fun <A : Any> ObjectMapper.decodeValidated(type: TypeReference<A>, input: String): A =
    decodeRequired(type.type.typeName) { readValue(input, type) }

context(raise: Raise<DecodingError>)
private inline fun <A : Any> decodeRequired(typeName: String, read: () -> A?): A = try {
    read() ?: raise.raise(DecodingError.InvalidValue(typeName, nonEmptyListOf(RequiredError.Missing), ""))
} catch (invalid: InvalidValueException) {
    raise.raise(invalid.failure)
} catch (_: StreamReadException) {
    raise.raise(DecodingError.Malformed(typeName))
} catch (_: StreamConstraintsException) {
    raise.raise(DecodingError.Malformed(typeName))
} catch (_: MismatchedInputException) {
    raise.raise(DecodingError.Malformed(typeName))
}
