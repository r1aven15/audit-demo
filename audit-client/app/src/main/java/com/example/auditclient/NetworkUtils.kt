package com.example.auditclient

import java.net.Inet4Address
import java.net.NetworkInterface

/** Адреса телефона в локальной сети: Wi-Fi, точка доступа, USB-модем. */
object NetworkUtils {

    fun ipv4Addresses(): List<String> {
        val addresses = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
                .filterNot { it.startsWith("127.") }
                .distinct()
        }.getOrElse { emptyList() }

        return addresses.sortedBy { rank(it) }
    }

    private fun rank(ip: String): Int = when {
        ip.startsWith("192.168.") -> 0
        ip.startsWith("10.") -> 1
        ip.startsWith("172.") -> 2
        ip.startsWith("169.254.") -> 9
        else -> 5
    }
}
