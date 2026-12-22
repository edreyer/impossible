package io.liquidsoftware.impossible

import arrow.core.NonEmptyList

/** A failure to decode a document. Match the two cases before describing individual validation errors. */
public sealed interface DecodingError {
    /** The requested type for malformed input or the rejected value's type for a validation failure. */
    public val typeName: String

    /** RFC 6901 location, empty at the root and null if the decoder has no reliable path. */
    public val pointer: String?

    /** The format could not read the document as the requested type. No parser text or cause is retained. */
    public data class Malformed(override val typeName: String, override val pointer: String? = null) : DecodingError {
        override fun toString(): String = "Malformed $typeName"
    }

    /**
     * A factory rejected a value. [errors] preserves the factory's order and may contain sensitive
     * data. Use [messages] for responses. [pointer] is a JSON Pointer (empty at the root) when
     * provided by the format, otherwise null.
     */
    public data class InvalidValue(
        override val typeName: String,
        val errors: NonEmptyList<ValidationError>,
        override val pointer: String? = null,
    ) : DecodingError {
        public val messages: List<ErrorMessage> = errors.map { it.describe() }

        override fun toString(): String = "Invalid $typeName: ${messages.joinToString { it.code }}"
    }
}
