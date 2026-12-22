package io.liquidsoftware.impossible.readme

import arrow.core.Either
import arrow.core.raise.Raise
import io.liquidsoftware.impossible.Composite
import io.liquidsoftware.impossible.CompositeScope
import io.liquidsoftware.impossible.ErrorMessage
import io.liquidsoftware.impossible.ProblemDetails
import io.liquidsoftware.impossible.ValidationError
import io.liquidsoftware.impossible.ValueFactory
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.fromEither
import io.liquidsoftware.impossible.list
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.map
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.money.PositiveMoney
import io.liquidsoftware.impossible.numeric.PositiveInt
import io.liquidsoftware.impossible.text
import io.liquidsoftware.impossible.toProblemDetails
import io.liquidsoftware.impossible.within
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// Code for the opening of README.md. Keep the two in step: TutorialSnippetsTest checks
// that every README snippet marked <!-- checked --> appears here.

object Before {
    data class Order(val email: String, val quantity: Int, val total: BigDecimal) {
        init {
            require("@" in email) { "Invalid email: $email" }
            require(quantity > 0) { "Quantity must be positive" }
            require(total.signum() > 0) { "Total must be positive" }
        }
    }
}

data class OrderInput(val email: String?, val quantity: Int, val total: Money.Text)

data class Order(val email: Email, val quantity: PositiveInt, val total: PositiveMoney) {
    companion object : Composite<OrderInput, Order> {
        override fun CompositeScope.build(input: OrderInput): Order {
            val email by Email.field(input.email)
            val quantity by PositiveInt.field(input.quantity)
            val total by PositiveMoney.parser.field(input.total)
            return Order(email, quantity, total)
        }
    }
}

fun accept(input: OrderInput): String = Order.fromEither(input).fold(
    ifLeft = { failures -> render(failures.toProblemDetails()) }, // 422 application/problem+json
    ifRight = { order -> "accepted ${order.quantity.value}" },
)

object ShortStyle {
    data class SignupRequest(val email: Email, val name: String, val country: CountryCode, val seats: List<Int>) {
        data class Input(val email: String?, val name: String, val country: String, val seats: List<Int>)

        companion object : Composite<Input, SignupRequest> {
            override fun CompositeScope.build(input: Input): SignupRequest {
                val email by Email.field(input.email) // null is reported as missing
                val name by text(80, trim = true).field(input.name)
                val country by CountryCode.field(input.country)
                val seats by within(1..40).list(1..6).field(input.seats) // seats[2]
                return SignupRequest(email, name, country, seats)
            }
        }
    }

    val problem = SignupRequest.fromEither(input).mapLeft { it.toProblemDetails() }

    private val input get() = SignupRequest.Input(null, " Ann ", "NL", listOf(1, 41))
}

/** A user name in lower case. Its error keeps the text as it was typed. */
@JvmInline
value class UserName private constructor(val value: String) {
    data class Rejected(val input: String) : ValidationError {
        override fun describe(): ErrorMessage = ErrorMessage("user_name.invalid", "Enter at most 30 characters.")

        override fun toString(): String = "Rejected(input=<redacted>)"
    }

    companion object : ValueFactory<String, Rejected, UserName> {
        private val rules = text(30, trim = true).map { UserName(it.lowercase()) }

        context(raise: Raise<Rejected>)
        override fun from(value: String): UserName = rules.from(value) { Rejected(value) }
    }
}

private fun render(problem: ProblemDetails): String = problem.errors.joinToString { "${it.pointer} ${it.code}" }

class ReadmeLandingTest {
    @Test
    fun `the ad hoc version stops at the first problem and throws`() {
        val failure = assertFailsWith<IllegalArgumentException> { Before.Order("nope", 0, BigDecimal.ZERO) }
        assertEquals("Invalid email: nope", failure.message)
    }

    @Test
    fun `the impossible version reports every problem against its field`() {
        assertEquals(
            "/email email.invalid_format, /quantity positive_int.non_positive, /total positive_money.non_positive",
            accept(OrderInput("nope", 0, Money.Text("0.00", "EUR"))),
        )
        assertEquals("accepted 2", accept(OrderInput("ann@example.com", 2, Money.Text("12.50", "EUR"))))
    }

    @Test
    fun `the short style reports a missing value and a list position`() {
        assertEquals(
            "/email required.missing, /seats/1 range.outside",
            ShortStyle.problem.leftOrNull()?.let {
                render(it)
            },
        )
    }

    @Test
    fun `an error can keep the original input and not print it`() {
        assertEquals("ann", UserName.fromEither(" Ann ").getOrNull()?.value)
        val rejected = UserName.fromEither("  ")
        assertEquals(Either.Left(UserName.Rejected("  ")), rejected)
        assertEquals("Rejected(input=<redacted>)", rejected.leftOrNull().toString())
    }
}
