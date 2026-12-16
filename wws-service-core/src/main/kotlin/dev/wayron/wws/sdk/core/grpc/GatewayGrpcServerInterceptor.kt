package dev.wayron.wws.sdk.core.grpc

import dev.wayron.wws.sdk.core.annotation.RequireEndUser
import dev.wayron.wws.sdk.core.annotation.RequireGatewayPermission
import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.context.EndUserContext
import dev.wayron.wws.sdk.core.context.EndUserPrincipal
import dev.wayron.wws.sdk.core.context.GatewayContext
import dev.wayron.wws.sdk.core.exception.ApiException
import dev.wayron.wws.sdk.core.exception.CrossTenantTokenException
import dev.wayron.wws.sdk.core.jwt.EndUserTokenVerifier
import dev.wayron.wws.sdk.core.jwt.GatewayJwtValidator
import io.grpc.BindableService
import io.grpc.Context
import io.grpc.Contexts
import io.grpc.ForwardingServerCallListener
import io.grpc.Metadata
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.Status
import org.slf4j.LoggerFactory

object GrpcStatusMapper {
    fun toGrpcStatus(ex: Throwable): Status =
        when (ex) {
            is ApiException -> mapStatusCode(ex.statusCode).withDescription("${ex.type.code}: ${ex.apiMessage}")
            is IllegalArgumentException -> Status.INVALID_ARGUMENT.withDescription(ex.message)
            else -> Status.INTERNAL.withDescription(ex.message ?: "Internal server error")
        }

    fun mapStatusCode(httpStatusCode: Int): Status =
        when (httpStatusCode) {
            400, 422 -> Status.INVALID_ARGUMENT
            401 -> Status.UNAUTHENTICATED
            403 -> Status.PERMISSION_DENIED
            404 -> Status.NOT_FOUND
            409 -> Status.ALREADY_EXISTS
            423 -> Status.FAILED_PRECONDITION
            429 -> Status.RESOURCE_EXHAUSTED
            503 -> Status.UNAVAILABLE
            504 -> Status.DEADLINE_EXCEEDED
            else -> if (httpStatusCode in 400..499) Status.FAILED_PRECONDITION else Status.INTERNAL
        }
}

class GatewayGrpcServerInterceptor(
    private val config: WwsServiceConfig,
    private val gatewayJwtValidator: GatewayJwtValidator,
    private val endUserTokenVerifier: EndUserTokenVerifier? = null,
    services: List<BindableService> = emptyList(),
) : ServerInterceptor {
    private val log = LoggerFactory.getLogger(GatewayGrpcServerInterceptor::class.java)

    private data class MethodSecurityRule(
        val requiredGatewayPermission: String?,
        val requiredEndUser: RequireEndUser?,
    )

    private val methodRules: Map<String, MethodSecurityRule> = buildMethodRules(services)

    override fun <ReqT : Any?, RespT : Any?> interceptCall(
        call: ServerCall<ReqT, RespT>,
        headers: Metadata,
        next: ServerCallHandler<ReqT, RespT>,
    ): ServerCall.Listener<ReqT> {
        return try {
            val internalHeader = headers.get(INTERNAL_JWT_KEY)?.trim()
            val authHeader = headers.get(AUTHORIZATION_KEY)?.trim()
            val userTokenHeader = headers.get(USER_TOKEN_KEY)?.trim()

            val gatewayRawToken =
                when {
                    !internalHeader.isNullOrBlank() -> stripBearer(internalHeader)
                    !authHeader.isNullOrBlank() -> stripBearer(authHeader)
                    else -> null
                }

            var gatewayContext = gatewayRawToken?.let { gatewayJwtValidator.validateAndExtractContext(it) }
            val gatewayConsumedAuthHeader = internalHeader.isNullOrBlank() && gatewayContext != null

            if (gatewayContext == null && config.gateway.allowDirectHeaders) {
                val directTenant = headers.get(DIRECT_TENANT_KEY)
                val directApp = headers.get(DIRECT_APP_KEY)
                if (!directTenant.isNullOrBlank() && !directApp.isNullOrBlank()) {
                    val directPerms =
                        headers
                            .get(DIRECT_PERMS_KEY)
                            ?.split(",")
                            ?.map { it.trim() }
                            ?.filter { it.isNotEmpty() }
                            ?: listOf("*")
                    gatewayContext =
                        GatewayContext(
                            tenantId = directTenant,
                            applicationId = directApp,
                            permissions = directPerms,
                            correlationId = headers.get(REQUEST_ID_KEY),
                        )
                }
            }

            var endUserPrincipal: EndUserPrincipal? = null
            if (config.userAuth.enabled && endUserTokenVerifier != null) {
                val candidateUserToken =
                    when {
                        !userTokenHeader.isNullOrBlank() -> stripBearer(userTokenHeader)
                        !gatewayConsumedAuthHeader && !authHeader.isNullOrBlank() -> stripBearer(authHeader)
                        else -> null
                    }

                if (!candidateUserToken.isNullOrBlank() && candidateUserToken != gatewayContext?.rawToken) {
                    try {
                        val verified = endUserTokenVerifier.verify(candidateUserToken)
                        if (gatewayContext != null && config.userAuth.enforceContextMatch) {
                            if (verified.tenantId != gatewayContext.tenantId ||
                                verified.applicationId != gatewayContext.applicationId
                            ) {
                                throw CrossTenantTokenException()
                            }
                        }
                        endUserPrincipal = verified
                    } catch (ex: CrossTenantTokenException) {
                        throw ex
                    } catch (ex: Exception) {
                        log.debug("gRPC metadata token is not a valid End-User token: {}", ex.message)
                    }
                }
            }

            val fullMethodName = call.methodDescriptor.fullMethodName
            val rule = methodRules[fullMethodName]
            if (rule?.requiredGatewayPermission != null) {
                val ctx =
                    gatewayContext
                        ?: throw dev.wayron.wws.sdk.core.exception.UnauthorizedGatewayException()
                ctx.requirePermission(rule.requiredGatewayPermission)
            }
            if (rule?.requiredEndUser != null) {
                val user =
                    endUserPrincipal
                        ?: throw dev.wayron.wws.sdk.core.exception.UnauthorizedUserException()
                EndUserContext.withPrincipal(user) {
                    EndUserContext.enforceRequirement(rule.requiredEndUser)
                }
            }

            var grpcCtx = Context.current()
            if (gatewayContext != null) {
                grpcCtx = grpcCtx.withValue(GatewayContext.GRPC_CONTEXT_KEY, gatewayContext)
            }
            if (endUserPrincipal != null) {
                grpcCtx = grpcCtx.withValue(EndUserContext.GRPC_CONTEXT_KEY, endUserPrincipal)
            }

            val delegateListener = Contexts.interceptCall(grpcCtx, call, headers, next)
            object : ForwardingServerCallListener.SimpleForwardingServerCallListener<ReqT>(delegateListener) {
                override fun onHalfClose() {
                    try {
                        super.onHalfClose()
                    } catch (ex: ApiException) {
                        call.close(GrpcStatusMapper.toGrpcStatus(ex), Metadata())
                    }
                }
            }
        } catch (ex: ApiException) {
            call.close(GrpcStatusMapper.toGrpcStatus(ex), Metadata())
            object : ServerCall.Listener<ReqT>() {}
        }
    }

    private fun stripBearer(value: String): String =
        if (value.startsWith("Bearer ", ignoreCase = true)) value.substring(7).trim() else value.trim()

    companion object {
        val INTERNAL_JWT_KEY: Metadata.Key<String> =
            Metadata.Key.of("x-wws-internal-jwt", Metadata.ASCII_STRING_MARSHALLER)
        val AUTHORIZATION_KEY: Metadata.Key<String> =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)
        val USER_TOKEN_KEY: Metadata.Key<String> =
            Metadata.Key.of("x-user-token", Metadata.ASCII_STRING_MARSHALLER)
        val REQUEST_ID_KEY: Metadata.Key<String> =
            Metadata.Key.of("x-request-id", Metadata.ASCII_STRING_MARSHALLER)
        val DIRECT_TENANT_KEY: Metadata.Key<String> =
            Metadata.Key.of("x-tenant-id", Metadata.ASCII_STRING_MARSHALLER)
        val DIRECT_APP_KEY: Metadata.Key<String> =
            Metadata.Key.of("x-application-id", Metadata.ASCII_STRING_MARSHALLER)
        val DIRECT_PERMS_KEY: Metadata.Key<String> =
            Metadata.Key.of("x-wws-permissions", Metadata.ASCII_STRING_MARSHALLER)

        private fun buildMethodRules(services: List<BindableService>): Map<String, MethodSecurityRule> {
            if (services.isEmpty()) return emptyMap()
            val rules = mutableMapOf<String, MethodSecurityRule>()
            for (service in services) {
                val serviceClass = service.javaClass
                val classPerm = serviceClass.getAnnotation(RequireGatewayPermission::class.java)?.value
                val classEndUser = serviceClass.getAnnotation(RequireEndUser::class.java)
                val definition = service.bindService()
                val serviceName = definition.serviceDescriptor.name

                for (method in serviceClass.methods) {
                    val methodPerm = method.getAnnotation(RequireGatewayPermission::class.java)?.value ?: classPerm
                    val methodEndUser = method.getAnnotation(RequireEndUser::class.java) ?: classEndUser
                    if (methodPerm != null || methodEndUser != null) {
                        // gRPC method names use PascalCase while Kotlin/Java methods use camelCase
                        val pascalMethod = method.name.replaceFirstChar { it.uppercaseChar() }
                        val fullGrpcMethod = "$serviceName/$pascalMethod"
                        rules[fullGrpcMethod] = MethodSecurityRule(methodPerm, methodEndUser)
                    }
                }
            }
            return rules
        }
    }
}
