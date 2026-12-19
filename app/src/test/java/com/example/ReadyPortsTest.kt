package com.example

import com.example.data.local.ReadyCalc
import com.example.data.local.ReadyChirp
import com.example.data.local.ReadyContactExport
import com.example.data.local.RadioPreset
import com.example.data.model.ReadyContact
import com.example.data.model.ReadyRadioChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The calculators and file formats ported from the Hub must give the Hub's answers. Expected values were
 * produced by shtf-planner's shared/calculators.mjs, server/chirp.mjs and server/contacts-export.mjs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReadyPortsTest {

    @Test
    fun `utm and mgrs match the hub`() {
        assertEquals("18T XR 11928 39683", ReadyCalc.toMgrs(45.5017, -73.5673))
        assertEquals("56H LH 34368 50948", ReadyCalc.toMgrs(-33.8688, 151.2093))
        val u = ReadyCalc.toUtm(45.5017, -73.5673)
        assertEquals(18, u.zone)
        assertEquals(611928.7121654929, u.easting, 0.01)
        assertEquals(5039683.630227744, u.northing, 0.01)
        val (lat, lon) = ReadyCalc.fromMgrs("18T XR 11669 40278")
        assertEquals(45.50709, lat, 1e-5)
        assertEquals(-73.570488, lon, 1e-5)
    }

    @Test
    fun `lat lon parsing and distance`() {
        val (lat, lon) = ReadyCalc.parseLatLon("45°30'N 73°34'W")
        assertEquals(45.5, lat, 1e-6)
        assertEquals(-73.566667, lon, 1e-6)
        val (km, brg) = ReadyCalc.distanceBearing(45.5, -73.6, 46.8, -71.2)
        assertEquals(234.664, km, 0.001)
        assertEquals(51.1, brg, 0.05)
    }

    @Test
    fun `sun and moon match the hub`() {
        val s = ReadyCalc.sunTimes(45.5, -73.6, 2026, 6, 21)
        assertEquals(Instant.parse("2026-06-21T09:05:36.630Z").toEpochMilli().toDouble(), s.sunrise!!.toDouble(), 1000.0)
        assertEquals(Instant.parse("2026-06-22T00:46:40.327Z").toEpochMilli().toDouble(), s.sunset!!.toDouble(), 1000.0)
        assertEquals(15.68, s.daylightHours, 0.01)
        val m = ReadyCalc.moonPhase(Instant.parse("2026-01-01T12:00:00Z").toEpochMilli())
        assertEquals("Waxing gibbous", m.phase)
        assertEquals(95, m.illuminationPct)
        assertEquals(12.6, m.ageDays, 0.05)
    }

    @Test
    fun `antenna and rationing`() {
        val a = ReadyCalc.antenna(146.52, "dipole")
        assertEquals(0.9719, a.parts[0].meters, 0.0001)
        assertEquals(0.4859, a.parts[1].meters, 0.0001)
        val r = ReadyCalc.ration(haveKcal = 60000.0, kcalPerDay = 6000.0, rationPct = 75.0, haveWaterL = 40.0, waterLPerDay = 10.0, people = 3)
        assertEquals(4500, r.kcalPerDay)
        assertEquals(13.33, r.foodDays!!, 0.01)
        assertEquals(3.33, r.extraFoodDays, 0.01)
        assertEquals(4.0, r.waterDays!!, 0.001)
    }

    @Test
    fun `chirp export matches the hub and round-trips`() {
        val ch = ReadyRadioChannel(
            id = 1, name = "GMRS20", mhz = 462.675, duplex = "", toneMode = "TSQL", tone = 141.3, mode = "NFM",
            service = "GMRS", purpose = "family", notes = "check-in", isDirty = false
        )
        val csv = ReadyChirp.export(listOf(ch))
        assertEquals(
            "Location,Name,Frequency,Duplex,Offset,Tone,rToneFreq,cToneFreq,DtcsCode,DtcsPolarity,RxDtcsCode,CrossMode,Mode,TStep,Skip,Power,Comment,URCALL,RPT1CALL,RPT2CALL,DVCODE\r\n" +
                "0,GMRS20,462.675000,,0.000000,TSQL,141.3,141.3,023,NN,023,Tone->Tone,NFM,5.00,,,family · check-in,,,,\r\n",
            csv
        )
        val back = ReadyChirp.parse(csv)
        assertEquals(1, back.size)
        assertEquals("GMRS20", back[0].getString("name"))
        assertEquals("TSQL", back[0].getString("tone_mode"))
        assertEquals(141.3, back[0].getDouble("tone"), 1e-9)
        assertEquals("GMRS", back[0].getString("service"))
    }

    @Test
    fun `channel presets and service detection`() {
        assertEquals("MURS", ReadyChirp.serviceFor(151.94))
        assertEquals("NOAA", ReadyChirp.serviceFor(162.475))
        assertEquals("Amateur", ReadyChirp.serviceFor(146.52))
        val cb23 = RadioPreset.ALL.first { it.group == "CB" && it.channel == "23" }
        assertEquals(27.255, cb23.mhz, 1e-9)
        val wx = RadioPreset.ALL.first { it.channel == "WX1" }
        assertEquals("off", wx.toJson().getString("duplex"))
        assertTrue(RadioPreset.ALL.all { it.shortName.length <= 8 })
    }

    @Test
    fun `vcard matches the hub`() {
        val c = ReadyContact(
            id = 1, name = "Jane Q Doe", role = "family", relation = "Sister", phone = "+1 555 0100", altPhone = "",
            email = "", address = "", radio = "", isIce = true, notes = "a;b,c", isDirty = false
        )
        assertEquals(
            "BEGIN:VCARD\r\nVERSION:3.0\r\nPRODID:-//Ready//Contacts//EN\r\nFN:Jane Q Doe\r\nN:Doe;Jane Q;;;\r\nTITLE:Sister\r\n" +
                "TEL;TYPE=VOICE,PREF:+1 555 0100\r\nCATEGORIES:family,ICE\r\nNOTE:Relation: Sister\\nEmergency (ICE) contact\\na\\;b\\,c\r\nEND:VCARD\r\n",
            ReadyContactExport.toVcard(listOf(c))
        )
        assertTrue(ReadyContactExport.toCsv(listOf(c.copy(name = "=SUM(A1)"))).contains("'=SUM(A1)"))
    }
}
