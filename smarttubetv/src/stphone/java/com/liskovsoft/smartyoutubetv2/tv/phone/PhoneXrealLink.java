package com.liskovsoft.smartyoutubetv2.tv.phone;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.util.Log;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Whether XREAL glasses are plugged in. The glasses bring up a USB Ethernet link and hand
 * the phone 169.254.1.10 from their DHCP server (169.254.1.1); XREAL Stream talks to the
 * glasses over exactly that link, so its presence is the signal. No root needed.
 */
final class PhoneXrealLink {
    private static final String TAG = "PhoneXreal";
    private static final Set<Network> sGlasses = ConcurrentHashMap.newKeySet();
    private static boolean sStarted;

    private PhoneXrealLink() {}

    static boolean connected(Context context) {
        start(context);
        return !sGlasses.isEmpty();
    }

    private static synchronized void start(Context context) {
        if (sStarted) return;
        ConnectivityManager connectivity = context.getApplicationContext().getSystemService(ConnectivityManager.class);
        if (connectivity == null) return;
        sStarted = true;
        try {
            for (Network network : connectivity.getAllNetworks()) {
                update(network, connectivity.getLinkProperties(network));
            }
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
                    .build();
            connectivity.registerNetworkCallback(request, new ConnectivityManager.NetworkCallback() {
                @Override public void onLinkPropertiesChanged(Network network, LinkProperties link) {
                    update(network, link);
                }

                @Override public void onLost(Network network) {
                    if (sGlasses.remove(network)) Log.d(TAG, "glasses disconnected");
                }
            });
        } catch (RuntimeException e) {
            Log.d(TAG, "network watch failed: " + e);
        }
    }

    private static void update(Network network, LinkProperties link) {
        boolean glasses = link != null && isGlassesLink(link);
        if (glasses ? sGlasses.add(network) : sGlasses.remove(network)) {
            Log.d(TAG, glasses ? "glasses connected" : "glasses disconnected");
        }
    }

    private static boolean isGlassesLink(LinkProperties link) {
        for (LinkAddress address : link.getLinkAddresses()) {
            InetAddress ip = address.getAddress();
            if (!(ip instanceof Inet4Address)) continue;
            byte[] b = ip.getAddress();
            if ((b[0] & 0xff) == 169 && (b[1] & 0xff) == 254 && (b[2] & 0xff) == 1) return true;
        }
        return false;
    }
}
