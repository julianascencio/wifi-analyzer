package com.asva.wifisurvey;

import android.net.Network;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/** Single-use HTTPS download on the caller's verified Wi-Fi network. */
final class WifiProbe {
    private static final String ENDPOINT = "https://speed.cloudflare.com/__down?bytes=";
    private static final int PILOT_BYTES = 250_000;
    private static final int MAX_BYTES = 20_000_000;
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);
    private final ConnectionFactory connections;
    private final LongSupplier clock;
    private final AtomicReference<HttpURLConnection> active = new AtomicReference<>();
    private volatile boolean cancelled;
    private long started;

    static final class Result {
        final long bytes;
        final double mbps;
        final double latencyMs;

        Result(long bytes, double mbps, double latencyMs) {
            this.bytes = bytes;
            this.mbps = mbps;
            this.latencyMs = latencyMs;
        }
    }

    WifiProbe(Network network) {
        this(url -> (HttpURLConnection) network.openConnection(url), System::nanoTime);
    }

    // Test seam for deterministic transfers and timing without a radio or external service.
    interface ConnectionFactory {
        HttpURLConnection open(URL url) throws IOException;
    }

    WifiProbe(ConnectionFactory connections, LongSupplier clock) {
        this.connections = connections;
        this.clock = clock;
    }

    /** Worker thread only. The median measures small HTTPS requests, including server time. */
    Result run() throws IOException {
        started = clock.getAsLong();
        download(1_000); // Exclude the initial DNS and TLS warm-up.
        long[] times = {download(1_000), download(1_000), download(1_000)};
        Arrays.sort(times);
        int bytes = PILOT_BYTES;
        long nanos = download(bytes);
        if (nanos < SECOND) {
            // Aim for two seconds of transfer while bounding data use on fast links.
            bytes = (int) Math.min(MAX_BYTES, PILOT_BYTES * 2L * SECOND / nanos);
            nanos = download(bytes);
        }
        checkActive();
        return new Result(bytes, bytes * 8_000.0 / nanos, times[1] / 1_000_000.0);
    }

    /** May be called on the UI thread. Socket cleanup can block, so keep it off that thread. */
    void cancel() {
        cancelled = true;
        HttpURLConnection connection = active.getAndSet(null);
        if (connection != null) {
            new Thread(connection::disconnect, "wifi-probe-cancel").start();
        }
    }

    private void checkActive() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Test cancelled.");
        }
        if (clock.getAsLong() - started >= 30 * SECOND) {
            throw new SocketTimeoutException("Test timed out.");
        }
    }

    private long download(int bytes) throws IOException {
        checkActive();
        HttpURLConnection connection = connections.open(new URL(ENDPOINT + bytes));
        active.set(connection);
        try {
            checkActive();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("Cache-Control", "no-store, no-cache");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(5_000);
            byte[] buffer = new byte[32 * 1024];
            long start = clock.getAsLong();
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("Speed test server unavailable. Check your Wi-Fi sign-in.");
            }
            long length = connection.getContentLengthLong();
            String encoding = connection.getContentEncoding();
            if ((length >= 0 && length != bytes)
                    || (encoding != null && !encoding.equalsIgnoreCase("identity"))) {
                throw new IOException("Unexpected speed test response.");
            }
            try (InputStream stream = connection.getInputStream()) {
                int remaining = bytes;
                while (remaining > 0) {
                    checkActive();
                    int count = stream.read(buffer, 0, Math.min(remaining, buffer.length));
                    if (count < 1) throw new IOException("Incomplete speed test download.");
                    remaining -= count;
                }
                checkActive();
                if (stream.read() != -1) throw new IOException("Unexpected speed test size.");
                long elapsed = clock.getAsLong() - start;
                if (elapsed <= 0) throw new IOException("Invalid download timing.");
                return elapsed;
            }
        } finally {
            if (active.compareAndSet(connection, null)) connection.disconnect();
        }
    }
}
