package app.simplifymy.browser.core.network

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection

/**
 * Lightweight pure-Kotlin local SOCKS5 proxy bound to 127.0.0.1:18772 that resolves
 * domain names EXCLUSIVELY via Cloudflare 1.1.1.1 DNS-over-HTTPS (zero VPN hop, zero
 * native binary, <2ms startup) and opens direct TCP connections to resolved IPs.
 */
class LocalDohSocksProxy {

    companion object {
        private const val TAG = "PrismDohSocks"
        const val HOST = "127.0.0.1"
        const val PORT = 18772
        private const val DOH_ENDPOINT = "https://1.1.1.1/dns-query"
        private const val CACHE_MAX_TTL_MS = 300_000L
        private const val CACHE_DEFAULT_TTL_MS = 60_000L
        private const val CONNECT_TIMEOUT_MS = 8_000
    }

    private data class CachedIp(val ip: String, val expiresAtMs: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dnsCache = ConcurrentHashMap<String, CachedIp>()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    fun isRunning(): Boolean = serverSocket?.let { !it.isClosed } == true

    @Synchronized
    fun ensureRunning(): Boolean {
        if (isRunning()) return true
        return runCatching {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(HOST, PORT), 64)
            serverSocket = ss
            acceptJob = scope.launch {
                Log.i(TAG, "Local DoH 1.1.1.1 SOCKS5 listening on $HOST:$PORT")
                while (!ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    launch { handleClient(client) }
                }
            }
            true
        }.onFailure { err ->
            Log.e(TAG, "Failed starting DoH SOCKS5 proxy: ${err.message}")
        }.getOrDefault(false)
    }

    @Synchronized
    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        Log.i(TAG, "Local DoH 1.1.1.1 SOCKS5 stopped")
    }

    fun resolveViaDoh(hostname: String): String? {
        val clean = hostname.trim().lowercase().removeSuffix(".")
        if (clean.isEmpty()) return null
        // Already an IP literal?
        if (isIpLiteral(clean)) return clean

        val now = System.currentTimeMillis()
        dnsCache[clean]?.let { cached ->
            if (cached.expiresAtMs > now) return cached.ip
        }

        val resolved = queryCloudflareDoh(clean, "A")
            ?: queryCloudflareDoh(clean, "AAAA")
        if (resolved != null) {
            dnsCache[clean] = resolved
            return resolved.ip
        }
        return null
    }

    private fun queryCloudflareDoh(hostname: String, type: String): CachedIp? = runCatching {
        val enc = URLEncoder.encode(hostname, "UTF-8")
        val url = URL("$DOH_ENDPOINT?name=$enc&type=$type")
        val conn = (url.openConnection(Proxy.NO_PROXY) as HttpsURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", "application/dns-json")
            connectTimeout = 4_000
            readTimeout = 4_000
            useCaches = false
        }
        try {
            if (conn.responseCode != 200) return@runCatching null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val answers = json.optJSONArray("Answer") ?: return@runCatching null
            val expectedType = if (type == "A") 1 else 28
            for (i in 0 until answers.length()) {
                val obj = answers.optJSONObject(i) ?: continue
                if (obj.optInt("type") == expectedType) {
                    val data = obj.optString("data").trim()
                    val ttlSec = obj.optLong("TTL", 60L).coerceIn(10L, CACHE_MAX_TTL_MS / 1000L)
                    if (data.isNotEmpty()) {
                        return@runCatching CachedIp(data, System.currentTimeMillis() + ttlSec * 1000L)
                    }
                }
            }
            null
        } finally {
            conn.disconnect()
        }
    }.onFailure { err ->
        Log.w(TAG, "DoH $type lookup failed for $hostname: ${err.message}")
    }.getOrNull()

    private suspend fun handleClient(client: Socket) {
        var remote: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = 15_000
            val input = DataInputStream(BufferedInputStream(client.getInputStream()))
            val output = client.getOutputStream()

            // 1. Greeting: VER(0x05), NMETHODS, METHODS...
            val ver = input.readUnsignedByte()
            if (ver != 0x05) return
            val nMethods = input.readUnsignedByte()
            val methods = ByteArray(nMethods)
            input.readFully(methods)
            // Reply: no authentication required (0x00)
            output.write(byteArrayOf(0x05, 0x00))
            output.flush()

            // 2. Request: VER, CMD, RSV, ATYP, DST.ADDR, DST.PORT
            val reqVer = input.readUnsignedByte()
            val cmd = input.readUnsignedByte()
            input.readUnsignedByte() // RSV
            val atyp = input.readUnsignedByte()
            if (reqVer != 0x05 || cmd != 0x01) {
                sendReply(output, 0x07) // Command not supported
                return
            }

            val targetHost: String = when (atyp) {
                0x01 -> { // IPv4
                    val addr = ByteArray(4)
                    input.readFully(addr)
                    InetAddress.getByAddress(addr).hostAddress ?: return
                }
                0x03 -> { // Domain name
                    val len = input.readUnsignedByte()
                    val nameBytes = ByteArray(len)
                    input.readFully(nameBytes)
                    String(nameBytes, Charsets.UTF_8)
                }
                0x04 -> { // IPv6
                    val addr = ByteArray(16)
                    input.readFully(addr)
                    InetAddress.getByAddress(addr).hostAddress ?: return
                }
                else -> {
                    sendReply(output, 0x08) // Address type not supported
                    return
                }
            }
            val targetPort = input.readUnsignedShort()

            val resolvedIp = if (atyp == 0x03) {
                resolveViaDoh(targetHost)
            } else {
                targetHost
            }
            if (resolvedIp == null) {
                sendReply(output, 0x04) // Host unreachable
                return
            }

            remote = Socket()
            remote.tcpNoDelay = true
            remote.connect(InetSocketAddress(resolvedIp, targetPort), CONNECT_TIMEOUT_MS)
            client.soTimeout = 0
            remote.soTimeout = 0
            sendReply(output, 0x00)

            // 3. Bidirectional raw TCP pipe
            val cIn = client.getInputStream()
            val cOut = client.getOutputStream()
            val rIn = remote.getInputStream()
            val rOut = remote.getOutputStream()
            val upJob = scope.launch { pipe(cIn, rOut) }
            val downJob = scope.launch { pipe(rIn, cOut) }
            upJob.join()
            downJob.join()
        } catch (_: Throwable) {
            // Normal socket close / timeout
        } finally {
            runCatching { remote?.close() }
            runCatching { client.close() }
        }
    }

    private fun pipe(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Throwable) {
        }
    }

    private fun sendReply(output: OutputStream, status: Int) {
        runCatching {
            output.write(byteArrayOf(0x05, status.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            output.flush()
        }
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }
}
