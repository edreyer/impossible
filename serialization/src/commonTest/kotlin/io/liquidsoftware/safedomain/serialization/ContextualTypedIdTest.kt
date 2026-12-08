package io.liquidsoftware.safedomain.serialization

import io.liquidsoftware.safedomain.identity.TypedId
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// Kotlin 2.4's serialization plugin crashed on @Contextual for a generic value class;
// Kotlin 2.5 compiles it, and this class keeps that true.
@Serializable
data class TaggedOrder(@Contextual val id: TypedId<TaggedOrder>)

class ContextualTypedIdTest {
    private val json = Json { serializersModule = safeDomainSerializersModule }

    @Test
    fun `a contextual TypedId round-trips through the module`() {
        val order = TaggedOrder(TypedId.random())
        val text = json.encodeToString(TaggedOrder.serializer(), order)
        assertEquals("""{"id":"${order.id.value}"}""", text)
        assertEquals(order, json.decodeFromString(TaggedOrder.serializer(), text))
    }

    @Test
    fun `a contextual TypedId rejects an invalid id`() {
        assertFailsWith<SerializationException> {
            json.decodeFromString(TaggedOrder.serializer(), """{"id":"not-a-uuid"}""")
        }
    }
}
