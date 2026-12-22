package io.liquidsoftware.impossible.testing

import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.liquidsoftware.impossible.contact.Email
import io.liquidsoftware.impossible.contact.Phone
import io.liquidsoftware.impossible.fromTrusted
import io.liquidsoftware.impossible.identity.TypedId
import io.liquidsoftware.impossible.locale.CountryCode
import io.liquidsoftware.impossible.locale.LanguageTag
import io.liquidsoftware.impossible.money.Currency
import io.liquidsoftware.impossible.money.Money
import io.liquidsoftware.impossible.numeric.Decimal
import io.liquidsoftware.impossible.numeric.Percentage
import io.liquidsoftware.impossible.numeric.PositiveDecimal
import io.liquidsoftware.impossible.numeric.RoundingMode
import io.liquidsoftware.impossible.text.Secret
import io.liquidsoftware.impossible.text.Slug
import io.liquidsoftware.impossible.time.TimeZoneId
import io.liquidsoftware.impossible.web.DomainName
import io.liquidsoftware.impossible.web.HttpUrl
import io.liquidsoftware.impossible.web.IpAddress
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Equality, hashing, and ordering agree with each documented normalization. */
class ValueSemanticsLawsTest {
    private fun <A> assertSameValue(expected: A, actual: A) {
        assertEquals(expected, actual)
        assertEquals(expected.hashCode(), actual.hashCode())
    }

    @Test
    fun `email domains compare without case and local parts with case`() = runTest {
        forAll(Email.arb()) { email ->
            assertSameValue(email, Email.fromTrusted(email.localPart + "@" + email.domain.uppercase()))
            val shouted = email.localPart.uppercase()
            if (shouted != email.localPart) {
                assertNotEquals(email, Email.fromTrusted(shouted + "@" + email.domain))
            }
        }
    }

    @Test
    fun `domain names and URL schemes and hosts compare without case`() = runTest {
        forAll(DomainName.arb()) { name ->
            assertSameValue(name, DomainName.fromTrusted(name.value.uppercase()))
            assertSameValue(name, DomainName.fromTrusted(name.value.lowercase()))
        }
        forAll(HttpUrl.arb()) { url ->
            val user = url.userInfo?.let { "$it@" } ?: ""
            val afterHost = url.value.substring(url.scheme.length + 3 + user.length + url.host.length)
            val shouted = url.scheme.uppercase() + "://" + user + url.host.uppercase() + afterHost
            assertSameValue(url, HttpUrl.fromTrusted(shouted))
        }
    }

    @Test
    fun `IP addresses compare by bytes whatever their text form`() = runTest {
        forAll(IpAddress.V6.arb()) { address ->
            val bytes = address.toByteArray()
            val expanded = (0 until 8).joinToString(":") { group ->
                val value = ((bytes[2 * group].toInt() and 0xFF) shl 8) or (bytes[2 * group + 1].toInt() and 0xFF)
                value.toString(16).padStart(4, '0').uppercase()
            }
            val reparsed = IpAddress.V6.fromTrusted(expanded)
            assertSameValue(address, reparsed)
            assertEquals(address.toString(), reparsed.toString())
        }
    }

    @Test
    fun `numeric types compare by value whatever their scale`() = runTest {
        forAll(PositiveDecimal.arb()) { number ->
            val rescaled = valid {
                PositiveDecimal.fromTrusted(number.value.setScale(number.value.scale + 3, RoundingMode.UNNECESSARY))
            }
            assertSameValue(number, rescaled)
            assertEquals(0, number.compareTo(rescaled))
        }
        forAll(Percentage.arb()) { percentage ->
            val rescaled = valid {
                Percentage.fromTrusted(percentage.value.setScale(percentage.value.scale + 2, RoundingMode.UNNECESSARY))
            }
            assertSameValue(percentage, rescaled)
        }
    }

    @Test
    fun `decimal equality includes scale while ordering does not`() = runTest {
        forAll(Decimal.arb()) { decimal ->
            val rescaled = valid {
                decimal.setScale(decimal.scale + 1, RoundingMode.UNNECESSARY)
            }
            assertNotEquals(decimal, rescaled)
            assertEquals(0, decimal.compareTo(rescaled))
        }
    }

    @Test
    fun `ordering is antisymmetric and agrees with equality`() = runTest {
        val pairs = arbitrary {
            PositiveDecimal.arb(
                maxDigits = 3,
                scales = 0..2,
            ).bind() to PositiveDecimal.arb(maxDigits = 3, scales = 0..2).bind()
        }
        forAll(pairs) { (left, right) ->
            assertEquals(-left.compareTo(right).coerceIn(-1, 1), right.compareTo(left).coerceIn(-1, 1))
            assertEquals(left.compareTo(right) == 0, left == right)
        }
    }

    @Test
    fun `rejected text never reaches the text of an error`() = runTest {
        forAll(Arb.untrustedText(3..40)) { text ->
            attempt { Email.from(text) }.onLeft { assertEquals("InvalidFormat(value=<redacted>)", it.toString()) }
            attempt { Phone.from(text) }.onLeft { assertEquals("InvalidFormat(value=<redacted>)", it.toString()) }
            attempt { IpAddress.from(text) }.onLeft { assertEquals("InvalidFormat(value=<redacted>)", it.toString()) }
        }
        forAll(TypedId.errorArb()) { assertEquals("InvalidFormat(value=<redacted>)", it.toString()) }
        forAll(DomainName.errorArb()) { assertEquals("InvalidFormat(value=<redacted>)", it.toString()) }
        forAll(Slug.errorArb()) { assertEquals("InvalidFormat(value=<redacted>)", it.toString()) }
        forAll(LanguageTag.errorArb()) { assertEquals("InvalidFormat(value=<redacted>)", it.toString()) }
        forAll(CountryCode.errorArb()) { assertEquals("UnsupportedCode(value=<redacted>)", it.toString()) }
        forAll(Currency.errorArb()) { assertEquals("UnsupportedCode(value=<redacted>)", it.toString()) }
        forAll(TimeZoneId.errorArb()) { assertEquals("UnknownZone(value=<redacted>)", it.toString()) }
        assertEquals("InvalidAmount(value=<redacted>)", Money.Error.InvalidAmount("ann@example.com").toString())
        forAll(HttpUrl.errorArb()) { error ->
            val expected = when (error) {
                is HttpUrl.Error.InvalidSyntax -> "InvalidSyntax(value=<redacted>)"
                is HttpUrl.Error.NotAbsolute -> "NotAbsolute(value=<redacted>)"
                is HttpUrl.Error.UnsupportedScheme -> "UnsupportedScheme(scheme=<redacted>)"
                is HttpUrl.Error.MissingHost -> "MissingHost(value=<redacted>)"
                is HttpUrl.Error.InvalidPort -> "InvalidPort(port=${error.port})"
            }
            assertEquals(expected, error.toString())
        }
        forAll(Secret.arb()) { assertEquals("Secret(<redacted>)", it.toString()) }
    }
}
