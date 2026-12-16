package dev.wayron.wws.sdk.spring.security

import dev.wayron.wws.sdk.core.context.EndUserPrincipal
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.authority.SimpleGrantedAuthority

class EndUserAuthenticationToken(
    private val principal: EndUserPrincipal,
    authorities: Collection<GrantedAuthority> =
        principal.roles.map { role ->
            val clean = role.removePrefix("ROLE_")
            SimpleGrantedAuthority("ROLE_$clean")
        } + principal.permissions.map { SimpleGrantedAuthority(it) },
) : AbstractAuthenticationToken(authorities) {
    init {
        super.setAuthenticated(true)
    }

    override fun getName(): String = principal.name

    override fun getCredentials(): Any? = null

    override fun getPrincipal(): EndUserPrincipal = principal
}
