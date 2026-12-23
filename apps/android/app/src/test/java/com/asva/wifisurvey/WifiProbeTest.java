package com.asva.wifisurvey;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Synthetic responses only. No test connects to the Internet. */
public class WifiProbeTest {
    private long now;
    private final List<Integer> sizes = new ArrayList<>();

    private class Response extends HttpURLConnection {
        int status = 200;
        int size;
        long length = -1;
        String encoding;
        boolean disconnected;

        Response(URL url, int size) {
            super(url);
            this.size = size;
        }

        @Override public int getResponseCode() {
            assertFalse(getUseCaches());
            assertFalse(getInstanceFollowRedirects());
            assertEquals("identity", getRequestProperty("Accept-Encoding"));
            assertEquals(5_000, getConnectTimeout());
            assertEquals(5_000, getReadTimeout());
            return status;
        }
        @Override public void connect() { }
        @Override public boolean usingProxy() { return false; }
        @Override public void disconnect() { disconnected = true; }
        @Override public long getContentLengthLong() { return length; }
        @Override public String getContentEncoding() { return encoding; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[size]); }
    }

    private WifiProbe timed(int pilotMs) {
        int[] ms = {999, 13, 30, 8, pilotMs, 2_000};
        return new WifiProbe(url -> {
            assertEquals("https", url.getProtocol());
            assertEquals("speed.cloudflare.com", url.getHost());
            assertEquals("/__down", url.getPath());
            assertTrue(url.getQuery().matches("bytes=[0-9]+"));
            int bytes = Integer.parseInt(url.getQuery().substring(6));
            int elapsedMs = ms[sizes.size()];
            sizes.add(bytes);
            return new Response(url, bytes) {
                @Override public int getResponseCode() {
                    now += elapsedMs * 1_000_000L;
                    return super.getResponseCode();
                }
            };
        }, () -> now);
    }

    @Test public void excludesWarmupAndUsesMedianAndLastCompletedTransfer() throws IOException {
        WifiProbe.Result result = timed(100).run();
        assertEquals(Arrays.asList(1000, 1000, 1000, 1000, 250_000, 5_000_000), sizes);
        assertEquals(13.0, result.latencyMs, 0.0001);
        assertEquals(5_000_000, result.bytes);
        assertEquals(20, result.mbps, 0.0001);
    }

    @Test public void slowConnectionUsesOnlyPilot() throws IOException {
        WifiProbe.Result result = timed(2_000).run();
        assertEquals(5, sizes.size());
        assertEquals(250_000, result.bytes);
        assertEquals(1, result.mbps, 0.0001);
    }

    @Test public void fastConnectionRespectsPayloadBudget() throws IOException {
        assertEquals(20_000_000, timed(1).run().bytes);
        assertEquals(20_254_000, sizes.stream().mapToInt(Integer::intValue).sum());
    }

    @Test public void invalidOrIncompleteDownloadsNeverBecomeMeasurements() {
        for (int i = 0; i < 5; i++) {
            Response response = new Response(null, 1_000);
            switch (i) {
                case 0: response.status = 302; break;
                case 1: response.length = 5_000; break;
                case 2: response.encoding = "gzip"; break;
                case 3: response.size--; break;
                case 4: response.size++; break;
            }
            WifiProbe probe = new WifiProbe(url -> response, () -> ++now);
            assertThrows(IOException.class, probe::run);
            assertTrue(response.disconnected);
        }
    }

    @Test public void failedFinalDownloadDoesNotFallBackToPilot() {
        WifiProbe probe = new WifiProbe(url -> {
            int bytes = Integer.parseInt(url.getQuery().substring(6));
            sizes.add(bytes);
            return new Response(url, bytes > 250_000 ? 50 : bytes) {
                @Override public int getResponseCode() {
                    now += 100_000_000L;
                    return super.getResponseCode();
                }
            };
        }, () -> now);
        assertThrows(IOException.class, probe::run);
        assertEquals(6, sizes.size());
    }

    @Test public void cancellationDuringResponseAbortsRun() {
        WifiProbe[] probe = new WifiProbe[1];
        probe[0] = new WifiProbe(url -> new Response(url, 1000) {
            @Override public InputStream getInputStream() {
                probe[0].cancel();
                return super.getInputStream();
            }
        }, () -> ++now);
        assertThrows(InterruptedIOException.class, probe[0]::run);
    }

    @Test public void cancellationAndTimeoutProduceNoResult() {
        WifiProbe cancelled = timed(100);
        cancelled.cancel();
        assertThrows(InterruptedIOException.class, cancelled::run);
        assertTrue(sizes.isEmpty());
        assertThrows(SocketTimeoutException.class, timed(30_000)::run);
        assertEquals(5, sizes.size());
    }
}
