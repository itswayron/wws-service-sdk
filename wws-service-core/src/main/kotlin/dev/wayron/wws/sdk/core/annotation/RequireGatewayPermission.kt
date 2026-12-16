package dev.wayron.wws.sdk.core.annotation

@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class RequireGatewayPermission(
    val value: String,
)
