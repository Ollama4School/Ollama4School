package com.ollama4school;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
 *   mDNS discovery of "_ollama._tcp" on the Wi-Fi (a few seconds), plus any PC that worked last
 *   time and still answers. Every question then goes to the least busy PC (see OllamaPool).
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

    public static final String DEFAULT_MODEL = "lfm2.5:8b";
    private static final long DISCOVERY_WINDOW_MS = 5000;
    private static final int QUICK_CHECK_TIMEOUT_MS = 2000;
    private static final int SUBNET_PROBE_TIMEOUT_MS = 250;
    private static final int MIN_SCAN_PREFIX = 20; // cap scan at /20 (4,094 hosts)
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
        List<OllamaServerFinder.Server> found = discover(context);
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
        for (OllamaServerFinder.Server s : discover(context)) urls.add(s.url);
        pool.setServers(urls);
        remember(context, urls);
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

    /** Stops the answer currently being generated; the blocked ask call throws IOException. */
    public void cancel() {
        pool.cancel();
    }

    /**
     * true/false = ask the model to think or not; null (default) = model decides.
     * Note: lfm2.5 reasons even with false, it then just isn't split into Reply.thinking
     * (ThinkSplitter still separates it), so false saves no time with that model.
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
     * Checks remembered PCs first; if fewer than 2 answer, runs mDNS discovery and a
     * /24-first subnet scan concurrently (stopping early once 2+ servers are confirmed).
     */
    private static List<OllamaServerFinder.Server> discover(final Context context) throws IOException {
        final List<OllamaServerFinder.Server> found = Collections.synchronizedList(new ArrayList<OllamaServerFinder.Server>());
        final Set<String> urls = Collections.synchronizedSet(new LinkedHashSet<String>());

        Set<String> remembered = prefs(context).getStringSet("urls", Collections.<String>emptySet());
        if (!remembered.isEmpty()) {
            ExecutorService checkExec = Executors.newFixedThreadPool(Math.min(8, remembered.size()));
            List<Future<String>> checks = new ArrayList<>();
            for (final String u : remembered) {
                checks.add(checkExec.submit(new Callable<String>() {
                    @Override public String call() {
                        return isReachable(u) ? u : null;
                    }
                }));
            }
            for (Future<String> f : checks) {
                try {
                    String u = f.get();
                    if (u != null && urls.add(u)) {
                        found.add(new OllamaServerFinder.Server(null, u, null));
                    }
                } catch (Exception ignored) {
                }
            }
            checkExec.shutdownNow();
        }

        if (found.size() >= 2) {
            return new ArrayList<>(found);
        }

        if (found.isEmpty() && isEmulator()) {
            String emuUrl = "http://10.0.2.2:" + DEFAULT_PORT;
            if (isReachable(emuUrl) && urls.add(emuUrl)) {
                found.add(new OllamaServerFinder.Server(null, emuUrl, null));
                return new ArrayList<>(found);
            }
        }

        final IOException[] discoveryError = new IOException[1];
        Thread mdnsThread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    for (OllamaServerFinder.Server s : OllamaServerFinder.findAll(context, DISCOVERY_WINDOW_MS)) {
                        if (urls.add(s.url)) found.add(s);
                    }
                } catch (IOException e) {
                    discoveryError[0] = e;
                }
            }
        }, "Ollama4School-mDNS");
        mdnsThread.setDaemon(true);
        mdnsThread.start();

        for (String u : scanLocalSubnet(urls)) {
            if (urls.add(u)) {
                found.add(new OllamaServerFinder.Server(null, u, null));
            }
        }

        if (urls.size() < 2) {
            try {
                mdnsThread.join(DISCOVERY_WINDOW_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        if (found.isEmpty()) {
            throw new IOException("No Ollama server found on this network (is the phone on the "
                    + "same Wi-Fi as the PCs?)", discoveryError[0]);
        }
        return new ArrayList<>(found);
    }

    /**
     * Non-blocking NIO Selector probe of the local subnet (device's /24 first, then remaining /24s
     * up to /20) on port 11434; stops once 2+ servers are confirmed.
     */
    private static List<String> scanLocalSubnet(Set<String> alreadyFound) {
        List<int[]> blocks = localSubnetBlocks();
        if (blocks.isEmpty()) return Collections.emptyList();

        List<String> discovered = new ArrayList<>();
        for (int[] block : blocks) {
            if (alreadyFound.size() + discovered.size() >= 2) break;
            List<String> openUrls = probeBlockWithSelector(block[0], block[1]);
            for (String url : openUrls) {
                if (!alreadyFound.contains(url) && !discovered.contains(url) && isReachable(url)) {
                    discovered.add(url);
                }
            }
        }
        return discovered;
    }

    private static List<String> probeBlockWithSelector(int start, int end) {
        List<String> openUrls = new ArrayList<>();
        List<SocketChannel> channels = new ArrayList<>(254);
        try (Selector selector = Selector.open()) {
            for (int addr = start; addr <= end; addr++) {
                String ip = ((addr >>> 24) & 0xFF) + "."
                        + ((addr >>> 16) & 0xFF) + "."
                        + ((addr >>> 8) & 0xFF) + "."
                        + (addr & 0xFF);
                SocketChannel ch = null;
                try {
                    ch = SocketChannel.open();
                    ch.configureBlocking(false);
                    if (ch.connect(new InetSocketAddress(ip, DEFAULT_PORT))) {
                        openUrls.add("http://" + ip + ":" + DEFAULT_PORT);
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
            while (!selector.keys().isEmpty()) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                selector.select(left);
                Iterator<SelectionKey> it = selector.selectedKeys().iterator();
                while (it.hasNext()) {
                    SelectionKey key = it.next();
                    it.remove();
                    if (!key.isValid() || !key.isConnectable()) continue;
                    SocketChannel ch = (SocketChannel) key.channel();
                    String ip = (String) key.attachment();
                    key.cancel();
                    try {
                        if (ch.finishConnect()) {
                            openUrls.add("http://" + ip + ":" + DEFAULT_PORT);
                        }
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
        return openUrls;
    }

    /** Returns /24 [start, end] blocks ordered with the device's own /24 first. */
    private static List<int[]> localSubnetBlocks() {
        List<int[]> blocks = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress addr = ia.getAddress();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                        int prefix = Math.max(MIN_SCAN_PREFIX, Math.min(30, ia.getNetworkPrefixLength()));
                        byte[] b = addr.getAddress();
                        int ip = ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16)
                                | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
                        int mask = prefix == 0 ? 0 : (0xFFFFFFFF << (32 - prefix));
                        int net = ip & mask;
                        int bcast = net | ~mask;
                        if (prefix >= 24) {
                            if (bcast - net >= 2) blocks.add(new int[]{net + 1, bcast - 1});
                        } else {
                            int own24 = ip & 0xFFFFFF00;
                            blocks.add(new int[]{own24 + 1, own24 + 254});
                            for (int base = net; (base & mask) == net; base += 256) {
                                if (base != own24) {
                                    blocks.add(new int[]{base + 1, base + 254});
                                }
                            }
                        }
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return blocks;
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
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url + "/api/version").openConnection();
            c.setConnectTimeout(QUICK_CHECK_TIMEOUT_MS);
            c.setReadTimeout(QUICK_CHECK_TIMEOUT_MS);
            return c.getResponseCode() == 200;
        } catch (IOException e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** The server's first installed model, or DEFAULT_MODEL. */
    private static String pickModel(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url + "/api/tags").openConnection();
            c.setConnectTimeout(QUICK_CHECK_TIMEOUT_MS);
            c.setReadTimeout(QUICK_CHECK_TIMEOUT_MS * 2);
            try (java.io.Reader r = new java.io.InputStreamReader(c.getInputStream(), "UTF-8")) {
                JsonArray models = JsonParser.parseReader(r).getAsJsonObject().getAsJsonArray("models");
                if (models != null && models.size() > 0) {
                    return models.get(0).getAsJsonObject().get("name").getAsString();
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return DEFAULT_MODEL;
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }
}
