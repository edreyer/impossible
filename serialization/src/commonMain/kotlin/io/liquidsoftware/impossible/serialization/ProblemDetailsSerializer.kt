@file:OptIn(ExperimentalSerializationApi::class)

package io.liquidsoftware.impossible.serialization

import io.liquidsoftware.impossible.ProblemDetails
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("$PACKAGE.ProblemDetails.InvalidField")
private class InvalidFieldFields(
    val pointer: String,
    val code: String,
    val detail: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val arguments: Map<String, String> = emptyMap(),
)

@Serializable
@SerialName("$PACKAGE.ProblemDetails.Fields")
private class ProblemDetailsFields(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val type: String = "about:blank",
    val title: String,
    val status: Int,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val detail: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val instance: String? = null,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val errors: List<InvalidFieldFields> = emptyList(),
)

/**
 * [ProblemDetails] as an RFC 9457 `application/problem+json` body. Members without a value
 * are left out: `detail`, `instance`, and the `arguments` of an error that has none.
 */
public object ProblemDetailsSerializer : KSerializer<ProblemDetails> by ProblemDetailsFields.serializer().mapped(
    "$PACKAGE.ProblemDetails",
    { fields ->
        ProblemDetails(
            fields.type,
            fields.title,
            fields.status,
            fields.detail,
            fields.instance,
            fields.errors.map { ProblemDetails.InvalidField(it.pointer, it.code, it.detail, it.arguments) },
        )
    },
    { problem ->
        ProblemDetailsFields(
            problem.type,
            problem.title,
            problem.status,
            problem.detail,
            problem.instance,
            problem.errors.map { InvalidFieldFields(it.pointer, it.code, it.detail, it.arguments) },
        )
    },
)
