package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.exception.WorkerExecutionException;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

/**
 * Outbound HTTP guard for API jobs (Phase R3). Replaces pure string-prefix
 * checks with resolution-based validation:
 *
 * <ul>
 *   <li>Only {@code http/https}, no userinfo ({@code user@host} tricks).</li>
 *   <li>Explicit ports must belong to the configured set; when no set is
 *       configured, ports are unrestricted (backwards compatible).</li>
 *   <li>Cloud metadata endpoints are blocked unconditionally — allowlisting
 *       them is never permitted.</li>
 *   <li>Non-standard IP textual forms (bare decimal, hex, octal) are rejected:
 *       they exist only to dodge literal-IP filters. Use dotted-decimal or DNS.</li>
 *   <li>Otherwise the hostname is <em>resolved</em> and EVERY returned address
 *       must be globally routable — loopback, private, link-local, multicast,
 *       unspecified and IPv4-mapped-private addresses are rejected however they
 *       were written. This closes decimal/hex/DNS-name dodges that string
 *       matching cannot see.</li>
 *   <li>An explicitly allowlisted hostname skips the routability requirement
 *       (that is what the allowlist is for, e.g. in-cluster names that resolve
 *       to private IPs) but never skips userinfo/port/metadata rules.</li>
 * </ul>
 *
 * <p>Residual risks, documented not hidden: DNS may re-resolve differently
 * between validation and connect (rebinding TOCTOU), and redirect targets are
 * not re-validated. Strict environments should combine a tight allowlist with
 * read-only, authenticated downstreams.
 */
public final class OutboundHttpPolicy {

    /** DNS lookup hook; injectable so unit tests never touch real DNS. */
    public interface Dns {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private static final Set<String> METADATA_HOSTS = Set.of(
            "169.254.169.254", "metadata.google.internal", "metadata.google.internal.");

    private final Set<String> allowlistHosts;
    /** Null means no port restriction (default, backwards compatible). */
    private final Set<Integer> allowedPorts;
    private final Dns dns;

    public OutboundHttpPolicy(Set<String> allowlistHosts, Set<Integer> allowedPorts, Dns dns) {
        this.allowlistHosts = allowlistHosts == null ? Set.of() : Set.copyOf(allowlistHosts);
        this.allowedPorts = allowedPorts == null || allowedPorts.isEmpty() ? null : Set.copyOf(allowedPorts);
        this.dns = dns == null ? InetAddress::getAllByName : dns;
    }

    public void validate(String url) {
        URI uri;
        try {
            uri = URI.create(url.strip());
        } catch (Exception e) {
            throw new WorkerExecutionException("Invalid URL: " + url);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new WorkerExecutionException("Only http/https URLs allowed");
        }
        if (uri.getUserInfo() != null || uri.getAuthority().contains("@")) {
            throw new WorkerExecutionException("Userinfo in URL is not allowed");
        }
        String rawHost = uri.getHost();
        if (rawHost == null || rawHost.isBlank()) {
            throw new WorkerExecutionException("URL must have a host");
        }
        String host = stripTrailingDot(rawHost.toLowerCase(Locale.ROOT));
        if (METADATA_HOSTS.contains(host)) {
            throw new WorkerExecutionException("Blocked metadata address: " + host);
        }
        int port = uri.getPort();
        if (port != -1 && allowedPorts != null && !allowedPorts.contains(port)) {
            throw new WorkerExecutionException("Port " + port + " is not in the allowed set " + allowedPorts);
        }
        if (looksLikeObfuscatedIp(host)) {
            throw new WorkerExecutionException(
                    "Non-standard IP form is not allowed (use dotted-decimal or a DNS name): " + host);
        }
        boolean allowlisted = allowlistHosts.contains(host);
        if (!allowlistHosts.isEmpty() && !allowlisted) {
            throw new WorkerExecutionException("Host not in allowlist: " + host);
        }
        if (allowlisted) return;
        InetAddress[] addresses;
        try {
            addresses = dns.resolve(host);
        } catch (UnknownHostException e) {
            throw new WorkerExecutionException("Host does not resolve: " + host);
        }
        if (addresses == null || addresses.length == 0) {
            throw new WorkerExecutionException("Host does not resolve: " + host);
        }
        for (InetAddress address : addresses) {
            if (isNotRoutable(address)) {
                throw new WorkerExecutionException(
                        "Blocked non-routable address for " + host + ": " + address.getHostAddress()
                                + " (allowlist the hostname explicitly if in-cluster use is intended)");
            }
        }
    }

    static boolean isNotRoutable(InetAddress address) {
        if (address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()
                || address.isAnyLocalAddress()) {
            return true;
        }
        byte[] raw = address.getAddress();
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF, b1 = raw[1] & 0xFF;
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 192.0.0.0/24, 198.18.0.0/15 (benchmark),
            // 203.0.113.0/24, 224.0.0.0/4 already covered, 240.0.0.0/4 reserved.
            if (b0 == 0 || b0 >= 240) return true;
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return true;
            if (b0 == 192 && b1 == 0) return true;
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true;
            if (b0 == 203 && b1 == 0 && (raw[2] & 0xFF) == 113) return true;
        } else if (raw.length == 16) {
            // IPv4-mapped IPv6 (::ffff:a.b.c.d): judge the embedded IPv4.
            boolean mapped = true;
            for (int i = 0; i < 10; i++) if (raw[i] != 0) mapped = false;
            if (mapped && (raw[10] & 0xFF) == 0xFF && (raw[11] & 0xFF) == 0xFF) {
                int b0 = raw[12] & 0xFF, b1 = raw[13] & 0xFF;
                if (b0 == 127 || b0 == 10 || b0 == 0 || b0 >= 240) return true;
                if (b0 == 172 && b1 >= 16 && b1 <= 31) return true;
                if (b0 == 192 && b1 == 168) return true;
                if (b0 == 169 && b1 == 254) return true;
            }
        }
        return false;
    }

    private static boolean looksLikeObfuscatedIp(String host) {
        if (host.matches("^[0-9]+$")) return true; // bare decimal, e.g. 2130706433
        if (host.matches("^0[xX][0-9a-fA-F.]+$")) return true; // hex forms
        String[] parts = host.split("\\.", -1);
        if (parts.length >= 2 && parts.length <= 4) {
            boolean allNumeric = true;
            boolean anyOctal = false;
            for (String p : parts) {
                if (p.isEmpty()) { allNumeric = false; break; }
                if (p.matches("^0[0-9]+$")) anyOctal = true;
                else if (!p.matches("^[0-9]+$") && !p.matches("^0[xX][0-9a-fA-F]+$")) { allNumeric = false; break; }
            }
            // Standard dotted-decimal (4 plain decimal octets) is fine.
            if (allNumeric && !(parts.length == 4 && !anyOctal
                    && java.util.Arrays.stream(parts).allMatch(p -> p.matches("^[0-9]+$")))) {
                return true;
            }
        }
        return false;
    }

    private static String stripTrailingDot(String host) {
        return host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
    }
}
