package com.otojeta.peugeot407;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** Bounded wire I/O. Each run owns its resources so a stopped run cannot close a new one. */
public final class RemoteTransport {
    static final int MAX_LINE = 16 * 1024;
    static final int MAX_CATCHUP = 256 * 1024;
    static final class LimitException extends IOException {
        LimitException(String message) { super(message); }
    }
    static final class RateLimitException extends IOException {
        final long retryAfterMs;
        RateLimitException(long retryAfterMs) {
            super("HTTP 429");
            this.retryAfterMs = retryAfterMs;
        }
    }

    public static long parseRetryAfterMs(String header) {
        if (header != null) {
            try {
                long sec = Long.parseLong(header.trim());
                if (sec > 0) {
                    return Math.max(15_000L, Math.min(300_000L, sec * 1000L));
                }
            } catch (NumberFormatException ignored) { }
        }
        return 60_000L;
    }

    static final class Run {
        final long generation;
        private boolean closed;
        private final Set<HttpURLConnection> connections = new HashSet<>();
        private final Set<Closeable> sockets = new HashSet<>();
        private final Set<Thread> threads = new HashSet<>();

        private final java.util.function.LongSupplier clock;
        Run(long generation) { this(generation,()->System.nanoTime()/1_000_000L); }
        Run(long generation, java.util.function.LongSupplier clock) {
            this.generation = generation;
            this.clock = clock;
        }
        synchronized boolean active() { return !closed; }
        synchronized void own(HttpURLConnection c) throws IOException {
            if (closed) { c.disconnect(); throw new IOException("Stopped"); }
            connections.add(c);
        }
        synchronized void own(Closeable c) throws IOException {
            if (closed) { c.close(); throw new IOException("Stopped"); }
            sockets.add(c);
        }
        synchronized void release(Closeable c) { sockets.remove(c); }
        void release(HttpURLConnection c) {
            synchronized (this) { connections.remove(c); }
            c.disconnect();
        }
        synchronized void launch(String name, Runnable body) {
            if (closed) return;
            Thread thread = new Thread(() -> {
                try { if (active()) body.run(); }
                finally { synchronized (Run.this) { threads.remove(Thread.currentThread()); } }
            }, name);
            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        }
        void close() {
            HttpURLConnection[] cs;
            Closeable[] ss;
            Thread[] ts;
            synchronized (this) {
                closed = true;
                notifyAll();
                cs = connections.toArray(new HttpURLConnection[0]);
                ss = sockets.toArray(new Closeable[0]);
                ts = threads.toArray(new Thread[0]);
                connections.clear(); sockets.clear(); threads.clear();
            }
            for (Thread t : ts) t.interrupt();
            for (Closeable s : ss) try { s.close(); } catch (IOException ignored) { }
            for (HttpURLConnection c : cs) {
                // Some HttpURLConnection implementations wait for a blocking read in disconnect().
                // Never make the Activity/service lifecycle wait for the 90-second stream timeout.
                Thread closer = new Thread(c::disconnect, "p407-http-close");
                closer.setDaemon(true);
                closer.start();
            }
        }
        synchronized void pause(long millis) {
            if (closed || millis <= 0) return;
            try { wait(millis); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        synchronized void wake() { notifyAll(); }
        void delay(long millis) {
            long deadline = System.nanoTime() + millis * 1000000L;
            while (active()) {
                long remaining = (deadline - System.nanoTime()) / 1000000L;
                if (remaining <= 0) return;
                pause(remaining);
                if (Thread.currentThread().isInterrupted()) return;
            }
        }
    }

    interface LineConsumer { void accept(String line, long serverDate) throws IOException; }

    static String relay(String server, String topic) throws IOException {
        URL url = new URL(server);
        if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getHost().isEmpty()
                || url.getUserInfo() != null || url.getQuery() != null || url.getRef() != null) {
            throw new IOException("Relay requires HTTPS");
        }
        return server.replaceAll("/+$", "") + "/" + topic;
    }

    public static boolean isPrivateLanAddress(java.net.InetAddress addr) {
        if (addr == null) return false;
        if (addr.isLoopbackAddress()) return true;
        if (!(addr instanceof java.net.Inet4Address)) return false;
        byte[] bytes = addr.getAddress();
        int a = bytes[0] & 255, b = bytes[1] & 255;
        return a == 10 || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168) || (a == 169 && b == 254);
    }

    private static URL privateTarget(URL url) throws IOException {
        if (url.getHost().isEmpty() || url.getUserInfo()!=null || url.getRef()!=null)
            throw new IOException("Invalid LAN target");
        java.net.InetAddress[] addresses = java.net.InetAddress.getAllByName(url.getHost());
        for (java.net.InetAddress addr : addresses) {
            if (!isPrivateLanAddress(addr)) throw new IOException("Non-LAN HTTP address");
        }
        // Pin the validated address so connection setup cannot resolve a different peer.
        return new URL("http", addresses[0].getHostAddress(), url.getPort(), url.getFile());
    }

    static String lan(String host, String path) throws IOException {
        String trimmed = host == null ? "" : host.trim();
        if (trimmed.isEmpty() || trimmed.contains("/") || trimmed.contains("@")
                || trimmed.contains("?") || trimmed.contains("#") || trimmed.contains(":")) {
            throw new IOException("Invalid LAN hostname");
        }
        URL url = new URL("http", trimmed, 8407, path);
        return privateTarget(url).toExternalForm();
    }

    static String cursor(String id) throws IOException {
        return id == null || id.isEmpty() ? "all" : URLEncoder.encode(id, "UTF-8");
    }

    static HttpURLConnection open(Run run, String address, String method, boolean stream,
                                  String authHeaderName, String authHeaderValue) throws IOException {
        URL target = new URL(address);
        boolean isLan = "http".equalsIgnoreCase(target.getProtocol());
        if (!isLan && !"https".equalsIgnoreCase(target.getProtocol())) throw new IOException("Invalid protocol");
        HttpURLConnection c = (HttpURLConnection) (isLan
                ? privateTarget(target).openConnection(java.net.Proxy.NO_PROXY) : target.openConnection());
        c.setConnectTimeout(isLan ? 2500 : 10000);
        c.setReadTimeout(isLan ? 2500 : (stream ? 90000 : 15000));
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestMethod(method);
        if (authHeaderName != null && authHeaderValue != null) {
            c.setRequestProperty(authHeaderName, authHeaderValue);
        }
        run.own(c);
        return c;
    }

    static void checkResponse(HttpURLConnection c) throws IOException {
        int status = c.getResponseCode();
        if (status == 429) throw new RateLimitException(parseRetryAfterMs(c.getHeaderField("Retry-After")));
        if (status < 200 || status >= 300) throw new IOException("HTTP " + status);
    }

    static void post(Run run, String address, String encrypted, String authHeader) throws IOException {
        byte[] bytes = encrypted.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_LINE) throw new IOException("Payload too large");
        HttpURLConnection c = open(run, address, "POST", false, authHeader != null ? "X-P407-Auth" : null, authHeader);
        try {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            c.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = c.getOutputStream()) { out.write(bytes); }
            checkResponse(c);
        } finally { run.release(c); }
    }

    static String get(Run run, String address, String authHeader) throws IOException {
        HttpURLConnection c = open(run, address, "GET", false, authHeader != null ? "X-P407-Auth" : null, authHeader);
        try {
            checkResponse(c);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[1024];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (out.size() + n > MAX_LINE) throw new IOException("Payload too large");
                    out.write(buffer, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally { run.release(c); }
    }

    static long effectiveDate(long serverDate, long elapsedMs) {
        return serverDate > 0 && elapsedMs >= 0 && serverDate <= Long.MAX_VALUE - elapsedMs
                ? serverDate + elapsedMs : 0;
    }

    static long lines(Run run, String address, boolean stream, LineConsumer consumer) throws IOException {
        HttpURLConnection c = open(run, address, "GET", stream, null, null);
        try {
            checkResponse(c);
            long serverDate = c.getHeaderFieldDate("Date", 0L);
            long opened = run.clock.getAsLong();
            try (InputStream in = new java.io.BufferedInputStream(c.getInputStream())) {
                long total = 0;
                while (run.active()) {
                    byte[] line = readLine(in, MAX_LINE);
                    if (line == null || !run.active()) break;
                    total += line.length + 1L;
                    if (!stream && total > MAX_CATCHUP) throw new LimitException("Catchup too large");
                    long elapsedMs = run.clock.getAsLong() - opened;
                    consumer.accept(new String(line, StandardCharsets.UTF_8), effectiveDate(serverDate, elapsedMs));
                }
            }
            return serverDate;
        } finally { run.release(c); }
    }

    static byte[] readLine(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') return line.toByteArray();
            if (line.size() >= limit) throw new LimitException("Line too large");
            line.write(b);
        }
        return line.size() == 0 ? null : line.toByteArray();
    }

    static long backoff(int failures) { return failures <= 1 ? 20000L : failures == 2 ? 40000L : 90000L; }
    private RemoteTransport() { }
}
