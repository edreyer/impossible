package io.liquidsoftware.impossible.jackson

import arrow.core.raise.Raise
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.WireError
import tools.jackson.core.JacksonException
import tools.jackson.core.exc.InputCoercionException
import tools.jackson.core.exc.StreamConstraintsException
import tools.jackson.core.exc.StreamReadException
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.JavaType
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.exc.MismatchedInputException
import tools.jackson.databind.json.JsonMapper

/** Decodes [input] as an [A], as the overload that takes a class does. */
context(raise: Raise<DecodingError>)
public inline fun <reified A : Any> ObjectMapper.decodeValidated(input: String): A = decodeValidated(object : TypeReference<A>() {}, input)

/**
 * Decodes a required value with this mapper's modules and settings, and reports everything
 * that is wrong with [input] as typed errors. Register [ImpossibleModule] first.
 *
 * With a [JsonMapper], every field is checked: [DecodingError.InvalidValue] has each value
 * that was rejected, missing or of the wrong form, with its place in the document, up to
 * [DecodingError.InvalidValue.MAX_ERRORS]. Only text that is not JSON is
 * [DecodingError.Malformed]. Mappers of other formats stop at the first failure. Exceptions
 * that are not about the input, such as a missing deserializer or a failed `require` in a
 * constructor, are not caught.
 */
context(raise: Raise<DecodingError>)
public fun <A : Any> ObjectMapper.decodeValidated(type: Class<A>, input: String): A = decode(type.name, constructType(type), input)

/** Like [decodeValidated] for a parameterized type, retaining the declared element types. */
context(raise: Raise<DecodingError>)
public fun <A : Any> ObjectMapper.decodeValidated(type: TypeReference<A>, input: String): A =
    decode(type.type.typeName, constructType(type), input)

context(raise: Raise<DecodingError>)
private fun <A : Any> ObjectMapper.decode(typeName: String, type: JavaType, input: String): A = try {
    readValue<A?>(input, type) ?: raise.raise(DecodingError.InvalidValue(typeName, invalidRoot(RequiredError.Missing)))
} catch (failure: InputCoercionException) {
    raise.raise(failureOf(typeName, type, input, failure))
} catch (_: StreamReadException) {
    raise.raise(DecodingError.Malformed(typeName))
} catch (_: StreamConstraintsException) {
    raise.raise(DecodingError.Malformed(typeName))
} catch (failure: InvalidValueException) {
    raise.raise(failureOf(typeName, type, input, failure))
} catch (failure: MismatchedInputException) {
    raise.raise(failureOf(typeName, type, input, failure))
}

/** Reads a rejected document once more to find everything that is wrong with it. */
private fun ObjectMapper.failureOf(typeName: String, type: JavaType, input: String, failure: JacksonException): DecodingError {
    val document = try {
        // The value can be rejected before Jackson has read the rest of the text.
        readTree(input)
    } catch (_: StreamReadException) {
        return DecodingError.Malformed(typeName)
    } catch (_: StreamConstraintsException) {
        return DecodingError.Malformed(typeName)
    } catch (_: MismatchedInputException) {
        // A repeated key, which a mapper can be set to reject only when it reads a tree.
        null
    }
    if (document?.isMissingNode == true) return DecodingError.Malformed(typeName)
    val errors = document?.let { (this as? JsonMapper)?.errorsIn(it, type) }
        ?: failure.inputErrors(deserializationConfig())
        ?: invalidRoot(WireError.WrongForm)
    return DecodingError.InvalidValue(typeName, errors.reported())
}
