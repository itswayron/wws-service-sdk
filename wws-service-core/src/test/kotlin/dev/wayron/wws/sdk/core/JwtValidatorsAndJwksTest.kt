package dev.wayron.wws.sdk.core

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import dev.wayron.wws.sdk.core.exception.UnauthorizedUserException
import dev.wayron.wws.sdk.core.jwt.GatewayJwtValidator
import dev.wayron.wws.sdk.core.jwt.JwksEndUserTokenVerifier
import dev.wayron.wws.sdk.core.jwt.JwksKeyResolver
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class JwtValidatorsAndJwksTest {
    private val rsaKey: RSAKey = RSAKeyGenerator(2048).keyID("test-kid-1").generate()
    private val signer = RSASSASigner(rsaKey)

    @Test
    fun `GatewayJwtValidator validates RS256 token and enforces cooldown on unknown kid`() {
        val fetchCount = AtomicInteger(0)
        val resolver =
            JwksKeyResolver(
                jwksUrl = "http://gateway/.well-known/jwks.json",
                cacheTtlMillis = 60_000L,
                refreshCooldownMillis = 10_000L,
                jwkSetLoader = {
                    fetchCount.incrementAndGet()
                    JWKSet(rsaKey.toPublicJWK())
                },
            )
        val validator = GatewayJwtValidator("wws-gateway", resolver)

        val now = Instant.now()
        val jwt =
            SignedJWT(
                JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-kid-1").build(),
                JWTClaimsSet
                    .Builder()
                    .issuer("wws-gateway")
                    .expirationTime(Date.from(now.plusSeconds(300)))
                    .claim("tenantId", "ten-1")
                    .claim("applicationId", "app-1")
                    .claim("permissions", listOf("mail:send"))
                    .claim("correlationId", "corr-99")
                    .build(),
            ).apply { sign(signer) }.serialize()

        val ctx = validator.validateAndExtractContext(jwt)
        assertNotNull(ctx)
        assertEquals("ten-1", ctx.tenantId)
        assertEquals("app-1", ctx.applicationId)
        assertEquals(1, fetchCount.get())

        // Forged unknown kid attempts within 10s cooldown must NOT trigger repeated JWKS reloads
        val otherKey = RSAKeyGenerator(2048).keyID("unknown-attacker-kid").generate()
        val forgedJwt =
            SignedJWT(
                JWSHeader.Builder(JWSAlgorithm.RS256).keyID("unknown-attacker-kid").build(),
                JWTClaimsSet
                    .Builder()
                    .issuer("wws-gateway")
                    .expirationTime(Date.from(now.plusSeconds(300)))
                    .claim("tenantId", "ten-1")
                    .claim("applicationId", "app-1")
                    .build(),
            ).apply { sign(RSASSASigner(otherKey)) }.serialize()

        assertNull(validator.validateAndExtractContext(forgedJwt))
        assertNull(validator.validateAndExtractContext(forgedJwt))
        assertEquals(1, fetchCount.get())
    }

    @Test
    fun `JwksEndUserTokenVerifier validates access token and rejects mfa_pending token`() {
        val resolver = JwksKeyResolver("http://auth/.well-known/jwks.json").apply { preloadKeys(rsaKey.toPublicJWK()) }
        val verifier = JwksEndUserTokenVerifier("wws-auth", resolver)
        val userId = UUID.randomUUID()
        val now = Instant.now()

        val validUserJwt =
            SignedJWT(
                JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-kid-1").build(),
                JWTClaimsSet
                    .Builder()
                    .issuer("wws-auth")
                    .subject(userId.toString())
                    .expirationTime(Date.from(now.plusSeconds(3600)))
                    .claim("tenantId", "t1")
                    .claim("applicationId", "a1")
                    .claim("email", "user@wayron.dev")
                    .claim("emailVerified", true)
                    .claim("roles", listOf("admin"))
                    .build(),
            ).apply { sign(signer) }.serialize()

        val principal = verifier.verify(validUserJwt)
        assertEquals(userId, principal.userId)
        assertEquals("user@wayron.dev", principal.email)
        assertEquals(listOf("admin"), principal.roles)

        val mfaPendingJwt =
            SignedJWT(
                JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-kid-1").build(),
                JWTClaimsSet
                    .Builder()
                    .issuer("wws-auth")
                    .subject(userId.toString())
                    .expirationTime(Date.from(now.plusSeconds(300)))
                    .claim("tenantId", "t1")
                    .claim("applicationId", "a1")
                    .claim("email", "user@wayron.dev")
                    .claim("type", "mfa_pending")
                    .build(),
            ).apply { sign(signer) }.serialize()

        assertFailsWith<UnauthorizedUserException> {
            verifier.verify(mfaPendingJwt)
        }
    }
}
