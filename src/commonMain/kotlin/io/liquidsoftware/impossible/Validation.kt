package io.liquidsoftware.impossible

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.raise.Raise
import arrow.core.raise.either
import arrow.core.raise.withError
import arrow.core.toNonEmptyListOrNull
import kotlin.jvm.JvmName
import kotlin.reflect.KProperty

/**
 * The scope of a [validate] block. It is a [Raise] of the composite's error, so `ensure`
 * and `raise` work inside it; declare fields with [field] and its siblings.
 *
 * Every failure is recorded once, in declaration order, and stops only the innermost
 * block that is running: one field, or the final construction.
 */
public class ValidationScope<Error> internal constructor() : Raise<Error> {
    private data object Stopped

    private val failures = mutableListOf<Error>()
    private var innermost: Raise<Stopped>? = null

    override fun raise(r: Error): Nothing {
        failures += r
        stop()
    }

    /** Records a whole batch, for factories that report several errors themselves. */
    internal val batch: Raise<NonEmptyList<Error>> = object : Raise<NonEmptyList<Error>> {
        override fun raise(r: NonEmptyList<Error>): Nothing {
            failures += r
            stop()
        }
    }

    /** Runs [block] as one unit: a failure inside it, or reading a failed field, ends only this block. */
    internal fun <A> attempt(block: () -> A): Validated<A> {
        val outer = innermost
        val result = either {
            innermost = this
            try {
                block()
            } finally {
                innermost = outer
            }
        }
        return Validated(this, result)
    }

    /** Ends the innermost block after its failure has been recorded. */
    internal fun stop(): Nothing =
        checkNotNull(innermost) { "A failed field was read, or an error raised, after its validate block ended" }.raise(Stopped)

    internal fun recorded(): NonEmptyList<Error>? = failures.toNonEmptyListOrNull()
}

/**
 * A field declared inside [validate]. Read it with `by`. Reading a failed field ends the
 * block that reads it: a dependent [field] is skipped, because its input is already
 * reported, and every other field still runs.
 */
public class Validated<out A> internal constructor(
    private val scope: ValidationScope<*>,
    private val result: Either<*, A>,
) {
    /** The field's value; reading it when the field failed ends the block that reads it. */
    public val value: A
        get() = when (result) {
            is Either.Right -> result.value
            is Either.Left -> scope.stop()
        }

    public operator fun getValue(thisRef: Any?, property: KProperty<*>): A = value
}

/**
 * Accumulating construction for composite types: every field declared in [block]
 * runs, and all failures are raised together in declaration order.
 */
context(raise: Raise<NonEmptyList<Error>>)
public fun <Error, A> validate(block: ValidationScope<Error>.() -> A): A {
    val scope = ValidationScope<Error>()
    val result = scope.attempt { scope.block() }
    scope.recorded()?.let { raise.raise(it) }
    return result.value
}

/** Validates one field, mapping its failure (including a whole error batch) with [onError]. */
context(scope: ValidationScope<Mapped>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, Error, Value>.field(
    value: Input,
    onError: (Error) -> Mapped,
): Validated<Value> = scope.attempt { from(value, onError) }

/**
 * Validates one [required] field, mapping absence with [onMissing] and an invalid
 * value with [onError].
 */
context(scope: ValidationScope<Mapped>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, RequiredError<Error>, Value>.field(
    value: Input,
    onMissing: () -> Mapped,
    onError: (Error) -> Mapped,
): Validated<Value> = field(value) { failure ->
    when (failure) {
        RequiredError.Missing -> onMissing()
        is RequiredError.Invalid -> onError(failure.cause)
    }
}

/** Validates one field from an accumulating factory, mapping each nested error into the parent list. */
context(scope: ValidationScope<Mapped>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, NonEmptyList<Error>, Value>.flatField(
    value: Input,
    onError: (Error) -> Mapped,
): Validated<Value> = scope.attempt {
    scope.batch.withError({ errors: NonEmptyList<Error> -> errors.map(onError) }) { from(value) }
}

/** Validates every element, reporting each failure with its zero-based index. */
context(scope: ValidationScope<Mapped>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, Error, Value>.eachField(
    values: Iterable<Input>,
    onError: (index: Int, Error) -> Mapped,
): Validated<List<Value>> = scope.attempt {
    values.mapIndexed { index, raw -> scope.attempt { from(raw) { onError(index, it) } } }.map { it.value }
}

/**
 * A field computed by [block], for steps that depend on other fields or checks across
 * them. A failure ends only this block. When [block] reads a field that failed, it is
 * skipped without an error of its own; other fields still run, wherever they are declared.
 */
context(scope: ValidationScope<Error>)
public fun <Error, A> field(block: ValidationScope<Error>.() -> A): Validated<A> =
    scope.attempt { scope.block() }

/**
 * A field declared with one of the path-aware helpers ([fieldAt], [eachFieldAt],
 * [flatFieldAt], [nestedFieldAt]). Declare it with `by`: the property's name becomes the
 * field's path unless the helper was given an explicit `name`, such as a JSON key.
 */
public class PathField<out A> internal constructor(
    private val name: String?,
    private val validate: (FieldPath) -> Validated<A>,
) {
    public operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): Validated<A> =
        validate(FieldPath.of(name ?: property.name))
}

/**
 * Validates one field and records its failure at the field's path. The path is the name
 * of the property it is assigned to, or [name] when given:
 *
 * ```kotlin
 * val email by Email.fieldAt(input.email) { OrderError.Email(it) }   // path "email"
 * ```
 */
context(scope: ValidationScope<FieldError<Mapped>>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, Error, Value>.fieldAt(
    value: Input,
    name: String? = null,
    onError: (Error) -> Mapped,
): PathField<Value> = PathField(name) { path ->
    scope.attempt { from(value) { FieldError(path, onError(it)) } }
}

/** Validates one [required] field at its path, mapping absence with [onMissing] and an invalid value with [onError]. */
context(scope: ValidationScope<FieldError<Mapped>>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, RequiredError<Error>, Value>.fieldAt(
    value: Input,
    name: String? = null,
    onMissing: () -> Mapped,
    onError: (Error) -> Mapped,
): PathField<Value> = fieldAt(value, name) { failure ->
    when (failure) {
        RequiredError.Missing -> onMissing()
        is RequiredError.Invalid -> onError(failure.cause)
    }
}

/** Validates every element, recording each failure at `field[index]`. */
context(scope: ValidationScope<FieldError<Mapped>>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, Error, Value>.eachFieldAt(
    values: Iterable<Input>,
    name: String? = null,
    onError: (Error) -> Mapped,
): PathField<List<Value>> = PathField(name) { path ->
    scope.attempt {
        values.mapIndexed { index, raw ->
            scope.attempt { from(raw) { FieldError(path.index(index), onError(it)) } }
        }.map { it.value }
    }
}

/**
 * Validates one field from an accumulating factory without paths of its own, such as
 * `GeoPoint` or `Money.parser`, recording each of its errors at the field's path.
 */
context(scope: ValidationScope<FieldError<Mapped>>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, NonEmptyList<Error>, Value>.flatFieldAt(
    value: Input,
    name: String? = null,
    onError: (Error) -> Mapped,
): PathField<Value> = PathField(name) { path ->
    scope.attempt {
        scope.batch.withError({ errors: NonEmptyList<Error> -> errors.map { FieldError(path, onError(it)) } }) {
            from(value)
        }
    }
}

/**
 * Validates a nested composite whose factory reports [FieldError]s, prefixing each inner
 * path with this field's path: a `price` failure inside the `shipping` field is
 * reported at `shipping.price`.
 */
context(scope: ValidationScope<FieldError<Mapped>>)
public fun <Input, Error, Value, Mapped> ValueFactory<Input, NonEmptyList<FieldError<Error>>, Value>.nestedFieldAt(
    value: Input,
    name: String? = null,
    onError: (Error) -> Mapped,
): PathField<Value> = PathField(name) { path ->
    scope.attempt {
        scope.batch.withError({ errors: NonEmptyList<FieldError<Error>> ->
            errors.map { it.under(path).map(onError) }
        }) { from(value) }
    }
}

/**
 * A field computed by [block], with its failure recorded at the field's path. Use it for
 * steps that depend on other fields or check several at once; it is skipped without an
 * error of its own when a field it reads has failed. Report a failure that
 * belongs to no single field with `raise(FieldError(FieldPath.ROOT, error))` in [field].
 */
context(scope: ValidationScope<FieldError<Mapped>>)
public fun <Mapped, A> fieldAt(name: String? = null, block: Raise<Mapped>.() -> A): PathField<A> =
    PathField(name) { path ->
        scope.attempt { scope.withError({ error: Mapped -> FieldError(path, error) }) { block() } }
    }

// Before Composite, a composite that kept the library's own errors used these helpers
// without onError. They stay for one release so that existing code keeps compiling.

private const val USE_COMPOSITE = "Build the type with Composite and declare each field with field(value)."

/**
 * Validates one field and records the factory's own error at the field's path, for a
 * boundary composite that raises `NonEmptyList<FieldError<ValidationError>>`:
 *
 * ```kotlin
 * val email by Email.fieldAt(input.email)   // an Email.Error at "email"
 * ```
 */
@Deprecated(USE_COMPOSITE)
context(scope: ValidationScope<FieldError<ValidationError>>)
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.fieldAt(
    value: Input,
    name: String? = null,
): PathField<Value> = fieldAt<Input, Error, Value, ValidationError>(value, name) { it }

/**
 * Validates one [required] field at its path, recording absence as
 * [RequiredError.Missing] and an invalid value as the factory's own error.
 */
@JvmName("requiredFieldAt")
@Deprecated(USE_COMPOSITE)
context(scope: ValidationScope<FieldError<ValidationError>>)
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, RequiredError<Error>, Value>.fieldAt(
    value: Input,
    name: String? = null,
): PathField<Value> = fieldAt<Input, Error, Value, ValidationError>(value, name, { RequiredError.Missing }) { it }

/** Validates every element, recording each factory error as it is at `field[index]`. */
@Deprecated(USE_COMPOSITE)
context(scope: ValidationScope<FieldError<ValidationError>>)
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.eachFieldAt(
    values: Iterable<Input>,
    name: String? = null,
): PathField<List<Value>> = eachFieldAt<Input, Error, Value, ValidationError>(values, name) { it }

/** Validates one field from an accumulating factory, recording each of its errors as it is at the field's path. */
@Deprecated(USE_COMPOSITE)
context(scope: ValidationScope<FieldError<ValidationError>>)
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<Error>, Value>.flatFieldAt(
    value: Input,
    name: String? = null,
): PathField<Value> = flatFieldAt<Input, Error, Value, ValidationError>(value, name) { it }

/** Validates a nested composite, prefixing each of its inner paths with this field's path and keeping its errors. */
@Deprecated(USE_COMPOSITE)
context(scope: ValidationScope<FieldError<ValidationError>>)
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<FieldError<Error>>, Value>.nestedFieldAt(
    value: Input,
    name: String? = null,
): PathField<Value> = nestedFieldAt<Input, Error, Value, ValidationError>(value, name) { it }
