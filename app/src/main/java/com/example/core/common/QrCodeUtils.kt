package com.example.core.common

import android.graphics.Bitmap
import android.graphics.Color
import com.example.core.model.PartyRoom
import com.example.core.model.QrJoinPayload
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject

object QrCodeUtils {
    private const val PREFIX = "SYNCPARTY_V1:"

    fun encodePayload(room: PartyRoom): String {
        val json = JSONObject().apply {
            put("code", room.roomCode)
            put("ip", room.hostIp)
            if (room.secondaryHostIp.isNotBlank() && room.secondaryHostIp != room.hostIp) {
                put("altIp", room.secondaryHostIp)
            }
            put("cPort", room.controlPort)
            put("sPort", room.streamPort)
            put("uPort", room.udpSyncPort)
            put("token", room.sessionToken)
            put("ssid", room.hotspotSsid.trim().removeSurrounding("\""))
            put("pass", room.hotspotPassword)
            put("sec", room.hotspotSecurityType.ifBlank { "wpa2" })
            put("name", room.roomName)
        }
        return PREFIX + json.toString()
    }

    fun decodePayload(raw: String): QrJoinPayload? {
        return try {
            val cleaned = raw.trim()
            if (!cleaned.startsWith(PREFIX)) return null
            val json = JSONObject(cleaned.removePrefix(PREFIX))
            buildPayload(
                code = json.optString("code", ""),
                ip = json.optString("ip", ""),
                secondaryIp = json.optString("altIp", ""),
                controlPort = json.optInt("cPort", 49210),
                streamPort = json.optInt("sPort", 49211),
                udpSyncPort = json.optInt("uPort", 49212),
                token = json.optString("token", ""),
                ssid = json.optString("ssid", ""),
                passphrase = json.optString("pass", ""),
                securityType = json.optString("sec", "wpa2"),
                roomName = json.optString("name", "SyncParty Room")
            )
        } catch (_: Exception) {
            null
        }
    }

    fun buildPayload(
        code: String,
        ip: String,
        controlPort: Int,
        streamPort: Int,
        udpSyncPort: Int,
        token: String,
        ssid: String,
        passphrase: String,
        roomName: String,
        securityType: String = "wpa2",
        secondaryIp: String = ""
    ): QrJoinPayload? {
        val cleanCode = code.trim()
        val cleanIp = ip.trim()
        val cleanAltIp = secondaryIp.trim().takeIf { it != cleanIp && it != "127.0.0.1" }.orEmpty()
        val cleanToken = token.trim()
        if (cleanCode.length != 6 || cleanIp.isBlank() || cleanToken.isBlank()) return null
        return QrJoinPayload(
            roomCode = cleanCode,
            hostIp = cleanIp,
            secondaryHostIp = cleanAltIp,
            controlPort = controlPort,
            streamPort = streamPort,
            udpSyncPort = udpSyncPort,
            sessionToken = cleanToken,
            ssid = ssid.trim().removeSurrounding("\""),
            passphrase = passphrase,
            securityType = securityType.trim().lowercase().ifBlank { "wpa2" },
            roomName = roomName.ifBlank { "SyncParty Room" }
        )
    }

    fun generateQrBitmap(content: String, sizePx: Int = 512): Bitmap? {
        return try {
            val hints = mapOf(
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bitmap.setPixel(
                        x,
                        y,
                        if (matrix.get(x, y)) Color.parseColor("#080D18") else Color.WHITE
                    )
                }
            }
            bitmap
        } catch (e: Exception) {
            DiagnosticLogger.error("QrCodeUtils", "Failed to generate QR: ${e.message}")
            null
        }
    }
}
