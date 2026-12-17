package io.liquidsoftware.safedomain

import arrow.core.nonEmptyListOf
import io.liquidsoftware.safedomain.numeric.Decimal
import kotlin.test.Test
import kotlin.test.assertEquals

class DecodingErrorTest {
    @Test
    fun `malformed input is a bad request with a stable code`() {
        val error: DecodingError = DecodingError.Malformed("Review", "/a~1b/0")
        assertEquals("/a~1b/0", error.pointer)
        val problem = error.toProblemDetails()
        assertEquals(400, problem.status)
        assertEquals("decoding.malformed", problem.errors.single().code)
        assertEquals(error.pointer, problem.errors.single().pointer)
        assertEquals("", DecodingError.Malformed("Review").toProblemDetails().errors.single().pointer)
    }

    @Test
    fun `validation errors retain order and allow status overrides`() {
        val failure = DecodingError.InvalidValue("Price", nonEmptyListOf(RequiredError.Missing, Decimal.Error.InvalidFormat), "/price")
        val problem = failure.toProblemDetails()
        assertEquals(422, problem.status)
        assertEquals(listOf("required.missing", "decimal.invalid_format"), problem.errors.map { it.code })
        assertEquals(listOf("/price", "/price"), problem.errors.map { it.pointer })
        assertEquals(400, failure.toProblemDetails(status = 400).status)
    }
}
