package io.liquidsoftware.impossible

/** Why a document could not be decoded into a value. */
public sealed interface DecodingError {
    /** The requested type. */
    public val typeName: String

    /** The text is not a document of the expected format at all. No parser text or cause is retained. */
    public data class Malformed(override val typeName: String) : DecodingError {
        override fun toString(): String = "Malformed $typeName"
    }

    /**
     * The document was read, but it holds values that were rejected, missing or of the wrong
     * form. [errors] has every one of them up to the first [MAX_ERRORS], each at its place in
     * the document. An error may contain sensitive data. Use [messages] or [toProblemDetails]
     * for responses.
     */
    public data class InvalidValue(override val typeName: String, val errors: Invalid) : DecodingError {
        public val messages: List<ErrorMessage> = errors.map { it.error.describe() }

        /** The type and the error codes, never a rejected value. */
        override fun toString(): String = "Invalid $typeName: ${messages.joinToString { it.code }}"

        public companion object {
            /** The most failures `decodeValidated` reports for one document, so that short input cannot cause a huge response. */
            public const val MAX_ERRORS: Int = 100
        }
    }
}

/** Why a field of a document never reached its factory. */
public sealed interface WireError : ValidationError {
    override fun describe(): ErrorMessage = ErrorMessages.describe(this)

    /** The value has another form than its type is written in, such as a number for an email address. */
    public data object WrongForm : WireError

    /** The type has no such field, and the format is set to reject unknown fields. */
    public data object UnknownField : WireError
}
