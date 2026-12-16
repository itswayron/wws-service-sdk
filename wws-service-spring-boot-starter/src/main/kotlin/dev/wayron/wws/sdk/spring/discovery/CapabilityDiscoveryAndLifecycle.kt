package dev.wayron.wws.sdk.spring.discovery

import dev.wayron.wws.sdk.core.annotation.RequireGatewayPermission
import dev.wayron.wws.sdk.core.capability.CapabilityDefinition
import dev.wayron.wws.sdk.core.capability.WwsCapabilityCatalog
import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.registry.RegistryControlClient
import io.grpc.BindableService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.ApplicationContext
import org.springframework.context.event.EventListener
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

class CapabilityDiscoveryService(
    private val config: WwsServiceConfig,
    private val catalogBeansProvider: ObjectProvider<WwsCapabilityCatalog>,
    private val applicationContext: ApplicationContext,
) {
    private val log = LoggerFactory.getLogger(CapabilityDiscoveryService::class.java)

    fun discoverCapabilities(): List<CapabilityDefinition> {
        val merged = linkedMapOf<String, CapabilityDefinition>()

        // 1. Catalogs declared in WwsServiceConfig DSL
        for (catalog in config.catalogs) {
            for (cap in catalog.allCapabilities()) {
                merged[cap.name] = cap
            }
        }

        // 2. Any WwsCapabilityCatalog registered as a Spring @Component/@Bean
        for (catalog in catalogBeansProvider.orderedStream()) {
            for (cap in catalog.allCapabilities()) {
                merged.putIfAbsent(cap.name, cap)
            }
        }

        // 3. Extra capabilities from WwsServiceConfig / properties
        for (cap in config.extraCapabilities) {
            merged[cap.name] = cap
        }

        // 4. Cross-check against @RequireGatewayPermission on Spring MVC Controllers & gRPC Services
        val endpointPermissions = scanEndpointPermissions()
        for (perm in endpointPermissions) {
            if (!merged.containsKey(perm)) {
                log.warn(
                    "[WWS SDK] Endpoint uses @RequireGatewayPermission(\"{}\") which is not listed in any WwsCapabilityCatalog. Auto-including in Registry sync.",
                    perm,
                )
                merged[perm] = CapabilityDefinition(name = perm, description = "")
            }
        }

        return merged.values.toList()
    }

    private fun scanEndpointPermissions(): Set<String> {
        val discovered = linkedSetOf<String>()

        // Scan Spring MVC HandlerMethods if WebMVC is present
        try {
            val mappings = applicationContext.getBeansOfType(RequestMappingHandlerMapping::class.java).values
            for (mapping in mappings) {
                for (handlerMethod in mapping.handlerMethods.values) {
                    handlerMethod.beanType
                        .getAnnotation(RequireGatewayPermission::class.java)
                        ?.value
                        ?.takeIf { it.isNotBlank() }
                        ?.let { discovered.add(it.trim()) }

                    handlerMethod
                        .getMethodAnnotation(RequireGatewayPermission::class.java)
                        ?.value
                        ?.takeIf { it.isNotBlank() }
                        ?.let { discovered.add(it.trim()) }
                }
            }
        } catch (_: NoClassDefFoundError) {
            // Spring MVC not present on classpath
        }

        // Scan gRPC BindableService beans if any
        val grpcServices = applicationContext.getBeansOfType(BindableService::class.java).values
        for (service in grpcServices) {
            val clazz = service.javaClass
            clazz
                .getAnnotation(RequireGatewayPermission::class.java)
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?.let { discovered.add(it.trim()) }
            for (method in clazz.methods) {
                method
                    .getAnnotation(RequireGatewayPermission::class.java)
                    ?.value
                    ?.takeIf { it.isNotBlank() }
                    ?.let { discovered.add(it.trim()) }
            }
        }

        return discovered
    }
}

class RegistryControlLifecycle(
    private val registryControlClient: RegistryControlClient,
    private val capabilityDiscoveryService: CapabilityDiscoveryService,
) : DisposableBean {
    @EventListener(ApplicationReadyEvent::class)
    fun onApplicationReady() {
        val capabilities = capabilityDiscoveryService.discoverCapabilities()
        registryControlClient.start(capabilities)
    }

    override fun destroy() {
        registryControlClient.close()
    }
}
