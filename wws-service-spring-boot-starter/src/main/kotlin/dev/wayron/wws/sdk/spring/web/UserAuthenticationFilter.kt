package dev.wayron.wws.sdk.spring.web

import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.context.EndUserContext
import dev.wayron.wws.sdk.core.context.EndUserPrincipal
import dev.wayron.wws.sdk.core.context.GatewayContext
import dev.wayron.wws.sdk.core.exception.CrossTenantTokenException
import dev.wayron.wws.sdk.core.jwt.EndUserTokenVerifier
import dev.wayron.wws.sdk.spring.security.EndUserAuthenticationToken
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter

class UserAuthenticationFilter(
    private val config: WwsServiceConfig,
    private val endUserTokenVerifier: EndUserTokenVerifier,
) : OncePerRequestFilter() {
    private val log = LoggerFactory.getLogger(UserAuthenticationFilter::class.java)

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        if (!config.userAuth.enabled || request.method.equals("OPTIONS", ignoreCase = true)) {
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
        // Support MockMvc test helper pre-injected principal
        val testPrincipal = request.getAttribute(ATTR_TEST_END_USER_PRINCIPAL) as? EndUserPrincipal
        if (testPrincipal != null) {
            bindAuthenticatedUser(testPrincipal)
            filterChain.doFilter(request, response)
            return
        }

        // Also mirror any EndUserAuthenticationToken already placed in SecurityContextHolder by tests
        val existingAuth = SecurityContextHolder.getContext().authentication
        if (existingAuth != null && existingAuth.principal is EndUserPrincipal && EndUserContext.get() == null) {
            EndUserContext.set(existingAuth.principal as EndUserPrincipal)
            filterChain.doFilter(request, response)
            return
        }

        val gatewayConsumedAuth = request.getAttribute(GatewayAuthenticationFilter.ATTR_GATEWAY_CONSUMED_AUTH_HEADER) == true
        val userTokenHeader =
            request.getHeader(HEADER_USER_TOKEN)?.takeIf { it.isNotBlank() }
                ?: if (!gatewayConsumedAuth) request.getHeader(GatewayAuthenticationFilter.HEADER_AUTHORIZATION) else null

        if (!userTokenHeader.isNullOrBlank()) {
            val rawToken =
                if (userTokenHeader.startsWith("Bearer ", ignoreCase = true)) {
                    userTokenHeader.substring(7).trim()
                } else {
                    userTokenHeader.trim()
                }

            val gatewayCtx = GatewayContext.get()
            if (rawToken.isNotEmpty() && rawToken != gatewayCtx?.rawToken) {
                try {
                    val principal = endUserTokenVerifier.verify(rawToken)
                    if (gatewayCtx != null && config.userAuth.enforceContextMatch) {
                        if (principal.tenantId != gatewayCtx.tenantId ||
                            principal.applicationId != gatewayCtx.applicationId
                        ) {
                            log.warn(
                                "Rejected End-User JWT due to tenant/app mismatch (user={}/{}, gateway={}/{})",
                                principal.tenantId,
                                principal.applicationId,
                                gatewayCtx.tenantId,
                                gatewayCtx.applicationId,
                            )
                            request.setAttribute(ATTR_END_USER_AUTH_ERROR, CrossTenantTokenException())
                        } else {
                            bindAuthenticatedUser(principal)
                        }
                    } else {
                        bindAuthenticatedUser(principal)
                        if (gatewayCtx == null && config.gateway.allowDirectHeaders) {
                            GatewayContext.set(
                                GatewayContext(
                                    tenantId = principal.tenantId,
                                    applicationId = principal.applicationId,
                                    permissions = principal.permissions,
                                ),
                            )
                        }
                    }
                } catch (ex: Exception) {
                    log.debug("Header token is not a valid End-User access token: {}", ex.message)
                }
            }
        }

        filterChain.doFilter(request, response)
    }

    private fun bindAuthenticatedUser(principal: EndUserPrincipal) {
        EndUserContext.set(principal)
        val authentication = EndUserAuthenticationToken(principal)
        val securityContext = SecurityContextHolder.createEmptyContext()
        securityContext.authentication = authentication
        SecurityContextHolder.setContext(securityContext)
    }

    companion object {
        const val HEADER_USER_TOKEN = "X-User-Token"
        const val ATTR_END_USER_AUTH_ERROR = "WWS_END_USER_AUTH_ERROR"
        const val ATTR_TEST_END_USER_PRINCIPAL = "WWS_TEST_END_USER_PRINCIPAL"
    }
}
