package com.cronosmanager.app.download

import android.content.Context
import com.google.android.gms.net.CronetProviderInstaller
import com.google.net.cronet.okhttptransport.CronetInterceptor
import com.google.net.cronet.okhttptransport.RedirectStrategy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.chromium.net.CronetProvider

enum class TransportMode {
    AUTO_OKHTTP,
    OKHTTP_HTTP1,
    EXPERIMENTAL_CRONET,
}

interface DownloadTransport {
    fun newCall(request: Request, forSegmented: Boolean): Call
    val isCronetReady: Boolean
}

/**
 * Production transport backed by dual-pool OkHttp 4.12 (default) with an isolated,
 * opt-in experimental Cronet (HTTP/2 + HTTP/3 QUIC) path that falls back seamlessly
 * to OkHttp whenever Play Services Cronet is unavailable or fails to initialize.
 */
class AdaptiveDownloadTransport(
    private val modeProvider: () -> TransportMode = { DownloadSettings.state.value.transportMode },
) : DownloadTransport {

    private val defaultOkHttp: OkHttpClient = buildOkHttpClient(preferHttp1 = false)
    private val http1OkHttp: OkHttpClient = buildOkHttpClient(preferHttp1 = true)

    @Volatile
    private var cronetOkHttp: OkHttpClient? = null
    private val cronetInitAttempted = AtomicBoolean(false)

    override val isCronetReady: Boolean
        get() = cronetOkHttp != null

    /**
     * Asynchronously initializes Play Services Cronet on a background thread.
     * Rejects Java fallback providers; any error leaves [cronetOkHttp] null so OkHttp is used.
     */
    fun initCronetAsync(context: Context) {
        if (!cronetInitAttempted.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        runCatching {
            CronetProviderInstaller.installProvider(appCtx).addOnCompleteListener { task ->
                if (!task.isSuccessful) return@addOnCompleteListener
                runCatching {
                    val nativeProvider = CronetProvider.getAllProviders(appCtx)
                        .firstOrNull {
                            it.isEnabled && it.name != CronetProvider.PROVIDER_NAME_FALLBACK
                        } ?: return@addOnCompleteListener

                    val engine = nativeProvider.createBuilder()
                        .enableHttp2(true)
                        .enableQuic(true)
                        .build()

                    val interceptor = CronetInterceptor.newBuilder(engine)
                        .setRedirectStrategy(RedirectStrategy.withoutRedirects())
                        .build()

                    cronetOkHttp = buildOkHttpClient(preferHttp1 = false)
                        .newBuilder()
                        .addInterceptor(interceptor)
                        .build()
                }
            }
        }
    }

    override fun newCall(request: Request, forSegmented: Boolean): Call {
        val client = when (modeProvider()) {
            TransportMode.OKHTTP_HTTP1 -> if (forSegmented) http1OkHttp else defaultOkHttp
            TransportMode.EXPERIMENTAL_CRONET -> cronetOkHttp ?: defaultOkHttp
            TransportMode.AUTO_OKHTTP -> defaultOkHttp
        }
        return client.newCall(request)
    }

    companion object {
        fun buildOkHttpClient(preferHttp1: Boolean): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 32
            }
            val builder = OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
                .connectTimeout(20, TimeUnit.SECONDS)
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
