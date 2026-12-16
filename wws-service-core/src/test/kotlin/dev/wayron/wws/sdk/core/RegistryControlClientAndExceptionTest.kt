package dev.wayron.wws.sdk.core

import dev.wayron.wws.contracts.registry.v1.HeartbeatRequest
import dev.wayron.wws.contracts.registry.v1.HeartbeatResponse
import dev.wayron.wws.contracts.registry.v1.ServiceControlServiceGrpcKt
import dev.wayron.wws.contracts.registry.v1.SyncCapabilitiesRequest
import dev.wayron.wws.contracts.registry.v1.SyncCapabilitiesResponse
import dev.wayron.wws.contracts.registry.v1.heartbeatResponse
import dev.wayron.wws.contracts.registry.v1.syncCapabilitiesResponse
import dev.wayron.wws.sdk.core.capability.CapabilityDefinition
import dev.wayron.wws.sdk.core.config.wwsServiceConfig
import dev.wayron.wws.sdk.core.exception.ApiStatus
import dev.wayron.wws.sdk.core.exception.NotFoundException
import dev.wayron.wws.sdk.core.grpc.GrpcStatusMapper
import dev.wayron.wws.sdk.core.registry.RegistryControlClient
import io.grpc.ServerInterceptors
import io.grpc.Status
import io.grpc.inprocess.InProcessChannelBuilder
import io.grpc.inprocess.InProcessServerBuilder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class RegistryControlClientAndExceptionTest {
    @Test
    fun `RegistryControlClient syncs capabilities and streams heartbeats with wws-service-key`() =
        runBlocking {
            val serverName = InProcessServerBuilder.generateName()
            val syncedReq = CompletableDeferred<SyncCapabilitiesRequest>()
            val firstHeartbeat = CompletableDeferred<HeartbeatRequest>()
            var capturedKey: String? = null

            val fakeRegistry =
                object : ServiceControlServiceGrpcKt.ServiceControlServiceCoroutineImplBase() {
                    override suspend fun syncCapabilities(request: SyncCapabilitiesRequest): SyncCapabilitiesResponse {
                        syncedReq.complete(request)
                        return syncCapabilitiesResponse {
                            serviceId = "srv-123"
                            serviceName = "wws-mail"
                            syncedCapabilitiesCount = request.capabilitiesCount
                        }
                    }

                    override fun heartbeat(requests: Flow<HeartbeatRequest>): Flow<HeartbeatResponse> =
                        requests.map { req ->
                            if (!firstHeartbeat.isCompleted) {
                                firstHeartbeat.complete(req)
                            }
                            heartbeatResponse {
                                acknowledged = true
                                nextIntervalSeconds = 15
                            }
                        }
                }

            val keyCaptor =
                object : io.grpc.ServerInterceptor {
                    override fun <ReqT : Any?, RespT : Any?> interceptCall(
                        call: io.grpc.ServerCall<ReqT, RespT>,
                        headers: io.grpc.Metadata,
                        next: io.grpc.ServerCallHandler<ReqT, RespT>,
                    ): io.grpc.ServerCall.Listener<ReqT> {
                        capturedKey = headers.get(RegistryControlClient.SERVICE_KEY_HEADER)
                        return next.startCall(call, headers)
                    }
                }

            val server =
                InProcessServerBuilder
                    .forName(serverName)
                    .directExecutor()
                    .addService(ServerInterceptors.intercept(fakeRegistry, keyCaptor))
                    .build()
                    .start()

            val config =
                wwsServiceConfig {
                    name = "wws-mail"
                    version = "1.2.3"
                    serviceKey = "wws_srv_abcd1234_secret"
                    internalGrpcUri = "wws-mail:9095"
                }

            val client =
                RegistryControlClient(
                    config = config,
                    channelFactory = { _, _ -> InProcessChannelBuilder.forName(serverName).directExecutor().build() },
                )

            try {
                client.start(
                    listOf(
                        CapabilityDefinition("mail:send", "Send emails"),
                        CapabilityDefinition("mail:*", "Admin wildcard"),
                    ),
                )

                val sync = withTimeout(5_000L) { syncedReq.await() }
                val hb = withTimeout(5_000L) { firstHeartbeat.await() }

                assertEquals("wws_srv_abcd1234_secret", capturedKey)
                assertEquals("1.2.3", sync.version)
                assertEquals("wws-mail:9095", sync.internalGrpcUri)
                assertEquals(2, sync.capabilitiesCount)
                assertEquals("1.2.3", hb.version)
            } finally {
                client.close()
                server.shutdownNow()
            }
        }

    @Test
    fun `ApiError and GrpcStatusMapper preserve alfa contract and map status codes`() {
        val ex = NotFoundException("Template 'welcome' not found.")
        val apiError = ex.toApiError(request = "GET /v1/mail/templates/welcome", instance = "req-42")

        assertEquals("NOT_FOUND", apiError.type)
        assertEquals(ApiStatus.NOT_FOUND.code, apiError.status)
        assertEquals("Not Found", apiError.error)
        assertEquals("req-42", apiError.instance)
        assertEquals("GET /v1/mail/templates/welcome", apiError.request)

        val grpcStatus = GrpcStatusMapper.toGrpcStatus(ex)
        assertEquals(Status.Code.NOT_FOUND, grpcStatus.code)
    }
}
