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
 * Event-driven: Android calls back on link changes; nothing is polled. The watch exists
 * only while the XREAL output setting is on.
 */
final class PhoneXrealLink {
    private static final String TAG = "PhoneXreal";
    private static final Set<Network> sGlasses = ConcurrentHashMap.newKeySet();
    private static boolean sStarted;
    private static ConnectivityManager.NetworkCallback sCallback;
    /** The user moved playback back to the phone: no automatic output until the glasses are replugged */
    private static volatile boolean sPhoneChosen;

    private PhoneXrealLink() {}

    static void choosePhone(boolean phone) {
        sPhoneChosen = phone;
    }

    static boolean phoneChosen() {
        return sPhoneChosen;
    }

    static boolean connected(Context context) {
        start(context);
        return !sGlasses.isEmpty();
    }

    /** The setting was turned off: stop listening (the watch starts again on the next check). */
    static synchronized void stop(Context context) {
        if (!sStarted) return;
        sStarted = false;
        sGlasses.clear();
        ConnectivityManager connectivity = context.getApplicationContext().getSystemService(ConnectivityManager.class);
        if (connectivity != null && sCallback != null) {
            try {
                connectivity.unregisterNetworkCallback(sCallback);
            } catch (RuntimeException ignored) {}
        }
        sCallback = null;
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
            sCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onLinkPropertiesChanged(Network network, LinkProperties link) {
                    update(network, link);
                }

                @Override public void onLost(Network network) {
                    if (sGlasses.remove(network)) disconnected();
                }
            };
            connectivity.registerNetworkCallback(request, sCallback);
        } catch (RuntimeException e) {
            Log.d(TAG, "network watch failed: " + e);
        }
    }

    private static void update(Network network, LinkProperties link) {
        boolean glasses = link != null && isGlassesLink(link);
        if (glasses) {
            if (sGlasses.add(network)) Log.d(TAG, "glasses connected");
        } else if (sGlasses.remove(network)) {
            disconnected();
        }
    }

    private static void disconnected() {
        Log.d(TAG, "glasses disconnected");
        if (sGlasses.isEmpty()) sPhoneChosen = false; // a fresh plug-in goes back to automatic output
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
