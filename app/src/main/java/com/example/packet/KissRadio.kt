package com.example.packet

import android.content.Context
import com.example.mesh.BleKind
import com.example.mesh.BleLink
import com.example.mesh.MeshLink
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/**
 * A handheld radio with a packet modem (KISS) over Bluetooth Low Energy: a Baofeng UV-5R Mini with the Open-UV5R-Mini firmware and one of its modem apps, or any other modem with the
 * same Bluetooth service, which aprs.fi and others also use (https://github.com/hessu/aprs-specs/blob/master/BLE-KISS-API.md).
 */
object KissRadio {
    /** A packet of Bluetooth holds this much with every such modem. */
    const val PIECE = 20

    val KIND = BleKind(
        UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb"), UUID.fromString("00000002-ba2a-46c9-ae49-01b0961f68bb"), UUID.fromString("00000003-ba2a-46c9-ae49-01b0961f68bb"),
        pairs = false, "Handheld radio", "This radio has no packet modem that Ready knows", "The radio refused the connection. Close other apps that use it."
    )

    /** Its frames are pieces of a stream of bytes, in both directions. */
    fun link(context: Context, address: String): MeshLink = BleLink(context, address, KIND) {
        withTimeoutOrNull(12_000) { BleLink.devices(context, KIND).first { (d, _) -> d.address.equals(address, ignoreCase = true) }.first }
            ?: throw IOException("The radio was not found. Open its APRS KISS or SOFT TNC app and keep it near. If you changed the app on the radio, choose the radio again.")
    }
}
