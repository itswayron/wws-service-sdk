package dev.wayron.wws.sdk.test

import dev.wayron.wws.sdk.core.context.EndUserContext
import dev.wayron.wws.sdk.core.context.EndUserPrincipal
import dev.wayron.wws.sdk.core.context.GatewayContext
import dev.wayron.wws.sdk.spring.security.EndUserAuthenticationToken
import dev.wayron.wws.sdk.spring.web.EndUserPrincipalArgumentResolver
import dev.wayron.wws.sdk.spring.web.GatewayAuthenticationFilter
import dev.wayron.wws.sdk.spring.web.GatewayContextArgumentResolver
import dev.wayron.wws.sdk.spring.web.UserAuthenticationFilter
import dev.wayron.wws.sdk.spring.web.WwsAuthorizationInterceptor
import dev.wayron.wws.sdk.spring.web.WwsGlobalExceptionHandler
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import java.util.UUID

fun wwsGateway(
    tenantId: String = "test-tenant",
    applicationId: String = "test-app",
    applicationName: String? = "Test Application",
    permissions: List<String> = listOf("*"),
    correlationId: String? = "req-test-123",
): RequestPostProcessor =
    RequestPostProcessor { request: MockHttpServletRequest ->
        val ctx =
            GatewayContext(
                tenantId = tenantId,
                applicationId = applicationId,
                applicationName = applicationName,
                permissions = permissions,
                correlationId = correlationId,
            )
        request.setAttribute(GatewayAuthenticationFilter.ATTR_TEST_GATEWAY_CONTEXT, ctx)
        GatewayContext.set(ctx)
        request
    }

fun wwsUser(
    userId: UUID = UUID.randomUUID(),
    email: String = "user@wayron.dev",
    tenantId: String = "test-tenant",
    applicationId: String = "test-app",
    name: String? = "Test User",
    roles: List<String> = emptyList(),
    permissions: List<String> = emptyList(),
    emailVerified: Boolean = true,
    mfaEnabled: Boolean = false,
    sessionId: UUID? = null,
): RequestPostProcessor {
    val principal =
        EndUserPrincipal(
            userId = userId,
            email = email,
            tenantId = tenantId,
            applicationId = applicationId,
            displayName = name,
            roles = roles,
            permissions = permissions,
            emailVerified = emailVerified,
            mfaEnabled = mfaEnabled,
            sessionId = sessionId,
        )
    return wwsUser(principal)
}

fun wwsUser(principal: EndUserPrincipal): RequestPostProcessor =
    RequestPostProcessor { request: MockHttpServletRequest ->
        request.setAttribute(UserAuthenticationFilter.ATTR_TEST_END_USER_PRINCIPAL, principal)
        // Standalone MockMvc (no security filter chain) resolves java.security.Principal from the request
        request.userPrincipal = principal
        EndUserContext.set(principal)
        val auth = EndUserAuthenticationToken(principal)
        SecurityContextHolder.getContext().authentication = auth
        SecurityMockMvcRequestPostProcessors.authentication(auth).postProcessRequest(request)
    }

fun MockHttpServletRequestDsl.withWwsGateway(
    tenantId: String = "test-tenant",
    applicationId: String = "test-app",
    applicationName: String? = "Test Application",
    permissions: List<String> = listOf("*"),
    correlationId: String? = "req-test-123",
) {
    with(wwsGateway(tenantId, applicationId, applicationName, permissions, correlationId))
}

fun MockHttpServletRequestDsl.withWwsUser(
    userId: UUID = UUID.randomUUID(),
    email: String = "user@wayron.dev",
    tenantId: String = "test-tenant",
    applicationId: String = "test-app",
    name: String? = "Test User",
    roles: List<String> = emptyList(),
    permissions: List<String> = emptyList(),
    emailVerified: Boolean = true,
    mfaEnabled: Boolean = false,
    sessionId: UUID? = null,
) {
    with(
        wwsUser(
            userId = userId,
            email = email,
            tenantId = tenantId,
            applicationId = applicationId,
            name = name,
            roles = roles,
            permissions = permissions,
            emailVerified = emailVerified,
            mfaEnabled = mfaEnabled,
            sessionId = sessionId,
        ),
    )
}

object WwsStandaloneMockMvc {
    fun builder(vararg controllers: Any): StandaloneMockMvcBuilder =
        MockMvcBuilders
            .standaloneSetup(*controllers)
            .addInterceptors(WwsAuthorizationInterceptor())
            .setCustomArgumentResolvers(
                GatewayContextArgumentResolver(),
                EndUserPrincipalArgumentResolver(),
            ).setControllerAdvice(WwsGlobalExceptionHandler())

    fun build(vararg controllers: Any): MockMvc {
        val mockMvc = builder(*controllers).build()
        return mockMvc
    }
}

inline fun <T> withTestGatewayContext(
    tenantId: String = "test-tenant",
    applicationId: String = "test-app",
    applicationName: String? = "Test Application",
    permissions: List<String> = listOf("*"),
    correlationId: String? = "req-test-123",
    block: (GatewayContext) -> T,
): T {
    val ctx =
        GatewayContext(
            tenantId = tenantId,
            applicationId = applicationId,
            applicationName = applicationName,
            permissions = permissions,
            correlationId = correlationId,
        )
    return GatewayContext.withContext(ctx) {
        block(ctx)
    }
}

inline fun <T> withTestEndUser(
    userId: UUID = UUID.randomUUID(),
    email: String = "user@wayron.dev",
    tenantId: String = "test-tenant",
    applicationId: String = "test-app",
    name: String? = "Test User",
    roles: List<String> = emptyList(),
    permissions: List<String> = emptyList(),
    emailVerified: Boolean = true,
    mfaEnabled: Boolean = false,
    sessionId: UUID? = null,
    block: (EndUserPrincipal) -> T,
): T {
    val principal =
        EndUserPrincipal(
            userId = userId,
            email = email,
            tenantId = tenantId,
            applicationId = applicationId,
            displayName = name,
            roles = roles,
            permissions = permissions,
            emailVerified = emailVerified,
            mfaEnabled = mfaEnabled,
            sessionId = sessionId,
        )
    val previousSecurityCtx = SecurityContextHolder.getContext()
    return try {
        val tempCtx = SecurityContextHolder.createEmptyContext()
        tempCtx.authentication = EndUserAuthenticationToken(principal)
        SecurityContextHolder.setContext(tempCtx)
        EndUserContext.withPrincipal(principal) {
            block(principal)
        }
    } finally {
        SecurityContextHolder.setContext(previousSecurityCtx)
    }
}
