package com.jemcik.jemrec.recorder

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

/**
 * A Wi-Fi counts once it is connected (NetworkRevive.wifiNetwork): Android
 * lists a network from the moment it registers, before it has its address
 * - on the Honor, 2026-12-09, network 147 was listed 152 ms before it
 * connected - and on Android 12 to 16 Wireless debugging switched on then
 * is switched off again by Android's own Wi-Fi receiver, which a revive
 * would note as a refusal of the Wi-Fi (review r11, M1; read from
 * AdbDebuggingManager, not produced).
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
@Suppress("DEPRECATION") // NetworkInfo: what Android's own connected state is read from
class WifiConnectedTest {

    private val context = RuntimeEnvironment.getApplication()
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    @Before fun noNetworks() = shadowOf(cm).clearAllNetworks()

    private fun wifi(
        netId: Int,
        state: NetworkInfo.DetailedState,
        vpn: Boolean = false,
        internet: Boolean = false,
        restricted: Boolean = false,
    ): android.net.Network {
        val network = ShadowNetwork.newInstance(netId)
        // The state Android's NetworkInfo gives each (its stateMap): BLOCKED
        // is DISCONNECTED, so isConnected is false for it.
        val coarse = when (state) {
            NetworkInfo.DetailedState.CONNECTED -> NetworkInfo.State.CONNECTED
            NetworkInfo.DetailedState.BLOCKED -> NetworkInfo.State.DISCONNECTED
            else -> NetworkInfo.State.CONNECTING
        }
        shadowOf(cm).addNetwork(network, ShadowNetworkInfo.newInstance(state, ConnectivityManager.TYPE_WIFI, 0, true, coarse))
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        if (vpn) shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_VPN)
        if (internet) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (restricted) {
            shadowOf(caps).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        } else {
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        }
        shadowOf(cm).setNetworkCapabilities(network, caps)
        return network
    }

    @Test fun aWifiStillGettingItsAddressIsNoWifiYet() {
        // CONNECTING, as Android's agent is until markConnected (the Honor's
        // "ni{WIFI CONNECTING"; review r11b, N5).
        wifi(147, NetworkInfo.DetailedState.CONNECTING)
        assertFalse(NetworkRevive.onWifi(context))
        assertNull(NetworkRevive.wifiHandle(context))
    }

    @Test fun aConnectedWifiIsWifiWithItsOwnHandle() {
        val first = wifi(146, NetworkInfo.DetailedState.CONNECTED)
        assertTrue(NetworkRevive.onWifi(context))
        assertEquals(first.networkHandle, NetworkRevive.wifiHandle(context))
        shadowOf(cm).clearAllNetworks()
        val second = wifi(147, NetworkInfo.DetailedState.CONNECTED)
        assertEquals("a new connection, a new handle", second.networkHandle, NetworkRevive.wifiHandle(context))
        assertTrue(first.networkHandle != second.networkHandle)
    }

    /** What Android tells an app whose own sockets it blocks (Doze, the
     *  standby buckets, Battery Saver, an always-on VPN that blocks without
     *  it) in place of the state: still Wi-Fi - it says nothing of the
     *  Wi-Fi, and Wireless debugging is Android's, up whatever JemRec's
     *  block (review r11b, L2). */
    @Test fun aWifiBlockedForTheAppIsStillWifi() {
        val network = wifi(148, NetworkInfo.DetailedState.BLOCKED)
        assertFalse("as Android has it", cm.getNetworkInfo(network)!!.isConnected)
        assertTrue(NetworkRevive.onWifi(context))
        assertEquals(network.networkHandle, NetworkRevive.wifiHandle(context))
    }

    /** A network gone since it was listed: getNetworkInfo says null ("null
     *  if the Network is not valid"), which is no network (review r11b,
     *  N1). */
    @Test fun aNetworkGoneIsNotConnected() {
        assertFalse(NetworkRevive.connected(cm, ShadowNetwork.newInstance(149)))
    }

    /** The phone's own Wi-Fi - internet as a capability, unrestricted -
     *  before a second one, which Wireless debugging does not follow
     *  (review r11b, L6), each kind as Android builds it
     *  (ClientModeImpl.getCapabilities): an OEM-paid one keeps internet and
     *  is restricted; a local-only one is unrestricted with no internet
     *  (review r11c, L1). */
    @Test fun thePhonesOwnWifiBeforeASecondOne() {
        for ((kind, internet, restricted) in listOf(Triple("OEM-paid", true, true), Triple("local-only", false, false))) {
            // Both ways round: Robolectric lists networks in its own order,
            // and one of the two puts the second Wi-Fi first.
            var secondFirst = false
            for ((second, ownId) in listOf(140 to 147, 147 to 140)) {
                shadowOf(cm).clearAllNetworks()
                wifi(second, NetworkInfo.DetailedState.CONNECTED, internet = internet, restricted = restricted)
                val own = wifi(ownId, NetworkInfo.DetailedState.CONNECTED, internet = true)
                @Suppress("DEPRECATION") // allNetworks: the order wifiNetwork reads
                if (cm.allNetworks.first() != own) secondFirst = true
                assertEquals(kind, own.networkHandle, NetworkRevive.wifiHandle(context))
            }
            assertTrue("$kind: the second Wi-Fi listed first in one of the two", secondFirst)
        }
    }

    /** A local-only Wi-Fi - no internet - that took the phone's only
     *  connection can be the one Wireless debugging is on: still Wi-Fi
     *  (review r11c, N6). */
    @Test fun aLocalOnlyWifiAloneIsStillWifi() {
        val local = wifi(150, NetworkInfo.DetailedState.CONNECTED)
        assertEquals(local.networkHandle, NetworkRevive.wifiHandle(context))
        assertTrue(NetworkRevive.onWifi(context))
    }

    @Test fun aVpnOverWifiIsNotTheWifi() {
        wifi(151, NetworkInfo.DetailedState.CONNECTED, vpn = true)
        assertFalse(NetworkRevive.onWifi(context))
        assertNull(NetworkRevive.wifiHandle(context))
    }
}
