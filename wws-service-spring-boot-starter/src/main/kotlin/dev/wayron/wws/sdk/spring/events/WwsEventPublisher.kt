package dev.wayron.wws.sdk.spring.events

import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.context.GatewayContext
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Instant

class WwsEventPublisher(
    private val config: WwsServiceConfig,
    private val redisTemplate: StringRedisTemplate?,
    private val objectMapper: ObjectMapper,
) {
    private val log = LoggerFactory.getLogger(WwsEventPublisher::class.java)

    fun publish(
        eventType: String,
        data: Map<String, Any?> = emptyMap(),
        tenantId: String? = null,
        applicationId: String? = null,
        topicOverride: String? = null,
    ) {
        if (!config.events.enabled) {
            return
        }

        val currentCtx = GatewayContext.get()
        val resolvedTenantId = tenantId ?: currentCtx?.tenantId
        val resolvedAppId = applicationId ?: currentCtx?.applicationId
        val topic = topicOverride?.takeIf { it.isNotBlank() } ?: config.events.topic

        val payload =
            buildMap<String, Any?> {
                put("eventType", eventType)
                put("service", config.name)
                if (resolvedTenantId != null) put("tenantId", resolvedTenantId)
                if (resolvedAppId != null) put("applicationId", resolvedAppId)
                currentCtx?.correlationId?.let { put("correlationId", it) }
                put("timestamp", Instant.now().toString())
                put("data", data)
            }

        try {
            val json = objectMapper.writeValueAsString(payload)
            if (redisTemplate != null) {
                redisTemplate.convertAndSend(topic, json)
                log.debug("[WWS SDK] Published event '{}' to Redis topic '{}'", eventType, topic)
            } else {
                log.debug("[WWS SDK] StringRedisTemplate unavailable. Skipping publish for '{}'", eventType)
            }
        } catch (ex: Exception) {
            log.warn("[WWS SDK] Failed to publish event '{}' to Redis topic '{}': {}", eventType, topic, ex.message)
        }
    }
}
