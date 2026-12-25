package com.example.docsync;

import com.example.docsync.Model.Step;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.function.LongUnaryOperator;

public final class HttpRetry {
    public interface Transport {
        Response get(URI uri, Duration timeout) throws IOException, InterruptedException;
    }
    @FunctionalInterface public interface Sleeper {
        void sleep(Duration delay) throws InterruptedException;
    }
    public static final class Response {
        private final int status;
        private final byte[] body;
        private final String retryAfter;
        private final boolean hasLink;
        public Response(int status, byte[] body, String retryAfter) {
            this(status, body, retryAfter, false);
        }
        public Response(int status, byte[] body, String retryAfter, boolean hasLink) {
            this.status = status;
            this.body = body.clone();
            this.retryAfter = retryAfter;
            this.hasLink = hasLink;
        }
        public int status() { return status; }
        public byte[] body() { return body.clone(); }
        public String retryAfter() { return retryAfter; }
        public boolean hasLink() { return hasLink; }
        @Override public String toString() { return "HTTP response " + status; }
    }

    private final Transport transport;
    private final Clock clock;
    private final Sleeper sleeper;
    private final LongUnaryOperator jitter;

    public HttpRetry(Transport transport, Clock clock, Sleeper sleeper, LongUnaryOperator jitter) {
        this.transport = Objects.requireNonNull(transport);
        this.clock = Objects.requireNonNull(clock);
        this.sleeper = Objects.requireNonNull(sleeper);
        this.jitter = Objects.requireNonNull(jitter);
    }

    public Step<Response> get(URI uri, Duration requestTimeout, Duration base, Duration cap, Instant deadline) {
        for (int attempt = 0; attempt < 4; attempt++) {
            Duration remaining = Duration.between(clock.instant(), deadline);
            if (remaining.isNegative() || remaining.isZero()) return Step.stop(Outcome.RETRY_EXHAUSTED);
            Response response = null;
            try {
                response = transport.get(uri, requestTimeout.compareTo(remaining) < 0 ? requestTimeout : remaining);
            } catch (HttpTimeoutException ex) {
                // Timeouts are retryable under the shared attempt budget.
            } catch (JdkReadTransport.MissingCredentialsException ex) {
                return Step.stop(Outcome.AUTH_FAILED);
            } catch (JdkReadTransport.UnsafeContentException ex) {
                return Step.stop(Outcome.BLOCKED_VALIDATION);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return Step.stop(Outcome.TRANSPORT_FAILED);
            } catch (IOException ex) {
                return Step.stop(Outcome.TRANSPORT_FAILED);
            }
            if (!clock.instant().isBefore(deadline)) return Step.stop(Outcome.RETRY_EXHAUSTED);
            if (response != null) {
                if (response.status() == 401) return Step.stop(Outcome.AUTH_FAILED);
                if (response.status() == 403) return Step.stop(Outcome.NOT_FOUND);
                if (response.status() == 404 || (response.status() >= 200 && response.status() < 300)) {
                    return Step.success(response);
                }
                if (response.status() != 429 && (response.status() < 500 || response.status() > 599)) {
                    return Step.stop(Outcome.TRANSPORT_FAILED);
                }
            }
            if (attempt == 3) return Step.stop(Outcome.RETRY_EXHAUSTED);
            long ceiling = Math.min(cap.toMillis(), base.toMillis() * (1L << attempt));
            long random = jitter.applyAsLong(ceiling);
            if (random < 0 || random > ceiling) throw new IllegalStateException("Invalid jitter");
            Duration delay = Duration.ofMillis(random);
            Duration retryAfter = response == null ? Duration.ZERO : retryAfter(response.retryAfter());
            if (retryAfter.compareTo(delay) > 0) delay = retryAfter;
            remaining = Duration.between(clock.instant(), deadline);
            if (delay.compareTo(remaining) >= 0) return Step.stop(Outcome.RATE_LIMITED);
            try {
                sleeper.sleep(delay);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return Step.stop(Outcome.TRANSPORT_FAILED);
            }
        }
        return Step.stop(Outcome.RETRY_EXHAUSTED);
    }

    private Duration retryAfter(String header) {
        if (header == null || header.isBlank()) return Duration.ZERO;
        try {
            if (header.matches("[0-9]+")) {
                long seconds = 0;
                for (int i = 0; i < header.length(); i++) {
                    int digit = header.charAt(i) - '0';
                    if (seconds > (Long.MAX_VALUE - digit) / 10) return Duration.ofSeconds(Long.MAX_VALUE);
                    seconds = seconds * 10 + digit;
                }
                return Duration.ofSeconds(seconds);
            }
            Instant date = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delay = Duration.between(clock.instant(), date);
            return delay.isNegative() ? Duration.ZERO : delay;
        } catch (DateTimeParseException | ArithmeticException ex) {
            return Duration.ZERO;
        }
    }
}
