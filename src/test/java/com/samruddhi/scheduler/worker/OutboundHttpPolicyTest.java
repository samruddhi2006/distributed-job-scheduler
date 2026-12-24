package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.exception.WorkerExecutionException;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Offline unit tests: DNS is faked, so no network is ever touched. */
class OutboundHttpPolicyTest {

    private static OutboundHttpPolicy.Dns dns(String... ipLiterals) {
        return host -> {
            InetAddress[] addrs = new InetAddress[ipLiterals.length];
            for (int i = 0; i < ipLiterals.length; i++) {
                addrs[i] = InetAddress.getByName(ipLiterals[i]);
            }
            return addrs;
        };
    }

    private static OutboundHttpPolicy policy(String allowlist, String ports, OutboundHttpPolicy.Dns dns) {
        Set<String> hosts = allowlist.isBlank() ? Set.of() : Set.of(allowlist.split(","));
        Set<Integer> portSet = ports.isBlank() ? null
                : Set.of(ports.split(",")).stream().map(String::strip).map(Integer::parseInt)
                        .collect(java.util.stream.Collectors.toSet());
        return new OutboundHttpPolicy(hosts, portSet, dns);
    }

    @Test
    void allowsPublicResolvedHost() {
        assertDoesNotThrow(() -> policy("", "", dns("93.184.216.34")).validate("https://api.example.com/x"));
    }

    @Test
    void rejectsResolvedPrivateAddress() {
        var ex = assertThrows(WorkerExecutionException.class, () ->
                policy("", "", dns("10.1.2.3")).validate("http://internal.example.com/x"));
        assertTrue(ex.getMessage().contains("non-routable"), ex.getMessage());
    }

    @Test
    void rejectsResolvedLoopback() {
        assertThrows(WorkerExecutionException.class, () ->
                policy("", "", dns("127.0.0.1")).validate("http://evil.example.com/x"));
    }

    @Test
    void rejectsIpv4MappedPrivate() {
        assertThrows(WorkerExecutionException.class, () ->
                policy("", "", dns("::ffff:10.0.0.5")).validate("http://evil.example.com/x"));
    }

    @Test
    void rejectsDecimalAndHexIpForms() {
        var p = policy("", "", dns("93.184.216.34"));
        assertThrows(WorkerExecutionException.class, () -> p.validate("http://2130706433/x"));
        assertThrows(WorkerExecutionException.class, () -> p.validate("http://0x7f.0.0.1/x"));
        assertThrows(WorkerExecutionException.class, () -> p.validate("http://0177.0.0.1/x"));
        // Standard dotted-decimal still resolves normally (public here).
        assertDoesNotThrow(() -> p.validate("http://93.184.216.34/x"));
    }

    @Test
    void rejectsUserinfoTrick() {
        assertThrows(WorkerExecutionException.class, () ->
                policy("", "", dns("93.184.216.34")).validate("http://expected@evil.example.com/"));
    }

    @Test
    void metadataNeverAllowlisted() {
        var p = policy("169.254.169.254", "", dns("169.254.169.254"));
        assertThrows(WorkerExecutionException.class, () -> p.validate("http://169.254.169.254/latest"));
    }

    @Test
    void allowlistedPrivateHostnamePassesWithoutDns() {
        OutboundHttpPolicy.Dns exploding = host -> { throw new AssertionError("DNS must not be consulted"); };
        assertDoesNotThrow(() -> policy("scheduler", "", exploding).validate("http://scheduler:8080/health"));
    }

    @Test
    void portRestrictionIsOptIn() {
        // Unrestricted by default (backwards compatible).
        assertDoesNotThrow(() -> policy("", "", dns("93.184.216.34")).validate("http://api.example.com:8080/x"));
        // Restricted when configured.
        var restricted = policy("", "80,443", dns("93.184.216.34"));
        assertThrows(WorkerExecutionException.class, () -> restricted.validate("http://api.example.com:8080/x"));
        assertDoesNotThrow(() -> restricted.validate("https://api.example.com/x"));
    }

    @Test
    void rejectsNonHttpScheme() {
        assertThrows(WorkerExecutionException.class, () ->
                policy("", "", dns("93.184.216.34")).validate("ftp://api.example.com/x"));
    }
}
