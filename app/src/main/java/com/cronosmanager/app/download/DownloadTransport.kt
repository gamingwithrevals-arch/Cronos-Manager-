package com.cronosmanager.app.download

import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request

enum class TransportMode {
    /** Production default: independent HTTP/1.1 TCP connections for segmented range workers; negotiated HTTP/2 for probes/single-stream. */
    AUTO_OKHTTP,
    /** Benchmark mode: negotiated HTTP/2 multiplexing for all requests including segmented range workers. */
    OKHTTP_HTTP2,
}

interface DownloadTransport {
    fun newCall(request: Request, forSegmented: Boolean): Call
}

/**
 * Dual-pool OkHttp 4.12 transport providing genuinely distinct HTTP/1.1 multi-socket
 * and HTTP/2 multiplexed modes for controlled benchmarking while keeping OkHttp 4.12
 * as the reliable production transport with zero experimental Cronet dependencies.
 */
class AdaptiveDownloadTransport(
    private val modeProvider: () -> TransportMode = { DownloadSettings.state.value.transportMode },
) : DownloadTransport {

    internal val negotiatedHttp2Client: OkHttpClient = buildOkHttpClient(preferHttp1 = false)
    internal val independentHttp1Client: OkHttpClient = buildOkHttpClient(preferHttp1 = true)

    override fun newCall(request: Request, forSegmented: Boolean): Call {
        val client = when (modeProvider()) {
            TransportMode.AUTO_OKHTTP -> if (forSegmented) independentHttp1Client else negotiatedHttp2Client
            TransportMode.OKHTTP_HTTP2 -> negotiatedHttp2Client
        }
        return client.newCall(request)
    }

    companion object {
        fun buildOkHttpClient(preferHttp1: Boolean): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 96
                maxRequestsPerHost = 32
            }
            val builder = OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(24, 3, TimeUnit.MINUTES))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(true)
            if (preferHttp1) {
                builder.protocols(listOf(Protocol.HTTP_1_1))
            }
            return builder.build()
        }
    }
}
