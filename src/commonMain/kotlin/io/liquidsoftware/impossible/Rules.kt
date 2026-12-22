package io.liquidsoftware.impossible

import arrow.core.NonEmptyList
import arrow.core.PotentiallyUnsafeNonEmptyOperation
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import arrow.core.wrapAsNonEmptyListOrThrow
import io.liquidsoftware.impossible.collections.BoundedList
import io.liquidsoftware.impossible.collections.NonEmptyError
import io.liquidsoftware.impossible.collections.immutableListSnapshot
import io.liquidsoftware.impossible.text.NonBlankString
import kotlin.jvm.JvmName

/*
 * Rules for a type of your own that needs no error class. Start from text(), within() or
 * any library type, add checks with ensure(code, text) { }, and wrap the result:
 *
 *     @JvmInline
 *     value class Isbn private constructor(val value: String) {
 *         companion object : ValueFactory<String, ValidationError, Isbn> by (
 *             text(13).ensure("isbn.invalid", "Enter a 13-digit ISBN.") { hasIsbnCheckDigit(it) }.map { Isbn(it) }
 *         )
 *     }
 */

/**
 * Text that is not blank and has at most [maxLength] characters, counted in Unicode code
 * points. With [trim], leading and trailing whitespace is removed first. The rules and
 * errors are those of [NonBlankString.Companion.bounded].
 */
public fun text(maxLength: Int = Int.MAX_VALUE, trim: Boolean = false): ValueFactory<String, NonBlankString.Error, String> =
    NonBlankString.bounded(maxLength, trim).map { it.value }

/**
 * A value inside [range], both ends included. It works for every type with an order: `within(1..5)`,
 * `within(0.0..1.0)`, or a range of dates or decimals. The range is programmer
 * configuration, so an empty one throws [IllegalArgumentException].
 */
public fun <T : Comparable<T>> within(range: ClosedRange<T>): ValueFactory<T, ValidationError, T> {
    require(!range.isEmpty()) { "The range must not be empty: $range" }
    val error = ErrorMessages.outside("${range.start}", "${range.endInclusive}")
    return object : ValueFactory<T, ValidationError, T> {
        context(raise: Raise<ValidationError>)
        override fun from(value: T): T {
            raise.ensure(value in range) { error }
            return value
        }
    }
}

/**
 * Adds a check with an error of your own: a value that fails [predicate] is reported with
 * the stable [code], such as `isbn.invalid`, and the default English [text]. Give the code
 * and text of the rule, never the rejected value.
 */
public fun <Input, Value> ValueFactory<Input, ValidationError, Value>.ensure(
    code: String,
    text: String,
    predicate: (Value) -> Boolean,
): ValueFactory<Input, ValidationError, Value> {
    val error = ErrorMessage(code, text)
    return ensure(predicate) { error }
}

/**
 * A list of this type with a size in [size]. Every element is checked, and each failure is
 * reported at its position: `lines[2]`. A wrong size is reported for the list itself. A list
 * that is too long is rejected without checking its elements, so give input you do not trust
 * a maximum.
 */
@JvmName("list")
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.list(
    size: IntRange = 0..Int.MAX_VALUE,
): ValueFactory<Iterable<Input>, Invalid, List<Value>> = ListFactory(this, size, ::atField)

/** A list of a type whose factory reports several errors, such as `Money.parser`. */
@JvmName("listOfMany")
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<Error>, Value>.list(
    size: IntRange = 0..Int.MAX_VALUE,
): ValueFactory<Iterable<Input>, Invalid, List<Value>> = ListFactory(this, size, ::allAtField)

/** A list of composites, with each inner path under the position: `lines[2].price`. */
@JvmName("compositeList")
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<FieldError<Error>>, Value>.list(
    size: IntRange = 0..Int.MAX_VALUE,
): ValueFactory<Iterable<Input>, Invalid, List<Value>> = ListFactory(this, size, ::underField)

/** As [list], for a list that needs at least one element and keeps that in its type. */
@JvmName("nonEmptyList")
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, Error, Value>.nonEmptyList(
    size: IntRange = 1..Int.MAX_VALUE,
): ValueFactory<Iterable<Input>, Invalid, NonEmptyList<Value>> = ListFactory(this, size, ::atField).nonEmpty()

/** As [list], for a list that needs at least one element and keeps that in its type. */
@JvmName("nonEmptyListOfMany")
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<Error>, Value>.nonEmptyList(
    size: IntRange = 1..Int.MAX_VALUE,
): ValueFactory<Iterable<Input>, Invalid, NonEmptyList<Value>> = ListFactory(this, size, ::allAtField).nonEmpty()

/** As [list], for a list that needs at least one element and keeps that in its type. */
@JvmName("nonEmptyCompositeList")
public fun <Input, Error : ValidationError, Value> ValueFactory<Input, NonEmptyList<FieldError<Error>>, Value>.nonEmptyList(
    size: IntRange = 1..Int.MAX_VALUE,
): ValueFactory<Iterable<Input>, Invalid, NonEmptyList<Value>> = ListFactory(this, size, ::underField).nonEmpty()

private class ListFactory<Input, Error, Value>(
    private val element: ValueFactory<Input, Error, Value>,
    private val size: IntRange,
    private val locate: (Error, FieldPath) -> Invalid,
) : ValueFactory<Iterable<Input>, Invalid, List<Value>> {
    init {
        require(!size.isEmpty() && size.first >= 0) {
            "The size must be a non-empty range of non-negative sizes: $size"
        }
    }

    context(raise: Raise<Invalid>)
    override fun from(value: Iterable<Input>): List<Value> = validate {
        val inputs = value.immutableListSnapshot()
        if (inputs.size > size.last) raise(FieldError(FieldPath.ROOT, BoundedList.Error.TooLarge(size.last, inputs.size)))
        val _ = attempt { if (inputs.size < size.first) raise(FieldError(FieldPath.ROOT, tooFew(inputs.size))) }
        val elements = inputs.mapIndexed { index, input ->
            check(element, input) { locate(it, FieldPath.ROOT.index(index)) }
        }
        elements.map { it.value }.immutableListSnapshot()
    }

    private fun tooFew(actual: Int): ValidationError =
        if (size.first == 1) NonEmptyError.Empty else BoundedList.Error.TooSmall(size.first, actual)

    @OptIn(PotentiallyUnsafeNonEmptyOperation::class)
    fun nonEmpty(): ValueFactory<Iterable<Input>, Invalid, NonEmptyList<Value>> {
        require(size.first >= 1) { "A non-empty list needs a minimum size of at least 1: $size" }
        // The size was checked, so the list has at least one element.
        return map { it.wrapAsNonEmptyListOrThrow() }
    }
}
