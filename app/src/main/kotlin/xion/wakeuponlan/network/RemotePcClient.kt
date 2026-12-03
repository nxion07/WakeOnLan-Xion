package xion.wakeuponlan.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class DeviceCommandType(
    val code: Int,
    val label: String,
    val destructive: Boolean
) {
    LOCK(code = 3, label = "Lock", destructive = false),
    SLEEP(code = 2, label = "Sleep", destructive = false),
    REBOOT(code = 1, label = "Reboot", destructive = true),
    SHUTDOWN(code = 0, label = "Shutdown", destructive = true)
}

data class PcMetadata(
    val deviceName: String,
    val macAddress: String,
    val ipAddress: String,
    val subnetMask: String
)

object RemotePcClient {
    const val REMOTE_PORT = 20388
    const val DEFAULT_WOL_PORT = 9

    /**
     * Connects to WakeUpOnLan-xion over TCP port 20388 and requests DeviceMetaData (Request = 0).
     */
    suspend fun fetchMetadata(ipAddress: String, timeoutMs: Int = 2000): Result<PcMetadata> =
        withContext(Dispatchers.IO) {
            runCatching {
                Socket().use { socket ->
                    socket.soTimeout = timeoutMs
                    socket.connect(InetSocketAddress(ipAddress.trim(), REMOTE_PORT), timeoutMs)

                    val reqJson = JSONObject().put("Request", 0).toString()
                    val out = socket.getOutputStream()
                    out.write(reqJson.toByteArray(Charsets.US_ASCII))
                    out.flush()

                    val input = socket.getInputStream()
                    val buffer = ByteArray(1024)
                    val baos = ByteArrayOutputStream()
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        baos.write(buffer, 0, read)
                    }

                    val respStr = baos.toString(Charsets.US_ASCII.name()).trim()
                    if (respStr.isEmpty()) {
                        error("Empty response from $ipAddress:$REMOTE_PORT")
                    }

                    val json = JSONObject(respStr)
                    PcMetadata(
                        deviceName = json.optString("DeviceName", "Unknown PC"),
                        macAddress = json.getString("MacAddress"),
                        ipAddress = json.optString("IpAddress", ipAddress.trim()),
                        subnetMask = json.optString("SubnetMask", "255.255.255.0")
                    )
                }
            }
        }

    /**
     * Sends a standard Wake-on-LAN magic packet (6x 0xFF + 16x MAC) over UDP broadcast.
     */
    suspend fun sendWakeOnLan(
        macAddress: String,
        broadcastIp: String = "255.255.255.255",
        port: Int = DEFAULT_WOL_PORT
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val macBytes = parseMacBytes(macAddress)
            val packetBytes = ByteArray(6 + 16 * macBytes.size)
            for (i in 0 until 6) {
                packetBytes[i] = 0xFF.toByte()
            }
            for (i in 6 until packetBytes.size step macBytes.size) {
                System.arraycopy(macBytes, 0, packetBytes, i, macBytes.size)
            }

            DatagramSocket().use { socket ->
                socket.broadcast = true
                val address = InetAddress.getByName(broadcastIp.trim().ifEmpty { "255.255.255.255" })
                val packet = DatagramPacket(packetBytes, packetBytes.size, address, port)
                socket.send(packet)
            }
        }
    }

    /**
     * Sends a DeviceCommand JSON packet over UDP port 20388.
     */
    suspend fun sendCommand(
        ipAddress: String,
        macAddress: String,
        command: DeviceCommandType
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanIp = ipAddress.trim()
            val cleanMac = macAddress.trim().uppercase()
            require(cleanIp.isNotEmpty()) { "IP address is required" }
            require(cleanMac.isNotEmpty()) { "MAC address is required" }

            val payload = JSONObject()
                .put("MacAddress", cleanMac)
                .put("Command", command.code)
                .toString()
                .toByteArray(Charsets.US_ASCII)

            DatagramSocket().use { socket ->
                val addr = InetAddress.getByName(cleanIp)
                val packet = DatagramPacket(payload, payload.size, addr, REMOTE_PORT)
                socket.send(packet)
            }
        }
    }

    /**
     * Performs an HMAC-SHA256 challenge-response unlock request over TCP port 20388.
     */
    suspend fun sendUnlockRequest(
        ipAddress: String,
        macAddress: String,
        pairingKey: String,
        timeoutMs: Int = 3500
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanIp = ipAddress.trim()
            val cleanMac = macAddress.trim().uppercase()
            val cleanKey = pairingKey.trim()
            require(cleanIp.isNotEmpty()) { "IP address is required" }
            require(cleanMac.isNotEmpty()) { "MAC address is required" }
            require(cleanKey.isNotEmpty()) { "Pairing key is required" }

            // Step 1: Request one-time nonce challenge
            val nonce = Socket().use { socket ->
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress(cleanIp, REMOTE_PORT), timeoutMs)
                val req = JSONObject().put("Request", 1).toString()
                socket.getOutputStream().apply {
                    write(req.toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val resp = readAllAscii(socket)
                val json = JSONObject(resp)
                json.optString("Nonce").also {
                    require(it.isNotEmpty()) { json.optString("Error", "No challenge nonce received") }
                }
            }

            // Step 2: Sign nonce + MAC with pairingKey and send unlock request
            val signature = hmacSha256Hex(cleanKey, "$nonce|$cleanMac")
            Socket().use { socket ->
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress(cleanIp, REMOTE_PORT), timeoutMs)
                val req = JSONObject()
                    .put("Request", 2)
                    .put("MacAddress", cleanMac)
                    .put("Nonce", nonce)
                    .put("Signature", signature)
                    .toString()
                socket.getOutputStream().apply {
                    write(req.toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val resp = readAllAscii(socket)
                val json = JSONObject(resp)
                if (!json.optBoolean("Success", false)) {
                    error(json.optString("Error", "Unlock rejected by PC"))
                }
                json.optString("Message", "Unlock signal sent")
            }
        }
    }

    private fun readAllAscii(socket: Socket): String {
        val input = socket.getInputStream()
        val buffer = ByteArray(1024)
        val baos = ByteArrayOutputStream()
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            baos.write(buffer, 0, read)
        }
        val str = baos.toString(Charsets.US_ASCII.name()).trim()
        if (str.isEmpty()) error("Empty response from PC")
        return str
    }

    private fun hmacSha256Hex(secret: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Scans the local /24 Wi-Fi subnet for PCs running WakeUpOnLan-xion on TCP port 20388.
     */
    suspend fun scanSubnet(localIpv4: String? = getLocalWifiIpv4()): List<PcMetadata> =
        withContext(Dispatchers.IO) {
            val baseIp = localIpv4 ?: return@withContext emptyList()
            val prefix = baseIp.substringBeforeLast('.', missingDelimiterValue = "")
            if (prefix.isEmpty()) return@withContext emptyList()

            val semaphore = Semaphore(32)
            coroutineScope {
                (1..254).map { host ->
                    async {
                        val candidate = "$prefix.$host"
                        if (candidate == baseIp) return@async null
                        semaphore.withPermit {
                            fetchMetadata(candidate, timeoutMs = 700).getOrNull()
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        }

    fun getLocalWifiIpv4(): String? {
        return try {
            NetworkInterface.getNetworkInterfaces()?.toList()
                ?.filter { it.isUp && !it.isLoopback }
                ?.flatMap { it.inetAddresses.toList() }
                ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (_: Exception) {
            null
        }
    }

    private fun parseMacBytes(mac: String): ByteArray {
        val hex = mac.split(":", "-")
        require(hex.size == 6) { "Invalid MAC address: $mac" }
        return ByteArray(6) { idx -> hex[idx].toInt(16).toByte() }
    }
}
