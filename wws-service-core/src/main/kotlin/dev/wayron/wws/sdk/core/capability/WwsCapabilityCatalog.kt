package dev.wayron.wws.sdk.core.capability

interface WwsCapability {
    val name: String
    val description: String
}

data class CapabilityDefinition(
    override val name: String,
    override val description: String,
) : WwsCapability

abstract class WwsCapabilityCatalog(
    val prefix: String,
    val includeWildcards: Boolean = true,
    val adminDescription: String = "Acesso administrativo dedicado ao serviço",
    val wildcardDescription: String = "Acesso total a todas as funcionalidades do serviço",
) {
    private val registered = linkedMapOf<String, CapabilityDefinition>()

    protected fun register(
        name: String,
        description: String,
    ): String {
        require(name.isNotBlank()) { "Capability name must not be blank" }
        registered[name] = CapabilityDefinition(name.trim(), description.trim())
        return name
    }

    protected fun <E> registerAll(entries: Iterable<E>) where E : Enum<E>, E : WwsCapability {
        entries.forEach { entry ->
            register(entry.name, entry.description)
        }
    }

    fun allCapabilities(): List<CapabilityDefinition> {
        val map = LinkedHashMap(registered)
        val cleanPrefix = prefix.trim()
        if (includeWildcards && cleanPrefix.isNotEmpty()) {
            val adminKey = "$cleanPrefix:admin"
            val starKey = "$cleanPrefix:*"
            map.putIfAbsent(adminKey, CapabilityDefinition(adminKey, adminDescription))
            map.putIfAbsent(starKey, CapabilityDefinition(starKey, wildcardDescription))
        }
        return map.values.toList()
    }
}
