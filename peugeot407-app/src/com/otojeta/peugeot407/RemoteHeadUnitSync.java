package com.otojeta.peugeot407;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Head-unit relay publisher, command subscriber and optional challenge-authenticated LAN endpoint. */
public final class RemoteHeadUnitSync {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_LAN_NONCES = 32;
    private static final long LAN_NONCE_TTL_MS = 15_000L;

    private final HeatHistory.IdleProgress idle = new HeatHistory.IdleProgress();
    private final AppState state;
    private final AppPrefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicLong generation = new AtomicLong();
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicLong urgent = new AtomicLong();
    private final AtomicLong forceNow = new AtomicLong();
    private final java.util.LinkedHashSet<String> seenCommands = new java.util.LinkedHashSet<>();
    private final LinkedHashMap<String, Long> lanNonces = new LinkedHashMap<>();
    private final long createdElapsed = SystemClock.elapsedRealtime();
    private volatile long lastCommandElapsed;
    private volatile String bootId = "";
    private volatile RemoteTransport.Run run;

    public RemoteHeadUnitSync(AppState state, AppPrefs prefs) { this.state = state; this.prefs = prefs; }

    private static String randomHex16() {
        byte[] b = new byte[16];
        RANDOM.nextBytes(b);
        return RemoteCrypto.hex(b);
    }

    public synchronized void start() {
        if (run != null || prefs.isPhoneMode() || (!prefs.isRemoteSyncEnabled()&&!prefs.nearby()&&!prefs.localWifi())) return;
        final RemoteTransport.Run r = new RemoteTransport.Run(generation.incrementAndGet(),SystemClock::elapsedRealtime);
        run = r;
        bootId = randomHex16();
        seenCommands.clear();
        lanNonces.clear();
        final String code = prefs.getOrCreateHeadUnitPairingCode();
        final String server = prefs.getRelayServerUrl();
        synchronized (AppPrefs.class) {
            if (!code.equals(prefs.getOrCreateHeadUnitPairingCode()) || !ensurePairingScope(code)) {
                run=null;
                r.close();
                state.remoteSyncStatus="Не удалось сохранить привязку";
                return;
            }
        }
        if(prefs.nearby())r.launch("p407-local",()->Nearby.server(r,code,
            ()->active(r)&&!prefs.isPhoneMode()&&prefs.nearby()&&code.equals(prefs.getOrCreateHeadUnitPairingCode()),
            ()->snapshot(),prefs.application));
        if(prefs.localWifi())r.launch("407-wifi",()->KiwiWifi.serve(r,code,
            ()->active(r)&&!prefs.isPhoneMode()&&prefs.localWifi()&&code.equals(prefs.getOrCreateHeadUnitPairingCode()),
            ()->snapshot(),prefs.application));
        if(!prefs.isRemoteSyncEnabled()){status(r,"Локально");return;}
        status(r, "Подключение…");
        r.launch("p407-state-publish", () -> publishLoop(r, code, server));
        r.launch("p407-commands", () -> commandLoop(r, code, server));
        if (prefs.isLanDirectEnabled()) r.launch("p407-lan-server", () -> lanLoop(r, code));
    }

    public synchronized void reload() { stop(); start(); }

    public synchronized void stop() {
        generation.incrementAndGet();
        RemoteTransport.Run old = run;
        run = null;
        if (old != null) old.close();
        state.remoteSyncStatus = "Выключено";
        state.notifyListeners();
    }

    private boolean active(RemoteTransport.Run r) {
        return run == r && generation.get() == r.generation && r.active();
    }

    public void notifyUrgentChange() {
        urgent.incrementAndGet();
        RemoteTransport.Run r = run;
        if (r != null) r.wake();
    }

    public void pushNow() {
        urgent.incrementAndGet();
        forceNow.incrementAndGet();
        RemoteTransport.Run r = run;
        if (r != null) r.wake();
    }

    private static String formatClock(long epochMs) {
        return new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date(epochMs));
    }

    private static String formatClockShort(long epochMs) {
        return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(new java.util.Date(epochMs));
    }

    private void status(RemoteTransport.Run r, String value) {
        main.post(() -> { synchronized (RemoteHeadUnitSync.this) {
            if (!active(r)) return;
            state.remoteSyncStatus = value;
            state.notifyListeners();
        } });
    }

    private RemoteProtocol.RemoteSnapshot snapshot() {
        RemoteProtocol.RemoteSnapshot data=state.buildRemoteSnapshot(
                sequence.incrementAndGet(), (SystemClock.elapsedRealtime() - createdElapsed) / 1000L, bootId);
        data.idleProgress=idle.observe(data);
        return data;
    }

    private String encryptedSnapshot(String code) throws Exception {
        RemoteProtocol.RemoteSnapshot data=snapshot();
        String packet=RemoteCrypto.encrypt(RemoteProtocol.serializeSnapshot(data),code);
        if(packet.length()>4000){
            data.extra="";
            packet=RemoteCrypto.encrypt(RemoteProtocol.serializeSnapshot(data),code);
        }
        if(packet.length()>4000){
            data.history="";
            packet=RemoteCrypto.encrypt(RemoteProtocol.serializeSnapshot(data),code);
        }
        return packet;
    }

    private void publishLoop(RemoteTransport.Run r, String code, String server) {
        long lastAttempt = -60000L;
        long retryAt = 0L;
        long publishedUrgent = -1L;
        long publishedForce = -1L;
        int failures = 0;
        while (authorized(r, code)) {
            long now = SystemClock.elapsedRealtime();
            long period = now - createdElapsed < 5 * 60000L
                    || (lastCommandElapsed > 0 && now - lastCommandElapsed < 120000L) ? 15000L : 60000L;
            long requested = urgent.get();
            long forced = forceNow.get();
            boolean isForced = (forced != publishedForce);
            long due = isForced ? now : Math.max(retryAt, lastAttempt + (requested != publishedUrgent ? 4000L : period));
            if (now < due) { r.pause(Math.min(1000L, due - now)); continue; }
            lastAttempt = now;
            if (isForced) status(r, "Отправка снимка…");
            try {
                RemoteTransport.post(r, RemoteTransport.relay(server, RemoteCrypto.deriveStateTopic(code)),
                        encryptedSnapshot(code), null);
                publishedUrgent = requested;
                publishedForce = forced;
                failures = 0;
                retryAt = 0L;
                long sentAt = System.currentTimeMillis();
                state.remoteLastSentEpochMs = sentAt;
                status(r, "Отправлено в " + formatClock(sentAt));
            } catch (RemoteTransport.RateLimitException rl) {
                publishedForce = forced;
                retryAt = SystemClock.elapsedRealtime() + rl.retryAfterMs;
                status(r, "Лимит сервера · пауза " + (rl.retryAfterMs / 1000L) + " с");
            } catch (Exception e) {
                publishedForce = forced;
                retryAt = SystemClock.elapsedRealtime() + RemoteTransport.backoff(++failures);
                long prev = state.remoteLastSentEpochMs;
                status(r, prev > 0 ? "Нет связи · посл. " + formatClockShort(prev) : "Нет связи · повтор позже");
            }
        }
    }

    private void commandLoop(RemoteTransport.Run r, String code, String server) {
        int failures = 0;
        boolean caughtUp = false;
        final String[] cursor = {null};
        final long[] catchupDate = {0L};
        while (active(r)) {
            try {
                String base = RemoteTransport.relay(server, RemoteCrypto.deriveCommandTopic(code));
                if (!caughtUp) {
                    catchupDate[0] = RemoteTransport.lines(r, base + "/json?poll=1&since=12h", false, (line, date) -> {
                        catchupDate[0] = date;
                        RemoteProtocol.NtfyEnvelope env = RemoteProtocol.parseNtfyJsonLine(line);
                        if (env == null || !"message".equals(env.event)) return;
                        cursor[0] = env.id;
                        acceptCommand(r, code, env.message, true, env.time, date, false);
                    });
                    if (catchupDate[0] <= 0) throw new IOException("Relay Date missing");
                    caughtUp = true;
                    failures = 0;
                }
                RemoteTransport.lines(r, base + "/json?since=" + RemoteTransport.cursor(cursor[0]), true,
                        (line, date) -> {
                            RemoteProtocol.NtfyEnvelope env = RemoteProtocol.parseNtfyJsonLine(line);
                            if (env == null || !"message".equals(env.event)) return;
                            cursor[0] = env.id;
                            boolean historical = (catchupDate[0] > 0 && env.time * 1000L < catchupDate[0])
                                    || (date > 0 && env.time > 0 && (date - env.time * 1000L) > 120_000L);
                            acceptCommand(r, code, env.message, historical, env.time, date, false);
                        });
                if (active(r)) throw new IOException("Stream ended");
            } catch (RemoteTransport.RateLimitException rl) {
                if (active(r)) {
                    status(r, "Лимит сервера · пауза");
                    r.delay(rl.retryAfterMs);
                }
            } catch (Exception e) {
                if (active(r)) {
                    status(r, "Ожидание связи с сервером");
                    r.delay(RemoteTransport.backoff(++failures));
                }
            }
        }
    }

    private boolean authorized(RemoteTransport.Run r, String code) {
        return active(r) && !prefs.isPhoneMode() && prefs.isRemoteSyncEnabled()
                && code.equals(prefs.getOrCreateHeadUnitPairingCode());
    }

    private synchronized String issueLanNonce() {
        long now = SystemClock.elapsedRealtime();
        pruneLanNonces(now);
        while (lanNonces.size() >= MAX_LAN_NONCES) {
            Iterator<String> it = lanNonces.keySet().iterator();
            if (it.hasNext()) { it.next(); it.remove(); } else break;
        }
        String nonce = randomHex16();
        lanNonces.put(nonce, now + LAN_NONCE_TTL_MS);
        return nonce;
    }

    private synchronized boolean consumeLanNonce(String nonce) {
        if (nonce == null || !nonce.matches("[0-9a-f]{32}")) return false;
        long now = SystemClock.elapsedRealtime();
        pruneLanNonces(now);
        Long expiry = lanNonces.remove(nonce);
        return expiry != null && now <= expiry;
    }

    private void pruneLanNonces(long now) {
        Iterator<Map.Entry<String, Long>> it = lanNonces.entrySet().iterator();
        while (it.hasNext()) {
            if (now > it.next().getValue()) it.remove();
        }
    }

    static String pairingScope(String code) {
        return RemoteCrypto.deriveCommandTopic(code);
    }

    private SharedPreferences commandPrefs() {
        return prefs.application.getSharedPreferences("peugeot407_prefs", 0);
    }

    // AppPrefs.class also serializes pairing-code rotation. Adopt legacy replay protection
    // once, then clear it whenever the command topic changes.
    private boolean ensurePairingScope(String code) {
        SharedPreferences p=commandPrefs();
        String previous=p.getString("pairingScope",null), scope=pairingScope(code);
        if(scope.equals(previous))return true;
        SharedPreferences.Editor update=p.edit().putString("pairingScope",scope);
        if(previous!=null) {
            update.remove("executed").remove("cmdSlot").remove("maxResetClientTs").remove("maxRelayCmdTimeSec");
            for(int i=0;i<256;i++)update.remove("cmd"+i);
        }
        return update.commit();
    }

    // The existing AppPrefs watermark setters discard commit() results. Keep the same
    // preference schema but commit the entire replay record in one checked operation.
    private boolean persistCommand(RemoteProtocol.RemoteCommand cmd,long relaySec) {
        SharedPreferences p=commandPrefs();
        int slot=Math.floorMod(p.getInt("cmdSlot",0),256);
        String key="cmd"+slot, evicted=p.getString(key,null);
        java.util.Set<String> previous=p.getStringSet("executed",java.util.Collections.emptySet());
        java.util.Set<String> ids=new java.util.HashSet<>(previous);
        ids.remove(evicted);ids.add(cmd.cmdId);
        long client=prefs.getMaxResetClientTs(), relay=prefs.getMaxRelayCmdTimeSec();
        try {
            if(p.edit().putStringSet("executed",ids).putString(key,cmd.cmdId)
                    .putInt("cmdSlot",(slot+1)%256).putLong("maxResetClientTs",cmd.clientTs)
                    .putLong("maxRelayCmdTimeSec",Math.max(relay,relaySec)).commit())return true;
        } catch (IllegalStateException failed) {
            // commit can change the process-local preferences before reporting a disk error.
        }
        p.edit().putStringSet("executed",previous).putString(key,evicted).putInt("cmdSlot",slot)
                .putLong("maxResetClientTs",client).putLong("maxRelayCmdTimeSec",relay).commit();
        return false;
    }

    static boolean resetAndPersist(TripEngine engine,int trip,long now,
                                   java.util.function.BooleanSupplier save,
                                   java.util.function.BooleanSupplier record) {
        synchronized(engine.persistenceLock()) {
            synchronized(engine) {
                String snapshot=engine.exportStateJson();
                // Fail closed if an out-of-range live counter would prevent rollback.
                if(!new TripEngine().restoreStateJson(snapshot))return false;
                boolean saved=false, committed=false;
                try {
                    engine.resetTrip(trip,now);
                    saved=save.getAsBoolean();
                    committed=saved && record.getAsBoolean();
                    return committed;
                } catch (RuntimeException failed) {
                    return false;
                } finally {
                    if(!committed) {
                        if(!engine.restoreStateJson(snapshot))throw new IllegalStateException("Invalid reset snapshot");
                        // Undo an already-published file as well as restoring RAM.
                        if(saved) {
                            try { save.getAsBoolean(); } catch (RuntimeException ignored) { }
                        }
                    }
                }
            }
        }
    }

    private boolean acceptCommand(RemoteTransport.Run r, String code, String encrypted,
                                  boolean historical, long envelopeTimeSec, long serverDateMs, boolean viaLan) {
        final RemoteProtocol.RemoteCommand command;
        try { command = RemoteProtocol.parseCommand(RemoteCrypto.decrypt(encrypted, code)); }
        catch (Exception e) { return false; }
        if (command == null) return false;
        synchronized (this) {
            synchronized (AppPrefs.class) {
                if (!authorized(r, code)) return false;
                long effectiveNowMs=viaLan ? System.currentTimeMillis() : serverDateMs;
                if (!RemoteProtocol.freshCommand(command.clientTs,effectiveNowMs)) return false;
                if (viaLan) {
                    if (!consumeLanNonce(command.nonce)) return false;
                } else {
                    if (envelopeTimeSec<=0 || envelopeTimeSec>Long.MAX_VALUE/1000L
                            || !RemoteProtocol.freshCommand(envelopeTimeSec*1000L,effectiveNowMs)
                            || envelopeTimeSec < prefs.getMaxRelayCmdTimeSec()-90L) return false;
                }
                if (seenCommands.contains(command.cmdId)) return true;
                boolean isReset = "RESET_TRIP_1".equals(command.action) || "RESET_TRIP_2".equals(command.action);
                if (isReset && (prefs.isRemoteCmdIdExecuted(command.cmdId)
                        || command.clientTs <= prefs.getMaxResetClientTs())) return true;

                boolean recentPing = "PING".equals(command.action) && serverDateMs > 0
                        && envelopeTimeSec > 0 && envelopeTimeSec * 1000L <= serverDateMs + 1000L
                        && serverDateMs - envelopeTimeSec * 1000L <= 60000L;
                if (historical && !recentPing) {
                    if(isReset && !persistCommand(command,envelopeTimeSec))return false;
                    return true;
                }

                if (isReset) {
                    int trip = "RESET_TRIP_2".equals(command.action) ? 2 : 1;
                    if (!resetAndPersist(state.getTripEngine(),trip,System.currentTimeMillis(),
                            state::saveTripsSync,()->persistCommand(command,envelopeTimeSec))) return false;
                    final int tripNum = trip;
                    main.post(() -> {
                        state.setLastToastMessage("Маршрут " + tripNum + " сброшен с телефона");
                        state.notifyListeners();
                    });
                } else if ("PING".equals(command.action)) {
                    if (!viaLan && envelopeTimeSec>prefs.getMaxRelayCmdTimeSec()
                            && !commandPrefs().edit().putLong("maxRelayCmdTimeSec",envelopeTimeSec).commit())return false;
                } else {
                    return false;
                }
                seenCommands.add(command.cmdId);
                if (seenCommands.size() > 8192) seenCommands.remove(seenCommands.iterator().next());
                lastCommandElapsed = SystemClock.elapsedRealtime();
                notifyUrgentChange();
                return true;
            }
        }
    }

    private void lanLoop(RemoteTransport.Run r, String code) {
        ServerSocket server = null;
        try {
            server = new ServerSocket();
            r.own(server);
            server.bind(new java.net.InetSocketAddress(8407));
            while (active(r)) {
                Socket socket = server.accept();
                try {
                    if (!RemoteTransport.isPrivateLanAddress(socket.getInetAddress())
                            || !RemoteTransport.isPrivateLanAddress(socket.getLocalAddress())) continue;
                    r.own(socket);
                    socket.setSoTimeout(2500);
                    serveLan(r, socket, code);
                } catch (Exception ignored) {
                } finally {
                    r.release(socket);
                    try { socket.close(); } catch (IOException ignored) { }
                }
            }
        } catch (IOException ignored) {
            // LAN is optional, including when another instance already owns port 8407.
        } finally {
            if (server != null) {
                r.release(server);
                try { server.close(); } catch (IOException ignored) { }
            }
        }
    }

    private void serveLan(RemoteTransport.Run r, Socket socket, String code) throws Exception {
        InputStream in = new BufferedInputStream(socket.getInputStream());
        byte[] first = RemoteTransport.readLine(in, 2048);
        if (first == null) return;
        String request = new String(first, StandardCharsets.US_ASCII).trim();
        String authHeader = null;
        int length = -1;
        int headerBytes = first.length;
        for (;;) {
            byte[] bytes = RemoteTransport.readLine(in, 4096);
            if (bytes == null) throw new IOException("Incomplete headers");
            headerBytes += bytes.length + 1;
            if (headerBytes > RemoteTransport.MAX_LINE) throw new IOException("Headers too large");
            String line = new String(bytes, StandardCharsets.US_ASCII).trim();
            if (line.isEmpty()) break;
            int colon = line.indexOf(':');
            if (colon <= 0) throw new IOException("Invalid header");
            String name = line.substring(0, colon);
            String value = line.substring(colon + 1).trim();
            if ("X-P407-Auth".equalsIgnoreCase(name)) {
                if (authHeader != null) throw new IOException("Duplicate auth");
                authHeader = value;
            } else if ("Content-Length".equalsIgnoreCase(name)) {
                if (length != -1) throw new IOException("Duplicate length");
                length = Integer.parseInt(value);
                if (length < 0 || length > RemoteTransport.MAX_LINE) throw new IOException("Invalid length");
            } else if ("Transfer-Encoding".equalsIgnoreCase(name)) throw new IOException("Unsupported framing");
        }
        if (!authorized(r, code) || !prefs.isLanDirectEnabled()) return;
        if ("GET /api/nonce HTTP/1.1".equals(request) || "GET /api/nonce HTTP/1.0".equals(request)) {
            respond(socket, 200, RemoteCrypto.encrypt("NONCE:" + issueLanNonce(), code));
        } else if ("GET /api/state HTTP/1.1".equals(request) || "GET /api/state HTTP/1.0".equals(request)) {
            if (!verifyEncryptedLanAuth(authHeader, code)) { respond(socket, 403, "Forbidden"); return; }
            respond(socket, 200, encryptedSnapshot(code));
        } else if ("POST /api/cmd HTTP/1.1".equals(request) || "POST /api/cmd HTTP/1.0".equals(request)) {
            if (length <= 0) { respond(socket, 400, "Invalid body"); return; }
            byte[] bytes = new byte[length];
            int pos = 0;
            while (pos < length) {
                int n = in.read(bytes, pos, length - pos);
                if (n < 0) throw new IOException("Incomplete body");
                pos += n;
            }
            boolean accepted = acceptCommand(r, code, new String(bytes, StandardCharsets.UTF_8), false, 0L, 0L, true);
            respond(socket, accepted ? 200 : 403, accepted ? "Accepted" : "Invalid command");
        } else respond(socket, 404, "Not found");
    }

    private boolean verifyEncryptedLanAuth(String authHeader, String code) {
        if (authHeader == null || authHeader.isEmpty()) return false;
        try {
            String plain = RemoteCrypto.decrypt(authHeader, code);
            if (!plain.startsWith("STATE:")) return false;
            return consumeLanNonce(plain.substring(6));
        } catch (Exception e) {
            return false;
        }
    }

    private static void respond(Socket socket, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        OutputStream out = socket.getOutputStream();
        out.write(("HTTP/1.1 " + status + " " + (status == 200 ? "OK" : "Error")
                + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + bytes.length
                + "\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }
}
