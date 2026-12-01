package com.armory.downloadmanager;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/** Network state. */
final class Net {
    private Net() {}

    private static NetworkCapabilities active(ConnectivityManager cm) {
        Network n = cm.getActiveNetwork();
        return n == null ? null : cm.getNetworkCapabilities(n);
    }

    static boolean online(Context context) {
        NetworkCapabilities c = active(context.getSystemService(ConnectivityManager.class));
        return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    @SuppressWarnings("deprecation")
    static boolean unmetered(Context context) {
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities c = active(cm);
        if (c == null) return false;
        if (!c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return !cm.isActiveNetworkMetered();
        // A VPN can report itself as unmetered, so look at the network underneath.
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities u = cm.getNetworkCapabilities(n);
            if (u == null || u.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            boolean local = u.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || u.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
            if (local && u.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && u.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                return true;
            }
        }
        return false;
    }
}
