package io.liquidsoftware.impossible.serialization

import arrow.core.Either
import arrow.core.raise.either
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.FieldError
import io.liquidsoftware.impossible.FieldPath
import io.liquidsoftware.impossible.RequiredError
import io.liquidsoftware.impossible.WireError
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.Decimal
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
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

@Serializable
private data class PriceRow(@SerialName("cost/total~") @Serializable(with = DecimalSerializer::class) val cost: Decimal)

class DecodeValidatedTest {
    @Test
    fun `a value of the wrong form keeps its escaped field name and list index`() {
        val rows = ListSerializer(PriceRow.serializer())
        val failure = either { Json.decodeValidated(rows, """[{"cost/total~":true}]""") }.leftOrNull()
        val error = assertIs<DecodingError.InvalidValue>(failure).errors.single()
        assertEquals("/0/cost~1total~0", error.path.toJsonPointer())
        assertEquals(WireError.WrongForm, error.error)
        val wrongAmount = either { Json.decodeValidated(MoneySerializer, """{"amount":123,"currency":"EUR"}""") }.leftOrNull()
        assertEquals("amount", assertIs<DecodingError.InvalidValue>(wrongAmount).errors.single().path.toString())
    }

    @Test
    fun `valid money and text that is not JSON are typed outcomes`() {
        val valid = either { Json.decodeValidated(MoneySerializer, """{"amount":"12.30","currency":"EUR"}""") }
        assertEquals(1230L, valid.getOrNull()?.minor)
        for (input in listOf("{secret", "\"12.30\" secret", "")) {
            val result = either { Json.decodeValidated(DecimalSerializer, input) }
            val failure = assertIs<DecodingError.Malformed>(result.leftOrNull())
            assertEquals(DecimalSerializer.descriptor.serialName, failure.typeName)
            assertFalse("secret" in failure.toString())
        }
    }

    @Test
    fun `the reified form uses the format's own serializers`() {
        val json = Json { serializersModule = impossibleSerializersModule }
        assertEquals(
            1230L,
            either {
                json.decodeValidated<Money>("""{"amount":"12.30","currency":"EUR"}""")
            }.getOrNull()?.minor,
        )
    }

    @Test
    fun `a nested decimal and a single email retain their factory errors`() {
        val result = either { Json.decodeValidated(PositiveDecimalSerializer, "\"secret\"") }
        val invalid = assertIs<DecodingError.InvalidValue>(result.leftOrNull())
        assertEquals(Decimal.Error.InvalidFormat, invalid.errors.single().error)
        assertEquals("decimal.invalid_format", invalid.messages.single().code)
        assertFalse("secret" in invalid.toString())
        val email = either { Json.decodeValidated(EmailSerializer, "\"ann@\"") }
        assertIs<Email.Error.InvalidFormat>(assertIs<DecodingError.InvalidValue>(email.leftOrNull()).errors.single().error)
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
        val serializer = Decimal.asSerializer("example.Amount", input, Decimal::toString)
        val thrown = assertFailsWith<CancellationException> { either { Json.decodeValidated(serializer, "\"1\"") } }
        assertSame(cancellation, thrown)
    }

    @Test
    fun `an invalid composite keeps all errors in order without logging rejected text`() {
        val result = either { Json.decodeValidated(MoneySerializer, """{"amount":"secret","currency":"bad"}""") }
        val failure = assertIs<DecodingError.InvalidValue>(result.leftOrNull())
        assertIs<Money.Error.InvalidAmount>(failure.errors.first().error)
        assertIs<Money.Error.InvalidCurrency>(failure.errors.last().error)
        assertEquals(2, failure.errors.size)
        assertFalse("secret" in failure.toString())
    }

    @Test
    fun `required and nullable roots honor the selected serializer`() {
        val missing = either { Json.decodeValidated(DecimalSerializer, "  null ") }
        val invalid = assertIs<DecodingError.InvalidValue>(missing.leftOrNull())
        assertEquals(FieldError(FieldPath.ROOT, RequiredError.Missing), invalid.errors.single())
        val optional = either { Json.decodeValidated(DecimalSerializer.nullable, "null") }
        assertEquals(Either.Right(null), optional)
        assertIs<DecodingError.Malformed>(either { Json.decodeValidated(DecimalSerializer, "null junk") }.leftOrNull())
    }

    @Test
    fun `user serializer bugs propagate through both decoding paths`() {
        val bug = IllegalArgumentException("programmer error")
        val broken = object : KSerializer<String> by String.serializer() {
            override fun deserialize(decoder: Decoder): String = throw bug
        }
        val wrapped = Decimal.asSerializer("example.Amount", broken, Decimal::toString)
        for (strategy in listOf(broken, wrapped)) {
            val thrown = assertFailsWith<IllegalArgumentException> { either { Json.decodeValidated(strategy, "1") } }
            assertSame(bug, thrown)
        }
    }
}
