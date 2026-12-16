package dev.wayron.wws.sdk.core.exception

import com.fasterxml.jackson.annotation.JsonAnyGetter
import com.fasterxml.jackson.annotation.JsonIgnore
import dev.wayron.wws.sdk.core.exception.type.ExceptionType
import dev.wayron.wws.sdk.core.exception.type.GenericExceptionType
import dev.wayron.wws.sdk.core.exception.type.RequestExceptionType
import dev.wayron.wws.sdk.core.exception.type.SecurityExceptionType
import java.time.LocalDateTime

enum class ApiStatus(
    val code: Int,
    val reasonPhrase: String,
) {
    BAD_REQUEST(400, "Bad Request"),
    UNAUTHORIZED(401, "Unauthorized"),
    PAYMENT_REQUIRED(402, "Payment Required"),
    FORBIDDEN(403, "Forbidden"),
    NOT_FOUND(404, "Not Found"),
    METHOD_NOT_ALLOWED(405, "Method Not Allowed"),
    CONFLICT(409, "Conflict"),
    GONE(410, "Gone"),
    PAYLOAD_TOO_LARGE(413, "Payload Too Large"),
    UNSUPPORTED_MEDIA_TYPE(415, "Unsupported Media Type"),
    UNPROCESSABLE_ENTITY(422, "Unprocessable Entity"),
    LOCKED(423, "Locked"),
    TOO_MANY_REQUESTS(429, "Too Many Requests"),
    INTERNAL_SERVER_ERROR(500, "Internal Server Error"),
    BAD_GATEWAY(502, "Bad Gateway"),
    SERVICE_UNAVAILABLE(503, "Service Unavailable"),
    GATEWAY_TIMEOUT(504, "Gateway Timeout"),
    ;

    companion object {
        fun fromCode(code: Int): ApiStatus? = entries.firstOrNull { it.code == code }

        fun reasonPhraseFor(code: Int): String = fromCode(code)?.reasonPhrase ?: "HTTP $code"
    }
}

data class ApiError(
    val type: String,
    val message: String,
    val instance: String? = null,
    val request: String,
    val status: Int,
    val error: String,
    val timestamp: LocalDateTime = LocalDateTime.now(),
    val details: List<String?> = emptyList(),
    @JsonIgnore
    val properties: Map<String, Any?> = emptyMap(),
) {
    constructor(
        type: ExceptionType,
        status: ApiStatus,
        request: String,
        message: String? = null,
        instance: String? = null,
        details: List<String?> = emptyList(),
        properties: Map<String, Any?> = emptyMap(),
    ) : this(
        type = type.code,
        message = message ?: type.defaultMessage,
        instance = instance,
        request = request,
        status = status.code,
        error = status.reasonPhrase,
        details = details,
        properties = properties,
    )

    @JsonAnyGetter
    fun extraProperties(): Map<String, Any?> = properties
}

abstract class ApiException(
    val apiMessage: String,
    val statusCode: Int,
    val errorReason: String,
    val type: ExceptionType,
    val details: List<String?> = emptyList(),
    val properties: Map<String, Any?> = emptyMap(),
) : RuntimeException(apiMessage) {
    override val message: String
        get() = apiMessage

    constructor(
        type: ExceptionType,
        status: ApiStatus,
        apiMessage: String = type.defaultMessage,
        details: List<String?> = emptyList(),
        properties: Map<String, Any?> = emptyMap(),
    ) : this(
        apiMessage = apiMessage,
        statusCode = status.code,
        errorReason = status.reasonPhrase,
        type = type,
        details = details,
        properties = properties,
    )

    constructor(
        type: ExceptionType,
        statusCode: Int,
        apiMessage: String = type.defaultMessage,
        details: List<String?> = emptyList(),
        properties: Map<String, Any?> = emptyMap(),
    ) : this(
        apiMessage = apiMessage,
        statusCode = statusCode,
        errorReason = ApiStatus.reasonPhraseFor(statusCode),
        type = type,
        details = details,
        properties = properties,
    )

    fun toApiError(
        request: String,
        instance: String? = null,
    ): ApiError =
        ApiError(
            type = type.code,
            message = apiMessage,
            instance = instance,
            request = request,
            status = statusCode,
            error = errorReason,
            details = details,
            properties = properties,
        )
}

interface ExceptionProvider<ID> {
    fun notFoundException(id: ID): ApiException
}

class NotFoundException(
    message: String? = null,
) : ApiException(
        type = GenericExceptionType.NotFound,
        status = ApiStatus.NOT_FOUND,
        apiMessage = message ?: GenericExceptionType.NotFound.defaultMessage,
    )

class BadRequestException(
    message: String? = null,
    details: List<String?> = emptyList(),
) : ApiException(
        type = GenericExceptionType.BadRequest,
        status = ApiStatus.BAD_REQUEST,
        apiMessage = message ?: GenericExceptionType.BadRequest.defaultMessage,
        details = details,
    )

class UnauthorizedException(
    message: String? = null,
) : ApiException(
        type = GenericExceptionType.Unauthorized,
        status = ApiStatus.UNAUTHORIZED,
        apiMessage = message ?: GenericExceptionType.Unauthorized.defaultMessage,
    )

class ForbiddenException(
    message: String? = null,
) : ApiException(
        type = GenericExceptionType.Forbidden,
        status = ApiStatus.FORBIDDEN,
        apiMessage = message ?: GenericExceptionType.Forbidden.defaultMessage,
    )

class ConflictException(
    message: String? = null,
) : ApiException(
        type = GenericExceptionType.Conflict,
        status = ApiStatus.CONFLICT,
        apiMessage = message ?: GenericExceptionType.Conflict.defaultMessage,
    )

class ValidationException(
    val errors: List<String> = emptyList(),
    message: String? = null,
) : ApiException(
        type = RequestExceptionType.ValidationFailed,
        status = ApiStatus.BAD_REQUEST,
        apiMessage = message ?: RequestExceptionType.ValidationFailed.defaultMessage,
        details = errors,
    )

class UnauthorizedGatewayException(
    message: String? = null,
) : ApiException(
        type = SecurityExceptionType.UnauthorizedGateway,
        status = ApiStatus.UNAUTHORIZED,
        apiMessage = message ?: SecurityExceptionType.UnauthorizedGateway.defaultMessage,
    )

class ForbiddenGatewayPermissionException(
    message: String? = null,
) : ApiException(
        type = SecurityExceptionType.ForbiddenGatewayPermission,
        status = ApiStatus.FORBIDDEN,
        apiMessage = message ?: SecurityExceptionType.ForbiddenGatewayPermission.defaultMessage,
    )

class UnauthorizedUserException(
    message: String? = null,
) : ApiException(
        type = SecurityExceptionType.UnauthorizedUser,
        status = ApiStatus.UNAUTHORIZED,
        apiMessage = message ?: SecurityExceptionType.UnauthorizedUser.defaultMessage,
    )

class ForbiddenUserException(
    message: String? = null,
) : ApiException(
        type = SecurityExceptionType.ForbiddenUser,
        status = ApiStatus.FORBIDDEN,
        apiMessage = message ?: SecurityExceptionType.ForbiddenUser.defaultMessage,
    )

class EmailVerificationRequiredException(
    message: String? = null,
) : ApiException(
        type = SecurityExceptionType.EmailVerificationRequired,
        status = ApiStatus.FORBIDDEN,
        apiMessage = message ?: SecurityExceptionType.EmailVerificationRequired.defaultMessage,
    )

class CrossTenantTokenException(
    message: String? = null,
) : ApiException(
        type = SecurityExceptionType.CrossTenantTokenMismatch,
        status = ApiStatus.FORBIDDEN,
        apiMessage = message ?: SecurityExceptionType.CrossTenantTokenMismatch.defaultMessage,
    )
