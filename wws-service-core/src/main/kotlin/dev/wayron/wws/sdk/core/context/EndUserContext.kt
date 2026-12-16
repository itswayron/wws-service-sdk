package dev.wayron.wws.sdk.core.context

import dev.wayron.wws.sdk.core.annotation.RequireEndUser
import dev.wayron.wws.sdk.core.exception.EmailVerificationRequiredException
import dev.wayron.wws.sdk.core.exception.ForbiddenUserException
import dev.wayron.wws.sdk.core.exception.UnauthorizedUserException
import io.grpc.Context
import kotlinx.coroutines.ThreadContextElement
import java.security.Principal
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

data class EndUserPrincipal(
    val userId: UUID,
    val email: String,
    val tenantId: String,
    val applicationId: String,
    val displayName: String? = null,
    val roles: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val emailVerified: Boolean = false,
    val mfaEnabled: Boolean = false,
    val sessionId: UUID? = null,
) : Principal {
    override fun getName(): String = userId.toString()

    val currentRefreshTokenId: UUID?
        get() = sessionId

    fun hasRole(role: String): Boolean {
        val normalized = role.removePrefix("ROLE_").trim()
        return roles.any { it.removePrefix("ROLE_").equals(normalized, ignoreCase = true) }
    }

    fun hasAnyRole(requiredRoles: Collection<String>): Boolean =
        requiredRoles.isEmpty() || requiredRoles.any { hasRole(it) }

    fun hasPermission(permission: String): Boolean =
        permissions.contains("*") || permissions.contains(permission)

    fun hasAllPermissions(requiredPermissions: Collection<String>): Boolean =
        requiredPermissions.isEmpty() || requiredPermissions.all { hasPermission(it) }
}

object EndUserContext {
    val GRPC_CONTEXT_KEY: Context.Key<EndUserPrincipal> = Context.key("wws-end-user-principal")
    private val threadLocal = ThreadLocal<EndUserPrincipal?>()

    fun set(principal: EndUserPrincipal) {
        threadLocal.set(principal)
    }

    fun get(): EndUserPrincipal? = threadLocal.get() ?: GRPC_CONTEXT_KEY.get()

    fun getRequired(): EndUserPrincipal =
        get() ?: throw UnauthorizedUserException()

    fun clear() {
        threadLocal.remove()
    }

    fun getThreadLocal(): EndUserPrincipal? = threadLocal.get()

    fun enforceRequirement(requirement: RequireEndUser): EndUserPrincipal {
        val principal = getRequired()
        if (requirement.requireEmailVerified && !principal.emailVerified) {
            throw EmailVerificationRequiredException()
        }
        if (requirement.roles.isNotEmpty() && !principal.hasAnyRole(requirement.roles.toList())) {
            throw ForbiddenUserException(
                "Authenticated user lacks required role (expected one of: ${requirement.roles.joinToString(", ")})",
            )
        }
        if (requirement.permissions.isNotEmpty() && !principal.hasAllPermissions(requirement.permissions.toList())) {
            throw ForbiddenUserException(
                "Authenticated user lacks required permission (expected: ${requirement.permissions.joinToString(", ")})",
            )
        }
        return principal
    }

    inline fun <T> withPrincipal(
        principal: EndUserPrincipal,
        block: () -> T,
    ): T {
        val previous = getThreadLocal()
        set(principal)
        return try {
            block()
        } finally {
            if (previous != null) {
                set(previous)
            } else {
                clear()
            }
        }
    }
}

class EndUserContextElement(
    private val principal: EndUserPrincipal?,
) : ThreadContextElement<EndUserPrincipal?>,
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<EndUserContextElement>

    override fun updateThreadContext(context: CoroutineContext): EndUserPrincipal? {
        val previous = EndUserContext.get()
        if (this.principal != null) {
            EndUserContext.set(this.principal)
        } else {
            EndUserContext.clear()
        }
        return previous
    }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: EndUserPrincipal?,
    ) {
        if (oldState != null) {
            EndUserContext.set(oldState)
        } else {
            EndUserContext.clear()
        }
    }
}
