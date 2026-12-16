package io.liquidsoftware.safedomain.serialization

import arrow.core.nonEmptyListOf
import arrow.core.raise.either
import io.liquidsoftware.safedomain.DecodingError
import io.liquidsoftware.safedomain.contact.Email
import io.liquidsoftware.safedomain.money.Money
import io.liquidsoftware.safedomain.numeric.Decimal
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame

class DecodeValidatedTest {
    @Test
    fun `valid money and malformed input are typed outcomes`() {
        val valid = either { Json.decodeValidated(MoneySerializer, """{"amount":"12.30","currency":"EUR"}""") }
        assertEquals(1230L, valid.getOrNull()?.minor)
        for (input in listOf("{secret", "false", "null", "\"12.30\" secret")) {
            val result = either { Json.decodeValidated(DecimalSerializer, input) }
            val failure = assertIs<DecodingError.Malformed>(result.leftOrNull())
            assertEquals(DecimalSerializer.descriptor.serialName, failure.typeName)
            assertFalse("secret" in failure.toString())
        }
    }

    @Test
    fun `a nested decimal and a single email retain their factory errors`() {
        val result = either { Json.decodeValidated(PositiveDecimalSerializer, "\"secret\"") }
        val invalid = assertIs<DecodingError.InvalidValue>(result.leftOrNull())
        assertEquals(Decimal.Error.InvalidFormat, invalid.errors.single())
        assertEquals("decimal.invalid_format", invalid.errors.single().describe().code)
        assertFalse("secret" in invalid.toString())
        val email = either { Json.decodeValidated(EmailSerializer, "\"ann@\"") }
        assertIs<Email.Error.InvalidFormat>(assertIs<DecodingError.InvalidValue>(email.leftOrNull()).errors.single())
    }

    @Test
    fun `cancellation passes through typed decoding`() {
        val cancelled = object : DeserializationStrategy<Decimal> by DecimalSerializer {
            override fun deserialize(decoder: Decoder): Decimal = throw CancellationException("cancelled")
        }
        assertFailsWith<CancellationException> { either { Json.decodeValidated(cancelled, "\"1\"") } }
    }

    @Test
    fun `a nested decoder preserves cancellation before redacting a framework exception`() {
        val cancellation = CancellationException("cancelled")
        val input = object : KSerializer<String> by String.serializer() {
            override fun deserialize(decoder: Decoder): String = throw SerializationException("wrapped", cancellation)
        }
        val serializer = Decimal.asSerializer("example.Amount", input, Decimal::toString) { nonEmptyListOf(it) }
        val thrown = assertFailsWith<CancellationException> { either { Json.decodeValidated(serializer, "\"1\"") } }
        assertSame(cancellation, thrown)
    }

    @Test
    fun `an invalid composite keeps all errors in order without logging rejected text`() {
        val result = either { Json.decodeValidated(MoneySerializer, """{"amount":"secret","currency":"bad"}""") }
        val failure = assertIs<DecodingError.InvalidValue>(result.leftOrNull())
        assertIs<Money.Error.InvalidAmount>(failure.errors.first())
        assertIs<Money.Error.InvalidCurrency>(failure.errors.last())
        assertEquals(2, failure.errors.size)
        assertFalse("secret" in failure.toString())
    }
}
