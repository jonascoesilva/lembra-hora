package br.com.lembrahora.share.localsend

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

internal data class LocalNetwork(
    val interfaceName: String,
    val address: Inet4Address,
    val prefixLength: Int,
) {
    val isLinkLocal: Boolean get() = address.isLinkLocalAddress

    /** Todos os endereços IPv4 da sub-rede detectada, limitados e ordenados. */
    fun hostsToProbe(maxAddresses: Int = 512): List<Inet4Address> {
        if (prefixLength < 1 || prefixLength > 32) return emptyList()
        val bytes = address.address
        val value = bytes.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xff) }
        val mask = if (prefixLength == 0) 0L else (-1L shl (32 - prefixLength)) and 0xffffffffL
        val network = value and mask
        val size = 1L shl (32 - prefixLength)
        if (size <= 2) return emptyList()

        val candidates = LinkedHashSet<Long>()
        // Começa pelo /24 do próprio endereço: é onde o DHCP costuma alocar pares.
        val own24 = value and 0xffffff00L
        if (prefixLength <= 24 && network <= own24 && own24 + 255 <= network + size - 1) {
            for (host in 1..254) {
                val candidate = own24 or host.toLong()
                if (candidate != value && candidate != (network or (size - 1))) candidates += candidate
            }
        }
        // Para máscaras mais amplas, completa com uma amostragem determinística
        // do restante da sub-rede, sempre com teto rígido.
        if (prefixLength < 24 && candidates.size < maxAddresses) {
            val span = size - 2
            val step = maxOf(1L, span / maxAddresses)
            var offset = 1L
            while (offset < span && candidates.size < maxAddresses) {
                val candidate = network + offset
                if (candidate != value) candidates += candidate
                offset += step
            }
        }
        if (prefixLength > 24) {
            for (offset in 1 until size - 1) {
                if (network + offset != value) candidates += network + offset
            }
        }
        return candidates.take(maxAddresses).map(::longToIpv4).filter { it.isLanPeerAddress() }
    }

    fun isInSubnet(ip: InetAddress): Boolean {
        if (ip !is Inet4Address) return false
        val value = ip.address.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xff) }
        val mask = (-1L shl (32 - prefixLength)) and 0xffffffffL
        val network = address.address.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xff) } and mask
        return (value and mask) == network
    }

    private fun longToIpv4(value: Long) = Inet4Address.getByAddress(
        byteArrayOf(
            ((value shr 24) and 0xff).toByte(),
            ((value shr 16) and 0xff).toByte(),
            ((value shr 8) and 0xff).toByte(),
            (value and 0xff).toByte(),
        )
    ) as Inet4Address
}

internal fun InetAddress.isLanPeerAddress(): Boolean =
    this is Inet4Address && (isSiteLocalAddress || isLinkLocalAddress)

/** Descobre a interface ativa, o IP e a máscara real informados pelo Android. */
internal class NetworkInfoProvider(context: Context) {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION")
    private val wifi = app.getSystemService(WifiManager::class.java)

    private var multicastLock: WifiManager.MulticastLock? = null
    private var lockCount = 0
    private var network: LocalNetwork? = null

    fun current(): LocalNetwork? = network ?: refresh()

    fun refresh(): LocalNetwork? {
        val detected = detectFromConnectivity() ?: detectFromNetworkInterfaces()
        network = detected
        LocalSendDiagnostics.activeInterface = detected?.interfaceName ?: "—"
        LocalSendDiagnostics.localAddress = detected?.address?.hostAddress ?: "—"
        LocalSendDiagnostics.subnet = detected?.let { "${it.address.hostAddress}/${it.prefixLength}" } ?: "—"
        return detected
    }

    @Suppress("DEPRECATION") // A rede Wi-Fi pode não ser a padrão quando não tem acesso à internet.
    private fun detectFromConnectivity(): LocalNetwork? {
        val manager = connectivity ?: return null
        val candidates = mutableListOf<Pair<String, LinkAddress>>()
        manager.activeNetwork?.let { active ->
            val link = manager.getLinkProperties(active)
            val name = link?.interfaceName ?: "wifi"
            link?.linkAddresses?.forEach { address ->
                if (address.address is Inet4Address && address.address.isLanPeerAddress()) {
                    candidates += name to address
                }
            }
        }
        manager.allNetworks.forEach { net ->
            val capabilities = manager.getNetworkCapabilities(net)
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true &&
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) != true
            ) return@forEach
            val link = manager.getLinkProperties(net) ?: return@forEach
            val name = link.interfaceName ?: "wifi"
            link.linkAddresses.forEach { address ->
                if (address.address is Inet4Address && address.address.isLanPeerAddress()) {
                    candidates += name to address
                }
            }
        }
        val chosen = candidates.firstOrNull { !it.second.address.isLinkLocalAddress }
            ?: candidates.firstOrNull()
            ?: return null
        return LocalNetwork(chosen.first, chosen.second.address as Inet4Address, chosen.second.prefixLength)
    }

    private fun detectFromNetworkInterfaces(): LocalNetwork? {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        val found = interfaces.toList()
            .filter { it.isUp && listOf("wlan", "eth", "ap", "en").any(it.name::startsWith) }
            .flatMap { ni ->
                ni.interfaceAddresses.asSequence().mapNotNull { ia ->
                    val address = ia.address
                    if (address is Inet4Address && address.isLanPeerAddress()) {
                        ni.name to LocalNetwork(ni.name, address, ia.networkPrefixLength.toInt())
                    } else null
                }
            }
        return found.firstOrNull { !it.second.isLinkLocal }?.second ?: found.firstOrNull()?.second
    }

    @Suppress("DEPRECATION")
    @Synchronized
    fun acquireMulticastLock(): Boolean {
        val lock = wifi?.createMulticastLock("lembrahora-localsend") ?: run {
            LocalSendDiagnostics.multicastLockState = "indisponível"
            return false
        }
        lockCount++
        if (lockCount == 1) {
            runCatching { lock.acquire() }
                .onSuccess { multicastLock = lock }
                .onFailure {
                    lockCount = 0
                    LocalSendDiagnostics.fail("Falha ao adquirir MulticastLock: ${it.message}")
                }
        }
        LocalSendDiagnostics.multicastLockState = if (multicastLock != null) "ativo" else "indisponível"
        return multicastLock != null
    }

    @Synchronized
    fun releaseMulticastLock() {
        if (lockCount == 0) return
        lockCount--
        if (lockCount == 0) {
            runCatching { multicastLock?.release() }
            multicastLock = null
            LocalSendDiagnostics.multicastLockState = "liberado"
        }
    }

    /** Associa o socket UDP à rede ativa (Wi-Fi/Ethernet), quando disponível. */
    fun bindToActiveNetwork(socket: DatagramSocket) {
        val network = connectivity?.activeNetwork ?: return
        runCatching { network.bindSocket(socket) }
            .onFailure { LocalSendDiagnostics.fail("Bind da rede ativa: ${it.message}") }
    }

    fun permissionStatus(): List<Pair<String, Boolean>> {
        val declared = runCatching {
            @Suppress("DEPRECATION")
            app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions?.toSet() ?: emptySet()
        }.getOrDefault(emptySet())
        return listOf(
            Manifest.permission.INTERNET,
            Manifest.permission.ACCESS_NETWORK_STATE,
            Manifest.permission.CHANGE_WIFI_MULTICAST_STATE,
        ).map { it.removePrefix("android.permission.") to (it in declared) }
    }
}
