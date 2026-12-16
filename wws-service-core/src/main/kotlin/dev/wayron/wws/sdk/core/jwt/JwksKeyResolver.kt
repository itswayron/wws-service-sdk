package dev.wayron.wws.sdk.core.jwt

import com.nimbusds.jose.JWSVerifier
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import org.slf4j.LoggerFactory
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class JwksKeyResolver(
    private val jwksUrl: String,
    private val cacheTtlMillis: Long = 5 * 60 * 1000L,
    private val refreshCooldownMillis: Long = 10_000L,
    private val connectTimeoutMillis: Int = 3_000,
    private val readTimeoutMillis: Int = 3_000,
    private val jwkSetLoader: ((String) -> JWKSet)? = null,
) {
    private val log = LoggerFactory.getLogger(JwksKeyResolver::class.java)
    private val keyCache = ConcurrentHashMap<String, RSAKey>()
    private val lastFetchMillis = AtomicLong(0L)
    private val fetchLock = Any()

    fun resolveVerifier(
        keyId: String?,
        forceRefresh: Boolean = false,
    ): JWSVerifier? {
        val rsaKey = resolveRsaKey(keyId, forceRefresh) ?: return null
        return try {
            RSASSAVerifier(rsaKey.toRSAPublicKey())
        } catch (ex: Exception) {
            log.error("Failed to build RSASSAVerifier for kid='{}': {}", keyId, ex.message)
            null
        }
    }

    fun preloadKeys(vararg keys: RSAKey) {
        keys.forEach { key ->
            val kid = key.keyID ?: DEFAULT_KEY_ID
            keyCache[kid] = key
        }
        lastFetchMillis.set(System.currentTimeMillis())
    }

    private fun resolveRsaKey(
        keyId: String?,
        forceRefresh: Boolean,
    ): RSAKey? {
        val now = System.currentTimeMillis()
        val lastFetch = lastFetchMillis.get()
        val cacheValid = (now - lastFetch) < cacheTtlMillis

        if (!forceRefresh && cacheValid) {
            val cached = lookupCached(keyId)
            if (cached != null) {
                return cached
            }
        }

        // Prevent DDoS on JWKS endpoint when attackers send forged tokens with random kid values
        if (lastFetch > 0L && (now - lastFetch) < refreshCooldownMillis) {
            return lookupCached(keyId)
        }

        synchronized(fetchLock) {
            val refreshedLastFetch = lastFetchMillis.get()
            val refreshedNow = System.currentTimeMillis()
            if (!forceRefresh && (refreshedNow - refreshedLastFetch) < cacheTtlMillis) {
                lookupCached(keyId)?.let { return it }
            }
            if (refreshedLastFetch > 0L && (refreshedNow - refreshedLastFetch) < refreshCooldownMillis) {
                return lookupCached(keyId)
            }

            try {
                val jwkSet =
                    jwkSetLoader?.invoke(jwksUrl)
                        ?: JWKSet.load(
                            URI.create(jwksUrl).toURL(),
                            connectTimeoutMillis,
                            readTimeoutMillis,
                            0,
                        )
                for (jwk in jwkSet.keys) {
                    if (jwk is RSAKey) {
                        val kid = jwk.keyID ?: DEFAULT_KEY_ID
                        keyCache[kid] = jwk
                    }
                }
                lastFetchMillis.set(refreshedNow)
            } catch (ex: Exception) {
                log.debug("Could not fetch remote JWKS from {}: {}", jwksUrl, ex.message)
            }
        }

        return lookupCached(keyId)
    }

    private fun lookupCached(keyId: String?): RSAKey? =
        if (keyId != null) {
            keyCache[keyId]
        } else {
            keyCache[DEFAULT_KEY_ID] ?: keyCache.values.firstOrNull()
        }

    companion object {
        private const val DEFAULT_KEY_ID = "__default__"
    }
}
