package com.asva.wifisurvey;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.MloLink;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.os.Build;
import androidx.annotation.RequiresApi;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

/** One transient view of the phone's selected Wi-Fi network. Never written to survey storage. */
final class ConnectionDetails {
    private static final String UNKNOWN = "Unavailable";
    final String title, summary;
    final Map<String, String> radio = new LinkedHashMap<>();
    final Map<String, String> networkInfo = new LinkedHashMap<>();

    static ConnectionDetails read(Context context, Network network, NetworkCapabilities caps,
                                  LinkProperties lp, WifiMonitor.Link link) {
        if (network == null || caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            return new ConnectionDetails(null, null, null, null);
        }
        return new ConnectionDetails(context, caps, lp, link != null && network.equals(link.network) ? link : null);
    }

    private ConnectionDetails(Context context, NetworkCapabilities caps, LinkProperties lp, WifiMonitor.Link link) {
        if (caps == null) {
            title = "No direct Wi-Fi";
            summary = "Connect to Wi-Fi without VPN";
            return;
        }
        describeNetwork(caps, lp);
        WifiInfo info = link == null ? null : link.details;
        if (info == null && Build.VERSION.SDK_INT >= 31 && caps.getTransportInfo() instanceof WifiInfo wifi) {
            info = wifi;
        }
        boolean visible = info != null && locationAllowed(context);
        String ssid = visible ? name(info.getSSID()) : null;
        String bssid = visible ? address(info.getBSSID()) : null;
        title = ssid == null ? "Wi-Fi connected" : ssid;
        radio.put("Wi-Fi name (SSID)", ssid == null ? "Hidden or unavailable" : ssid);
        radio.put("Access point (BSSID)", bssid == null ? "Hidden or unavailable" : bssid);
        int mhz = info != null ? info.getFrequency() : link == null ? 0 : link.frequencyMhz;
        int dbm = info != null ? info.getRssi() : link == null ? 0 : link.rssiDbm;
        int speed = info != null ? info.getLinkSpeed() : link == null ? 0 : link.linkMbps;
        summary = signalSummary(mhz, dbm);
        radio.put("Signal (RSSI)", validRssi(dbm) ? dbm + " dBm" : UNKNOWN);
        if (mhz > 0) {
            radio.put("Band", band(mhz));
            radio.put("Frequency", mhz + " MHz");
            int channel = channel(mhz);
            if (channel > 0) radio.put("Channel", Integer.toString(channel));
        }
        if (info != null && Build.VERSION.SDK_INT >= 30) {
            radio.put("Wi-Fi standard", standard(info.getWifiStandard(), mhz));
        }
        if (info != null && Build.VERSION.SDK_INT >= 31) {
            radio.put("Security", security(info.getCurrentSecurityType()));
        }
        if (link != null && link.cache != null && bssid != null) {
            link.cache.describe(context, link, bssid, radio);
        }
        if (speed > 0) radio.put("Link speed", speed + " Mbps");
        if (info == null) return;
        if (Build.VERSION.SDK_INT >= 29) rates("Tx / Rx", info.getTxLinkSpeedMbps(), info.getRxLinkSpeedMbps());
        if (Build.VERSION.SDK_INT >= 30) {
            rates("Max supported Tx / Rx", info.getMaxSupportedTxLinkSpeedMbps(), info.getMaxSupportedRxLinkSpeedMbps());
        }
        if (Build.VERSION.SDK_INT >= 34 && info.getWifiStandard() == ScanResult.WIFI_STANDARD_11BE) {
            multiLink(info);
        }
    }

    private static boolean locationAllowed(Context context) {
        if (context == null || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) return false;
        if (Build.VERSION.SDK_INT < 28) return true;
        LocationManager location = context.getSystemService(LocationManager.class);
        return location != null && location.isLocationEnabled();
    }

    private void rates(String label, int tx, int rx) {
        if (tx > 0 || rx > 0) radio.put(label, rates(tx, rx));
    }

    private static String rates(int tx, int rx) {
        return (tx > 0 ? Integer.toString(tx) : "—") + " / " + (rx > 0 ? Integer.toString(rx) : "—") + " Mbps";
    }

    @RequiresApi(34)
    private void multiLink(WifiInfo wifi) {
        java.util.List<MloLink> links = wifi.getAssociatedMloLinks();
        if (links.size() > 1) {
            radio.put("Multi-link (MLO)", "BSSID identifies the association link. "
                + "Signal, frequency and rates refer to the strongest link.");
        }
        for (MloLink link : links) {
            StringJoiner line = new StringJoiner(" · ");
            if (link.getState() == MloLink.MLO_LINK_STATE_ACTIVE) line.add("Active");
            if (link.getState() == MloLink.MLO_LINK_STATE_IDLE) line.add("Idle");
            switch (link.getBand()) {
                case ScanResult.WIFI_BAND_24_GHZ: line.add("2.4 GHz"); break;
                case ScanResult.WIFI_BAND_5_GHZ: line.add("5 GHz"); break;
                case ScanResult.WIFI_BAND_6_GHZ: line.add("6 GHz"); break;
                case ScanResult.WIFI_BAND_60_GHZ: line.add("60 GHz"); break;
                case ScanResult.UNSPECIFIED: break;
            }
            if (link.getChannel() > 0) line.add("Ch " + link.getChannel());
            if (validRssi(link.getRssi())) line.add(link.getRssi() + " dBm");
            if (link.getTxLinkSpeedMbps() > 0 || link.getRxLinkSpeedMbps() > 0) {
                line.add("Tx / Rx " + rates(link.getTxLinkSpeedMbps(), link.getRxLinkSpeedMbps()));
            }
            if (line.length() != 0) radio.put("MLO link " + link.getLinkId(), line.toString());
        }
    }

    private void describeNetwork(NetworkCapabilities caps, LinkProperties lp) {
        networkInfo.put("Internet", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            ? "Sign-in required" : caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ? "Validated by Android" : caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ? "Not validated" : "Local connection only");
        networkInfo.put("Metered", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            ? "No" : Build.VERSION.SDK_INT >= 30
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED)
                ? "Temporarily unmetered" : "Yes");
        if (Build.VERSION.SDK_INT >= 28) {
            networkInfo.put("Network roaming", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
                ? "No" : "Roaming or unknown");
        }
        if (lp == null) return;
        StringJoiner address4 = new StringJoiner("\n"), address6 = new StringJoiner("\n");
        for (LinkAddress local : lp.getLinkAddresses()) {
            InetAddress ip = local.getAddress();
            int prefix = local.getPrefixLength();
            if (ip instanceof Inet4Address && address4.length() == 0) {
                int bits = ByteBuffer.wrap(ip.getAddress()).getInt();
                int mask = mask(prefix);
                networkInfo.put("IPv4 subnet", ipv4(bits & mask) + "/" + prefix);
                networkInfo.put("Subnet mask", ipv4(mask));
            }
            (ip instanceof Inet4Address ? address4 : address6).add(ip.getHostAddress() + "/" + prefix);
        }
        if (address4.length() > 0) networkInfo.put("Phone IPv4", address4.toString());
        if (address6.length() > 0) networkInfo.put("Phone IPv6", address6.toString());
        StringJoiner gateways = new StringJoiner("\n"), dns = new StringJoiner("\n");
        for (RouteInfo route : lp.getRoutes()) {
            InetAddress gateway = route.getGateway();
            if (route.isDefaultRoute() && gateway != null && !gateway.isAnyLocalAddress()) {
                gateways.add(gateway.getHostAddress());
            }
        }
        if (gateways.length() > 0) networkInfo.put("Gateway", gateways.toString());
        if (Build.VERSION.SDK_INT >= 30 && lp.getDhcpServerAddress() != null) {
            networkInfo.put("DHCP server", lp.getDhcpServerAddress().getHostAddress());
        }
        for (InetAddress server : lp.getDnsServers()) dns.add(server.getHostAddress());
        if (dns.length() > 0) networkInfo.put("DNS servers", dns.toString());
        if (Build.VERSION.SDK_INT >= 28) {
            String provider = clean(lp.getPrivateDnsServerName());
            networkInfo.put("Private DNS", !lp.isPrivateDnsActive() ? "Inactive" : provider == null ? "Active" : provider);
        }
        if (lp.getInterfaceName() != null) networkInfo.put("Interface", lp.getInterfaceName());
        if (Build.VERSION.SDK_INT >= 29 && lp.getMtu() > 0) networkInfo.put("MTU", lp.getMtu() + " bytes");
        if (Build.VERSION.SDK_INT >= 30 && lp.getNat64Prefix() != null) {
            networkInfo.put("NAT64 prefix", lp.getNat64Prefix().toString());
        }
    }

    static int mask(int prefix) {
        if (prefix < 0 || prefix > 32) throw new IllegalArgumentException("Invalid IPv4 prefix");
        return prefix == 0 ? 0 : -1 << (32 - prefix);
    }

    static String ipv4(int bits) {
        return (bits >>> 24) + "." + ((bits >>> 16) & 255) + "." + ((bits >>> 8) & 255) + "." + (bits & 255);
    }

    static String address(String value) {
        return WifiMonitor.validBssid(value) ? value.toUpperCase(Locale.ROOT) : null;
    }

    private static String clean(String value) {
        if (value == null || value.length() > 253 || value.trim().isEmpty()
                || value.matches("(?s).*[\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}].*")) return null;
        return value;
    }

    static String name(String raw) {
        if (raw == null) return null;
        if (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) raw = raw.substring(1, raw.length() - 1);
        return raw.equalsIgnoreCase("<unknown ssid>") ? null : clean(raw);
    }

    private static boolean validRssi(int dbm) { return dbm > -127 && dbm < 0; }

    private static String band(int mhz) {
        if (mhz >= 58_320 && mhz <= 69_120) return "60 GHz";
        return PathHistory.band(mhz);
    }

    static String signalSummary(int mhz, int dbm) {
        StringJoiner text = new StringJoiner("  ·  ");
        if (validRssi(dbm)) text.add(dbm + " dBm");
        if (mhz > 0) text.add(band(mhz));
        int channel = channel(mhz);
        if (channel > 0) text.add("Ch " + channel);
        return text.length() > 0 ? text.toString() : "Radio details unavailable";
    }

    static int channel(int mhz) {
        if (Build.VERSION.SDK_INT >= 31) return ScanResult.convertFrequencyMhzToChannelIfSupported(mhz);
        // Pre-Android 12 has no platform helper. Restrict fallback to known centre frequencies.
        if (mhz == 2484) return 14;
        if (mhz >= 2412 && mhz <= 2472 && (mhz - 2407) % 5 == 0) return (mhz - 2407) / 5;
        if (mhz % 5 != 0) return -1;
        if (mhz >= 5160 && mhz <= 5885) return (mhz - 5000) / 5;
        if (mhz == 5935) return 2;
        if (mhz >= 5955 && mhz <= 7115) return (mhz - 5950) / 5;
        return -1;
    }

    static String standard(int code, int mhz) {
        switch (code) {
            case ScanResult.WIFI_STANDARD_LEGACY: return "802.11a/b/g";
            case ScanResult.WIFI_STANDARD_11N: return "Wi-Fi 4 · 802.11n";
            case ScanResult.WIFI_STANDARD_11AC: return "Wi-Fi 5 · 802.11ac";
            case ScanResult.WIFI_STANDARD_11AX: return (mhz >= 5925 && mhz <= 7125
                ? "Wi-Fi 6E" : "Wi-Fi 6") + " · 802.11ax";
            case ScanResult.WIFI_STANDARD_11AD: return "WiGig · 802.11ad";
            case ScanResult.WIFI_STANDARD_11BE: return "Wi-Fi 7 · 802.11be";
            default: return UNKNOWN;
        }
    }

    static String security(int code) {
        switch (code) {
            case WifiInfo.SECURITY_TYPE_OPEN: return "Open";
            case WifiInfo.SECURITY_TYPE_WEP: return "WEP";
            case WifiInfo.SECURITY_TYPE_PSK: return "WPA / WPA2 Personal";
            case WifiInfo.SECURITY_TYPE_EAP: return "WPA / WPA2 Enterprise";
            case WifiInfo.SECURITY_TYPE_SAE: return "WPA3 Personal";
            case WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE: return "WPA3 Enterprise";
            case WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT: return "WPA3 Enterprise 192-bit";
            case WifiInfo.SECURITY_TYPE_OWE: return "Enhanced Open (OWE)";
            case WifiInfo.SECURITY_TYPE_WAPI_PSK: return "WAPI PSK";
            case WifiInfo.SECURITY_TYPE_WAPI_CERT: return "WAPI certificate";
            case WifiInfo.SECURITY_TYPE_OSEN: return "OSEN";
            case WifiInfo.SECURITY_TYPE_DPP: return "DPP";
            case WifiInfo.SECURITY_TYPE_PASSPOINT_R1_R2: return "Passpoint R1/R2";
            case WifiInfo.SECURITY_TYPE_PASSPOINT_R3: return "Passpoint R3";
            default: return UNKNOWN;
        }
    }
}
