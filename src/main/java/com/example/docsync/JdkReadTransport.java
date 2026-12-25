package com.example.docsync;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.Optional;
import java.util.function.Supplier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class JdkReadTransport implements HttpRetry.Transport {
    private static final int MAX_BYTES = 2_000_000;
    private final HttpClient client;
    private final Supplier<Optional<String>> credential;
    private final String accept;

    static final class MissingCredentialsException extends IOException {
        MissingCredentialsException() { super("Missing credentials"); }
    }
    static final class UnsafeContentException extends IOException {
        UnsafeContentException() { super("Unsafe response"); }
    }

    public JdkReadTransport(Duration connectTimeout, Credentials credentials) {
        this(connectTimeout, credentials::githubReadToken, "application/vnd.github+json");
    }

    public JdkReadTransport(Duration connectTimeout, Supplier<Optional<String>> credential, String accept) {
        this.client = HttpClient.newBuilder().connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.credential = credential;
        this.accept = accept;
    }

    @Override public HttpRetry.Response get(URI uri, Duration timeout) throws IOException, InterruptedException {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null) {
            throw new IOException("Unsafe endpoint");
        }
        String token = credential.get().orElseThrow(MissingCredentialsException::new);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Accept", accept)
                .header("Authorization", "Bearer " + token).GET().build();
        HttpResponse<byte[]> response = send(client, request, timeout);
        boolean success = response.statusCode() >= 200 && response.statusCode() < 300;
        if (success && unsafeResponse(response.body(), token)) {
            throw new UnsafeContentException();
        }
        return new HttpRetry.Response(response.statusCode(), success ? response.body() : new byte[0],
                response.headers().firstValue("Retry-After").orElse(null),
                !response.headers().allValues("Link").isEmpty());
    }

    static HttpResponse<byte[]> send(HttpClient client, HttpRequest request, Duration timeout)
            throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<byte[]>> pending = client.sendAsync(request, info ->
                info.statusCode() >= 200 && info.statusCode() < 300
                        ? new LimitedBody() : new CancelBody());
        try {
            return pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException ex) {
            pending.cancel(true);
            throw new HttpTimeoutException("Request deadline exceeded");
        } catch (InterruptedException ex) {
            pending.cancel(true);
            throw ex;
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof IOException io) throw io;
            throw new IOException("Request failed");
        }
    }

    private static final class CancelBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        @Override public CompletionStage<byte[]> getBody() { return result; }
        @Override public void onSubscribe(Flow.Subscription value) {
            value.cancel();
            result.complete(new byte[0]);
        }
        @Override public void onNext(List<ByteBuffer> buffers) { }
        @Override public void onError(Throwable error) { result.completeExceptionally(error); }
        @Override public void onComplete() { result.complete(new byte[0]); }
    }

    static boolean unsafeResponse(byte[] body, String token) {
        Redactor redactor = new Redactor(List.of(token));
        if (redactor.isUnsafe(new String(body, StandardCharsets.UTF_8))) return true;
        try {
            JsonNode json = new ObjectMapper().readTree(body);
            if (json != null && "base64".equals(json.path("encoding").asText())
                    && json.path("content").isTextual()) {
                String encoded = json.path("content").asText().replace("\r", "").replace("\n", "");
                byte[] decoded = Base64.getDecoder().decode(encoded);
                return redactor.isUnsafe(new String(decoded, StandardCharsets.UTF_8));
            }
        } catch (IOException | IllegalArgumentException ex) {
            return true;
        }
        return false;
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        @Override public CompletionStage<byte[]> getBody() { return result; }
        @Override public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            subscription.request(1);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > MAX_BYTES - output.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("Response too large"));
                    return;
                }
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                output.writeBytes(bytes);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable error) { result.completeExceptionally(error); }
        @Override public void onComplete() { result.complete(output.toByteArray()); }
    }
}
