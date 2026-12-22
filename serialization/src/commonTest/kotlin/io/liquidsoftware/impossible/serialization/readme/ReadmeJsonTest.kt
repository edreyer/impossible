package io.liquidsoftware.impossible.serialization.readme

import arrow.core.raise.either
import io.liquidsoftware.impossible.ProblemDetails
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.serialization.decodeValidated
import io.liquidsoftware.impossible.serialization.impossibleSerializersModule
import io.liquidsoftware.impossible.toProblemDetails
import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

// Code for the JSON part of README.md. Keep the two in step: TutorialSnippetsTest checks
// that every README snippet marked <!-- checked --> appears in a source like this one.

@Serializable
enum class Room {
    @SerialName("garden")
    GARDEN,

    @SerialName("sea")
    SEA,
}

@Serializable
data class Booking(@Contextual val guest: Email, @Contextual val seats: PositiveInt, val room: Room)

val json = Json { serializersModule = impossibleSerializersModule }

fun problemWith(body: String): ProblemDetails? =
    either { json.decodeValidated<Booking>(body) }.leftOrNull()?.toProblemDetails()

class ReadmeJsonTest {
    @Test
    fun `a body with three mistakes answers all three`() {
        assertEquals(
            listOf(
                "/guest required.missing A value is required.",
                "/seats positive_int.non_positive Enter a number greater than zero.",
                "/room parse.unknown_option Choose one of: garden, sea.",
            ),
            problemWith("""{"seats": 0, "room": "attic"}""")?.errors?.map { "${it.pointer} ${it.code} ${it.detail}" },
        )
        assertEquals(null, problemWith("""{"guest": "ada@example.com", "seats": 2, "room": "sea"}"""))
    }
}
