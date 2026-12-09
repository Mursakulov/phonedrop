package net.phonedrop.receiver;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/** Finds the device's local IPv4 addresses. Pure Java. */
public final class NetUtil {

    public static final class Addr {
        public final String iface;
        public final String ip;
        public final int score;

        Addr(String iface, String ip, int score) {
            this.iface = iface;
            this.ip = ip;
            this.score = score;
        }
    }

    private NetUtil() {
    }

    /** Candidate addresses, best first. Empty if there is no usable network. */
    public static List<Addr> candidates() {
        List<Addr> out = new ArrayList<Addr>();
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis != null && nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                String n = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.ROOT);
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()) {
                        continue;
                    }
                    int score = 0;
                    if (n.startsWith("wlan") || n.startsWith("wifi") || n.startsWith("ap")) {
                        score += 100;
                    } else if (n.startsWith("eth")) {
                        score += 80;
                    }
                    if (a.isSiteLocalAddress()) {
                        score += 50;
                    }
                    if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("tun")
                            || n.startsWith("ppp") || n.startsWith("dummy") || n.startsWith("p2p")) {
                        score -= 100;
                    }
                    out.add(new Addr(ni.getName(), a.getHostAddress(), score));
                }
            }
        } catch (SocketException ignored) {
            // no interfaces available
        }
        Collections.sort(out, new Comparator<Addr>() {
            @Override
            public int compare(Addr x, Addr y) {
                return y.score - x.score;
            }
        });
        return out;
    }
}
