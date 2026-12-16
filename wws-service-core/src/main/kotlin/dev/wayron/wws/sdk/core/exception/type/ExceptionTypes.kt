package dev.wayron.wws.sdk.core.exception.type

interface ExceptionType {
    val code: String
    val defaultMessage: String
}

sealed interface GenericExceptionType : ExceptionType {
    data object Unknown : GenericExceptionType {
        override val code = "UNKNOWN"
        override val defaultMessage = "An unknown error occurred."
    }

    data object NotFound : GenericExceptionType {
        override val code = "NOT_FOUND"
        override val defaultMessage = "Resource not found."
    }

    data object BadRequest : GenericExceptionType {
        override val code = "BAD_REQUEST"
        override val defaultMessage = "Invalid request."
    }

    data object Unauthorized : GenericExceptionType {
        override val code = "UNAUTHORIZED"
        override val defaultMessage = "Authentication is required."
    }

    data object Forbidden : GenericExceptionType {
        override val code = "FORBIDDEN"
        override val defaultMessage = "You do not have permission to perform this action."
    }

    data object Conflict : GenericExceptionType {
        override val code = "CONFLICT"
        override val defaultMessage = "Resource conflict."
    }
}

sealed interface RequestExceptionType : ExceptionType {
    data object ValidationFailed : RequestExceptionType {
        override val code = "VALIDATION_FAILED"
        override val defaultMessage = "Request payload validation failed."
    }

    data object MalformedRequest : RequestExceptionType {
        override val code = "MALFORMED_REQUEST"
        override val defaultMessage = "Malformed or unreadable request payload."
    }

    data object MaxUploadSizeExceeded : RequestExceptionType {
        override val code = "MAX_UPLOAD_SIZE_EXCEEDED"
        override val defaultMessage = "Uploaded file exceeds the maximum allowed size."
    }
}

sealed interface SecurityExceptionType : ExceptionType {
    data object UnauthorizedGateway : SecurityExceptionType {
        override val code = "UNAUTHORIZED_GATEWAY"
        override val defaultMessage = "Valid WWS Gateway authorization token is required."
    }

    data object ForbiddenGatewayPermission : SecurityExceptionType {
        override val code = "FORBIDDEN_GATEWAY_PERMISSION"
        override val defaultMessage = "Application lacks required gateway permission for this operation."
    }

    data object UnauthorizedUser : SecurityExceptionType {
        override val code = "UNAUTHORIZED_USER"
        override val defaultMessage = "End-user authentication token is required or invalid."
    }

    data object ForbiddenUser : SecurityExceptionType {
        override val code = "FORBIDDEN_ACCESS"
        override val defaultMessage = "The authenticated user does not have permission to perform this action."
    }

    data object EmailVerificationRequired : SecurityExceptionType {
        override val code = "EMAIL_VERIFICATION_REQUIRED"
        override val defaultMessage = "Verified email address is required to perform this action."
    }

    data object CrossTenantTokenMismatch : SecurityExceptionType {
        override val code = "CROSS_TENANT_TOKEN_MISMATCH"
        override val defaultMessage = "End-user token does not belong to the current Gateway tenant/application."
    }
}
