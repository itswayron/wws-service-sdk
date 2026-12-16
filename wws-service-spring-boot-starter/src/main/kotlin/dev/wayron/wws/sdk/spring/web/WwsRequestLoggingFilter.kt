package dev.wayron.wws.sdk.spring.web

import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.web.filter.OncePerRequestFilter
import java.util.UUID

@Order(Ordered.HIGHEST_PRECEDENCE)
class WwsRequestLoggingFilter(
    private val config: WwsServiceConfig,
) : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger(WwsRequestLoggingFilter::class.java)

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            return true
        }
        val path = request.requestURI
        return config.observability.excludedPaths.any { excluded -> path.startsWith(excluded) }
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val startTime = System.currentTimeMillis()
        val requestId =
            request.getHeader("X-Request-Id")
                ?: request.getHeader("X-Correlation-Id")
                ?: UUID.randomUUID().toString().substring(0, 8)

        val clientIp =
            request
                .getHeader("X-Forwarded-For")
                ?.split(",")
                ?.firstOrNull()
                ?.trim()
                ?: request.remoteAddr

        MDC.put(MDC_REQUEST_ID, requestId)
        request.setAttribute(ATTR_REQUEST_ID, requestId)
        response.setHeader("X-Request-Id", requestId)

        val method = request.method
        val uri = request.requestURI
        val queryString = request.queryString?.let { "?$it" } ?: ""

        if (config.observability.requestLoggingEnabled) {
            log.info("--> [{}] {}{} from {}", method, uri, queryString, clientIp)
        }

        try {
            filterChain.doFilter(request, response)
        } finally {
            if (config.observability.requestLoggingEnabled) {
                val duration = System.currentTimeMillis() - startTime
                val status = response.status
                when {
                    status >= 500 -> log.error("<-- [{}] {}{} -> {} ({}ms)", method, uri, queryString, status, duration)
                    status >= 400 -> log.warn("<-- [{}] {}{} -> {} ({}ms)", method, uri, queryString, status, duration)
                    else -> log.info("<-- [{}] {}{} -> {} ({}ms)", method, uri, queryString, status, duration)
                }
            }
            MDC.clear()
        }
    }

    companion object {
        const val MDC_REQUEST_ID = "requestId"
        const val MDC_TENANT_ID = "tenantId"
        const val MDC_APPLICATION_ID = "applicationId"
        const val ATTR_REQUEST_ID = "WWS_REQUEST_ID"
    }
}
