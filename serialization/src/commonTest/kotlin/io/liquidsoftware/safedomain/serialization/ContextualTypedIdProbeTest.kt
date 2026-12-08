package io.liquidsoftware.safedomain.serialization

import io.liquidsoftware.safedomain.identity.TypedId
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlin.test.Test
import kotlin.test.assertEquals

// Probe: does the Kotlin 2.5 serialization plugin still crash on @Contextual for a generic value class?
@Serializable
data class ProbeOrder(@Contextual val id: TypedId<ProbeOrder>)

class ContextualTypedIdProbeTest {
    @Test
    fun contextualTypedIdRoundTrips() {
        val json = Json {
            serializersModule = SerializersModule { contextual(TypedId::class) { _ -> TypedIdSerializer<Any?>() } }
        }
        val order = ProbeOrder(TypedId.random<ProbeOrder>())
        assertEquals(order, json.decodeFromString(ProbeOrder.serializer(), json.encodeToString(ProbeOrder.serializer(), order)))
    }
}
