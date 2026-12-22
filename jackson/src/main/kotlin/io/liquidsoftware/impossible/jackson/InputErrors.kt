package io.liquidsoftware.impossible.jackson

import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import com.fasterxml.jackson.annotation.JsonTypeInfo
import io.liquidsoftware.impossible.DecodingError.InvalidValue.Companion.MAX_ERRORS
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.Invalid
import io.liquidsoftware.impossible.Parse
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.WireError
import tools.jackson.core.JacksonException
import tools.jackson.core.exc.InputCoercionException
import tools.jackson.databind.DeserializationConfig
import tools.jackson.databind.JavaType
import tools.jackson.databind.exc.InvalidFormatException
import tools.jackson.databind.exc.InvalidNullException
import tools.jackson.databind.exc.InvalidTypeIdException
import tools.jackson.databind.exc.MismatchedInputException
import tools.jackson.databind.exc.PropertyBindingException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime

internal fun invalidRoot(error: ValidationError): Invalid = nonEmptyListOf(FieldError(FieldPath.ROOT, error))

internal fun Invalid.under(path: FieldPath): Invalid = map { it.under(path) }

/** The failures that are reported: the first [MAX_ERRORS]. */
internal fun Invalid.reported(): Invalid = if (size <= MAX_ERRORS) this else NonEmptyList(head, tail.take(MAX_ERRORS - 1))

/** Where Jackson was when it failed. */
internal fun JacksonException.location(): FieldPath = path.fold(FieldPath.ROOT) { location, step ->
    val name = step.propertyName
    when {
        name != null -> location.child(name)
        step.index >= 0 -> location.index(step.index)
        else -> location
    }
}

/** What this failure says about the input, or null if it is about something else. */
internal fun JacksonException.inputErrors(config: DeserializationConfig): Invalid? = when (this) {
    is InvalidValueException -> errors
    is WireMismatch -> found.under(location())
    is PropertyBindingException -> invalidRoot(WireError.UnknownField).under(location())
    is InvalidNullException -> invalidRoot(RequiredError.Missing).under(location())
    is InvalidTypeIdException -> subclassErrors(config).under(location())
    is InvalidFormatException -> invalidRoot(formatError(config)).under(location())
    is MismatchedInputException -> invalidRoot(WireError.WrongForm).under(location())
    // A number outside the range of its type. Jackson has already read the text without a problem.
    is InputCoercionException -> invalidRoot(WireError.WrongForm).under(location())
    else -> null
}

private fun InvalidFormatException.formatError(config: DeserializationConfig): ValidationError {
    val expected: Class<*>? = targetType
    return when {
        value !is String || expected == null -> WireError.WrongForm
        expected.isEnum -> Parse.Error.UnknownOption(namesOf(config, config.constructType(expected)))
        expected == LocalDate::class.java -> Parse.Error.NotADate
        expected in instants -> Parse.Error.NotAnInstant
        else -> WireError.WrongForm
    }
}

private val instants = setOf(Instant::class.java, OffsetDateTime::class.java, ZonedDateTime::class.java)

private fun namesOf(config: DeserializationConfig, enum: JavaType): List<String> {
    val constants = enum.rawClass.enumConstants.map { it as Enum<*> }.toTypedArray()
    val type = config.classIntrospectorInstance().introspectClassAnnotations(enum)
    // Replaces the declared name of each constant that has an annotation with another one.
    return config.annotationIntrospector.findEnumValues(
        config,
        type,
        constants,
        constants.map {
            it.name
        }.toTypedArray(),
    ).toList()
}

/** The property that names the subclass is missing or has an unknown name. */
private fun InvalidTypeIdException.subclassErrors(config: DeserializationConfig): Invalid {
    val type = config.classIntrospectorInstance().introspectClassAnnotations(baseType)
    val info = type.getAnnotation(JsonTypeInfo::class.java)
    val property = info?.takeIf { it.include in propertyKinds }?.run { property.ifEmpty { use.defaultPropertyName } }
        ?: return invalidRoot(WireError.WrongForm)
    val names = config.subtypeResolver.collectAndResolveSubtypesByTypeId(config, type).mapNotNull { it.name }
    val error = when {
        typeId == null -> RequiredError.Missing
        names.isEmpty() -> WireError.WrongForm
        else -> Parse.Error.UnknownOption(names)
    }
    return invalidRoot(error).under(FieldPath.of(property))
}

private val propertyKinds = setOf(JsonTypeInfo.As.PROPERTY, JsonTypeInfo.As.EXISTING_PROPERTY)
