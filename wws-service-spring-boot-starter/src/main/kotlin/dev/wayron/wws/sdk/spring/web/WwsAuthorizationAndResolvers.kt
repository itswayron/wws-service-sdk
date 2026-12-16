package dev.wayron.wws.sdk.spring.web

import dev.wayron.wws.sdk.core.annotation.RequireEndUser
import dev.wayron.wws.sdk.core.annotation.RequireGatewayPermission
import dev.wayron.wws.sdk.core.context.EndUserContext
import dev.wayron.wws.sdk.core.context.EndUserPrincipal
import dev.wayron.wws.sdk.core.context.GatewayContext
import dev.wayron.wws.sdk.core.exception.ApiException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.core.MethodParameter
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.HandlerMethod
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.servlet.HandlerInterceptor
import kotlin.reflect.jvm.kotlinFunction

class WwsAuthorizationInterceptor : HandlerInterceptor {
    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any,
    ): Boolean {
        if (handler !is HandlerMethod) {
            return true
        }

        val methodGatewayPerm = handler.getMethodAnnotation(RequireGatewayPermission::class.java)
        val classGatewayPerm = handler.beanType.getAnnotation(RequireGatewayPermission::class.java)
        val requiredGatewayPermission = methodGatewayPerm?.value ?: classGatewayPerm?.value

        if (requiredGatewayPermission != null) {
            val context = GatewayContext.getRequired()
            context.requirePermission(requiredGatewayPermission)
        }

        val methodEndUser = handler.getMethodAnnotation(RequireEndUser::class.java)
        val classEndUser = handler.beanType.getAnnotation(RequireEndUser::class.java)
        val requiredEndUser = methodEndUser ?: classEndUser

        if (requiredEndUser != null) {
            val authError = request.getAttribute(UserAuthenticationFilter.ATTR_END_USER_AUTH_ERROR) as? ApiException
            if (authError != null) {
                throw authError
            }
            syncPrincipalFromSecurityContextIfAbsent()
            EndUserContext.enforceRequirement(requiredEndUser)
        }

        return true
    }

    companion object {
        internal fun syncPrincipalFromSecurityContextIfAbsent() {
            if (EndUserContext.get() == null) {
                val springPrincipal = SecurityContextHolder.getContext().authentication?.principal
                if (springPrincipal is EndUserPrincipal) {
                    EndUserContext.set(springPrincipal)
                }
            }
        }
    }
}

class GatewayContextArgumentResolver : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean =
        GatewayContext::class.java.isAssignableFrom(parameter.parameterType)

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): Any? =
        if (isNullableKotlinParameter(parameter)) {
            GatewayContext.get()
        } else {
            GatewayContext.getRequired()
        }
}

class EndUserPrincipalArgumentResolver : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean =
        EndUserPrincipal::class.java.isAssignableFrom(parameter.parameterType)

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): Any? {
        val servletRequest = webRequest.getNativeRequest(HttpServletRequest::class.java)
        val authError = servletRequest?.getAttribute(UserAuthenticationFilter.ATTR_END_USER_AUTH_ERROR) as? ApiException
        if (authError != null && !isNullableKotlinParameter(parameter)) {
            throw authError
        }

        WwsAuthorizationInterceptor.syncPrincipalFromSecurityContextIfAbsent()
        return if (isNullableKotlinParameter(parameter)) {
            EndUserContext.get()
        } else {
            EndUserContext.getRequired()
        }
    }
}

private fun isNullableKotlinParameter(parameter: MethodParameter): Boolean {
    val kFunc = parameter.method?.kotlinFunction ?: return parameter.isOptional
    // valueParameters excludes extension/dispatch receivers
    val valueParams = kFunc.parameters.filter { it.kind == kotlin.reflect.KParameter.Kind.VALUE }
    val kParam = valueParams.getOrNull(parameter.parameterIndex) ?: return parameter.isOptional
    return kParam.type.isMarkedNullable
}
