package dev.wayron.wws.sdk.core.config

import dev.wayron.wws.sdk.core.capability.CapabilityDefinition
import dev.wayron.wws.sdk.core.capability.WwsCapabilityCatalog

@DslMarker
annotation class WwsConfigDsl

data class WwsServiceConfig(
    val name: String = env("WWS_SERVICE_NAME", "wws-service"),
    val version: String = env("WWS_SERVICE_VERSION", "1.0.0"),
    val serviceKey: String? = envOrNull("WWS_SERVICE_KEY"),
    val healthEndpoint: String = "/actuator/health",
    val internalGrpcUri: String? = envOrNull("WWS_INTERNAL_GRPC_URI"),
    val catalogs: List<WwsCapabilityCatalog> = emptyList(),
    val extraCapabilities: List<CapabilityDefinition> = emptyList(),
    val registry: RegistryConfig = RegistryConfig(),
    val gateway: GatewaySecurityConfig = GatewaySecurityConfig(),
    val userAuth: UserAuthConfig = UserAuthConfig(),
    val cors: CorsConfig = CorsConfig(),
    val events: EventsConfig = EventsConfig(),
    val observability: ObservabilityConfig = ObservabilityConfig(),
) {
    data class RegistryConfig(
        val enabled: Boolean = true,
        val grpcHost: String = env("REGISTRY_GRPC_HOST", "registry"),
        val grpcPort: Int = env("REGISTRY_GRPC_PORT", "9091").toIntOrNull() ?: 9091,
        val heartbeatIntervalSeconds: Long = env("WWS_HEARTBEAT_INTERVAL_SECONDS", "15").toLongOrNull() ?: 15L,
    )

    data class GatewaySecurityConfig(
        val jwksUrl: String = env("GATEWAY_JWKS_URL", "http://gateway:9080/.well-known/jwks.json"),
        val expectedIssuer: String = env("GATEWAY_EXPECTED_ISSUER", "wws-gateway"),
        val allowDirectHeaders: Boolean = env("WWS_ALLOW_DIRECT_HEADERS", "false").toBooleanStrictOrNull() ?: false,
        val jwksCacheTtlMillis: Long = 5 * 60 * 1000L,
        val jwksRefreshCooldownMillis: Long = 10_000L,
    )

    data class UserAuthConfig(
        val enabled: Boolean = true,
        val jwksUrl: String = env("AUTH_JWKS_URL", "http://auth:9070/.well-known/jwks.json"),
        val expectedIssuer: String = env("AUTH_EXPECTED_ISSUER", "wws-auth"),
        val enforceContextMatch: Boolean = true,
        val jwksCacheTtlMillis: Long = 5 * 60 * 1000L,
        val jwksRefreshCooldownMillis: Long = 10_000L,
    )

    data class CorsConfig(
        val enabled: Boolean = true,
        val allowedOrigins: List<String> =
            envOrNull("CORS_ALLOWED_ORIGINS")
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: listOf(
                    "http://localhost:3000",
                    "http://localhost:3001",
                    "http://localhost:5173",
                    "http://platform.wws.local",
                    "http://platform.wws.localhost",
                    "http://platform-demo.wws.local",
                    "http://platform-demo.wws.localhost",
                ),
        val allowedMethods: List<String> = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"),
        val allowedHeaders: List<String> = listOf("*"),
        val allowCredentials: Boolean = true,
        val maxAgeSeconds: Long = 3600L,
    )

    data class EventsConfig(
        val enabled: Boolean = true,
        val topic: String = env("WWS_EVENTS_TOPIC", "wws:service:events"),
    )

    data class ObservabilityConfig(
        val requestLoggingEnabled: Boolean = true,
        val exceptionHandlerEnabled: Boolean = true,
        val excludedPaths: List<String> =
            listOf(
                "/actuator",
                "/v3/api-docs",
                "/swagger-ui",
                "/.well-known",
            ),
    )

    companion object {
        internal fun env(
            key: String,
            default: String,
        ): String = System.getenv(key)?.takeIf { it.isNotBlank() } ?: default

        internal fun envOrNull(key: String): String? = System.getenv(key)?.takeIf { it.isNotBlank() }
    }
}

@WwsConfigDsl
class WwsServiceConfigBuilder {
    var name: String = WwsServiceConfig.env("WWS_SERVICE_NAME", "wws-service")
    var version: String = WwsServiceConfig.env("WWS_SERVICE_VERSION", "1.0.0")
    var serviceKey: String? = WwsServiceConfig.envOrNull("WWS_SERVICE_KEY")
    var healthEndpoint: String = "/actuator/health"
    var internalGrpcUri: String? = WwsServiceConfig.envOrNull("WWS_INTERNAL_GRPC_URI")

    private val catalogs = mutableListOf<WwsCapabilityCatalog>()
    private val extraCapabilities = mutableListOf<CapabilityDefinition>()

    private var registryConfig = WwsServiceConfig.RegistryConfig()
    private var gatewayConfig = WwsServiceConfig.GatewaySecurityConfig()
    private var userAuthConfig = WwsServiceConfig.UserAuthConfig()
    private var corsConfig = WwsServiceConfig.CorsConfig()
    private var eventsConfig = WwsServiceConfig.EventsConfig()
    private var observabilityConfig = WwsServiceConfig.ObservabilityConfig()

    fun capabilities(vararg capabilityCatalogs: WwsCapabilityCatalog) {
        catalogs.addAll(capabilityCatalogs)
    }

    fun capability(
        name: String,
        description: String,
    ) {
        extraCapabilities.add(CapabilityDefinition(name, description))
    }

    fun registry(block: RegistryBuilder.() -> Unit) {
        registryConfig = RegistryBuilder(registryConfig).apply(block).build()
    }

    fun gateway(block: GatewayBuilder.() -> Unit) {
        gatewayConfig = GatewayBuilder(gatewayConfig).apply(block).build()
    }

    fun userAuth(block: UserAuthBuilder.() -> Unit) {
        userAuthConfig = UserAuthBuilder(userAuthConfig).apply(block).build()
    }

    fun cors(block: CorsBuilder.() -> Unit) {
        corsConfig = CorsBuilder(corsConfig).apply(block).build()
    }

    fun events(block: EventsBuilder.() -> Unit) {
        eventsConfig = EventsBuilder(eventsConfig).apply(block).build()
    }

    fun observability(block: ObservabilityBuilder.() -> Unit) {
        observabilityConfig = ObservabilityBuilder(observabilityConfig).apply(block).build()
    }

    fun build(): WwsServiceConfig =
        WwsServiceConfig(
            name = name,
            version = version,
            serviceKey = serviceKey?.takeIf { it.isNotBlank() },
            healthEndpoint = healthEndpoint,
            internalGrpcUri = internalGrpcUri?.takeIf { it.isNotBlank() },
            catalogs = catalogs.toList(),
            extraCapabilities = extraCapabilities.toList(),
            registry = registryConfig,
            gateway = gatewayConfig,
            userAuth = userAuthConfig,
            cors = corsConfig,
            events = eventsConfig,
            observability = observabilityConfig,
        )

    @WwsConfigDsl
    class RegistryBuilder(base: WwsServiceConfig.RegistryConfig) {
        var enabled: Boolean = base.enabled
        var grpcHost: String = base.grpcHost
        var grpcPort: Int = base.grpcPort
        var heartbeatIntervalSeconds: Long = base.heartbeatIntervalSeconds

        fun build() =
            WwsServiceConfig.RegistryConfig(
                enabled = enabled,
                grpcHost = grpcHost,
                grpcPort = grpcPort,
                heartbeatIntervalSeconds = heartbeatIntervalSeconds,
            )
    }

    @WwsConfigDsl
    class GatewayBuilder(base: WwsServiceConfig.GatewaySecurityConfig) {
        var jwksUrl: String = base.jwksUrl
        var expectedIssuer: String = base.expectedIssuer
        var allowDirectHeaders: Boolean = base.allowDirectHeaders
        var jwksCacheTtlMillis: Long = base.jwksCacheTtlMillis
        var jwksRefreshCooldownMillis: Long = base.jwksRefreshCooldownMillis

        fun build() =
            WwsServiceConfig.GatewaySecurityConfig(
                jwksUrl = jwksUrl,
                expectedIssuer = expectedIssuer,
                allowDirectHeaders = allowDirectHeaders,
                jwksCacheTtlMillis = jwksCacheTtlMillis,
                jwksRefreshCooldownMillis = jwksRefreshCooldownMillis,
            )
    }

    @WwsConfigDsl
    class UserAuthBuilder(base: WwsServiceConfig.UserAuthConfig) {
        var enabled: Boolean = base.enabled
        var jwksUrl: String = base.jwksUrl
        var expectedIssuer: String = base.expectedIssuer
        var enforceContextMatch: Boolean = base.enforceContextMatch
        var jwksCacheTtlMillis: Long = base.jwksCacheTtlMillis
        var jwksRefreshCooldownMillis: Long = base.jwksRefreshCooldownMillis

        fun build() =
            WwsServiceConfig.UserAuthConfig(
                enabled = enabled,
                jwksUrl = jwksUrl,
                expectedIssuer = expectedIssuer,
                enforceContextMatch = enforceContextMatch,
                jwksCacheTtlMillis = jwksCacheTtlMillis,
                jwksRefreshCooldownMillis = jwksRefreshCooldownMillis,
            )
    }

    @WwsConfigDsl
    class CorsBuilder(base: WwsServiceConfig.CorsConfig) {
        var enabled: Boolean = base.enabled
        var allowedOrigins: List<String> = base.allowedOrigins
        var allowedMethods: List<String> = base.allowedMethods
        var allowedHeaders: List<String> = base.allowedHeaders
        var allowCredentials: Boolean = base.allowCredentials
        var maxAgeSeconds: Long = base.maxAgeSeconds

        fun build() =
            WwsServiceConfig.CorsConfig(
                enabled = enabled,
                allowedOrigins = allowedOrigins,
                allowedMethods = allowedMethods,
                allowedHeaders = allowedHeaders,
                allowCredentials = allowCredentials,
                maxAgeSeconds = maxAgeSeconds,
            )
    }

    @WwsConfigDsl
    class EventsBuilder(base: WwsServiceConfig.EventsConfig) {
        var enabled: Boolean = base.enabled
        var topic: String = base.topic

        fun build() =
            WwsServiceConfig.EventsConfig(
                enabled = enabled,
                topic = topic,
            )
    }

    @WwsConfigDsl
    class ObservabilityBuilder(base: WwsServiceConfig.ObservabilityConfig) {
        var requestLoggingEnabled: Boolean = base.requestLoggingEnabled
        var exceptionHandlerEnabled: Boolean = base.exceptionHandlerEnabled
        var excludedPaths: List<String> = base.excludedPaths

        fun build() =
            WwsServiceConfig.ObservabilityConfig(
                requestLoggingEnabled = requestLoggingEnabled,
                exceptionHandlerEnabled = exceptionHandlerEnabled,
                excludedPaths = excludedPaths,
            )
    }
}

fun wwsServiceConfig(block: WwsServiceConfigBuilder.() -> Unit): WwsServiceConfig =
    WwsServiceConfigBuilder().apply(block).build()
