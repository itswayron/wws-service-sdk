package dev.wayron.wws.sdk.core.context

import dev.wayron.wws.sdk.core.capability.WwsCapability
import dev.wayron.wws.sdk.core.exception.ForbiddenGatewayPermissionException
import dev.wayron.wws.sdk.core.exception.UnauthorizedGatewayException
import io.grpc.Context
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

data class GatewayContext(
    val tenantId: String,
    val applicationId: String,
    val applicationName: String? = null,
    val permissions: List<String> = emptyList(),
    val correlationId: String? = null,
    val rawToken: String? = null,
) {
    fun hasPermission(capability: WwsCapability): Boolean = hasPermission(capability.name)

    fun hasPermission(permission: String): Boolean {
        val target = permission.trim()
        if (target.isEmpty()) return true
        if (permissions.contains("*") || permissions.contains(target)) return true

        val prefix = target.substringBefore(':', "")
        if (prefix.isNotEmpty() && (permissions.contains("$prefix:*") || permissions.contains("$prefix:admin"))) {
            return true
        }

        // Support hierarchical wildcards (e.g., "mail:templates:*" matches "mail:templates:write")
        val segments = target.split(':')
        if (segments.size > 2) {
            var currentPrefix = segments[0]
            for (i in 1 until segments.size - 1) {
                currentPrefix = "$currentPrefix:${segments[i]}"
                if (permissions.contains("$currentPrefix:*")) {
                    return true
                }
            }
        }
        return false
    }

    fun requirePermission(capability: WwsCapability) {
        requirePermission(capability.name)
    }

    fun requirePermission(permission: String) {
        if (!hasPermission(permission)) {
            throw ForbiddenGatewayPermissionException(
                "Application lacks required permission '$permission'",
            )
        }
    }

    fun asCoroutineContext(): CoroutineContext = GatewayContextElement(this)

    companion object {
        val GRPC_CONTEXT_KEY: Context.Key<GatewayContext> = Context.key("wws-gateway-context")
        private val threadLocal = ThreadLocal<GatewayContext?>()

        fun set(context: GatewayContext) {
            threadLocal.set(context)
        }

        fun get(): GatewayContext? = threadLocal.get() ?: GRPC_CONTEXT_KEY.get()

        fun getRequired(): GatewayContext =
            get() ?: throw UnauthorizedGatewayException(
                "Missing or invalid WWS Gateway authentication context",
            )

        fun clear() {
            threadLocal.remove()
        }

        fun getThreadLocal(): GatewayContext? = threadLocal.get()

        inline fun <T> withContext(
            context: GatewayContext,
            block: () -> T,
        ): T {
            val previous = getThreadLocal()
            set(context)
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
}

class GatewayContextElement(
    private val context: GatewayContext?,
) : ThreadContextElement<GatewayContext?>,
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<GatewayContextElement>

    override fun updateThreadContext(context: CoroutineContext): GatewayContext? {
        val previous = GatewayContext.get()
        if (this.context != null) {
            GatewayContext.set(this.context)
        } else {
            GatewayContext.clear()
        }
        return previous
    }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: GatewayContext?,
    ) {
        if (oldState != null) {
            GatewayContext.set(oldState)
        } else {
            GatewayContext.clear()
        }
    }
}
