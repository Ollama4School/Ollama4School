package com.ollama4school;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.util.Log;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.nio.channels.SocketChannel;

import javax.net.SocketFactory;

/**
 * Sends traffic to the PCs over Wi-Fi/Ethernet even when Android's default network is mobile data.
 *
 * Why: when the school Wi-Fi is weak or has no internet, Android (and Samsung's "switch to mobile
 * data") makes the cellular network the default. App sockets then leave through mobile data, where
 * 192.168.x.x does not exist, and every request fails although the phone is still on the Wi-Fi.
 * Binding to the Wi-Fi network fixes that. If there is no Wi-Fi/Ethernet network, the default is used.
 */
final class LocalNetwork {
    private static final String TAG = "Ollama4School";
    private static volatile ConnectivityManager cm;

    private LocalNetwork() { }

    /** Remembers the system service so later sockets can find the Wi-Fi network. */
    static void init(Context context) {
        if (cm == null && Build.VERSION.SDK_INT >= 23) {
            cm = (ConnectivityManager) context.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
        }
    }

    /** The connected Wi-Fi or Ethernet network with a private IPv4 address, or null. */
    static Network lan() {
        ConnectivityManager c = cm;
        if (c == null || Build.VERSION.SDK_INT < 23) return null;
        try {
            for (Network n : c.getAllNetworks()) {
                NetworkCapabilities caps = c.getNetworkCapabilities(n);
                if (caps == null || !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) continue;
                LinkProperties lp = c.getLinkProperties(n);
                if (lp == null) continue;
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return n;
                }
            }
        } catch (RuntimeException e) {
            Log.d(TAG, "could not look up the Wi-Fi network: " + e);
        }
        return null;
    }

    /** Like url.openConnection(), but over Wi-Fi/Ethernet when available. */
    static URLConnection open(URL url) throws IOException {
        Network n = lan();
        return n != null ? n.openConnection(url) : url.openConnection();
    }

    /** Binds a not-yet-connected channel to Wi-Fi/Ethernet when available. */
    static void bind(SocketChannel ch) {
        Network n = lan();
        if (n == null || Build.VERSION.SDK_INT < 23) return;
        try {
            n.bindSocket(ch.socket());
        } catch (IOException | RuntimeException e) {
            Log.d(TAG, "could not bind scan socket to Wi-Fi: " + e);
        }
    }

    /**
     * Socket factory for OkHttp. Looks the network up for every new socket, so it keeps working
     * after the Wi-Fi reconnects (the Network object changes then).
     */
    static SocketFactory socketFactory() {
        return new SocketFactory() {
            private SocketFactory current() {
                Network n = lan();
                return n != null ? n.getSocketFactory() : SocketFactory.getDefault();
            }
            @Override public Socket createSocket() throws IOException {
                return current().createSocket();
            }
            @Override public Socket createSocket(String host, int port) throws IOException {
                return current().createSocket(host, port);
            }
            @Override public Socket createSocket(String host, int port, InetAddress localHost,
                                                 int localPort) throws IOException {
                return current().createSocket(host, port, localHost, localPort);
            }
            @Override public Socket createSocket(InetAddress host, int port) throws IOException {
                return current().createSocket(host, port);
            }
            @Override public Socket createSocket(InetAddress address, int port,
                                                 InetAddress localAddress, int localPort)
                    throws IOException {
                return current().createSocket(address, port, localAddress, localPort);
            }
        };
    }
}
