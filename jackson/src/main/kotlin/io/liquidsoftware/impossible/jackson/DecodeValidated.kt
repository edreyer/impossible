package io.liquidsoftware.impossible.jackson

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.Invalid
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.WireError
import tools.jackson.core.exc.StreamConstraintsException
import tools.jackson.core.exc.StreamReadException
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.exc.MismatchedInputException

/** Decodes a required value using this mapper's modules and settings. Register [ImpossibleModule] first. */
context(raise: Raise<DecodingError>)
public fun <A : Any> ObjectMapper.decodeValidated(type: Class<A>, input: String): A =
    decodeRequired(type.name, input) { readValue(input, type) }

/** Like [decodeValidated] for a parameterized type, retaining the declared element types. */
context(raise: Raise<DecodingError>)
public fun <A : Any> ObjectMapper.decodeValidated(type: TypeReference<A>, input: String): A =
    decodeRequired(type.type.typeName, input) { readValue(input, type) }

context(raise: Raise<DecodingError>)
private inline fun <A : Any> ObjectMapper.decodeRequired(typeName: String, input: String, read: () -> A?): A = try {
    read() ?: raise.raise(DecodingError.InvalidValue(typeName, invalidAt(FieldPath.ROOT, RequiredError.Missing)))
} catch (_: StreamReadException) {
    raise.raise(DecodingError.Malformed(typeName))
} catch (_: StreamConstraintsException) {
    raise.raise(DecodingError.Malformed(typeName))
} catch (failure: InvalidValueException) {
    raise.raise(failureOf(typeName, input, failure.errors))
} catch (failure: MismatchedInputException) {
    raise.raise(failureOf(typeName, input, invalidAt(failure.fieldPath(), WireError.WrongForm)))
}

/** A value can be rejected before Jackson has read the rest of the text, which may not be JSON. */
private fun ObjectMapper.failureOf(typeName: String, input: String, errors: Invalid): DecodingError = try {
    if (readTree(input).isMissingNode) DecodingError.Malformed(typeName) else DecodingError.InvalidValue(typeName, errors)
} catch (_: StreamReadException) {
    DecodingError.Malformed(typeName)
} catch (_: StreamConstraintsException) {
    DecodingError.Malformed(typeName)
}

internal fun invalidAt(path: FieldPath, error: ValidationError): Invalid = nonEmptyListOf(FieldError(path, error))

private fun MismatchedInputException.fieldPath(): FieldPath {
    if (this is WireMismatch) return location
    return path.fold(FieldPath.ROOT) { location, segment ->
        val name = segment.propertyName
        when {
            name != null -> location.child(name)
            segment.index >= 0 -> location.index(segment.index)
            else -> return location
        }
    }
}
