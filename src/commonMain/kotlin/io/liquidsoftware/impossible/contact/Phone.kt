package io.liquidsoftware.impossible.contact

import arrow.core.raise.Raise
import arrow.core.raise.ensure
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ErrorMessages
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import kotlin.jvm.JvmInline

/**
 * International E.164-shaped text: '+' followed by 1..15 ASCII digits, the first
 * nonzero. Preserves input exactly; accepts no spacing, extensions, or national
 * formats. This establishes syntax, not a valid country code, assigned number,
 * reachability, or ownership. Equality uses the full preserved text.
 */
@JvmInline
public value class Phone private constructor(public val value: String) {
    public sealed interface Error : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessages.describe(this)

        /** [toString] redacts [value], so a rejected number does not reach logs. */
        public data class InvalidFormat(val value: String) : Error {
            override fun toString(): String = "InvalidFormat(value=<redacted>)"
        }
    }

    /** The number itself, in E.164 form. */
    override fun toString(): String = value

    public companion object : ValueFactory<String, Error, Phone> {
        private val internationalSyntax = Regex("\\+[1-9][0-9]{0,14}")

        context(raise: Raise<Error>)
        override fun from(value: String): Phone {
            raise.ensure(internationalSyntax.matches(value)) { Error.InvalidFormat(value) }
            return Phone(value)
        }
    }
}
