package io.liquidsoftware.impossible

import arrow.core.Either
import arrow.core.nonEmptyListOf
import io.liquidsoftware.impossible.collections.BoundedList
import io.liquidsoftware.impossible.collections.NonEmptyError
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.text.NonBlankString
import kotlinx.datetime.LocalDate
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.minutes

@JvmInline
private value class StockCode private constructor(val value: String) {
    companion object : ValueFactory<String, ValidationError, StockCode> by (
        text(5)
            .ensure("sku.characters", "Use capital letters only.") { sku -> sku.all { it in 'A'..'Z' } }
            .ensure("sku.reserved", "Choose another code.") { it != "ADMIN" }
            .map { StockCode(it) }
        )
}

class RulesTest {
    private fun codes(result: Either<Invalid, *>): List<String> =
        result.leftOrNull().orEmpty().map { "${it.path} ${it.error.describe().code}" }

    @Test
    fun `text checks for blank and length and trims only when asked`() {
        assertEquals(Either.Right(" a "), text(3).fromEither(" a "))
        assertEquals(Either.Right("abc"), text(3, trim = true).fromEither("  abc  "))
        assertEquals(Either.Left(NonBlankString.Error.Blank), text().fromEither(" "))
        assertEquals(Either.Left(NonBlankString.Error.TooLong(3, 4)), text(3).fromEither("abcd"))
        assertFailsWith<IllegalArgumentException> { text(0) }
    }

    @Test
    fun `within accepts both ends of a range of any ordered type`() {
        for (value in listOf(1, 5)) assertEquals(Either.Right(value), within(1..5).fromEither(value))
        val outside = ErrorMessage("range.outside", "Enter a value from 1 to 5.", mapOf("minimum" to "1", "maximum" to "5"))
        for (value in listOf(0, 6)) assertEquals(Either.Left(outside), within(1..5).fromEither(value))
        assertEquals(true, within(0.0..1.0).fromEither(Double.NaN).isLeft())
        assertEquals(true, within(Decimal.ZERO..Decimal.ONE).fromEither(Decimal.fromTrusted("1.00")).isRight())
        assertEquals(true, within(1.minutes..5.minutes).fromEither(6.minutes).isLeft())
        val year = within(LocalDate(2026, 1, 1)..LocalDate(2026, 12, 31))
        assertEquals("Enter a value from 2026-01-01 to 2026-12-31.", year.fromEither(LocalDate(2027, 1, 1)).leftOrNull()?.describe()?.text)
        assertFailsWith<IllegalArgumentException> { within(IntRange.EMPTY) }
    }

    @Test
    fun `an own type needs only a code and a sentence per check`() {
        assertEquals("ABC", StockCode.fromTrusted("ABC").value)
        val cases = mapOf(
            "" to "non_blank_string.blank",
            "ABCDEF" to "non_blank_string.too_long",
            "abc" to "sku.characters",
            "ADMIN" to "sku.reserved",
        )
        for ((raw, code) in cases) assertEquals(code, StockCode.fromEither(raw).leftOrNull()?.describe()?.code, raw)
        assertEquals(Either.Left(ErrorMessage("sku.characters", "Use capital letters only.")), StockCode.fromEither("abc"))
    }

    @Test
    fun `list checks every element and the size together`() {
        val skus = StockCode.list(1..3)
        assertEquals(listOf("A", "B"), skus.fromEither(listOf("A", "B")).getOrNull()?.map { it.value })
        assertEquals(
            listOf("[1] sku.characters", "[3] non_blank_string.blank"),
            codes(StockCode.list().fromEither(listOf("A", "b", "C", ""))),
        )
        assertEquals(
            listOf(" bounded_list.too_small", "[0] sku.characters"),
            codes(StockCode.list(2..3).fromEither(listOf("a"))),
        )
        assertEquals(Either.Right(emptyList()), StockCode.list().fromEither(emptyList()))
        assertEquals(
            Either.Left(nonEmptyListOf(FieldError(FieldPath.ROOT, BoundedList.Error.TooSmall(2, 0)))),
            StockCode.list(2..3).fromEither(emptyList()),
        )
        assertFailsWith<IllegalArgumentException> { StockCode.list(IntRange.EMPTY) }
        assertFailsWith<IllegalArgumentException> { StockCode.list(-1..1) }
    }

    @Test
    fun `a list that is too long is rejected without checking its elements`() {
        var checked = 0
        val counted = PositiveInt.ensure("counted.never", "Never raised.") {
            checked++
            true
        }
        assertEquals(listOf(" bounded_list.too_large"), codes(counted.list(1..3).fromEither(listOf(1, 0, 1, 1))))
        assertEquals(0, checked)
    }

    @Test
    fun `list places the errors of accumulating factories at each position`() {
        val prices = listOf(Money.Text("1.00", "EUR"), Money.Text("x", "y"))
        val expected = listOf("[1] money.invalid_amount", "[1] currency.unsupported")
        assertEquals(expected, codes(Money.parser.list().fromEither(prices)))
        assertEquals(expected, codes(Money.parser.nonEmptyList().fromEither(prices)))
        val table = PositiveInt.list(1..2).list()
        assertEquals(
            listOf("[1][0] positive_int.non_positive", "[2] collection.empty"),
            codes(table.fromEither(listOf(listOf(1), listOf(0), listOf()))),
        )
        assertEquals(
            listOf(listOf(1)),
            PositiveInt.list().nonEmptyList().fromTrusted(listOf(listOf(1))).map { row -> row.map { it.value } }.toList(),
        )
    }

    @Test
    fun `nonEmptyList keeps at least one element in its type`() {
        assertEquals("A", StockCode.nonEmptyList().fromTrusted(listOf("A", "B")).head.value)
        assertEquals(
            Either.Left(nonEmptyListOf(FieldError(FieldPath.ROOT, NonEmptyError.Empty))),
            StockCode.nonEmptyList().fromEither(emptyList()),
        )
        assertEquals(listOf(" bounded_list.too_large"), codes(StockCode.nonEmptyList(1..1).fromEither(listOf("A", "B"))))
        assertFailsWith<IllegalArgumentException> { StockCode.nonEmptyList(0..1) }
    }

    @Test
    fun `a list result does not change with its input`() {
        val input = mutableListOf("A")
        val result = StockCode.list().fromTrusted(input)
        input += "B"
        assertEquals(1, result.size)
    }

    @Test
    fun `a message is an error that describes itself`() {
        val message = ErrorMessage("order.limit", "Order at most 5.", mapOf("maximum" to "5"))
        assertEquals(message, message.describe())
    }
}
