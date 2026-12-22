package io.liquidsoftware.impossible.jackson

import arrow.core.raise.either
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.collections.UniqueList
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.toProblemDetails
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.exc.InvalidDefinitionException
import tools.jackson.databind.json.JsonMapper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs

class DecodeValidatedTest {
    private val mapper = JsonMapper.builder().addModule(ImpossibleModule()).build()

    @Test
    fun `valid decimals preserve scale and invalid decimals have typed errors`() {
        val valid = either { mapper.decodeValidated(Decimal::class.java, "\"12.30\"") }
        assertEquals("12.30", valid.getOrNull()?.toString())
        val result = either { mapper.decodeValidated(Decimal::class.java, "\"secret\"") }
        val invalid = assertIs<DecodingError.InvalidValue>(result.leftOrNull())
        assertEquals(Decimal.Error.InvalidFormat, invalid.errors.single())
        assertEquals("", invalid.pointer)
        assertFalse("secret" in invalid.toString())
    }

    @Test
    fun `malformed or mismatched JSON is redacted and null cannot escape as success`() {
        for (input in listOf("{secret", "false", "\"secret")) {
            val result = either { mapper.decodeValidated(Decimal::class.java, input) }
            val failure = assertIs<DecodingError.Malformed>(result.leftOrNull())
            assertEquals(Decimal::class.java.name, failure.typeName)
            assertFalse("secret" in failure.toString())
        }
        val missing = either { mapper.decodeValidated(Decimal::class.java, "null") }
        assertEquals(RequiredError.Missing, assertIs<DecodingError.InvalidValue>(missing.leftOrNull()).errors.single())
    }

    @Test
    fun `a missing deserializer is a configuration error`() {
        assertFailsWith<InvalidDefinitionException> {
            either { mapper.decodeValidated(Runnable::class.java, "{}") }
        }
    }

    @Test
    fun `generic element and composite errors retain pointers`() {
        val type = object : TypeReference<UniqueList<PositiveInt>>() {}
        val missing = either { mapper.decodeValidated(type, "[1,null]") }
        val element = assertIs<DecodingError.InvalidValue>(missing.leftOrNull())
        assertEquals("/1", element.pointer)
        assertEquals(RequiredError.Missing, element.errors.single())
        val input = """{"price":{"amount":"secret","currency":"bad"}}"""
        val result = either { mapper.decodeValidated(Review::class.java, input) }
        val failure = assertIs<DecodingError.InvalidValue>(result.leftOrNull())
        assertEquals("/price", failure.pointer)
        assertIs<Money.Error.InvalidAmount>(failure.errors.first())
        assertIs<Money.Error.InvalidCurrency>(failure.errors.last())
        assertEquals(2, failure.errors.size)
        assertFalse("secret" in failure.toString())
    }

    @Test
    fun `a wrong token retains the nested wire field`() {
        val input = """{"price":{"amount":123,"currency":"EUR"}}"""
        val result = either { mapper.decodeValidated(Review::class.java, input) }
        val failure = assertIs<DecodingError.Malformed>(result.leftOrNull())
        assertEquals("/price/amount", failure.pointer)
        assertEquals("/price/amount", failure.toProblemDetails().errors.single().pointer)
    }

    @Test
    fun `a single error factory needs no boilerplate`() {
        val reader = Sku.asJacksonDeserializer("example.Sku", String::class.java)
        val module = tools.jackson.databind.module.SimpleModule().addDeserializer(Sku::class.java, reader)
        val skus = JsonMapper.builder().addModule(module).build()
        val invalid = either { skus.decodeValidated(Sku::class.java, "\"A B\"") }
        assertIs<DecodingError.InvalidValue>(invalid.leftOrNull())
    }
}
