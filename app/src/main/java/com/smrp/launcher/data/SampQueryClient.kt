package com.smrp.launcher.data

import com.smrp.launcher.config.AppConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

data class ServerStatus(
    val isChecking: Boolean = false,
    val isOnline: Boolean = false,
    val serverName: String = AppConstants.SERVER_NAME,
    val hostNameFromServer: String? = null,
    val gameMode: String? = null,
    val language: String? = null,
    val players: Int = 0,
    val maxPlayers: Int = 0,
    val pingMs: Long? = null,
    val isPassworded: Boolean = false,
    val errorMessage: String? = null
)

class SampQueryClient {

    suspend fun queryServerInfo(): ServerStatus = withContext(Dispatchers.IO) {
        val ipBytes = parseIpv4Bytes(AppConstants.SERVER_IP)
        val packetBytes = buildQueryPacket(ipBytes, AppConstants.SERVER_PORT, OPCODE_INFO)

        var socket: DatagramSocket? = null
        try {
            val address = InetAddress.getByAddress(ipBytes)
            socket = DatagramSocket().apply {
                soTimeout = AppConstants.QUERY_TIMEOUT_MS
            }

            val sendPacket = DatagramPacket(packetBytes, packetBytes.size, address, AppConstants.SERVER_PORT)
            val recvBuffer = ByteArray(2048)
            val recvPacket = DatagramPacket(recvBuffer, recvBuffer.size)

            val startNs = System.nanoTime()
            socket.send(sendPacket)
            socket.receive(recvPacket)
            val pingMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

            parseInfoResponse(recvPacket.data, recvPacket.length, pingMs)
        } catch (_: SocketTimeoutException) {
            ServerStatus(
                isChecking = false,
                isOnline = false,
                errorMessage = "Connection timed out"
            )
        } catch (e: Exception) {
            ServerStatus(
                isChecking = false,
                isOnline = false,
                errorMessage = e.localizedMessage ?: "Server unreachable"
            )
        } finally {
            socket?.close()
        }
    }

    internal fun parseIpv4Bytes(ip: String): ByteArray {
        val parts = ip.split(".")
        require(parts.size == 4) { "Invalid IPv4 address: $ip" }
        return ByteArray(4) { idx ->
            val value = parts[idx].toInt()
            require(value in 0..255) { "Invalid IPv4 octet: ${parts[idx]}" }
            value.toByte()
        }
    }

    internal fun buildQueryPacket(ipBytes: ByteArray, port: Int, opcode: Char): ByteArray {
        return ByteArray(11).apply {
            this[0] = 'S'.code.toByte()
            this[1] = 'A'.code.toByte()
            this[2] = 'M'.code.toByte()
            this[3] = 'P'.code.toByte()
            this[4] = ipBytes[0]
            this[5] = ipBytes[1]
            this[6] = ipBytes[2]
            this[7] = ipBytes[3]
            this[8] = (port and 0xFF).toByte()
            this[9] = ((port ushr 8) and 0xFF).toByte()
            this[10] = opcode.code.toByte()
        }
    }

    internal fun parseInfoResponse(data: ByteArray, length: Int, pingMs: Long): ServerStatus {
        if (length < 16 ||
            data[0] != 'S'.code.toByte() ||
            data[1] != 'A'.code.toByte() ||
            data[2] != 'M'.code.toByte() ||
            data[3] != 'P'.code.toByte() ||
            data[10] != OPCODE_INFO.code.toByte()
        ) {
            return ServerStatus(
                isChecking = false,
                isOnline = false,
                errorMessage = "Invalid SA-MP query response"
            )
        }

        val isPassworded = (data[11].toInt() and 0xFF) != 0
        val players = readUInt16LE(data, 12)
        val maxPlayers = readUInt16LE(data, 14)

        var offset = 16
        val (hostName, afterHost) = readLengthPrefixedString(data, length, offset)
        offset = afterHost
        val (gameMode, afterMode) = readLengthPrefixedString(data, length, offset)
        offset = afterMode
        val (language, _) = readLengthPrefixedString(data, length, offset)

        return ServerStatus(
            isChecking = false,
            isOnline = true,
            serverName = AppConstants.SERVER_NAME,
            hostNameFromServer = hostName,
            gameMode = gameMode,
            language = language,
            players = players,
            maxPlayers = maxPlayers,
            pingMs = pingMs,
            isPassworded = isPassworded,
            errorMessage = null
        )
    }

    private fun readUInt16LE(buf: ByteArray, offset: Int): Int {
        return (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun readInt32LE(buf: ByteArray, offset: Int): Int {
        return (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun readLengthPrefixedString(
        buf: ByteArray,
        totalLength: Int,
        offset: Int
    ): Pair<String?, Int> {
        if (offset + 4 > totalLength) return null to totalLength
        val strLen = readInt32LE(buf, offset)
        val start = offset + 4
        if (strLen < 0 || start + strLen > totalLength) return null to totalLength
        val value = String(buf, start, strLen, Charsets.UTF_8).trim().ifEmpty { null }
        return value to (start + strLen)
    }

    private companion object {
        const val OPCODE_INFO = 'i'
    }
}
