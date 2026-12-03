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
            put("cPort", room.controlPort)
            put("sPort", room.streamPort)
            put("uPort", room.udpSyncPort)
            put("token", room.sessionToken)
            put("ssid", room.hotspotSsid)
            put("name", room.roomName)
        }
        return PREFIX + json.toString()
    }

    fun decodePayload(raw: String): QrJoinPayload? {
        return try {
            val cleaned = raw.trim()
            if (!cleaned.startsWith(PREFIX)) return null
            val json = JSONObject(cleaned.removePrefix(PREFIX))
            val code = json.optString("code", "")
            val ip = json.optString("ip", "")
            val token = json.optString("token", "")
            if (code.length != 6 || ip.isBlank() || token.isBlank()) return null
            QrJoinPayload(
                roomCode = code,
                hostIp = ip,
                controlPort = json.optInt("cPort", 49210),
                streamPort = json.optInt("sPort", 49211),
                udpSyncPort = json.optInt("uPort", 49212),
                sessionToken = token,
                ssid = json.optString("ssid", ""),
                roomName = json.optString("name", "SyncParty Room")
            )
        } catch (_: Exception) {
            null
        }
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
