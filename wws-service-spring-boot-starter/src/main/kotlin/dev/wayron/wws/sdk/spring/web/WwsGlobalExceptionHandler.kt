package dev.wayron.wws.sdk.spring.web

import dev.wayron.wws.sdk.core.context.GatewayContext
import dev.wayron.wws.sdk.core.exception.ApiError
import dev.wayron.wws.sdk.core.exception.ApiException
import dev.wayron.wws.sdk.core.exception.ApiStatus
import dev.wayron.wws.sdk.core.exception.type.GenericExceptionType
import dev.wayron.wws.sdk.core.exception.type.RequestExceptionType
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.multipart.MaxUploadSizeExceededException

@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE - 10)
class WwsGlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(WwsGlobalExceptionHandler::class.java)

    @ExceptionHandler(ApiException::class)
    fun handleApiException(
        exception: ApiException,
        request: HttpServletRequest,
    ): ResponseEntity<ApiError> {
        val requestId = resolveRequestId(request)
        val reqSummary = formatRequest(request)
        val apiError = exception.toApiError(request = reqSummary, instance = requestId)

        if (exception.statusCode >= 500) {
            log.error("API Error [{}] {} [{}]: {}", requestId ?: "none", reqSummary, exception.type.code, exception.apiMessage, exception)
        } else {
            log.warn("API Exception [{}] {} [{}]: {}", requestId ?: "none", reqSummary, exception.type.code, exception.apiMessage)
        }

        return ResponseEntity.status(exception.statusCode).body(apiError)
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidationException(
        exception: MethodArgumentNotValidException,
        request: HttpServletRequest,
    ): ResponseEntity<ApiError> {
        val requestId = resolveRequestId(request)
        val reqSummary = formatRequest(request)
        val details =
            exception.bindingResult.fieldErrors.map { fieldError ->
                "${fieldError.field}: ${fieldError.defaultMessage ?: "Invalid value"}"
            }

        log.warn("Validation Error [{}] {}: {}", requestId ?: "none", reqSummary, details)

        val apiError =
            ApiError(
                type = RequestExceptionType.ValidationFailed,
                status = ApiStatus.BAD_REQUEST,
                request = reqSummary,
                instance = requestId,
                details = details,
            )
        return ResponseEntity.status(ApiStatus.BAD_REQUEST.code).body(apiError)
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleMalformedJsonException(
        exception: HttpMessageNotReadableException,
        request: HttpServletRequest,
    ): ResponseEntity<ApiError> {
        val requestId = resolveRequestId(request)
        val reqSummary = formatRequest(request)
        log.warn("Malformed Request [{}] {}: {}", requestId ?: "none", reqSummary, exception.message)

        val apiError =
            ApiError(
                type = RequestExceptionType.MalformedRequest,
                status = ApiStatus.BAD_REQUEST,
                request = reqSummary,
                instance = requestId,
            )
        return ResponseEntity.status(ApiStatus.BAD_REQUEST.code).body(apiError)
    }

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun handleMaxUploadSizeExceededException(
        exception: MaxUploadSizeExceededException,
        request: HttpServletRequest,
    ): ResponseEntity<ApiError> {
        val requestId = resolveRequestId(request)
        val reqSummary = formatRequest(request)
        log.warn("Max Upload Size Exceeded [{}] {}", requestId ?: "none", reqSummary)

        val apiError =
            ApiError(
                type = RequestExceptionType.MaxUploadSizeExceeded,
                status = ApiStatus.PAYLOAD_TOO_LARGE,
                request = reqSummary,
                instance = requestId,
            )
        return ResponseEntity.status(ApiStatus.PAYLOAD_TOO_LARGE.code).body(apiError)
    }

    @ExceptionHandler(Exception::class)
    fun handleUnknownException(
        exception: Exception,
        request: HttpServletRequest,
    ): ResponseEntity<ApiError> {
        val requestId = resolveRequestId(request)
        val reqSummary = formatRequest(request)

        if (exception.javaClass.name == "jakarta.persistence.EntityNotFoundException") {
            log.warn("Entity Not Found [{}] {}: {}", requestId ?: "none", reqSummary, exception.message)
            val notFoundError =
                ApiError(
                    type = GenericExceptionType.NotFound,
                    status = ApiStatus.NOT_FOUND,
                    message = exception.message ?: GenericExceptionType.NotFound.defaultMessage,
                    request = reqSummary,
                    instance = requestId,
                )
            return ResponseEntity.status(ApiStatus.NOT_FOUND.code).body(notFoundError)
        }

        log.error("Unhandled Exception [{}] {}: {}", requestId ?: "none", reqSummary, exception.message, exception)
        val apiError =
            ApiError(
                type = GenericExceptionType.Unknown,
                status = ApiStatus.INTERNAL_SERVER_ERROR,
                message = "${exception.javaClass.simpleName}: ${exception.message ?: GenericExceptionType.Unknown.defaultMessage}",
                request = reqSummary,
                instance = requestId,
            )
        return ResponseEntity.status(ApiStatus.INTERNAL_SERVER_ERROR.code).body(apiError)
    }

    private fun formatRequest(request: HttpServletRequest): String = "${request.method} ${request.requestURI}"

    private fun resolveRequestId(request: HttpServletRequest): String? =
        MDC.get(WwsRequestLoggingFilter.MDC_REQUEST_ID)
            ?: (request.getAttribute(WwsRequestLoggingFilter.ATTR_REQUEST_ID) as? String)
            ?: GatewayContext.get()?.correlationId
            ?: request.getHeader("X-Request-Id")
}
