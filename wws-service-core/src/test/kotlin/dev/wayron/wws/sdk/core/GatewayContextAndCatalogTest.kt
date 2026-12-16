package dev.wayron.wws.sdk.core

import dev.wayron.wws.sdk.core.annotation.RequireEndUser
import dev.wayron.wws.sdk.core.capability.WwsCapabilityCatalog
import dev.wayron.wws.sdk.core.config.wwsServiceConfig
import dev.wayron.wws.sdk.core.context.EndUserContext
import dev.wayron.wws.sdk.core.context.EndUserPrincipal
import dev.wayron.wws.sdk.core.context.GatewayContext
import dev.wayron.wws.sdk.core.exception.EmailVerificationRequiredException
import dev.wayron.wws.sdk.core.exception.ForbiddenGatewayPermissionException
import dev.wayron.wws.sdk.core.exception.ForbiddenUserException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GatewayContextAndCatalogTest {
    object SampleMailCapabilities : WwsCapabilityCatalog(prefix = "mail") {
        const val SEND = "mail:send"
        const val TEMPLATES_WRITE = "mail:templates:write"

        init {
            register(SEND, "Send transactional emails")
            register(TEMPLATES_WRITE, "Manage templates")
        }
    }

    @AfterEach
    fun cleanup() {
        GatewayContext.clear()
        EndUserContext.clear()
    }

    @Test
    fun `WwsCapabilityCatalog includes registered capabilities and automatic wildcards`() {
        val all = SampleMailCapabilities.allCapabilities()
        assertEquals(4, all.size)
        assertEquals(listOf("mail:send", "mail:templates:write", "mail:admin", "mail:*"), all.map { it.name })
    }

    @Test
    fun `WwsServiceConfig DSL constructs immutable typed configuration`() {
        val cfg =
            wwsServiceConfig {
                name = "wws-mail"
                version = "2.1.0"
                serviceKey = "wws_srv_12345678_secret"
                capabilities(SampleMailCapabilities)
                capability("mail:webhooks", "Webhook events")
                registry {
                    grpcHost = "registry.internal"
                    grpcPort = 9099
                }
                gateway {
                    allowDirectHeaders = false
                }
            }

        assertEquals("wws-mail", cfg.name)
        assertEquals("2.1.0", cfg.version)
        assertEquals("registry.internal", cfg.registry.grpcHost)
        assertEquals(9099, cfg.registry.grpcPort)
        assertEquals(1, cfg.catalogs.size)
        assertEquals(1, cfg.extraCapabilities.size)
        assertFalse(cfg.gateway.allowDirectHeaders)
    }

    @Test
    fun `GatewayContext dynamically matches exact, service admin, service star, and hierarchical star`() {
        val exactCtx = GatewayContext("t1", "a1", permissions = listOf("mail:send"))
        assertTrue(exactCtx.hasPermission("mail:send"))
        assertFalse(exactCtx.hasPermission("mail:templates:write"))
        assertFailsWith<ForbiddenGatewayPermissionException> {
            exactCtx.requirePermission("mail:templates:write")
        }

        val adminCtx = GatewayContext("t1", "a1", permissions = listOf("mail:admin"))
        assertTrue(adminCtx.hasPermission("mail:send"))
        assertTrue(adminCtx.hasPermission("mail:templates:write"))
        assertFalse(adminCtx.hasPermission("files:upload"))

        val subStarCtx = GatewayContext("t1", "a1", permissions = listOf("mail:templates:*"))
        assertTrue(subStarCtx.hasPermission("mail:templates:write"))
        assertFalse(subStarCtx.hasPermission("mail:send"))
    }

    @Test
    fun `GatewayContext propagates across coroutine dispatcher switches`() =
        runBlocking {
            val ctx = GatewayContext("tenant-co", "app-co", permissions = listOf("mail:*"))
            withContext(Dispatchers.Default + ctx.asCoroutineContext()) {
                assertEquals("tenant-co", GatewayContext.getRequired().tenantId)
            }
            assertNull(GatewayContext.get())
        }

    @Test
    fun `EndUserContext enforces roles, permissions, and email verification`() {
        val unverifiedUser =
            EndUserPrincipal(
                userId = UUID.randomUUID(),
                email = "dev@wayron.dev",
                tenantId = "t1",
                applicationId = "a1",
                roles = listOf("editor"),
                permissions = listOf("posts:write"),
                emailVerified = false,
            )

        EndUserContext.withPrincipal(unverifiedUser) {
            assertFailsWith<EmailVerificationRequiredException> {
                EndUserContext.enforceRequirement(RequireEndUser(requireEmailVerified = true))
            }
            assertFailsWith<ForbiddenUserException> {
                EndUserContext.enforceRequirement(RequireEndUser(roles = arrayOf("admin")))
            }
            val ok = EndUserContext.enforceRequirement(RequireEndUser(roles = arrayOf("editor"), permissions = arrayOf("posts:write")))
            assertEquals("dev@wayron.dev", ok.email)
        }
    }
}
