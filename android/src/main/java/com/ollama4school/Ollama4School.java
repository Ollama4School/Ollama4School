package com.ollama4school;

import android.content.Context;
import android.content.SharedPreferences;


import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Connects an Android app to every Ollama PC on the network that runs OllamaServer.ps1,
 * spreads the questions across them, and keeps a conversation.
 * Needs OllamaOkHttpClient, ThinkSplitter, OllamaServerFinder and OllamaPool from the same package.
 *
 * Gradle:
 *   implementation("com.squareup.okhttp3:okhttp:4.12.0")
 *   implementation("com.google.code.gson:gson:2.11.0")
 *
 * AndroidManifest.xml:
 *   <uses-permission android:name="android.permission.INTERNET" />
 *   <application android:usesCleartextTraffic="true" ...>   (Ollama is plain http://)
 *
 * How connect() finds the PCs:
 *   mDNS discovery of "_ollama._tcp", a fast scan of the local subnet and the PCs that worked last
 *   time run at the same time; connect() returns about half a second after the first PC answers.
 *   On the Android Emulator it connects to the development PC (adb reverse, or 10.0.2.2).
 *   Every question then goes to the least busy PC (see OllamaPool).
 *
 * Every method blocks: call from a background thread/coroutine, never the main thread.
 *
 * Usage:
 *   Ollama4School ai = Ollama4School.connect(context);
 *   OllamaOkHttpClient.Reply r = ai.ask("What is photosynthesis?");
 *   show(r.content);
 *
 *   // streaming, token by token (callbacks arrive on a background thread):
 *   ai.askStream("And respiration?", token -> runOnUiThread(() -> textView.append(token)));
 */
public final class Ollama4School {

    public static final String DEFAULT_MODEL = "gemma4:e4b";
    /** Give up searching after this long if no PC at all was found. */
    private static final long DISCOVERY_TIMEOUT_MS = 6000;
    /** connect(): return this long after the first PC answers (others usually arrive within it). */
    private static final long CONNECT_GRACE_MS = 500;
    /** refreshServers(): called off the critical path, so wait longer to collect every PC. */
    private static final long REFRESH_GRACE_MS = 2500;
    private static final int QUICK_CHECK_TIMEOUT_MS = 2000;
    private static final int VERIFY_TIMEOUT_MS = 1000;
    private static final int SUBNET_PROBE_TIMEOUT_MS = 400;
    private static final int SCAN_BATCH = 512;
    private static final String[] EMULATOR_URLS = {"http://127.0.0.1:11434", "http://10.0.2.2:11434"};
    private static final int DEFAULT_PORT = 11434;
    private static final String PREFS = "ollama4school";

    private final OllamaPool pool;
    private volatile String model;
    private final List<OllamaOkHttpClient.Message> history =
            Collections.synchronizedList(new ArrayList<>());
    private volatile String systemPrompt;

    private Ollama4School(List<String> urls, String model) {
        this.pool = new OllamaPool(urls);
        this.model = model;
    }

    // ---------------------------------------------------------------- connecting

    /** Finds all Ollama PCs on the network (and remembered ones that still answer). */
    public static Ollama4School connect(Context context) throws IOException {
        List<OllamaServerFinder.Server> found = discover(context, CONNECT_GRACE_MS);
        List<String> urls = new ArrayList<>();
        String model = null;
        for (OllamaServerFinder.Server s : found) {
            urls.add(s.url);
            if (model == null) model = s.model;
        }
        Ollama4School ai = new Ollama4School(urls, model != null ? model : pickModel(urls.get(0)));
        remember(context, urls);
        return ai;
    }

    /** Uses these PCs only, without discovery, e.g. "http://192.168.1.20:11434". */
    public static Ollama4School connect(Context context, String... serverUrls) throws IOException {
        if (!isEmulator()) LocalNetwork.init(context);
        List<String> urls = new ArrayList<>();
        for (String u : serverUrls) {
            String url = stripSlash(u);
            if (isReachable(url)) urls.add(url);
        }
        if (urls.isEmpty()) throw new IOException("None of " + Arrays.toString(serverUrls) + " answers");
        remember(context, urls);
        return new Ollama4School(urls, pickModel(urls.get(0)));
    }

    /** Searches the network again, e.g. after a PC was switched on. Keeps the conversation. */
    public void refreshServers(Context context) throws IOException {
        List<String> urls = new ArrayList<>();
        for (OllamaServerFinder.Server s : discover(context, REFRESH_GRACE_MS)) urls.add(s.url);
        pool.setServers(urls);
        remember(context, urls);
    }

    // ---------------------------------------------------------------- permissions

    /**
     * Android 17 (API 37) blocks connections to the local network for apps that target SDK 37+,
     * unless the user allows "local network" access. Without it Android shows its own
     * "choose a device" picker and finds at most the one PC the user picks.
     */
    public static final String LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final int API_LOCAL_NETWORK = 37;

    /**
     * Permissions the app still has to ask the user for before {@link #connect(Context)}.
     * Empty when nothing is needed (older Android, app targets SDK 36 or lower, or already allowed).
     *
     *   String[] missing = Ollama4School.missingPermissions(this);
     *   if (missing.length > 0) permissionLauncher.launch(missing); else startConnecting();
     */
    public static String[] missingPermissions(Context context) {
        return hasLocalNetworkPermission(context)
                ? new String[0] : new String[] {LOCAL_NETWORK_PERMISSION};
    }

    /** True if this app may talk to PCs on the local network (always true before Android 17). */
    public static boolean hasLocalNetworkPermission(Context context) {
        if (android.os.Build.VERSION.SDK_INT < API_LOCAL_NETWORK) return true;
        if (context.getApplicationInfo().targetSdkVersion < API_LOCAL_NETWORK) return true;
        return context.checkSelfPermission(LOCAL_NETWORK_PERMISSION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Forgets the remembered PCs. */
    public static void forgetServers(Context context) {
        prefs(context).edit().clear().apply();
    }

    // ---------------------------------------------------------------- conversation

    /** Sends a question, remembers it and the answer in the conversation, returns the reply. */
    public OllamaOkHttpClient.Reply ask(String question) throws IOException {
        return askStream(question, null);
    }

    /** Like ask(), but delivers the answer token by token as it is generated. */
    public OllamaOkHttpClient.Reply askStream(String question,
                                              OllamaOkHttpClient.StreamListener listener)
            throws IOException {
        OllamaOkHttpClient.Message q = OllamaOkHttpClient.Message.user(question);
        try {
            OllamaOkHttpClient.Reply r = pool.chatStream(model, prepare(q), listener);
            history.add(OllamaOkHttpClient.Message.assistant(r.content));
            return r;
        } catch (IOException | RuntimeException e) {
            history.remove(q); // keep the history consistent for the next question
            throw e;
        }
    }

    /** Sets instructions for the model, e.g. "You are a patient tutor for 7th graders." */
    public void setSystemPrompt(String prompt) {
        this.systemPrompt = prompt;
    }

    /** Starts a new conversation (keeps the system prompt). */
    public void reset() {
        history.clear();
    }

    /** A model that can be used with setModel(). */
    public static final class ModelInfo {
        public final String name;
        /** true if some PC currently has it loaded in memory (answers without a load delay). */
        public final boolean loaded;

        ModelInfo(String name, boolean loaded) {
            this.name = name;
            this.loaded = loaded;
        }

        @Override public String toString() { return name + (loaded ? " (loaded)" : ""); }
    }

    /**
     * The models every connected PC has installed, those currently loaded in memory first, then
     * the rest alphabetically. Use it to let the user pick a model for setModel().
     */
    public List<ModelInfo> listModels() throws IOException {
        List<List<String>> installed = new ArrayList<>();
        java.util.Set<String> loaded = new java.util.HashSet<>();
        for (String url : pool.getServers()) {
            List<String> tags = fetchModelNames(url + "/api/tags");
            if (tags.isEmpty()) continue; // unreachable PC: don't let it empty the intersection
            installed.add(tags);
            loaded.addAll(fetchModelNames(url + "/api/ps"));
        }
        if (installed.isEmpty()) throw new IOException("No PC answered the model list request");
        return ModelList.rank(installed, loaded);
    }

    /** Stops the answer currently being generated; the blocked ask call throws IOException. */
    public void cancel() {
        pool.cancel();
    }

    /**
     * true/false = ask the model to think or not; null (default) = model decides.
     * Note: some models (e.g. lfm2.5) reason even with false; ThinkSplitter then still
     * separates the reasoning, but false saves no time with those models.
     */
    public void setThink(Boolean think) {
        pool.setThink(think);
    }

    public void setModel(String model)    { this.model = model; }
    public String getModel()              { return model; }
    /** The PCs questions are spread across. */
    public List<String> getServers()      { return pool.getServers(); }
    /** The PC that answered the last question. */
    public String getLastServer()         { return pool.lastServer(); }
    /** Balancing settings (fanout) and per-PC statistics. */
    public OllamaPool pool()              { return pool; }

    // ---------------------------------------------------------------- helpers

    private List<OllamaOkHttpClient.Message> prepare(OllamaOkHttpClient.Message question) {
        history.add(question);
        List<OllamaOkHttpClient.Message> msgs = new ArrayList<>();
        String sp = systemPrompt;
        if (sp != null && !sp.isEmpty()) msgs.add(OllamaOkHttpClient.Message.system(sp));
        synchronized (history) { msgs.addAll(history); }
        return msgs;
    }

    /**
     * Runs three searches at the same time: remembered PCs, mDNS, and a non-blocking scan of the
     * local subnet. Returns {@code graceMs} after the FIRST confirmed PC (to collect others that
     * answer at nearly the same moment), or as soon as every search has finished, or after
     * DISCOVERY_TIMEOUT_MS if nothing was found. One PC is therefore usually found in well under
     * a second, instead of waiting out a fixed discovery window.
     */
    private static List<OllamaServerFinder.Server> discover(final Context context, long graceMs)
            throws IOException {
        if (isEmulator()) {
            OllamaServerFinder.Server emu = discoverOnEmulator();
            if (emu != null) return Collections.singletonList(emu);
            throw new IOException("No Ollama server reachable from the emulator. Start Ollama on "
                    + "the development PC and run: adb reverse tcp:" + DEFAULT_PORT + " tcp:"
                    + DEFAULT_PORT + " (10.0.2.2 does not work on emulators whose default "
                    + "network is the virtual Wi-Fi).");
        }

        if (!isEmulator()) LocalNetwork.init(context); // the emulator reaches the PC via 127.0.0.1/10.0.2.2, not Wi-Fi
        final boolean localNetworkAllowed = hasLocalNetworkPermission(context);
        if (!localNetworkAllowed) {
            android.util.Log.w("Ollama4School", "ACCESS_LOCAL_NETWORK is not granted: Android 17 "
                    + "blocks the subnet scan and remembered PCs and shows its own device picker. "
                    + "Request Ollama4School.missingPermissions(context) before connect().");
        }
        final Set<String> urls = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
        final BlockingQueue<OllamaServerFinder.Server> queue = new LinkedBlockingQueue<>();
        final AtomicBoolean cancel = new AtomicBoolean();
        final AtomicInteger active = new AtomicInteger();
        final AtomicReference<IOException> mdnsError = new AtomicReference<>();
        final ExecutorService exec = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "Ollama4School-discovery");
                t.setDaemon(true);
                return t;
            }
        });

        final Sink sink = new Sink() {
            @Override public void publish(OllamaServerFinder.Server s) {
                if (urls.add(s.url)) queue.add(s);
            }
            @Override public void verify(final String url) {
                if (urls.contains(url)) return;
                active.incrementAndGet();
                exec.execute(new Runnable() {
                    @Override public void run() {
                        try {
                            if (!cancel.get() && isReachable(url, VERIFY_TIMEOUT_MS)) {
                                publish(new OllamaServerFinder.Server(null, url, null));
                            }
                        } finally {
                            active.decrementAndGet();
                        }
                    }
                });
            }
        };

        // 1. PCs that worked last time
        for (final String u : prefs(context).getStringSet("urls", Collections.<String>emptySet())) {
            sink.verify(u);
        }
        // 2. mDNS
        active.incrementAndGet();
        exec.execute(new Runnable() {
            @Override public void run() {
                try {
                    OllamaServerFinder.findAll(context, DISCOVERY_TIMEOUT_MS,
                            new OllamaServerFinder.Listener() {
                                @Override public void onServer(OllamaServerFinder.Server s) {
                                    sink.publish(s);
                                }
                            }, cancel);
                } catch (IOException e) {
                    mdnsError.set(e);
                } finally {
                    active.decrementAndGet();
                }
            }
        });
        // 3. subnet scan (covers networks that block multicast, which school Wi-Fi often does)
        active.incrementAndGet();
        exec.execute(new Runnable() {
            @Override public void run() {
                try {
                    scanLocalSubnet(cancel, sink);
                } finally {
                    active.decrementAndGet();
                }
            }
        });

        List<OllamaServerFinder.Server> out = new ArrayList<>();
        try {
            long now = System.nanoTime();
            long hardEnd = now + TimeUnit.MILLISECONDS.toNanos(DISCOVERY_TIMEOUT_MS);
            long end = hardEnd;
            while (System.nanoTime() < end) {
                OllamaServerFinder.Server s = queue.poll(50, TimeUnit.MILLISECONDS);
                if (s != null) {
                    out.add(s);
                    if (out.size() == 1) {
                        end = Math.min(hardEnd, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(graceMs));
                    }
                } else if (active.get() == 0 && queue.isEmpty()) {
                    break; // everything has finished
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while searching for Ollama servers", e);
        } finally {
            cancel.set(true);
            exec.shutdownNow();
        }
        queue.drainTo(out);

        if (out.isEmpty()) {
            if (!localNetworkAllowed) {
                throw new IOException("No Ollama server found: this app is not allowed to use the "
                        + "local network. Ask for Ollama4School.missingPermissions(context) first "
                        + "(Android 17+).", mdnsError.get());
            }
            throw new IOException("No Ollama server found on this network (is the phone on the "
                    + "same Wi-Fi as the PCs?)", mdnsError.get());
        }
        return out;
    }

    private interface Sink {
        void publish(OllamaServerFinder.Server s);
        /** Checks in the background that an Ollama answers at url, then publishes it. */
        void verify(String url);
    }

    /**
     * The Android Emulator has no real LAN, so mDNS and the subnet scan are pointless there. The
     * development PC is tried at 127.0.0.1 (works after {@code adb reverse tcp:11434 tcp:11434})
     * and at 10.0.2.2 (the emulator's host alias).
     *
     * Note (issue #1): on emulators whose default network is the virtual Wi-Fi (wlan0), app
     * sockets cannot reach 10.0.2.2 at all, and apps are not allowed to bind to the other
     * network (EPERM), so "adb reverse" is the dependable route there.
     */
    private static OllamaServerFinder.Server discoverOnEmulator() {
        for (String url : EMULATOR_URLS) {
            if (isReachable(url, 1000)) return new OllamaServerFinder.Server(null, url, null);
        }
        return null;
    }

    /**
     * Non-blocking NIO scan of the local subnets on port 11434. The device's own /24 is probed
     * first, then the rest up to /20, in batches over one Selector. Hits are verified (and
     * published) in parallel by the sink. Stops when cancelled.
     */
    private static void scanLocalSubnet(AtomicBoolean cancel, Sink sink) {
        List<Integer> addrs = localScanAddresses();
        for (int i = 0; i < addrs.size() && !cancel.get(); i += SCAN_BATCH) {
            probeBatch(addrs.subList(i, Math.min(addrs.size(), i + SCAN_BATCH)), cancel, sink);
        }
    }

    private static String ipString(int addr) {
        return ((addr >>> 24) & 0xFF) + "." + ((addr >>> 16) & 0xFF) + "."
                + ((addr >>> 8) & 0xFF) + "." + (addr & 0xFF);
    }

    private static void probeBatch(List<Integer> batch, AtomicBoolean cancel, Sink sink) {
        List<SocketChannel> channels = new ArrayList<>(batch.size());
        try (Selector selector = Selector.open()) {
            for (int addr : batch) {
                String ip = ipString(addr);
                SocketChannel ch = null;
                try {
                    ch = SocketChannel.open();
                    LocalNetwork.bind(ch);
                    ch.configureBlocking(false);
                    if (ch.connect(new InetSocketAddress(ip, DEFAULT_PORT))) {
                        sink.verify("http://" + ip + ":" + DEFAULT_PORT);
                        ch.close();
                    } else {
                        ch.register(selector, SelectionKey.OP_CONNECT, ip);
                        channels.add(ch);
                    }
                } catch (IOException ignored) {
                    if (ch != null) {
                        try { ch.close(); } catch (IOException ignored2) { }
                    }
                }
            }

            long deadline = System.currentTimeMillis() + SUBNET_PROBE_TIMEOUT_MS;
            while (!selector.keys().isEmpty() && !cancel.get()) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                selector.select(Math.min(left, 50));
                Iterator<SelectionKey> it = selector.selectedKeys().iterator();
                while (it.hasNext()) {
                    SelectionKey key = it.next();
                    it.remove();
                    if (!key.isValid() || !key.isConnectable()) continue;
                    SocketChannel ch = (SocketChannel) key.channel();
                    String ip = (String) key.attachment();
                    key.cancel();
                    try {
                        if (ch.finishConnect()) sink.verify("http://" + ip + ":" + DEFAULT_PORT);
                    } catch (IOException ignored) {
                    } finally {
                        try { ch.close(); } catch (IOException ignored) { }
                    }
                }
            }
        } catch (IOException ignored) {
        } finally {
            for (SocketChannel ch : channels) {
                if (ch.isOpen()) {
                    try { ch.close(); } catch (IOException ignored) { }
                }
            }
        }
    }

    /** Host addresses to probe on every up Wi-Fi/Ethernet interface (see ScanAddresses). */
    private static List<Integer> localScanAddresses() {
        Set<Integer> out = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress addr = ia.getAddress();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()
                            || !addr.isSiteLocalAddress()) continue;
                    byte[] b = addr.getAddress();
                    int ip = ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16)
                            | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
                    out.addAll(ScanAddresses.forInterface(ip, ia.getNetworkPrefixLength()));
                }
            }
        } catch (IOException ignored) {
        }
        return new ArrayList<>(out);
    }

    private static void remember(Context context, List<String> urls) {
        prefs(context).edit().putStringSet("urls", new LinkedHashSet<>(urls)).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static boolean isEmulator() {
        String fp = android.os.Build.FINGERPRINT;
        String model = android.os.Build.MODEL;
        String hw = android.os.Build.HARDWARE;
        return (hw != null && (hw.contains("ranchu") || hw.contains("goldfish")))
                || (fp != null && (fp.startsWith("generic") || fp.startsWith("unknown") || fp.contains("emulator")))
                || (model != null && (model.contains("google_sdk") || model.contains("sdk_gphone")
                        || model.contains("Emulator") || model.contains("Android SDK")));
    }

    /** Fast check (2 s) that an Ollama server answers at url. */
    static boolean isReachable(String url) {
        return isReachable(url, QUICK_CHECK_TIMEOUT_MS);
    }

    static boolean isReachable(String url, int timeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) LocalNetwork.open(new URL(url + "/api/version"));
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            return c.getResponseCode() == 200;
        } catch (IOException e) {
            android.util.Log.d("Ollama4School", "no answer from " + url + ": " + e);
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** The model the server has loaded (the one it preloads), else its first installed one, else DEFAULT_MODEL. */
    private static String pickModel(String url) {
        List<String> names = fetchModelNames(url + "/api/ps");
        if (names.isEmpty()) names = fetchModelNames(url + "/api/tags");
        return names.isEmpty() ? DEFAULT_MODEL : names.get(0);
    }

    private static List<String> fetchModelNames(String endpoint) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) LocalNetwork.open(new URL(endpoint));
            c.setConnectTimeout(QUICK_CHECK_TIMEOUT_MS);
            c.setReadTimeout(QUICK_CHECK_TIMEOUT_MS * 2);
            try (java.io.Reader r = new java.io.InputStreamReader(c.getInputStream(), "UTF-8")) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                for (int n; (n = r.read(buf)) > 0; ) sb.append(buf, 0, n);
                return ModelList.parseNames(sb.toString());
            }
        } catch (Exception e) {
            return Collections.emptyList();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
