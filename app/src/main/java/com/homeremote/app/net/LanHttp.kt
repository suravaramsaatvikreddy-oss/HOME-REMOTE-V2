package com.homeremote.app.net

import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Shared TLS/HTTP setup for talking to devices on the local network.
 *
 * LG webOS TVs (secure port 3001) present a self-signed certificate, so this accepts any
 * certificate. That is acceptable ONLY because it is used exclusively for LAN devices
 * (manual entry / local scan) - never use it for internet traffic.
 */
object LanHttp {
    private val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val sslContext: SSLContext by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustAll), SecureRandom()) }
    }

    val socketFactory: SSLSocketFactory by lazy { sslContext.socketFactory }

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .sslSocketFactory(socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
