package io.liquidsoftware.impossible

import arrow.core.NonEmptyList
import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.withError
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract
import kotlin.jvm.JvmName

/** Everything wrong with an input: at least one failure, each at the path of the field it belongs to. */
public typealias Invalid = NonEmptyList<FieldError<ValidationError>>

/**
 * A factory for a type made of several fields. Implement [build]: declare each field with
 * [field][CompositeScope.field] and `by`, then construct the value. Every field is
 * checked, and every failure is reported at the path of the property it is assigned to:
 *
 * ```kotlin
 * data class Signup(val email: Email, val seats: PositiveInt) {
 *     companion object : Composite<SignupInput, Signup> {
 *         override fun CompositeScope.build(input: SignupInput): Signup {
 *             val email by Email.field(input.email)
 *             val seats by PositiveInt.field(input.seats)
 *             return Signup(email, seats)
 *         }
 *     }
 * }
 *
 * Signup.fromEither(input)   // Either<Invalid, Signup>
 * ```
 *
 * It is an ordinary [ValueFactory], so a composite is a field of a larger composite like
 * any other type. Use [composite] for a function that needs more than one input. Use
 * [validate] when callers branch on precise errors of your own.
 */
public interface Composite<in Input, out Value> : ValueFactory<Input, Invalid, Value> {
    /** Declares the fields of [input] and constructs the value from them. Call [from] to use it. */
    public fun CompositeScope.build(input: Input): Value

    context(raise: Raise<Invalid>)
    override fun from(value: Input): Value = composite { build(value) }
}

/**
 * The function form of [Composite], for a construction that takes several inputs or a
 * context such as a clock:
 *
 * ```kotlin
 * context(_: Raise<Invalid>, _: Clock, _: TimeZone)
 * fun booking(input: BookingInput): Booking = composite {
 *     val guest by Email.field(input.guest)
 *     val night by DateChecks.future().field(input.night)
 *     Booking(guest, night)
 * }
 * ```
 */
context(raise: Raise<Invalid>)
public fun <A> composite(block: CompositeScope.() -> A): A = validate { CompositeScope(this, FieldPath.ROOT).block() }

/**
 * The scope of a [Composite] or [composite] block. [field] declares a field from any
 * factory: a single value, a list, or another composite. Input that is null where the
 * factory needs a value is reported as [RequiredError.Missing]; wrap the factory with
 * [optional] when null is valid. Declare every field with `by`: one without it is never
 * checked, so the block throws [IllegalStateException] when it ends.
 *
 * [ensure] checks a rule. Inside `field { }` a failure is reported at that field. Outside
 * one it is reported for the whole value and ends the block, so put such a check after
 * the fields.
 */
public class CompositeScope internal constructor(
    private val scope: ValidationScope<FieldError<ValidationError>>,
    private val path: FieldPath,
) : Raise<ValidationError> {
    /** Reports [r] and ends the innermost block: a computed field, or the whole construction. */
    override fun raise(r: ValidationError): Nothing = scope.raise(FieldError(path, r))

    /** Reports the [error] unless [condition] holds. An [ErrorMessage] is enough for an error of your own. */
    @OptIn(ExperimentalContracts::class)
    public fun ensure(condition: Boolean, error: () -> ValidationError) {
        contract { returns() implies condition }
        if (!condition) raise(error())
    }

    /**
     * Validates [value] with this factory. The field's path is the name of the property it
     * is assigned to, or [name] when given, such as a JSON key.
     */
    @JvmName("field")
    public fun <Input, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.field(
        value: Input,
        name: String? = null,
    ): PathField<Value> = declare(value, name, ::atField)

    /** Validates [value], or reports [RequiredError.Missing] when it is null. */
    @JvmName("requiredField")
    public fun <Input : Any, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.field(
        value: Input?,
        name: String? = null,
    ): PathField<Value> = declareRequired(value, name, ::atField)

    /** Validates [value] with a factory that reports several errors, such as `Money.parser`, all at this field. */
    @JvmName("fieldOfMany")
    public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<Error>, Value>.field(
        value: Input,
        name: String? = null,
    ): PathField<Value> = declare(value, name, ::allAtField)

    /** Validates [value], or reports [RequiredError.Missing] when it is null. */
    @JvmName("requiredFieldOfMany")
    public fun <Input : Any, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<Error>, Value>.field(
        value: Input?,
        name: String? = null,
    ): PathField<Value> = declareRequired(value, name, ::allAtField)

    /** Validates [value] with a composite or a list, placing each inner path under this field: `address.street`. */
    @JvmName("compositeField")
    public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<FieldError<Error>>, Value>.field(
        value: Input,
        name: String? = null,
    ): PathField<Value> = declare(value, name, ::underField)

    /** Validates [value], or reports [RequiredError.Missing] when it is null. */
    @JvmName("requiredCompositeField")
    public fun <Input : Any, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<FieldError<Error>>, Value>.field(
        value: Input?,
        name: String? = null,
    ): PathField<Value> = declareRequired(value, name, ::underField)

    /** Validates [value] with a [required] factory; the plain factory does the same with nullable input. */
    @JvmName("explicitlyRequiredField")
    public fun <Input, Error : ValidationError, Value> ValueFactory<Input, RequiredError<Error>, Value>.field(
        value: Input,
        name: String? = null,
    ): PathField<Value> = declare(value, name) { error, path ->
        when (error) {
            RequiredError.Missing -> atField(RequiredError.Missing, path)
            is RequiredError.Invalid -> atField(error.cause, path)
        }
    }

    /**
     * A field computed by [block], for a step that needs other fields or a check across
     * them. An error it raises is reported at this field. When [block] reads a field that
     * failed, it is skipped without an error of its own.
     */
    public fun <A> field(name: String? = null, block: CompositeScope.() -> A): PathField<A> =
        scope.pathField(name) { path -> scope.attempt { CompositeScope(scope, path).block() } }

    private fun <Input, Error, Value> ValueFactory<Input, Error, Value>.declare(
        value: Input,
        name: String?,
        locate: (Error, FieldPath) -> Invalid,
    ): PathField<Value> = scope.pathField(name) { path -> scope.check(this, value) { locate(it, path) } }

    private fun <Input : Any, Error, Value> ValueFactory<Input, Error, Value>.declareRequired(
        value: Input?,
        name: String?,
        locate: (Error, FieldPath) -> Invalid,
    ): PathField<Value> = scope.pathField(name) { path ->
        if (value == null) {
            scope.attempt { scope.raise(FieldError(path, RequiredError.Missing)) }
        } else {
            scope.check(this, value) { locate(it, path) }
        }
    }
}

/** Runs [factory] as one unit, recording every failure that [locate] gives a path to. */
internal fun <Input, Error, Value> ValidationScope<FieldError<ValidationError>>.check(
    factory: ValueFactory<Input, Error, Value>,
    value: Input,
    locate: (Error) -> Invalid,
): Validated<Value> = attempt { batch.withError(locate) { factory.from(value) } }

internal fun atField(error: ValidationError, path: FieldPath): Invalid = nonEmptyListOf(FieldError(path, error))

internal fun allAtField(errors: NonEmptyList<ValidationError>, path: FieldPath): Invalid = errors.map {
    FieldError(path, it)
}

internal fun underField(errors: Invalid, path: FieldPath): Invalid = errors.map { it.under(path) }
