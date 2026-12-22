package io.liquidsoftware.impossible.text

import arrow.core.raise.Raise
import arrow.core.raise.ensure
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import kotlin.jvm.JvmInline

/**
 * A URL-safe identifier: one or more groups of lowercase ASCII letters and digits joined
 * by single hyphens, such as `summer-sale-2026`. No leading, trailing, or repeated
 * hyphens. Input is preserved; nothing is lowercased or transliterated. Length is not
 * limited here; combine with a consuming-domain check where a limit applies.
 */
@JvmInline
public value class Slug private constructor(public val value: String) {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        /** [toString] redacts [value], which can hold anything a caller sent. */
        public data class InvalidFormat(val value: String) : Error {
            override fun toString(): String = "InvalidFormat(value=<redacted>)"
        }
    }

    /** The text itself. */
    override fun toString(): String = value

    public companion object : ValueFactory<String, Error, Slug> {
        // A repeated regex group consumes stack per separator on the JVM.
        private fun isValid(value: String): Boolean {
            var needsGroup = true
            for (char in value) {
                when {
                    char in 'a'..'z' || char in '0'..'9' -> needsGroup = false
                    char == '-' && !needsGroup -> needsGroup = true
                    else -> return false
                }
            }
            return !needsGroup
        }

        context(raise: Raise<Error>)
        override fun from(value: String): Slug {
            raise.ensure(isValid(value)) { Error.InvalidFormat(value) }
            return Slug(value)
        }
    }
}
