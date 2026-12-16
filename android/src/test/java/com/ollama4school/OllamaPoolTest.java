package com.ollama4school;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class OllamaPoolTest {

    private MockWebServer server;

    @Before public void start() throws IOException {
        server = new MockWebServer();
        server.start();
    }

    @After public void stop() throws IOException {
        server.shutdown();
    }

    private static List<OllamaOkHttpClient.Message> question() {
        return Collections.singletonList(OllamaOkHttpClient.Message.user("hi"));
    }

    private static String chunk(String content, boolean done) {
        return "{\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\"},\"done\":" + done + "}\n";
    }

    private static String deadUrl() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return "http://127.0.0.1:" + s.getLocalPort(); // closed again: connection refused
        }
    }

    @Test public void streamsAndCollectsTheAnswer() throws Exception {
        server.enqueue(new MockResponse().setBody(chunk("Hel", false) + chunk("lo", false) + chunk("", true)));
        OllamaPool pool = new OllamaPool(Collections.singletonList(server.url("/").toString()));
        pool.setFanout(1);
        final StringBuilder streamed = new StringBuilder();
        OllamaOkHttpClient.Reply r = pool.chatStream("m", question(), new OllamaOkHttpClient.StreamListener() {
            @Override public void onContent(String token) { streamed.append(token); }
            @Override public void onThinking(String token) { }
        });
        assertEquals("Hello", r.content);
        assertEquals("Hello", streamed.toString());
        assertEquals(1, (int) pool.stats().get(pool.lastServer()));
    }

    @Test public void separatesThinkingField() throws Exception {
        server.enqueue(new MockResponse().setBody(
                "{\"message\":{\"thinking\":\"hm\",\"content\":\"\"},\"done\":false}\n" + chunk("42", true)));
        OllamaPool pool = new OllamaPool(Collections.singletonList(server.url("/").toString()));
        pool.setFanout(1);
        OllamaOkHttpClient.Reply r = pool.chat("m", question());
        assertEquals("hm", r.thinking);
        assertEquals("42", r.content);
    }

    @Test public void failsOverFromADeadPc() throws Exception {
        server.enqueue(new MockResponse().setBody(chunk("ok", true)));
        server.enqueue(new MockResponse().setBody(chunk("ok", true)));
        String live = server.url("/").toString();
        live = live.substring(0, live.length() - 1);
        OllamaPool pool = new OllamaPool(Arrays.asList(deadUrl(), live));
        pool.setFanout(1);
        for (int i = 0; i < 2; i++) { // whichever PC is tried first, the answer comes from the live one
            assertEquals("ok", pool.chat("m", question()).content);
            assertEquals(live, pool.lastServer());
        }
    }

    @Test public void allPcsDownIsAnIOException() throws Exception {
        OllamaPool pool = new OllamaPool(Arrays.asList(deadUrl(), deadUrl()));
        try {
            pool.chat("m", question());
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    @Test public void serverErrorIsReported() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(500).setBody("boom"));
        OllamaPool pool = new OllamaPool(Collections.singletonList(server.url("/").toString()));
        pool.setFanout(1);
        try {
            pool.chat("m", question());
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("500"));
        }
    }

    @Test public void fastestPcWinsWithFanout() throws Exception {
        MockWebServer slow = new MockWebServer();
        slow.start();
        try {
            slow.enqueue(new MockResponse().setBody(chunk("slow", true)).setBodyDelay(3, TimeUnit.SECONDS));
            server.enqueue(new MockResponse().setBody(chunk("fast", true)));
            String fast = server.url("/").toString();
            OllamaPool pool = new OllamaPool(Arrays.asList(slow.url("/").toString(), fast));
            pool.setFanout(2);
            assertEquals("fast", pool.chat("m", question()).content);
        } finally {
            slow.shutdown();
        }
    }
}
