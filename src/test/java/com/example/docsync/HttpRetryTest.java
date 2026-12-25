package com.example.docsync;

import static org.junit.jupiter.api.Assertions.*;

import com.example.docsync.Model.Step;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class HttpRetryTest {
    private static final URI URI_VALUE = URI.create("https://api.example.test/test");
    private static final Duration REQUEST = Duration.ofSeconds(1);
    private static final Duration BASE = Duration.ofMillis(100);
    private static final Duration CAP = Duration.ofSeconds(1);

    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Test void retriesAtMostThreeTimesWithCappedJitter() {
        TestClock clock = new TestClock();
        AtomicInteger calls = new AtomicInteger();
        List<Duration> waits = new ArrayList<>();
        HttpRetry retry = new HttpRetry((uri, timeout) -> {
            calls.incrementAndGet();
            return response(503, null);
        }, clock, delay -> { waits.add(delay); clock.now = clock.now.plus(delay); }, ceiling -> ceiling);
        assertEquals(Outcome.RETRY_EXHAUSTED, retry.get(URI_VALUE, REQUEST, BASE, CAP, clock.now.plusSeconds(5)).failure());
        assertEquals(4, calls.get());
        assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofMillis(400)), waits);
    }

    @Test void honorsRetryAfterDeltaAndDateAndDefersBeyondDeadline() {
        for (String header : List.of("2", "Thu, 1 Jan 2026 00:00:02 GMT")) {
            TestClock clock = new TestClock();
            List<Duration> waits = new ArrayList<>();
            AtomicInteger calls = new AtomicInteger();
            HttpRetry retry = new HttpRetry((uri, timeout) ->
                    calls.getAndIncrement() == 0 ? response(429, header) : response(200, null),
                    clock, delay -> { waits.add(delay); clock.now = clock.now.plus(delay); }, ceiling -> 0);
            assertNull(retry.get(URI_VALUE, REQUEST, BASE, CAP, clock.now.plusSeconds(5)).failure());
            assertEquals(List.of(Duration.ofSeconds(2)), waits);
        }
        TestClock clock = new TestClock();
        AtomicInteger calls = new AtomicInteger();
        HttpRetry retry = new HttpRetry((uri, timeout) -> { calls.incrementAndGet(); return response(429, "20"); },
                clock, delay -> fail("must not sleep"), ceiling -> 0);
        assertEquals(Outcome.RATE_LIMITED, retry.get(URI_VALUE, REQUEST, BASE, CAP, clock.now.plusSeconds(5)).failure());
        assertEquals(1, calls.get());
    }

    @Test void failsFastForAuthNotFoundAndOtherNetworkFailures() {
        for (int status : List.of(401, 403, 404, 302)) {
            TestClock clock = new TestClock();
            AtomicInteger calls = new AtomicInteger();
            HttpRetry retry = new HttpRetry((uri, timeout) -> { calls.incrementAndGet(); return response(status, null); },
                    clock, delay -> fail("must not sleep"), ceiling -> 0);
            Step<HttpRetry.Response> result = retry.get(URI_VALUE, REQUEST, BASE, CAP, clock.now.plusSeconds(5));
            if (status == 401) assertEquals(Outcome.AUTH_FAILED, result.failure());
            else if (status == 403) assertEquals(Outcome.NOT_FOUND, result.failure());
            else if (status == 404) assertEquals(404, result.value().status());
            else assertEquals(Outcome.TRANSPORT_FAILED, result.failure());
            assertEquals(1, calls.get());
        }
        TestClock clock = new TestClock();
        AtomicInteger calls = new AtomicInteger();
        HttpRetry retry = new HttpRetry((uri, timeout) -> { calls.incrementAndGet(); throw new IOException("unsafe"); },
                clock, delay -> fail("must not sleep"), ceiling -> 0);
        assertEquals(Outcome.TRANSPORT_FAILED, retry.get(URI_VALUE, REQUEST, BASE, CAP, clock.now.plusSeconds(5)).failure());
        assertEquals(1, calls.get());
    }

    @Test void timeoutsRetryAndMalformedRetryAfterFallsBack() {
        TestClock clock = new TestClock();
        AtomicInteger calls = new AtomicInteger();
        List<Duration> waits = new ArrayList<>();
        HttpRetry retry = new HttpRetry((uri, timeout) -> {
            if (calls.getAndIncrement() == 0) throw new HttpTimeoutException("unsafe");
            return calls.get() == 2 ? response(503, "not-a-date") : response(200, null);
        }, clock, delay -> { waits.add(delay); clock.now = clock.now.plus(delay); }, ceiling -> ceiling);
        assertNull(retry.get(URI_VALUE, REQUEST, BASE, CAP, clock.now.plusSeconds(5)).failure());
        assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(200)), waits);
        assertEquals(3, calls.get());
    }

    @Test void responseArrivingAfterDeadlineIsNotAccepted() {
        TestClock clock = new TestClock();
        HttpRetry retry = new HttpRetry((uri, timeout) -> {
            clock.now = clock.now.plusSeconds(5);
            return response(200, null);
        }, clock, delay -> fail("must not sleep"), ceiling -> 0);
        assertEquals(Outcome.RETRY_EXHAUSTED,
                retry.get(URI_VALUE, REQUEST, BASE, CAP, clock.now.plusSeconds(5)).failure());
    }

    @Test void veryLargeRetryAfterNeverRetriesEarly() {
        for (String header : List.of("10000000000", "99999999999999999999999999999999999999")) {
            TestClock clock = new TestClock();
            AtomicInteger calls = new AtomicInteger();
            HttpRetry retry = new HttpRetry((uri, timeout) -> {
                calls.incrementAndGet();
                return response(429, header);
            }, clock, delay -> fail("must not sleep"), ceiling -> 0);
            assertEquals(Outcome.RATE_LIMITED,
                    retry.get(URI_VALUE, REQUEST, BASE, CAP, clock.now.plusSeconds(5)).failure());
            assertEquals(1, calls.get());
        }
    }

    private static HttpRetry.Response response(int status, String retryAfter) {
        return new HttpRetry.Response(status, new byte[0], retryAfter);
    }
}
