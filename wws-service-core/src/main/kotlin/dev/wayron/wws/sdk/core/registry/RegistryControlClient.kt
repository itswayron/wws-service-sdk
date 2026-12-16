package dev.wayron.wws.sdk.core.registry

import dev.wayron.wws.contracts.registry.v1.InstanceStatus
import dev.wayron.wws.contracts.registry.v1.ServiceControlServiceGrpcKt
import dev.wayron.wws.contracts.registry.v1.capability
import dev.wayron.wws.contracts.registry.v1.heartbeatRequest
import dev.wayron.wws.contracts.registry.v1.syncCapabilitiesRequest
import dev.wayron.wws.sdk.core.capability.CapabilityDefinition
import dev.wayron.wws.sdk.core.config.WwsServiceConfig
import io.grpc.ManagedChannel
import io.grpc.Metadata
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder
import io.grpc.stub.MetadataUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.io.Closeable
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class RegistryControlClient(
    private val config: WwsServiceConfig,
    private val channelFactory: ((String, Int) -> ManagedChannel)? = null,
) : Closeable {
    private val log = LoggerFactory.getLogger(RegistryControlClient::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val startedAt = Instant.now()
    val instanceId: String = "${config.name}-${UUID.randomUUID().toString().substring(0, 8)}"

    @Volatile
    private var channel: ManagedChannel? = null

    fun start(discoveredCapabilities: List<CapabilityDefinition>) {
        if (!config.registry.enabled) {
            log.info("[WWS SDK] Registry integration disabled via configuration.")
            return
        }

        val serviceKey = config.serviceKey
        if (serviceKey.isNullOrBlank()) {
            log.warn("[WWS SDK] WWS_SERVICE_KEY not configured for '{}'. Skipping Registry gRPC capability sync and heartbeat.", config.name)
            return
        }

        if (!started.compareAndSet(false, true)) {
            return
        }

        val managedChannel =
            channelFactory?.invoke(config.registry.grpcHost, config.registry.grpcPort)
                ?: NettyChannelBuilder
                    .forAddress(config.registry.grpcHost, config.registry.grpcPort)
                    .usePlaintext()
                    .build()
        channel = managedChannel

        val stub = createStub(managedChannel, serviceKey)

        scope.launch {
            syncCapabilitiesWithRetry(stub, discoveredCapabilities)
            runHeartbeatLoop(stub)
        }
    }

    internal fun createStub(
        managedChannel: ManagedChannel,
        serviceKey: String,
    ): ServiceControlServiceGrpcKt.ServiceControlServiceCoroutineStub {
        val headers =
            Metadata().apply {
                put(SERVICE_KEY_HEADER, serviceKey)
            }
        return ServiceControlServiceGrpcKt
            .ServiceControlServiceCoroutineStub(managedChannel)
            .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
    }

    suspend fun syncCapabilitiesOnce(
        stub: ServiceControlServiceGrpcKt.ServiceControlServiceCoroutineStub,
        discoveredCapabilities: List<CapabilityDefinition>,
    ) {
        val request =
            syncCapabilitiesRequest {
                version = config.version
                healthEndpoint = config.healthEndpoint
                internalGrpcUri = config.internalGrpcUri.orEmpty()
                discoveredCapabilities.forEach { cap ->
                    capabilities +=
                        capability {
                            this.name = cap.name
                            this.description = cap.description
                        }
                }
            }

        val response =
            stub
                .withDeadlineAfter(10, TimeUnit.SECONDS)
                .syncCapabilities(request)

        log.info(
            "[WWS SDK] Synchronized {} capabilities via gRPC for '{}' (id={})",
            response.syncedCapabilitiesCount,
            response.serviceName,
            response.serviceId,
        )
    }

    private suspend fun syncCapabilitiesWithRetry(
        stub: ServiceControlServiceGrpcKt.ServiceControlServiceCoroutineStub,
        discoveredCapabilities: List<CapabilityDefinition>,
    ) {
        val delaysMs = listOf(2_000L, 4_000L, 8_000L, 15_000L)
        for (attempt in 0..delaysMs.size) {
            try {
                syncCapabilitiesOnce(stub, discoveredCapabilities)
                return
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                if (attempt >= delaysMs.size) {
                    log.error(
                        "[WWS SDK] Exhausted retries syncing capabilities with Registry gRPC ({}:{}): {}",
                        config.registry.grpcHost,
                        config.registry.grpcPort,
                        ex.message,
                    )
                    return
                }
                log.warn(
                    "[WWS SDK] Attempt {} failed to reach Registry gRPC ({}:{}). Retrying in {}ms: {}",
                    attempt + 1,
                    config.registry.grpcHost,
                    config.registry.grpcPort,
                    delaysMs[attempt],
                    ex.message,
                )
                delay(delaysMs[attempt])
            }
        }
    }

    private suspend fun runHeartbeatLoop(stub: ServiceControlServiceGrpcKt.ServiceControlServiceCoroutineStub) {
        val intervalSeconds = AtomicLong(config.registry.heartbeatIntervalSeconds.coerceAtLeast(5L))

        while (currentCoroutineContext().isActive) {
            try {
                val requestFlow =
                    flow {
                        while (currentCoroutineContext().isActive) {
                            val uptime = Instant.now().epochSecond - startedAt.epochSecond
                            emit(
                                heartbeatRequest {
                                    this.instanceId = this@RegistryControlClient.instanceId
                                    this.status = InstanceStatus.INSTANCE_STATUS_ONLINE
                                    this.uptimeSeconds = uptime
                                    this.version = config.version
                                },
                            )
                            delay(intervalSeconds.get() * 1000L)
                        }
                    }

                stub.heartbeat(requestFlow).collect { ack ->
                    if (ack.nextIntervalSeconds > 0) {
                        intervalSeconds.set(ack.nextIntervalSeconds.toLong())
                    }
                    log.debug(
                        "[WWS SDK] Heartbeat ACK received (instance={}, nextInterval={}s)",
                        instanceId,
                        intervalSeconds.get(),
                    )
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                log.warn("[WWS SDK] Heartbeat stream interrupted ({}). Reconnecting in 5s...", ex.message)
                delay(5_000L)
            }
        }
    }

    override fun close() {
        scope.cancel()
        val managedChannel = channel ?: return
        managedChannel.shutdown()
        try {
            if (!managedChannel.awaitTermination(3, TimeUnit.SECONDS)) {
                managedChannel.shutdownNow()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            managedChannel.shutdownNow()
        }
    }

    companion object {
        val SERVICE_KEY_HEADER: Metadata.Key<String> =
            Metadata.Key.of("wws-service-key", Metadata.ASCII_STRING_MARSHALLER)
    }
}
