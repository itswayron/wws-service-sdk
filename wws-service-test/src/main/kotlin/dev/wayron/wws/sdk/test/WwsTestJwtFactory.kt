package dev.wayron.wws.sdk.test

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import dev.wayron.wws.sdk.core.jwt.EndUserTokenVerifier
import dev.wayron.wws.sdk.core.jwt.GatewayJwtValidator
import dev.wayron.wws.sdk.core.jwt.JwksEndUserTokenVerifier
import dev.wayron.wws.sdk.core.jwt.JwksKeyResolver
import java.time.Instant
import java.util.Date
import java.util.UUID

object WwsTestJwtFactory {
    val gatewayRsaKey: RSAKey by lazy {
        RSAKeyGenerator(2048).keyID("test-gateway-kid").generate()
    }

    val userAuthRsaKey: RSAKey by lazy {
        RSAKeyGenerator(2048).keyID("test-auth-kid").generate()
    }

    private val gatewaySigner by lazy { RSASSASigner(gatewayRsaKey) }
    private val userAuthSigner by lazy { RSASSASigner(userAuthRsaKey) }

    fun gatewayJwtValidator(expectedIssuer: String = "wws-gateway"): GatewayJwtValidator {
        val resolver =
            JwksKeyResolver("http://localhost/.well-known/jwks.json").apply {
                preloadKeys(gatewayRsaKey.toPublicJWK())
            }
        return GatewayJwtValidator(expectedIssuer, resolver)
    }

    fun endUserTokenVerifier(expectedIssuer: String = "wws-auth"): EndUserTokenVerifier {
        val resolver =
            JwksKeyResolver("http://localhost/.well-known/jwks.json").apply {
                preloadKeys(userAuthRsaKey.toPublicJWK())
            }
        return JwksEndUserTokenVerifier(expectedIssuer, resolver)
    }

    fun createGatewayToken(
        tenantId: String = "test-tenant",
        applicationId: String = "test-app",
        applicationName: String = "Test Application",
        permissions: List<String> = listOf("*"),
        correlationId: String = "req-test-123",
        issuer: String = "wws-gateway",
        ttlSeconds: Long = 300,
    ): String {
        val now = Instant.now()
        val claims =
            JWTClaimsSet
                .Builder()
                .jwtID(UUID.randomUUID().toString())
                .issuer(issuer)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(ttlSeconds)))
                .claim("tenantId", tenantId)
                .claim("applicationId", applicationId)
                .claim("applicationName", applicationName)
                .claim("permissions", permissions)
                .claim("correlationId", correlationId)
                .build()

        return SignedJWT(
            JWSHeader.Builder(JWSAlgorithm.RS256).keyID(gatewayRsaKey.keyID).build(),
            claims,
        ).apply { sign(gatewaySigner) }.serialize()
    }

    fun createEndUserToken(
        userId: UUID = UUID.randomUUID(),
        email: String = "user@wayron.dev",
        tenantId: String = "test-tenant",
        applicationId: String = "test-app",
        name: String? = "Test User",
        roles: List<String> = emptyList(),
        permissions: List<String> = emptyList(),
        emailVerified: Boolean = true,
        mfaEnabled: Boolean = false,
        sessionId: UUID? = null,
        issuer: String = "wws-auth",
        ttlSeconds: Long = 3600,
    ): String {
        val now = Instant.now()
        val builder =
            JWTClaimsSet
                .Builder()
                .jwtID(UUID.randomUUID().toString())
                .issuer(issuer)
                .subject(userId.toString())
                .audience(applicationId)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(ttlSeconds)))
                .claim("tenantId", tenantId)
                .claim("applicationId", applicationId)
                .claim("email", email)
                .claim("emailVerified", emailVerified)
                .claim("mfaEnabled", mfaEnabled)
                .claim("roles", roles)
                .claim("permissions", permissions)

        name?.let { builder.claim("name", it) }
        sessionId?.let { builder.claim("sessionId", it.toString()) }

        return SignedJWT(
            JWSHeader.Builder(JWSAlgorithm.RS256).keyID(userAuthRsaKey.keyID).build(),
            builder.build(),
        ).apply { sign(userAuthSigner) }.serialize()
    }
}
