package com.example.carwithin;

import android.content.Context;
import android.net.Network;
import android.net.wifi.WifiManager;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Resolves the EasyConn instrument by mDNS on a car-AP, phone-hotspot or P2P interface. */
final class EasyConnDiscovery {
    record Endpoint(Inet4Address address, int port, String packageName) {}
    private record Name(String value, int next) {}

    private EasyConnDiscovery() {}

    static Endpoint find(Context context, Network network, String iface, Inet4Address local,
                         String expected, long timeoutMs) throws Exception {
        NetworkInterface networkInterface = NetworkInterface.getByName(iface);
        if (networkInterface == null) throw new IOException("网卡 " + iface + " 不存在");
        int prefix = 24;
        for (InterfaceAddress address : networkInterface.getInterfaceAddresses()) {
            if (local.equals(address.getAddress())) prefix = address.getNetworkPrefixLength();
        }
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wifi == null ? null : wifi.createMulticastLock("CarWithinEasyConn");
        if (lock != null) {
            lock.setReferenceCounted(false);
            lock.acquire();
        }
        try (MulticastSocket socket = new MulticastSocket(null)) {
            socket.setReuseAddress(true);
            if (network != null) {
                try {
                    network.bindSocket(socket);
                } catch (IOException e) {
                    // Multicast still leaves through the interface selected below; only the netId mark is missing.
                    android.util.Log.w("CarWithin", "mDNS bindSocket failed on " + iface + ": " + e.getMessage());
                }
            }
            // Must not bind to the unicast address: Linux then drops replies sent to 224.0.0.251.
            boolean standardPort = true;
            try {
                socket.bind(new InetSocketAddress(5353));
            } catch (IOException e) {
                // Another non-reusable 5353 owner: fall back to a legacy unicast query (RFC 6762 6.7).
                standardPort = false;
                socket.bind(new InetSocketAddress(0));
            }
            socket.setNetworkInterface(networkInterface);
            InetAddress group = InetAddress.getByName("224.0.0.251");
            socket.joinGroup(new InetSocketAddress(group, 5353), networkInterface);
            socket.setSoTimeout(200);
            byte[] query = query(standardPort);
            long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
            long nextQuery = 0;
            while (System.nanoTime() < deadline) {
                long now = System.nanoTime();
                if (now >= nextQuery) {
                    socket.send(new DatagramPacket(query, query.length, group, 5353));
                    nextQuery = now + 1_000_000_000L;
                }
                DatagramPacket packet = new DatagramPacket(new byte[2048], 2048);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (!(packet.getAddress() instanceof Inet4Address)
                        || !sameSubnet(local, (Inet4Address) packet.getAddress(), prefix)) continue;
                Endpoint endpoint = parse(packet.getData(), packet.getLength(), packet.getAddress(), expected);
                if (endpoint != null && sameSubnet(local, endpoint.address(), prefix)) return endpoint;
            }
            return null;
        } finally {
            if (lock != null && lock.isHeld()) lock.release();
        }
    }

    static boolean sameSubnet(Inet4Address a, Inet4Address b, int prefix) {
        if (prefix <= 0 || prefix > 32) prefix = 24;
        int mask = prefix == 32 ? -1 : ~(-1 >>> prefix);
        return (ByteBuffer.wrap(a.getAddress()).getInt() & mask) == (ByteBuffer.wrap(b.getAddress()).getInt() & mask);
    }

    private static byte[] query(boolean standardPort) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.write(new byte[]{0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0});
        writeName(out, "_EasyConn._tcp.local");
        // QU bit asks for a unicast reply as well; the 500AC answered by multicast in captures.
        out.write(new byte[]{0, 12, (byte) (standardPort ? 0x80 : 0), 1});
        return out.toByteArray();
    }

    static Endpoint parse(byte[] data, int length, InetAddress source, String expected) {
        try {
            if (length < 12) return null;
            int questions = u16(data, 4);
            int records = u16(data, 6) + u16(data, 8) + u16(data, 10);
            int offset = 12;
            for (int i = 0; i < questions; i++) offset = readName(data, length, offset).next() + 4;
            Map<String, String> txt = new HashMap<>();
            Map<String, Inet4Address> addresses = new HashMap<>();
            String serviceHost = null;
            int port = 0;
            boolean easyConn = false;
            for (int i = 0; i < records; i++) {
                Name owner = readName(data, length, offset);
                offset = owner.next();
                if (offset + 10 > length) return null;
                int type = u16(data, offset);
                int size = u16(data, offset + 8);
                offset += 10;
                if (offset + size > length) return null;
                String name = owner.value().toLowerCase(Locale.ROOT);
                easyConn |= name.contains("easyconn");
                if (type == 1 && size == 4) {
                    addresses.put(name, (Inet4Address) InetAddress.getByAddress(
                            new byte[]{data[offset], data[offset + 1], data[offset + 2], data[offset + 3]}));
                } else if (type == 33 && size >= 6 && name.contains("easyconn")) {
                    port = u16(data, offset + 4);
                    serviceHost = readName(data, length, offset + 6).value().toLowerCase(Locale.ROOT);
                } else if (type == 16 && name.contains("easyconn")) {
                    int p = offset;
                    int end = offset + size;
                    while (p < end) {
                        int n = data[p++] & 255;
                        if (p + n > end) return null;
                        String entry = new String(data, p, n, StandardCharsets.UTF_8);
                        p += n;
                        int split = entry.indexOf('=');
                        if (split > 0) txt.put(entry.substring(0, split).toLowerCase(Locale.ROOT), entry.substring(split + 1));
                    }
                }
                offset += size;
            }
            if (!easyConn) return null;
            String packageName = txt.get("packagename");
            if (packageName == null || packageName.isEmpty()) return null;
            if (port == 0) {
                String value = txt.get("port");
                if (value != null) port = Integer.parseInt(value);
            }
            Inet4Address address = serviceHost == null ? null : addresses.get(serviceHost);
            if (address == null && source instanceof Inet4Address) address = (Inet4Address) source;
            if (address == null || address.isLoopbackAddress() || port < 1 || port > 65535) return null;
            if (expected != null && !expected.equals(address.getHostAddress())) return null;
            return new Endpoint(address, port, packageName);
        } catch (Exception e) {
            return null;
        }
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 255) << 8) | (data[offset + 1] & 255);
    }

    private static Name readName(byte[] data, int length, int offset) throws IOException {
        StringBuilder name = new StringBuilder();
        int p = offset;
        int next = -1;
        int jumps = 0;
        while (true) {
            if (p >= length || ++jumps > 128) throw new IOException("Invalid DNS name");
            int size = data[p] & 255;
            if ((size & 0xc0) == 0xc0) {
                if (p + 1 >= length) throw new IOException("Truncated DNS pointer");
                if (next < 0) next = p + 2;
                p = ((size & 0x3f) << 8) | (data[p + 1] & 255);
                continue;
            }
            p++;
            if (size == 0) {
                if (next < 0) next = p;
                break;
            }
            if ((size & 0xc0) != 0 || p + size > length) throw new IOException("Invalid DNS label");
            if (name.length() > 0) name.append('.');
            name.append(new String(data, p, size, StandardCharsets.UTF_8));
            p += size;
        }
        return new Name(name.toString(), next);
    }

    private static void writeName(java.io.ByteArrayOutputStream out, String name) {
        for (String label : name.split("\\.")) {
            out.write(label.length());
            byte[] bytes = label.getBytes(StandardCharsets.UTF_8);
            out.write(bytes, 0, bytes.length);
        }
        out.write(0);
    }
}
