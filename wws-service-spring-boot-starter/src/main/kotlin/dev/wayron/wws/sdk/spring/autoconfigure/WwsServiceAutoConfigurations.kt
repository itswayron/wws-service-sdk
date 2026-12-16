package dev.wayron.wws.sdk.spring.autoconfigure

import dev.wayron.wws.sdk.core.capability.WwsCapabilityCatalog
import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.grpc.GatewayGrpcServerInterceptor
import dev.wayron.wws.sdk.core.jwt.EndUserTokenVerifier
import dev.wayron.wws.sdk.core.jwt.GatewayJwtValidator
import dev.wayron.wws.sdk.core.jwt.JwksEndUserTokenVerifier
import dev.wayron.wws.sdk.core.registry.RegistryControlClient
import dev.wayron.wws.sdk.spring.discovery.CapabilityDiscoveryService
import dev.wayron.wws.sdk.spring.discovery.RegistryControlLifecycle
import dev.wayron.wws.sdk.spring.events.WwsEventPublisher
import dev.wayron.wws.sdk.spring.properties.WwsServiceProperties
import dev.wayron.wws.sdk.spring.web.EndUserPrincipalArgumentResolver
import dev.wayron.wws.sdk.spring.web.GatewayAuthenticationFilter
import dev.wayron.wws.sdk.spring.web.GatewayContextArgumentResolver
import dev.wayron.wws.sdk.spring.web.UserAuthenticationFilter
import dev.wayron.wws.sdk.spring.web.WwsAuthorizationInterceptor
import dev.wayron.wws.sdk.spring.web.WwsGlobalExceptionHandler
import dev.wayron.wws.sdk.spring.web.WwsRequestLoggingFilter
import io.grpc.BindableService
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.env.Environment
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.DispatcherServlet
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import tools.jackson.databind.ObjectMapper

@AutoConfiguration
@EnableConfigurationProperties(WwsServiceProperties::class)
class WwsServiceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(WwsServiceConfig::class)
    fun defaultWwsServiceConfig(
        properties: WwsServiceProperties,
        environment: Environment,
        catalogsProvider: ObjectProvider<WwsCapabilityCatalog>,
    ): WwsServiceConfig {
        val defaultAppName = environment.getProperty("spring.application.name", "wws-service")
        return properties.toServiceConfig(defaultAppName, catalogsProvider.orderedStream().toList())
    }

    @Bean
    @ConditionalOnMissingBean(GatewayJwtValidator::class)
    fun gatewayJwtValidator(config: WwsServiceConfig): GatewayJwtValidator =
        GatewayJwtValidator(config.gateway)

    @Bean
    @ConditionalOnMissingBean(EndUserTokenVerifier::class)
    fun endUserTokenVerifier(config: WwsServiceConfig): EndUserTokenVerifier =
        JwksEndUserTokenVerifier(config.userAuth)

    @Bean
    @ConditionalOnMissingBean(RegistryControlClient::class)
    fun registryControlClient(config: WwsServiceConfig): RegistryControlClient =
        RegistryControlClient(config)

    @Bean
    @ConditionalOnMissingBean(CapabilityDiscoveryService::class)
    fun capabilityDiscoveryService(
        config: WwsServiceConfig,
        catalogsProvider: ObjectProvider<WwsCapabilityCatalog>,
        applicationContext: ApplicationContext,
    ): CapabilityDiscoveryService =
        CapabilityDiscoveryService(config, catalogsProvider, applicationContext)

    @Bean
    @ConditionalOnMissingBean(RegistryControlLifecycle::class)
    fun registryControlLifecycle(
        registryControlClient: RegistryControlClient,
        capabilityDiscoveryService: CapabilityDiscoveryService,
    ): RegistryControlLifecycle =
        RegistryControlLifecycle(registryControlClient, capabilityDiscoveryService)

    @Bean
    @ConditionalOnMissingBean(GatewayGrpcServerInterceptor::class)
    fun gatewayGrpcServerInterceptor(
        config: WwsServiceConfig,
        gatewayJwtValidator: GatewayJwtValidator,
        endUserTokenVerifierProvider: ObjectProvider<EndUserTokenVerifier>,
        grpcServicesProvider: ObjectProvider<BindableService>,
    ): GatewayGrpcServerInterceptor =
        GatewayGrpcServerInterceptor(
            config = config,
            gatewayJwtValidator = gatewayJwtValidator,
            endUserTokenVerifier = endUserTokenVerifierProvider.ifAvailable,
            services = grpcServicesProvider.orderedStream().toList(),
        )
}

@AutoConfiguration(after = [WwsServiceAutoConfiguration::class])
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(DispatcherServlet::class)
class WwsWebMvcAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(WwsRequestLoggingFilter::class)
    fun wwsRequestLoggingFilter(config: WwsServiceConfig): WwsRequestLoggingFilter =
        WwsRequestLoggingFilter(config)

    @Bean
    @ConditionalOnMissingBean(GatewayAuthenticationFilter::class)
    fun gatewayAuthenticationFilter(
        config: WwsServiceConfig,
        gatewayJwtValidator: GatewayJwtValidator,
    ): GatewayAuthenticationFilter =
        GatewayAuthenticationFilter(config, gatewayJwtValidator)

    @Bean
    @ConditionalOnMissingBean(WwsAuthorizationInterceptor::class)
    fun wwsAuthorizationInterceptor(): WwsAuthorizationInterceptor =
        WwsAuthorizationInterceptor()

    @Bean
    @ConditionalOnMissingBean(WwsGlobalExceptionHandler::class)
    @ConditionalOnProperty(
        prefix = "wws.service.observability",
        name = ["exception-handler-enabled"],
        havingValue = "true",
        matchIfMissing = true,
    )
    fun wwsGlobalExceptionHandler(): WwsGlobalExceptionHandler =
        WwsGlobalExceptionHandler()

    @Bean
    fun wwsWebMvcConfigurer(
        config: WwsServiceConfig,
        authorizationInterceptor: WwsAuthorizationInterceptor,
    ): WebMvcConfigurer =
        object : WebMvcConfigurer {
            override fun addInterceptors(registry: InterceptorRegistry) {
                val patterns = config.observability.excludedPaths.map { "$it/**" } + listOf("/swagger-ui.html", "/**/.well-known/**")
                registry
                    .addInterceptor(authorizationInterceptor)
                    .addPathPatterns("/**")
                    .excludePathPatterns(patterns)
            }

        }

    /**
     * EndUserPrincipal implements java.security.Principal, so Spring MVC's built-in
     * ServletRequestMethodArgumentResolver would otherwise capture it first. Prepend SDK resolvers.
     */
    @Bean
    fun wwsArgumentResolversPrioritizer(
        adaptersProvider: ObjectProvider<RequestMappingHandlerAdapter>,
    ): SmartInitializingSingleton =
        SmartInitializingSingleton {
            adaptersProvider.orderedStream().forEach { adapter ->
                val current = adapter.argumentResolvers ?: emptyList()
                val sdkResolvers = listOf(GatewayContextArgumentResolver(), EndUserPrincipalArgumentResolver())
                adapter.argumentResolvers =
                    sdkResolvers +
                    current.filterNot { it is GatewayContextArgumentResolver || it is EndUserPrincipalArgumentResolver }
            }
        }

    /**
     * When Spring Security is NOT on the classpath, register GatewayAuthenticationFilter directly as a Servlet filter.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingClass("org.springframework.security.web.SecurityFilterChain")
    class StandaloneServletFilterConfiguration {
        @Bean
        fun standaloneGatewayAuthFilterRegistration(
            filter: GatewayAuthenticationFilter,
        ): FilterRegistrationBean<GatewayAuthenticationFilter> =
            FilterRegistrationBean(filter).apply {
                order = Ordered.HIGHEST_PRECEDENCE + 10
            }
    }
}

@AutoConfiguration(after = [WwsServiceAutoConfiguration::class, WwsWebMvcAutoConfiguration::class])
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(SecurityFilterChain::class, HttpSecurity::class)
class WwsSecurityAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(UserAuthenticationFilter::class)
    fun userAuthenticationFilter(
        config: WwsServiceConfig,
        endUserTokenVerifier: EndUserTokenVerifier,
    ): UserAuthenticationFilter =
        UserAuthenticationFilter(config, endUserTokenVerifier)

    @Bean
    fun disableServletRegistrationForGatewayFilter(
        filter: GatewayAuthenticationFilter,
    ): FilterRegistrationBean<GatewayAuthenticationFilter> =
        FilterRegistrationBean(filter).apply { isEnabled = false }

    @Bean
    fun disableServletRegistrationForUserFilter(
        filter: UserAuthenticationFilter,
    ): FilterRegistrationBean<UserAuthenticationFilter> =
        FilterRegistrationBean(filter).apply { isEnabled = false }

    @Bean
    @ConditionalOnMissingBean(CorsConfigurationSource::class)
    fun wwsCorsConfigurationSource(config: WwsServiceConfig): CorsConfigurationSource {
        val cors = CorsConfiguration()
        cors.allowedOrigins = config.cors.allowedOrigins
        cors.allowedMethods = config.cors.allowedMethods
        cors.allowedHeaders = config.cors.allowedHeaders
        cors.allowCredentials = config.cors.allowCredentials
        cors.maxAge = config.cors.maxAgeSeconds

        val source = UrlBasedCorsConfigurationSource()
        source.registerCorsConfiguration("/**", cors)
        return source
    }

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain::class)
    fun wwsDefaultSecurityFilterChain(
        http: HttpSecurity,
        config: WwsServiceConfig,
        corsConfigurationSource: CorsConfigurationSource,
        gatewayAuthenticationFilter: GatewayAuthenticationFilter,
        userAuthenticationFilter: UserAuthenticationFilter,
    ): SecurityFilterChain {
        http
            .csrf { it.disable() }
            .apply {
                if (config.cors.enabled) {
                    cors { it.configurationSource(corsConfigurationSource) }
                } else {
                    cors { it.disable() }
                }
            }.sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { authorize ->
                authorize
                    .requestMatchers(HttpMethod.OPTIONS, "/**")
                    .permitAll()
                    // Endpoint-level Gateway & End-User enforcement is declaratively handled by @RequireGatewayPermission and @RequireEndUser
                    .anyRequest()
                    .permitAll()
            }.exceptionHandling { handling ->
                handling.authenticationEntryPoint { req, response, _ ->
                    response.status = HttpServletResponse.SC_UNAUTHORIZED
                    response.contentType = "application/json"
                    response.writer.write(
                        """{"type":"UNAUTHORIZED","message":"Authentication is required.","request":"${req.method} ${req.requestURI}","status":401,"error":"Unauthorized","details":[]}""",
                    )
                }
            }.addFilterBefore(gatewayAuthenticationFilter, AnonymousAuthenticationFilter::class.java)
            .addFilterAfter(userAuthenticationFilter, GatewayAuthenticationFilter::class.java)

        return http.build()
    }
}

@AutoConfiguration(after = [WwsServiceAutoConfiguration::class])
@ConditionalOnClass(StringRedisTemplate::class, ObjectMapper::class)
@ConditionalOnBean(ObjectMapper::class)
class WwsRedisEventsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(WwsEventPublisher::class)
    fun wwsEventPublisher(
        config: WwsServiceConfig,
        redisTemplateProvider: ObjectProvider<StringRedisTemplate>,
        objectMapper: ObjectMapper,
    ): WwsEventPublisher =
        WwsEventPublisher(
            config = config,
            redisTemplate = redisTemplateProvider.ifAvailable,
            objectMapper = objectMapper,
        )
}
