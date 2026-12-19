package com.otojeta.peugeot407;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Visible-screen client. The Activity owns start/stop; no phone background service is used. */
public final class PhoneRemoteClient {
    public interface Listener {
        void onSnapshot(RemoteProtocol.RemoteSnapshot snapshot, long receivedEpochMs);
        void onStatus(String status);
    }
    public interface CommandCallback { void onResult(boolean success, String message); }

    private final AppPrefs prefs;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicLong generation = new AtomicLong();
    private volatile RemoteTransport.Run run;
    private RemoteProtocol.RemoteSnapshot newest;
    private long newestRelayTimeSec = 0L;
    private boolean lastSourceWasRelay = false;
    private volatile long relayCooldownUntilElapsed = 0L;
    private String code;
    private String relayServer;
    private String lanHost;
    private AtomicInteger commandsInFlight = new AtomicInteger();

    private final boolean passive;
    public PhoneRemoteClient(AppPrefs prefs, Listener listener) { this(prefs,listener,false); }
    PhoneRemoteClient(AppPrefs prefs, Listener listener,boolean passive) {
        this.prefs=prefs;this.listener=listener;this.passive=passive;
    }

    public synchronized void start() {
        if (run != null || !prefs.isPhoneMode()) return;
        final RemoteTransport.Run r = new RemoteTransport.Run(generation.incrementAndGet(),android.os.SystemClock::elapsedRealtime);
        run = r;
        code = prefs.getPhonePairingCode();
        relayServer = prefs.getRelayServerUrl();
        lanHost = prefs.getPhoneLanHost();
        commandsInFlight = new AtomicInteger();
        newest = RemoteProtocol.parseSnapshot(prefs.getCachedRemoteSnapshotJson());
        newestRelayTimeSec = 0L;
        lastSourceWasRelay = false;
        if (!passive && newest != null) deliver(r, newest, prefs.getCachedRemoteReceivedEpochMs());
        if (code == null || code.trim().isEmpty()) { status(r, "Введите код магнитолы"); return; }
        final String pairing = code;
        final String server = relayServer;
        final String host = lanHost;
        status(r, "Подключение…");
        if(!prefs.peer().isEmpty()){
            String peer=prefs.peer();
            status(r,"Жду локальную связь с магнитолой");
            r.launch("p407-local-phone",()->Nearby.phone(r,peer,pairing,prefs.application,s->{
                if(!peer.equals(prefs.peer())||!pairing.equals(prefs.getPhonePairingCode()))return;
                acceptLan(r,s,System.currentTimeMillis());status(r,Nearby.status);
            }));
            return;
        }
        r.launch("p407-phone-relay", () -> relayLoop(r, pairing, server));
        if (host != null && !host.trim().isEmpty()) {
            r.launch("p407-phone-lan", () -> lanLoop(r, pairing, host));
        }
    }

    public synchronized void stop() {
        if(run==null)return;
        generation.incrementAndGet();
        RemoteTransport.Run old = run;
        run = null;
        if (old != null) old.close();
    }

    private boolean active(RemoteTransport.Run r) {
        return run == r && generation.get() == r.generation && r.active();
    }

    private void status(RemoteTransport.Run r, String value) {
        main.post(() -> { synchronized (PhoneRemoteClient.this) {
            if (active(r) && listener != null) listener.onStatus(value);
        } });
    }

    private void deliver(RemoteTransport.Run r, RemoteProtocol.RemoteSnapshot snapshot, long received) {
        main.post(() -> { synchronized (PhoneRemoteClient.this) {
            if (active(r) && listener != null) listener.onSnapshot(snapshot, received);
        } });
    }

    /**
     * M-01: Authoritative cold-boot-safe snapshot ordering.
     * Orders relay snapshots by relay server time (envTimeSec), then bootId change or seq,
     * so a cold-booted head unit with a rolled-back RTC is never rejected by an older cached ts.
     */
    public static boolean shouldAcceptRelaySnapshot(RemoteProtocol.RemoteSnapshot candidate, long envTimeSec,
                                                    RemoteProtocol.RemoteSnapshot previous, long previousEnvTimeSec) {
        if (candidate == null) return false;
        if (previous == null) return true;
        if (envTimeSec > 0L && previousEnvTimeSec > 0L) {
            if (envTimeSec > previousEnvTimeSec) return true;
            if (envTimeSec < previousEnvTimeSec) return false;
        } else if (envTimeSec > 0L && previousEnvTimeSec <= 0L) {
            return true;
        }
        String cBoot = candidate.bootId == null ? "" : candidate.bootId;
        String pBoot = previous.bootId == null ? "" : previous.bootId;
        if (!cBoot.isEmpty() && !cBoot.equals(pBoot)) return true;
        return candidate.seq > previous.seq;
    }

    private synchronized void acceptRelay(RemoteTransport.Run r, RemoteProtocol.RemoteSnapshot snapshot,
                                          long envTimeSec, long received) {
        if (!active(r) || !shouldAcceptRelaySnapshot(snapshot, envTimeSec, newest, newestRelayTimeSec)) return;
        newest = snapshot;
        if (envTimeSec > 0L) newestRelayTimeSec = envTimeSec;
        lastSourceWasRelay = true;
        prefs.saveCachedRemoteSnapshot(RemoteProtocol.serializeSnapshot(snapshot), received);
        deliver(r, snapshot, received);
    }

    private synchronized void acceptLan(RemoteTransport.Run r, RemoteProtocol.RemoteSnapshot snapshot, long received) {
        if (!active(r) || snapshot == null) return;
        if (!lastSourceWasRelay && newest != null) {
            String cBoot = snapshot.bootId == null ? "" : snapshot.bootId;
            String pBoot = newest.bootId == null ? "" : newest.bootId;
            boolean sameBoot = !cBoot.isEmpty() && cBoot.equals(pBoot);
            if (sameBoot && snapshot.seq < newest.seq) return;
        }
        newest = snapshot;
        lastSourceWasRelay = false;
        prefs.saveCachedRemoteSnapshot(RemoteProtocol.serializeSnapshot(snapshot), received);
        deliver(r, snapshot, received);
    }

    private static RemoteProtocol.RemoteSnapshot decrypt(String encrypted, String code) {
        try { return RemoteProtocol.parseSnapshot(RemoteCrypto.decrypt(encrypted, code)); }
        catch (Exception ignored) { return null; }
    }

    static long receivedTime(long serverDate, long envelopeSeconds, long localNow) {
        if (serverDate <= 0 || envelopeSeconds <= 0 || envelopeSeconds > Long.MAX_VALUE / 1000L) return 0L;
        long age = Math.max(0L, serverDate - envelopeSeconds * 1000L);
        return Math.max(0L, localNow - age);
    }

    private void relayLoop(RemoteTransport.Run r, String pairing, String server) {
        boolean caughtUp = false;
        boolean pingSent = passive;
        int failures = 0;
        final String[] cursor = {null};
        while (active(r)) {
            try {
                String base = RemoteTransport.relay(server, RemoteCrypto.deriveStateTopic(pairing));
                if (!caughtUp) {
                    final RemoteProtocol.RemoteSnapshot[] latest = {null};
                    final long[] latestEnvTime = {0L};
                    final long[] latestReceived = {0L};
                    RemoteTransport.LineConsumer collect = (line, date) -> {
                        RemoteProtocol.NtfyEnvelope env = RemoteProtocol.parseNtfyJsonLine(line);
                        if (env == null || !"message".equals(env.event)) return;
                        cursor[0] = env.id;
                        RemoteProtocol.RemoteSnapshot snapshot = decrypt(env.message, pairing);
                        if (snapshot != null && shouldAcceptRelaySnapshot(snapshot, env.time, latest[0], latestEnvTime[0])) {
                            latest[0] = snapshot;
                            latestEnvTime[0] = env.time;
                            latestReceived[0] = receivedTime(date, env.time, System.currentTimeMillis());
                        }
                    };
                    try {
                        RemoteTransport.lines(r, base + "/json?poll=1&since=12h", false, collect);
                    } catch (RemoteTransport.LimitException tooLarge) {
                        // Ten-second publishing exceeds 256 KB in a long cached history; jump to its tail.
                        RemoteTransport.lines(r, base + "/json?poll=1&since=latest", false, collect);
                    }
                    acceptRelay(r, latest[0], latestEnvTime[0], latestReceived[0]);
                    caughtUp = true;
                    failures = 0;
                }
                if (!pingSent && SystemClock.elapsedRealtime() >= relayCooldownUntilElapsed) {
                    try {
                        RemoteProtocol.RemoteCommand ping = RemoteProtocol.newCommand("PING");
                        RemoteTransport.post(r, RemoteTransport.relay(server, RemoteCrypto.deriveCommandTopic(pairing)),
                                RemoteCrypto.encrypt(RemoteProtocol.serializeCommand(ping), pairing), null);
                        pingSent = true;
                    } catch (RemoteTransport.RateLimitException rl) {
                        relayCooldownUntilElapsed = SystemClock.elapsedRealtime() + rl.retryAfterMs;
                    } catch (Exception ignored) {
                        if (!active(r)) return;
                        // Publish quotas must not prevent receiving existing state.
                    }
                }
                status(r, "Ожидание данных магнитолы");
                RemoteTransport.lines(r, base + "/json?since=" + RemoteTransport.cursor(cursor[0]), true,
                        (line, date) -> {
                            RemoteProtocol.NtfyEnvelope env = RemoteProtocol.parseNtfyJsonLine(line);
                            if (env == null || !"message".equals(env.event)) return;
                            cursor[0] = env.id;
                            RemoteProtocol.RemoteSnapshot snapshot = decrypt(env.message, pairing);
                            if (snapshot != null) {
                                acceptRelay(r, snapshot, env.time, receivedTime(date, env.time, System.currentTimeMillis()));
                                status(r, "Данные получены");
                            }
                        });
                if (active(r)) throw new IOException("Stream ended");
            } catch (RemoteTransport.RateLimitException rl) {
                relayCooldownUntilElapsed = SystemClock.elapsedRealtime() + rl.retryAfterMs;
                if (active(r)) {
                    status(r, "Лимит сервера · пауза " + (rl.retryAfterMs / 1000L) + " с");
                    r.delay(rl.retryAfterMs);
                }
            } catch (Exception e) {
                if (active(r)) {
                    status(r, "Нет связи · показан последний снимок");
                    r.delay(RemoteTransport.backoff(++failures));
                }
            }
        }
    }

    private String fetchLanNonce(RemoteTransport.Run r, String host, String pairing) throws Exception {
        String enc = RemoteTransport.get(r, RemoteTransport.lan(host, "/api/nonce"), null);
        String plain = RemoteCrypto.decrypt(enc, pairing);
        if (!plain.startsWith("NONCE:")) throw new IOException("Bad LAN nonce");
        String nonce = plain.substring(6);
        if (!nonce.matches("[0-9a-f]{32}")) throw new IOException("Invalid LAN nonce");
        return nonce;
    }

    private void lanLoop(RemoteTransport.Run r, String pairing, String host) {
        while (active(r)) {
            try {
                String nonce = fetchLanNonce(r, host, pairing);
                String auth = RemoteCrypto.encrypt("STATE:" + nonce, pairing);
                String body = RemoteTransport.get(r, RemoteTransport.lan(host, "/api/state"), auth);
                RemoteProtocol.RemoteSnapshot snapshot = decrypt(body, pairing);
                if (snapshot != null) { acceptLan(r, snapshot, System.currentTimeMillis()); status(r, "Связь по локальной сети"); }
            } catch (Exception ignored) { }
            r.pause(passive?15000L:2500L);
        }
    }

    public synchronized void sendCommandAsync(String action, CommandCallback callback) {
        if(!prefs.peer().isEmpty()){callback.onResult(false,"Bluetooth · только просмотр, обновление автоматически");return;}
        final RemoteTransport.Run r = run;
        if (r == null || !active(r) || code == null || code.trim().isEmpty()) {
            final long currentGeneration = generation.get();
            main.post(() -> { synchronized (PhoneRemoteClient.this) {
                if (generation.get() == currentGeneration && callback != null)
                    callback.onResult(false, "Нет подключения");
            } });
            return;
        }
        if (!"PING".equals(action) && !"RESET_TRIP_1".equals(action) && !"RESET_TRIP_2".equals(action)) {
            result(r, callback, false, "Неизвестная команда");
            return;
        }
        final AtomicInteger pending = commandsInFlight;
        if (pending.incrementAndGet() > 4) {
            pending.decrementAndGet();
            result(r, callback, false, "Дождитесь отправки предыдущей команды");
            return;
        }
        final String pairing = code;
        final String server = relayServer;
        final String host = lanHost;
        final RemoteProtocol.RemoteCommand cloudCommand = RemoteProtocol.newCommand(action);
        r.launch("p407-phone-command", () -> {
            try {
                if (host != null && !host.trim().isEmpty()) {
                    try {
                        String nonce = fetchLanNonce(r, host, pairing);
                        RemoteProtocol.RemoteCommand lanCmd = new RemoteProtocol.RemoteCommand();
                        lanCmd.cmdId = cloudCommand.cmdId;
                        lanCmd.action = cloudCommand.action;
                        lanCmd.clientTs = cloudCommand.clientTs;
                        lanCmd.nonce = nonce;
                        String encLan = RemoteCrypto.encrypt(RemoteProtocol.serializeCommand(lanCmd), pairing);
                        RemoteTransport.post(r, RemoteTransport.lan(host, "/api/cmd"), encLan, null);
                        result(r, callback, true, "Команда доставлена магнитоле");
                        return;
                    } catch (Exception ignored) { if (!active(r)) return; }
                }
                if (SystemClock.elapsedRealtime() < relayCooldownUntilElapsed) {
                    result(r, callback, false, "Лимит сервера · попробуйте чуть позже");
                    return;
                }
                String encCloud = RemoteCrypto.encrypt(RemoteProtocol.serializeCommand(cloudCommand), pairing);
                RemoteTransport.post(r, RemoteTransport.relay(server, RemoteCrypto.deriveCommandTopic(pairing)),
                        encCloud, null);
                result(r, callback, true, "Команда отправлена · ожидайте обновления данных");
            } catch (RemoteTransport.RateLimitException rl) {
                relayCooldownUntilElapsed = SystemClock.elapsedRealtime() + rl.retryAfterMs;
                result(r, callback, false, "Лимит сервера · пауза " + (rl.retryAfterMs / 1000L) + " с");
            } catch (Exception e) {
                result(r, callback, false, "Не удалось отправить команду");
            } finally { pending.decrementAndGet(); }
        });
    }

    private void result(RemoteTransport.Run r, CommandCallback callback, boolean success, String message) {
        main.post(() -> { synchronized (PhoneRemoteClient.this) {
            if (active(r) && callback != null) callback.onResult(success, message);
        } });
    }
}
