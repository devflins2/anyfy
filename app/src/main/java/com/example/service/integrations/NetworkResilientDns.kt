package com.example.service.integrations

import okhttp3.Dns
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Dual-stack DNS resolver that works cleanly across both IPv4/CGNAT and IPv6-first cellular
 * carriers (such as Jio 4G/5G) without hardcoding any carrier-specific IPs or DNS servers.
 *
 * When the system resolver returns both IPv4 and IPv6 addresses for a host, IPv4 addresses are
 * ordered first followed by IPv6 addresses. This prevents:
 * 1. Blackholed/slow IPv6 CGNAT/NAT64 connection stalls before IPv4 fallback.
 * 2. IP-family mismatch HTTP 403 errors when YouTube signs an IP-locked googlevideo URL during
 *    extraction on one IP family and Media3/ExoPlayer connects over the other.
 *
 * On IPv6-only networks (when the system returns no IPv4 addresses), all IPv6 addresses are
 * preserved in order.
 */
object NetworkResilientDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val systemAddresses = Dns.SYSTEM.lookup(hostname)
        return orderDualStackAddresses(systemAddresses)
    }

    internal fun orderDualStackAddresses(addresses: List<InetAddress>): List<InetAddress> {
        if (addresses.size <= 1) return addresses
        val ipv4 = ArrayList<InetAddress>(addresses.size)
        val ipv6 = ArrayList<InetAddress>(addresses.size)
        for (addr in addresses) {
            when (addr) {
                is Inet4Address -> ipv4.add(addr)
                is Inet6Address -> ipv6.add(addr)
                else -> ipv4.add(addr)
            }
        }
        return if (ipv4.isEmpty()) {
            ipv6
        } else {
            ipv4 + ipv6
        }
    }
}
