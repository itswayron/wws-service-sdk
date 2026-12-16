package dev.wayron.wws.sdk.core.jwt

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jwt.SignedJWT
import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.context.GatewayContext
import org.slf4j.LoggerFactory
import java.util.Date

class GatewayJwtValidator(
    private val expectedIssuer: String,
    private val jwksKeyResolver: JwksKeyResolver,
) {
    constructor(config: WwsServiceConfig.GatewaySecurityConfig) : this(
        expectedIssuer = config.expectedIssuer,
        jwksKeyResolver =
            JwksKeyResolver(
                jwksUrl = config.jwksUrl,
                cacheTtlMillis = config.jwksCacheTtlMillis,
                refreshCooldownMillis = config.jwksRefreshCooldownMillis,
            ),
    )

    private val log = LoggerFactory.getLogger(GatewayJwtValidator::class.java)

    fun validateAndExtractContext(rawToken: String): GatewayContext? {
        val signedJwt =
            try {
                SignedJWT.parse(rawToken)
            } catch (ex: Exception) {
                log.debug("Failed to parse Gateway token: {}", ex.message)
                return null
            }

        val alg = signedJwt.header.algorithm
        if (alg !in SUPPORTED_ALGORITHMS) {
            log.debug("Unsupported Gateway JWT algorithm: {}", alg)
            return null
        }

        val keyId = signedJwt.header.keyID
        var verifier = jwksKeyResolver.resolveVerifier(keyId, forceRefresh = false)
        var verified = verifier != null && verifySignature(signedJwt, verifier)

        if (!verified) {
            verifier = jwksKeyResolver.resolveVerifier(keyId, forceRefresh = true)
            verified = verifier != null && verifySignature(signedJwt, verifier)
        }

        if (!verified) {
            log.warn("Gateway JWT signature verification failed for kid='{}'", keyId)
            return null
        }

        val claims = signedJwt.jwtClaimsSet
        val now = Date()
        if (claims.expirationTime == null || claims.expirationTime.before(now)) {
            log.warn("Gateway JWT is expired (exp={})", claims.expirationTime)
            return null
        }

        if (expectedIssuer.isNotBlank() && claims.issuer != expectedIssuer) {
            log.warn("Unexpected Gateway JWT issuer '{}' (expected '{}')", claims.issuer, expectedIssuer)
            return null
        }

        val tenantId = claims.getStringClaim("tenantId")
        val applicationId = claims.getStringClaim("applicationId") ?: claims.subject
        if (tenantId.isNullOrBlank() || applicationId.isNullOrBlank()) {
            log.warn("Missing tenantId or applicationId in Gateway JWT")
            return null
        }

        return GatewayContext(
            tenantId = tenantId,
            applicationId = applicationId,
            applicationName = claims.getStringClaim("applicationName"),
            permissions = claims.getStringListClaim("permissions") ?: emptyList(),
            correlationId = claims.getStringClaim("correlationId"),
            rawToken = rawToken,
        )
    }

    private fun verifySignature(
        signedJwt: SignedJWT,
        verifier: com.nimbusds.jose.JWSVerifier,
    ): Boolean =
        try {
            signedJwt.verify(verifier)
        } catch (ex: Exception) {
            log.debug("Gateway JWT signature check threw exception: {}", ex.message)
            false
        }

    companion object {
        private val SUPPORTED_ALGORITHMS =
            setOf(
                JWSAlgorithm.RS256,
                JWSAlgorithm.RS384,
                JWSAlgorithm.RS512,
                JWSAlgorithm.PS256,
                JWSAlgorithm.PS384,
                JWSAlgorithm.PS512,
            )
    }
}
