package dev.wayron.wws.sdk.core.annotation

@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class RequireEndUser(
    val roles: Array<String> = [],
    val permissions: Array<String> = [],
    val requireEmailVerified: Boolean = false,
)
