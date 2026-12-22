package io.liquidsoftware.impossible

import arrow.core.Either
import arrow.core.NonEmptyList
import arrow.core.raise.Raise
import arrow.core.raise.either
import arrow.core.raise.withError
import arrow.core.toNonEmptyListOrNull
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
    private val withoutBy = mutableListOf<PathField<*>>()
    private var lastDeclared: String? = null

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

    /** Creates a field that has to be declared with `by` before the outermost block ends. */
    internal fun <A> pathField(name: String?, validate: (FieldPath) -> Validated<A>): PathField<A> =
        PathField(this, name, validate).also { withoutBy += it }

    internal fun declared(field: PathField<*>, property: String) {
        withoutBy -= field
        lastDeclared = property
    }

    /** A field without `by` never checks its input. That is a mistake in the block, so it throws whatever the input is. */
    internal fun checkEveryFieldIsDeclared() {
        check(withoutBy.isEmpty()) {
            val place = lastDeclared?.let { "The last field declared was '$it'." } ?: "No field was declared."
            "A field was created without `by`, so its input was not checked. Write `val name by ...`. $place"
        }
    }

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
 * runs, and all failures are raised together in declaration order. A path-aware field
 * that is never declared with `by` throws [IllegalStateException]; see [PathField].
 */
context(raise: Raise<NonEmptyList<Error>>)
public fun <Error, A> validate(block: ValidationScope<Error>.() -> A): A {
    val scope = ValidationScope<Error>()
    val result = scope.attempt { scope.block() }
    scope.checkEveryFieldIsDeclared()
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
 *
 * Without `by` the input is never checked. That is a programmer error, so the enclosing
 * [validate], [composite] or [Composite] throws [IllegalStateException] when it ends,
 * for valid and invalid input alike.
 */
public class PathField<out A> internal constructor(
    private val scope: ValidationScope<*>,
    private val name: String?,
    private val validate: (FieldPath) -> Validated<A>,
) {
    public operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): Validated<A> {
        scope.declared(this, property.name)
        return validate(FieldPath.of(name ?: property.name))
    }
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
): PathField<Value> = scope.pathField(name) { path ->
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
): PathField<List<Value>> = scope.pathField(name) { path ->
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
): PathField<Value> = scope.pathField(name) { path ->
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
): PathField<Value> = scope.pathField(name) { path ->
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
    scope.pathField(name) { path ->
        scope.attempt { scope.withError({ error: Mapped -> FieldError(path, error) }) { block() } }
    }
