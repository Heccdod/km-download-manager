package com.abdownloadmanager.shared.util.dns

import ir.amirab.util.singleEntryCache
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.internal.OkHttpInternalApi
import okhttp3.internal.platform.Platform
import java.net.InetAddress


class AppDns(
    parentClientProvider: () -> OkHttpClient,
    private val dnsOptionProvider: DnsOptionProvider,
) : Dns {
    constructor(
        parentClient: OkHttpClient,
        dnsOptionProvider: DnsOptionProvider,
    ) : this(
        parentClientProvider = { parentClient },
        dnsOptionProvider = dnsOptionProvider,
    )

    // 仅在使用 DoH 时才解析底层 OkHttpClient，避免构造 AppDns 时提前触发 SSL/cacerts 初始化
    private val parentClient: OkHttpClient by lazy(parentClientProvider)

    private var lastUsedDns = singleEntryCache<DNSOption, Dns>(
        threadSafe = true,
    )

    fun getDelegate(): Dns {
        return lastUsedDns.getOrCreate(dnsOptionProvider.getDNSOption()) {
            createDnsFromOptions(it)
        }
    }

    @OptIn(OkHttpInternalApi::class)
    private fun createDnsFromOptions(dnsOption: DNSOption): Dns {
        val dns = when (dnsOption) {
            is DNSOption.DnsOverHttps -> DnsOverHttps.Builder()
                .client(parentClient)
                .url(dnsOption.url.toHttpUrl())
                .build()

            DNSOption.System -> Platform.get().systemDns
        }
        return dns
    }

    override fun lookup(hostname: String): List<InetAddress> {
        return getDelegate().lookup(hostname)
    }

    override fun newCall(request: Dns.Request): Dns.Call {
        return getDelegate().newCall(request)
    }
}
