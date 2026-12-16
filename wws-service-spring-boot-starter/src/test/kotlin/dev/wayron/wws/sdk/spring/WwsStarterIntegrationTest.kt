package dev.wayron.wws.sdk.spring

import dev.wayron.wws.sdk.core.annotation.RequireEndUser
import dev.wayron.wws.sdk.core.annotation.RequireGatewayPermission
import dev.wayron.wws.sdk.core.capability.WwsCapabilityCatalog
import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.config.wwsServiceConfig
import dev.wayron.wws.sdk.core.context.EndUserPrincipal
import dev.wayron.wws.sdk.core.context.GatewayContext
import dev.wayron.wws.sdk.core.exception.ApiException
import dev.wayron.wws.sdk.core.exception.ApiStatus
import dev.wayron.wws.sdk.core.exception.type.ExceptionType
import dev.wayron.wws.sdk.core.jwt.EndUserTokenVerifier
import dev.wayron.wws.sdk.core.jwt.GatewayJwtValidator
import dev.wayron.wws.sdk.spring.autoconfigure.WwsSecurityAutoConfiguration
import dev.wayron.wws.sdk.spring.autoconfigure.WwsServiceAutoConfiguration
import dev.wayron.wws.sdk.spring.autoconfigure.WwsWebMvcAutoConfiguration
import dev.wayron.wws.sdk.spring.discovery.CapabilityDiscoveryService
import dev.wayron.wws.sdk.test.WwsTestJwtFactory
import dev.wayron.wws.sdk.test.withWwsGateway
import dev.wayron.wws.sdk.test.withWwsUser
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.WebApplicationContext
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@SpringBootTest(
    classes = [WwsStarterIntegrationTest.TestApp::class],
    properties = ["spring.autoconfigure.exclude=org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration"],
)
class WwsStarterIntegrationTest {
    object DemoMailCapabilities : WwsCapabilityCatalog(prefix = "mail") {
        const val SEND = "mail:send"
        const val INBOX_READ = "mail:inbox:read"

        init {
            register(SEND, "Send transactional email")
            register(INBOX_READ, "Read user inbox")
        }
    }

    sealed interface DemoExceptionType : ExceptionType {
        data object QuotaReached : DemoExceptionType {
            override val code = "MAIL_QUOTA_REACHED"
            override val defaultMessage = "Quota reached."
        }
    }

    class DemoQuotaException(limit: Int) : ApiException(
        type = DemoExceptionType.QuotaReached,
        status = ApiStatus.TOO_MANY_REQUESTS,
        properties = mapOf("dailyLimit" to limit),
    )

    data class SendReq(
        @field:NotBlank
        @field:Email
        val to: String,
    )

    @RestController
    @RequestMapping("/v1/demo")
    class DemoController {
        @GetMapping("/public")
        fun publicStatus() = mapOf("ok" to true)

        @PostMapping("/send")
        @RequireGatewayPermission(DemoMailCapabilities.SEND)
        fun send(
            ctx: GatewayContext,
            @Valid @RequestBody req: SendReq,
        ) = mapOf("tenantId" to ctx.tenantId, "appId" to ctx.applicationId, "to" to req.to)

        @GetMapping("/inbox")
        @RequireGatewayPermission(DemoMailCapabilities.INBOX_READ)
        @RequireEndUser(roles = ["member"], requireEmailVerified = true)
        fun inbox(
            ctx: GatewayContext,
            user: EndUserPrincipal,
        ) = mapOf("tenantId" to ctx.tenantId, "email" to user.email)

        @GetMapping("/quota-error")
        fun quotaError(): Map<String, Any> {
            throw DemoQuotaException(500)
        }
    }

    @SpringBootApplication
    class TestApp {
        @Bean
        fun demoController() = DemoController()

        @Bean
        fun wwsServiceConfig(): WwsServiceConfig =
            wwsServiceConfig {
                name = "wws-demo-mail"
                version = "1.0.0"
                capabilities(DemoMailCapabilities)
                registry {
                    enabled = false
                }
            }

        @Bean
        fun gatewayJwtValidator(): GatewayJwtValidator = WwsTestJwtFactory.gatewayJwtValidator()

        @Bean
        fun endUserTokenVerifier(): EndUserTokenVerifier = WwsTestJwtFactory.endUserTokenVerifier()
    }

    @Autowired
    private lateinit var webApplicationContext: WebApplicationContext

    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var discoveryService: CapabilityDiscoveryService

    @BeforeEach
    fun setUpMockMvc() {
        mockMvc =
            MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply<DefaultMockMvcBuilder>(springSecurity())
                .build()
    }

    @Test
    fun `CapabilityDiscoveryService discovers catalog capabilities plus wildcards`() {
        val caps = discoveryService.discoverCapabilities()
        val names = caps.map { it.name }
        assertEquals(4, names.size)
        assertTrue(names.containsAll(listOf("mail:send", "mail:inbox:read", "mail:admin", "mail:*")))
    }

    @Test
    fun `public opt-in endpoint works without gateway token`() {
        mockMvc
            .get("/v1/demo/public")
            .andExpect {
                status { isOk() }
                jsonPath("$.ok") { value(true) }
            }
    }

    @Test
    fun `protected endpoint validates X-WWS-Internal-JWT and preserves Authorization for End-User JWT`() {
        val gwJwt =
            WwsTestJwtFactory.createGatewayToken(
                tenantId = "ten-prod",
                applicationId = "app-prod",
                permissions = listOf("mail:inbox:read"),
            )
        val userJwt =
            WwsTestJwtFactory.createEndUserToken(
                email = "wayron@wayron.dev",
                tenantId = "ten-prod",
                applicationId = "app-prod",
                roles = listOf("member"),
                emailVerified = true,
            )

        mockMvc
            .get("/v1/demo/inbox") {
                header("X-WWS-Internal-JWT", gwJwt)
                header("Authorization", "Bearer $userJwt")
            }.andExpect {
                status { isOk() }
                jsonPath("$.tenantId") { value("ten-prod") }
                jsonPath("$.email") { value("wayron@wayron.dev") }
            }
    }

    @Test
    fun `rejects cross-tenant End-User JWT with 403 CROSS_TENANT_TOKEN_MISMATCH ApiError`() {
        val gwJwt =
            WwsTestJwtFactory.createGatewayToken(
                tenantId = "ten-A",
                applicationId = "app-A",
                permissions = listOf("mail:*"),
            )
        val wrongAppUserJwt =
            WwsTestJwtFactory.createEndUserToken(
                email = "intruder@wayron.dev",
                tenantId = "ten-A",
                applicationId = "app-B",
                roles = listOf("member"),
                emailVerified = true,
            )

        mockMvc
            .get("/v1/demo/inbox") {
                header("X-WWS-Internal-JWT", gwJwt)
                header("Authorization", "Bearer $wrongAppUserJwt")
            }.andExpect {
                status { isForbidden() }
                jsonPath("$.type") { value("CROSS_TENANT_TOKEN_MISMATCH") }
                jsonPath("$.status") { value(403) }
                jsonPath("$.request") { value("GET /v1/demo/inbox") }
            }
    }

    @Test
    fun `MockMvc test helpers inject GatewayContext and EndUserPrincipal seamlessly`() {
        mockMvc
            .post("/v1/demo/send") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"to":"client@wayron.dev"}"""
                withWwsGateway(tenantId = "t-mock", applicationId = "a-mock", permissions = listOf("mail:send"))
            }.andExpect {
                status { isOk() }
                jsonPath("$.tenantId") { value("t-mock") }
                jsonPath("$.to") { value("client@wayron.dev") }
            }

        mockMvc
            .get("/v1/demo/inbox") {
                withWwsGateway(tenantId = "t-mock", applicationId = "a-mock", permissions = listOf("mail:inbox:read"))
                withWwsUser(email = "mock@wayron.dev", tenantId = "t-mock", applicationId = "a-mock", roles = listOf("member"))
            }.andExpect {
                status { isOk() }
                jsonPath("$.email") { value("mock@wayron.dev") }
            }
    }

    @Test
    fun `WwsGlobalExceptionHandler formats ApiError in alfa style including validation details and extra properties`() {
        mockMvc
            .post("/v1/demo/send") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"to":"invalid-email"}"""
                withWwsGateway(permissions = listOf("mail:send"))
            }.andExpect {
                status { isBadRequest() }
                jsonPath("$.type") { value("VALIDATION_FAILED") }
                jsonPath("$.request") { value("POST /v1/demo/send") }
                jsonPath("$.details[0]") { exists() }
            }

        mockMvc
            .get("/v1/demo/quota-error")
            .andExpect {
                status { isTooManyRequests() }
                jsonPath("$.type") { value("MAIL_QUOTA_REACHED") }
                jsonPath("$.dailyLimit") { value(500) }
                jsonPath("$.request") { value("GET /v1/demo/quota-error") }
            }
    }
}
