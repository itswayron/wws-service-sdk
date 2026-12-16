package dev.wayron.wws.sdk.spring.web

import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.context.EndUserContext
import dev.wayron.wws.sdk.core.context.GatewayContext
import dev.wayron.wws.sdk.core.jwt.GatewayJwtValidator
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.web.filter.OncePerRequestFilter

class GatewayAuthenticationFilter(
    private val config: WwsServiceConfig,
    private val gatewayJwtValidator: GatewayJwtValidator,
) : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            return true
        }
        val path = request.requestURI
        return config.observability.excludedPaths.any { excluded -> path.startsWith(excluded) } ||
            path.contains("/.well-known/")
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        try {
            // Test post-processor may pre-populate GatewayContext via request attribute
            val prePopulated = request.getAttribute(ATTR_TEST_GATEWAY_CONTEXT) as? GatewayContext
            if (prePopulated != null) {
                applyContext(prePopulated, request)
                filterChain.doFilter(request, response)
                return
            }

            val internalHeader = request.getHeader(HEADER_INTERNAL_JWT)?.trim()
            val authHeader = request.getHeader(HEADER_AUTHORIZATION)?.trim()

            if (!internalHeader.isNullOrBlank()) {
                val rawToken = stripBearer(internalHeader)
                val validated = gatewayJwtValidator.validateAndExtractContext(rawToken)
                if (validated != null) {
                    applyContext(validated, request)
                }
            } else if (!authHeader.isNullOrBlank() && authHeader.startsWith("Bearer ", ignoreCase = true)) {
                val rawToken = stripBearer(authHeader)
                val validated = gatewayJwtValidator.validateAndExtractContext(rawToken)
                if (validated != null) {
                    request.setAttribute(ATTR_GATEWAY_CONSUMED_AUTH_HEADER, true)
                    applyContext(validated, request)
                }
            }

            if (GatewayContext.get() == null && config.gateway.allowDirectHeaders) {
                val directTenant = request.getHeader("X-Tenant-Id")
                val directApp = request.getHeader("X-Application-Id")
                val directAppName = request.getHeader("X-Application-Name")
                if (!directTenant.isNullOrBlank() && !directApp.isNullOrBlank()) {
                    val directPerms =
                        request
                            .getHeader("X-WWS-Permissions")
                            ?.split(",")
                            ?.map { it.trim() }
                            ?.filter { it.isNotBlank() }
                            ?: listOf("*")
                    applyContext(
                        GatewayContext(
                            tenantId = directTenant,
                            applicationId = directApp,
                            applicationName = directAppName,
                            permissions = directPerms,
                            correlationId = request.getHeader("X-Request-Id"),
                        ),
                        request,
                    )
                }
            }

            filterChain.doFilter(request, response)
        } finally {
            GatewayContext.clear()
            EndUserContext.clear()
        }
    }

    private fun applyContext(
        context: GatewayContext,
        request: HttpServletRequest,
    ) {
        GatewayContext.set(context)
        MDC.put(WwsRequestLoggingFilter.MDC_TENANT_ID, context.tenantId)
        MDC.put(WwsRequestLoggingFilter.MDC_APPLICATION_ID, context.applicationId)
        if (!context.correlationId.isNullOrBlank() && MDC.get(WwsRequestLoggingFilter.MDC_REQUEST_ID).isNullOrBlank()) {
            MDC.put(WwsRequestLoggingFilter.MDC_REQUEST_ID, context.correlationId)
            request.setAttribute(WwsRequestLoggingFilter.ATTR_REQUEST_ID, context.correlationId)
        }
    }

    private fun stripBearer(value: String): String =
        if (value.startsWith("Bearer ", ignoreCase = true)) value.substring(7).trim() else value.trim()

    companion object {
        const val HEADER_INTERNAL_JWT = "X-WWS-Internal-JWT"
        const val HEADER_AUTHORIZATION = "Authorization"
        const val ATTR_GATEWAY_CONSUMED_AUTH_HEADER = "WWS_GATEWAY_CONSUMED_AUTH_HEADER"
        const val ATTR_TEST_GATEWAY_CONTEXT = "WWS_TEST_GATEWAY_CONTEXT"
    }
}
