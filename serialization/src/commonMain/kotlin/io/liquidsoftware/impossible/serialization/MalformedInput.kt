package io.liquidsoftware.impossible.serialization

import io.liquidsoftware.impossible.FieldPath
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonDecodingException

/** Preserve the location before dropping parser diagnostics that may contain the entire document. */
internal class MalformedInput(serialName: String, failure: SerializationException) : SerializationException("Malformed $serialName") {
    val pointer: String? = failure.jsonPointer()
}

@OptIn(ExperimentalSerializationApi::class)
internal fun SerializationException.jsonPointer(): String? = when (this) {
    is MalformedInput -> pointer
    is JsonDecodingException -> path?.let(::fieldPointer)
    else -> null
}

// Json supplies a separate path property. Only accept property and array steps. Map keys
// may contain arbitrary user data and can also appear as a redacted placeholder.
private val step = Regex("""\.([^.\[]+)|\[([0-9]+)\]""")

private fun fieldPointer(path: String): String? {
    if (!path.startsWith('$')) return null
    var offset = 1
    var field = FieldPath.ROOT
    while (offset < path.length) {
        val match = step.matchAt(path, offset) ?: return null
        val name = match.groups[1]?.value
        field = if (name != null) field.child(name) else field.index(match.groupValues[2].toIntOrNull() ?: return null)
        offset = match.range.last + 1
    }
    return field.toJsonPointer()
}
