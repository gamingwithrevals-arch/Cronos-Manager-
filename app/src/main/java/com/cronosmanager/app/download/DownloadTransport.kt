package com.cronosmanager.app.download

import android.content.Context
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request

enum class TransportMode {
    AUTO_OKHTTP,
    OKHTTP_HTTP1,
    EXPERIMENTAL_CRONET,
}

interface DownloadTransport {
    fun newCall(request: Request, forSegmented: Boolean): Call
    val isCronetReady: Boolean
}

class AdaptiveDownloadTransport(
    private val modeProvider: () -> TransportMode = { DownloadSettings.state.value.transportMode },
) : DownloadTransport {

    private val defaultOkHttp: OkHttpClient = buildOkHttpClient(preferHttp1 = false)
    private val http1OkHttp: OkHttpClient = buildOkHttpClient(preferHttp1 = true)

    override val isCronetReady: Boolean = false

    fun initCronetAsync(@Suppress("UNUSED_PARAMETER") context: Context) {
        // Excluded until a Kotlin 2.0 / OkHttp 4.12 compatible Cronet bridge is verified.
    }

    override fun newCall(request: Request, forSegmented: Boolean): Call {
        val client = when (modeProvider()) {
            TransportMode.OKHTTP_HTTP1 -> if (forSegmented) http1OkHttp else defaultOkHttp
            TransportMode.AUTO_OKHTTP, TransportMode.EXPERIMENTAL_CRONET ->
                if (forSegmented) http1OkHttp else defaultOkHttp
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
