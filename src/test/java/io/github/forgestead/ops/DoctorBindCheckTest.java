package io.github.forgestead.ops;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T-056 TC-050: 실효 바인드 주소 판정 — 루프백은 ok, 그 밖은 warn(FAIL 아님), DNS 조회 없음. */
class DoctorBindCheckTest {

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "127.0.0.2", "::1", "localhost", "[::1]", " LOCALHOST ",
            "0:0:0:0:0:0:0:1", "127.255.255.255", "::ffff:127.0.0.1"})
    void loopbackIsOk_TC050(String address) {
        Map<String, Object> c = Doctor.bindCheck(address);
        assertEquals("ok", c.get("status"));
        assertEquals("bind", c.get("key"));
        assertFalse(c.containsKey("hint"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "0.0.0.0", "::", "192.0.2.10", "198.51.100.3", "203.0.113.8", "example.invalid", "my-pc",
            "999.1.1.1", "127.0.0.256", "127.0.0.300", "127.0.0.01", "::127.0.0.1", "::ffff:0.0.0.0", "localhost.", "::1%1"})
    void nonLoopbackWarns_TC050(String address) {
        Map<String, Object> c = Doctor.bindCheck(address);
        assertEquals("warn", c.get("status"));
        assertTrue(String.valueOf(c.get("hint")).contains("SERVER_ADDRESS"));
    }

    @Test
    void warnDetailShowsAddressAndEmptyMeansAll_TC050() {
        assertTrue(String.valueOf(Doctor.bindCheck("0.0.0.0").get("detail")).contains("0.0.0.0"));
        assertTrue(String.valueOf(Doctor.bindCheck("").get("detail")).contains("모든 주소"));
    }

    /** 옥텟이 범위를 벗어난 IPv4 형식은 이름 조회로 빠지면 안 된다 — 즉시 WARN(조회가 있으면 느려지거나 결과가 달라진다). */
    @ParameterizedTest
    @ValueSource(strings = {"999.1.1.1", "127.0.0.256", "127.0.0.300"})
    void malformedIpv4WarnsWithoutLookup_TC050(String address) {
        assertTimeoutPreemptively(java.time.Duration.ofMillis(500), () -> {
            assertFalse(Doctor.isLoopback(address));
            assertEquals("warn", Doctor.bindCheck(address).get("status"));
        });
    }
}
