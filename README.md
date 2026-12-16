# WWS Service SDK (`wws-service-sdk`)

Official Kotlin & Spring Boot 4 SDK for building downstream **Wayron Web Services (WWS)** microservices.

## Modules

- **`dev.wayron.wws:wws-service-core`**: Framework-agnostic Kotlin core — `WwsServiceConfig` DSL, `WwsCapabilityCatalog`, `GatewayContext`, `EndUserPrincipal` / `EndUserContext`, `@RequireGatewayPermission`, `@RequireEndUser`, `ApiError` / `ApiException` / `ExceptionType` contract, JWKS validators, `RegistryControlClient` (gRPC `SyncCapabilities` + bidirectional `Heartbeat`), and `GatewayGrpcServerInterceptor`.
- **`dev.wayron.wws:wws-service-spring-boot-starter`**: Zero-boilerplate Spring Boot `4.2.0` Auto-Configuration — Servlet authentication filters, declarative authorization interceptor, `GatewayContext` & `EndUserPrincipal` controller argument resolvers, `WwsGlobalExceptionHandler`, `WwsRequestLoggingFilter`, automatic capability discovery & sync lifecycle, and optional `WwsEventPublisher` for Redis Pub/Sub.
- **`dev.wayron.wws:wws-service-test`**: Testing toolkit — in-memory RSA JWT factory (`WwsTestJwtFactory`), `MockMvc` request post-processors (`withWwsGateway`, `withWwsUser`), and JUnit 5 context helpers.

## Quick Start

```kotlin
dependencies {
    implementation("dev.wayron.wws:wws-service-spring-boot-starter:0.1.0-SNAPSHOT")
    testImplementation("dev.wayron.wws:wws-service-test:0.1.0-SNAPSHOT")
}
```
