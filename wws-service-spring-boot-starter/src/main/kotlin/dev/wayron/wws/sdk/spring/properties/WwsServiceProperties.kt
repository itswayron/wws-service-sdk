package dev.wayron.wws.sdk.spring.properties

import dev.wayron.wws.sdk.core.capability.CapabilityDefinition
import dev.wayron.wws.sdk.core.capability.WwsCapabilityCatalog
import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "wws.service")
class WwsServiceProperties {
    var name: String? = null
    var version: String = "1.0.0"
    var serviceKey: String? = null
    var healthEndpoint: String = "/actuator/health"
    var internalGrpcUri: String? = null
    var capabilities: Map<String, String> = emptyMap()
    var registry: RegistryProps = RegistryProps()
    var gateway: GatewayProps = GatewayProps()
    var userAuth: UserAuthProps = UserAuthProps()
    var cors: CorsProps = CorsProps()
    var events: EventsProps = EventsProps()
    var observability: ObservabilityProps = ObservabilityProps()

    class RegistryProps {
        var enabled: Boolean = true
        var grpcHost: String = "registry"
        var grpcPort: Int = 9091
        var heartbeatIntervalSeconds: Long = 15
    }

    class GatewayProps {
        var jwksUrl: String = "http://gateway:9080/.well-known/jwks.json"
        var expectedIssuer: String = "wws-gateway"
        var allowDirectHeaders: Boolean = false
    }

    class UserAuthProps {
        var enabled: Boolean = true
        var jwksUrl: String = "http://auth:9070/.well-known/jwks.json"
        var expectedIssuer: String = "wws-auth"
        var enforceContextMatch: Boolean = true
    }

    class CorsProps {
        var enabled: Boolean = true
        var allowedOrigins: List<String> =
            listOf(
                "http://localhost:3000",
                "http://localhost:3001",
                "http://localhost:5173",
                "http://platform.wws.local",
                "http://platform.wws.localhost",
                "http://platform-demo.wws.local",
                "http://platform-demo.wws.localhost",
            )
        var allowedMethods: List<String> = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
        var allowedHeaders: List<String> = listOf("*")
        var allowCredentials: Boolean = true
        var maxAgeSeconds: Long = 3600L
    }

    class EventsProps {
        var enabled: Boolean = true
        var topic: String = "wws:service:events"
    }

    class ObservabilityProps {
        var requestLoggingEnabled: Boolean = true
        var exceptionHandlerEnabled: Boolean = true
        var excludedPaths: List<String> =
            listOf(
                "/actuator",
                "/v3/api-docs",
                "/swagger-ui",
                "/.well-known",
            )
    }

    fun toServiceConfig(
        defaultApplicationName: String,
        catalogs: List<WwsCapabilityCatalog> = emptyList(),
    ): WwsServiceConfig =
        WwsServiceConfig(
            name = name?.takeIf { it.isNotBlank() } ?: defaultApplicationName,
            version = version,
            serviceKey = serviceKey?.takeIf { it.isNotBlank() } ?: System.getenv("WWS_SERVICE_KEY")?.takeIf { it.isNotBlank() },
            healthEndpoint = healthEndpoint,
            internalGrpcUri = internalGrpcUri?.takeIf { it.isNotBlank() },
            catalogs = catalogs,
            extraCapabilities = capabilities.map { (k, v) -> CapabilityDefinition(k, v) },
            registry =
                WwsServiceConfig.RegistryConfig(
                    enabled = registry.enabled,
                    grpcHost = registry.grpcHost,
                    grpcPort = registry.grpcPort,
                    heartbeatIntervalSeconds = registry.heartbeatIntervalSeconds,
                ),
            gateway =
                WwsServiceConfig.GatewaySecurityConfig(
                    jwksUrl = gateway.jwksUrl,
                    expectedIssuer = gateway.expectedIssuer,
                    allowDirectHeaders = gateway.allowDirectHeaders,
                ),
            userAuth =
                WwsServiceConfig.UserAuthConfig(
                    enabled = userAuth.enabled,
                    jwksUrl = userAuth.jwksUrl,
                    expectedIssuer = userAuth.expectedIssuer,
                    enforceContextMatch = userAuth.enforceContextMatch,
                ),
            cors =
                WwsServiceConfig.CorsConfig(
                    enabled = cors.enabled,
                    allowedOrigins = cors.allowedOrigins,
                    allowedMethods = cors.allowedMethods,
                    allowedHeaders = cors.allowedHeaders,
                    allowCredentials = cors.allowCredentials,
                    maxAgeSeconds = cors.maxAgeSeconds,
                ),
            events =
                WwsServiceConfig.EventsConfig(
                    enabled = events.enabled,
                    topic = events.topic,
                ),
            observability =
                WwsServiceConfig.ObservabilityConfig(
                    requestLoggingEnabled = observability.requestLoggingEnabled,
                    exceptionHandlerEnabled = observability.exceptionHandlerEnabled,
                    excludedPaths = observability.excludedPaths,
                ),
        )
}
