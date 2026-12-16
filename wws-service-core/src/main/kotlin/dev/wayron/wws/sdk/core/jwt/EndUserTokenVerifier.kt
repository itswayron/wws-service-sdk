package dev.wayron.wws.sdk.core.jwt

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jwt.SignedJWT
import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import dev.wayron.wws.sdk.core.context.EndUserPrincipal
import dev.wayron.wws.sdk.core.exception.UnauthorizedUserException
import org.slf4j.LoggerFactory
import java.util.Date
import java.util.UUID

fun interface EndUserTokenVerifier {
    fun verify(rawToken: String): EndUserPrincipal
}

class JwksEndUserTokenVerifier(
    private val expectedIssuer: String,
    private val jwksKeyResolver: JwksKeyResolver,
) : EndUserTokenVerifier {
    constructor(config: WwsServiceConfig.UserAuthConfig) : this(
        expectedIssuer = config.expectedIssuer,
        jwksKeyResolver =
            JwksKeyResolver(
                jwksUrl = config.jwksUrl,
                cacheTtlMillis = config.jwksCacheTtlMillis,
                refreshCooldownMillis = config.jwksRefreshCooldownMillis,
            ),
    )

    private val log = LoggerFactory.getLogger(JwksEndUserTokenVerifier::class.java)

    override fun verify(rawToken: String): EndUserPrincipal {
        val signedJwt =
            try {
                SignedJWT.parse(rawToken)
            } catch (ex: Exception) {
                throw UnauthorizedUserException("Malformed end-user access token")
            }

        val alg = signedJwt.header.algorithm
        if (alg !in SUPPORTED_ALGORITHMS) {
            throw UnauthorizedUserException("Unsupported end-user token algorithm: $alg")
        }

        val keyId = signedJwt.header.keyID
        var verifier = jwksKeyResolver.resolveVerifier(keyId, forceRefresh = false)
        var valid = verifier != null && verifySignature(signedJwt, verifier)

        if (!valid) {
            verifier = jwksKeyResolver.resolveVerifier(keyId, forceRefresh = true)
            valid = verifier != null && verifySignature(signedJwt, verifier)
        }

        if (!valid) {
            throw UnauthorizedUserException("Invalid end-user token signature")
        }

        val claims = signedJwt.jwtClaimsSet
        val now = Date()
        if (claims.expirationTime == null || claims.expirationTime.before(now)) {
            throw UnauthorizedUserException("End-user access token is expired")
        }

        if (expectedIssuer.isNotBlank() && claims.issuer != expectedIssuer) {
            throw UnauthorizedUserException("Unexpected end-user token issuer '${claims.issuer}'")
        }

        // Explicitly reject temporary MFA challenge tokens so they can never authenticate as sessions
        if (claims.getStringClaim("type") == "mfa_pending") {
            throw UnauthorizedUserException("MFA pending token cannot be used as an access token")
        }

        val subject = claims.subject ?: throw UnauthorizedUserException("Missing subject claim in end-user token")
        val userId =
            try {
                UUID.fromString(subject)
            } catch (_: Exception) {
                throw UnauthorizedUserException("Invalid user ID in end-user token")
            }

        val tenantId =
            claims.getStringClaim("tenantId")?.takeIf { it.isNotBlank() }
                ?: throw UnauthorizedUserException("Missing tenantId claim in end-user token")
        val applicationId =
            claims.getStringClaim("applicationId")?.takeIf { it.isNotBlank() }
                ?: throw UnauthorizedUserException("Missing applicationId claim in end-user token")
        val email =
            claims.getStringClaim("email")?.takeIf { it.isNotBlank() }
                ?: throw UnauthorizedUserException("Missing email claim in end-user token")

        val sessionId =
            claims.getStringClaim("sessionId")?.let {
                try {
                    UUID.fromString(it)
                } catch (_: Exception) {
                    null
                }
            }

        return EndUserPrincipal(
            userId = userId,
            email = email,
            displayName = claims.getStringClaim("name"),
            tenantId = tenantId,
            applicationId = applicationId,
            roles = claims.getStringListClaim("roles") ?: emptyList(),
            permissions = claims.getStringListClaim("permissions") ?: emptyList(),
            emailVerified = claims.getBooleanClaim("emailVerified") ?: false,
            mfaEnabled = claims.getBooleanClaim("mfaEnabled") ?: false,
            sessionId = sessionId,
        )
    }

    private fun verifySignature(
        signedJwt: SignedJWT,
        verifier: com.nimbusds.jose.JWSVerifier,
    ): Boolean =
        try {
            signedJwt.verify(verifier)
        } catch (ex: Exception) {
            log.debug("End-user JWT signature verification threw exception: {}", ex.message)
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
