package io.liquidsoftware.impossible

import arrow.core.nonEmptyListOf
import io.liquidsoftware.impossible.numeric.Decimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DecodingErrorTest {
    @Test
    fun `text that is not a document is a bad request with a stable code`() {
        val problem = DecodingError.Malformed("Review").toProblemDetails()
        assertEquals(400, problem.status)
        assertNull(problem.detail)
        assertEquals("decoding.malformed", problem.errors.single().code)
        assertEquals("", problem.errors.single().pointer)
    }

    @Test
    fun `every failure keeps its place and its order`() {
        val failure = DecodingError.InvalidValue(
            "Order",
            nonEmptyListOf(
                FieldError(FieldPath.of("email"), RequiredError.Missing),
                FieldError(FieldPath.of("lines").index(1).child("price"), Decimal.Error.InvalidFormat),
                FieldError(FieldPath.of("total"), WireError.WrongForm),
            ),
        )
        val problem = failure.toProblemDetails()
        assertEquals(422, problem.status)
        assertEquals("The request has 3 problems.", problem.detail)
        assertEquals(
            listOf("required.missing", "decimal.invalid_format", "wire.wrong_form"),
            problem.errors.map {
                it.code
            },
        )
        assertEquals(listOf("/email", "/lines/1/price", "/total"), problem.errors.map { it.pointer })
        assertEquals(400, failure.toProblemDetails(status = 400).status)
        assertEquals("Invalid Order: required.missing, decimal.invalid_format, wire.wrong_form", failure.toString())
    }
}
