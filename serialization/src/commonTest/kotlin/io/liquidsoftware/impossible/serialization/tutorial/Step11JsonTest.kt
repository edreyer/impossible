package io.liquidsoftware.impossible.serialization.tutorial

import arrow.core.raise.either
import io.liquidsoftware.impossible.Composite
import io.liquidsoftware.impossible.CompositeScope
import io.liquidsoftware.impossible.DecodingError
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ProblemDetails
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.ensure
import io.liquidsoftware.impossible.map
import io.liquidsoftware.impossible.mapError
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.BoundedInt
import io.liquidsoftware.impossible.serialization.BoundedIntSerializer
import io.liquidsoftware.impossible.serialization.EmailSerializer
import io.liquidsoftware.impossible.serialization.InvalidValueException
import io.liquidsoftware.impossible.serialization.NonBlankStringSerializer
import io.liquidsoftware.impossible.serialization.SecretSerializer
import io.liquidsoftware.impossible.serialization.asSerializer
import io.liquidsoftware.impossible.serialization.decodeValidated
import io.liquidsoftware.impossible.serialization.impossibleSerializersModule
import io.liquidsoftware.impossible.text.NonBlankString
import io.liquidsoftware.impossible.text.Secret
import io.liquidsoftware.impossible.toProblemDetails
import kotlinx.serialization.Contextual
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

// Code for docs/tutorial/11-json.md. Keep the two in step: TutorialSnippetsTest checks
// that every snippet in the chapter appears here.

/** The ISBN-13 type from step 3, condensed: tests in this module cannot see the library module's tests. */
@JvmInline
value class Isbn private constructor(val value: String) {
    sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessage("isbn.invalid", "Enter the 13 digits of an ISBN.")

        data object Invalid : Error
    }

    companion object : ValueFactory<String, Error, Isbn> by (
        NonBlankString
            .mapError { Error.Invalid }
            .ensure({ text -> text.value.length == 13 && text.value.all { it in '0'..'9' } }) { Error.Invalid }
            .map { Isbn(it.value) }
        )
}

object IsbnSerializer : KSerializer<Isbn> by Isbn.asSerializer(
    serialName = "com.example.bookshop.Isbn",
    input = String.serializer(),
    render = Isbn::value,
)

object RatingSerializer : KSerializer<BoundedInt> by BoundedIntSerializer(1..5)

@Serializable
data class Review(
    @Serializable(with = IsbnSerializer::class) val isbn: Isbn,
    @Serializable(with = EmailSerializer::class) val reviewer: Email,
    @Serializable(with = RatingSerializer::class) val rating: BoundedInt,
    @Serializable(with = NonBlankStringSerializer::class) val text: NonBlankString,
)

val json: Json = Json { serializersModule = impossibleSerializersModule }

@Serializable
data class GiftCard(@Contextual val balance: Money, @Contextual val recipient: Email)

@Serializable
data class Login(@Contextual val email: Email, @Serializable(with = SecretSerializer::class) val password: Secret)

data class Gift(val from: Email, val to: Email) {
    @Serializable
    data class Input(val from: String?, val to: String?)

    companion object : Composite<Input, Gift> {
        override fun CompositeScope.build(input: Input): Gift {
            val from by Email.field(input.from)
            val to by Email.field(input.to)
            ensure(from != to) { ErrorMessage("gift.same_person", "Choose someone else to receive the gift.") }
            return Gift(from, to)
        }
    }
}

object GiftSerializer : KSerializer<Gift> by Gift.asSerializer(
    serialName = "com.example.bookshop.Gift",
    input = Gift.Input.serializer(),
    render = { gift -> Gift.Input(gift.from.toString(), gift.to.toString()) },
)

sealed interface ReviewSubmission {
    data class Accepted(val review: Review) : ReviewSubmission
    data class Rejected(val problem: ProblemDetails) : ReviewSubmission
    data object Malformed : ReviewSubmission
}

fun submitReview(body: String): ReviewSubmission =
    either { json.decodeValidated<Review>(body) }.fold(
        { failure ->
            when (failure) {
                is DecodingError.Malformed -> ReviewSubmission.Malformed
                is DecodingError.InvalidValue -> ReviewSubmission.Rejected(failure.toProblemDetails())
            }
        },
        ReviewSubmission::Accepted,
    )

class Step11JsonTest {
    private val body = """{"isbn":"9780441013593","reviewer":"ada@example.com","rating":5,"text":"A classic."}"""

    @Test
    fun `values read and write in their plain wire form`() {
        val review = json.decodeFromString<Review>(body)
        assertEquals(5, review.rating.value)
        assertEquals(body, json.encodeToString(Review.serializer(), review))
    }

    @Test
    fun `decoding runs the factory so invalid data never becomes a value`() {
        val sixStars = body.replace("\"rating\":5", "\"rating\":6")
        val failure = assertFailsWith<InvalidValueException> { json.decodeFromString<Review>(sixStars) }
        assertEquals("io.liquidsoftware.impossible.numeric.BoundedInt", failure.serialName)
        assertEquals(listOf("bounded_int.out_of_range"), failure.messages.map { it.code })
        assertIs<BoundedInt.Error.OutOfRange>(failure.errors.single().error)
        assertEquals(ReviewSubmission.Malformed, submitReview("{"))
        assertIs<ReviewSubmission.Accepted>(submitReview(body))
    }

    @Test
    fun `a review reports every field that is wrong`() {
        val rejected = submitReview("""{"isbn":"978","rating":"five","text":" "}""")
        assertEquals(
            listOf(
                "/isbn isbn.invalid",
                "/reviewer required.missing",
                "/rating wire.wrong_form",
                "/text non_blank_string.blank",
            ),
            assertIs<ReviewSubmission.Rejected>(rejected).problem.errors.map { "${it.pointer} ${it.code}" },
        )
    }

    @Test
    fun `a composite reports its failures in the document`() {
        fun codes(body: String) =
            either { json.decodeValidated(GiftSerializer, body) }.fold(
                { it.toProblemDetails().errors.map { e -> "${e.pointer} ${e.code}" } },
                { emptyList() },
            )
        assertEquals(listOf("/from required.missing", "/to email.invalid_format"), codes("""{"from":null,"to":"x"}"""))
        assertEquals(listOf(" gift.same_person"), codes("""{"from":"ada@example.com","to":"ada@example.com"}"""))
        assertEquals(emptyList(), codes("""{"from":"ada@example.com","to":"bob@example.com"}"""))
    }

    @Test
    fun `the contextual module covers fields marked Contextual`() {
        val text = """{"balance":{"amount":"25.00","currency":"EUR"},"recipient":"ada@example.com"}"""
        val card = json.decodeFromString<GiftCard>(text)
        assertEquals(2500L, card.balance.minor)
        assertEquals(text, json.encodeToString(GiftCard.serializer(), card))
    }

    @Test
    fun `secrets are read but never written`() {
        val login = json.decodeFromString<Login>("""{"email":"ada@example.com","password":"correct horse"}""")
        assertEquals("correct horse", login.password.reveal())
        assertFailsWith<SerializationException> { json.encodeToString(Login.serializer(), login) }
    }
}
