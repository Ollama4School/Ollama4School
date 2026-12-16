package com.ollama4school;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ThinkSplitterTest {

    private static final class Capture implements ThinkSplitter.Sink {
        final StringBuilder think = new StringBuilder();
        final StringBuilder answer = new StringBuilder();

        @Override public void emit(String text, boolean thinking) {
            (thinking ? think : answer).append(text);
        }
    }

    private static Capture run(String... chunks) {
        Capture c = new Capture();
        ThinkSplitter s = new ThinkSplitter(c);
        for (String chunk : chunks) s.feed(chunk);
        s.flush();
        return c;
    }

    @Test public void plainTextIsAllAnswer() {
        Capture c = run("Hello ", "world");
        assertEquals("Hello world", c.answer.toString());
        assertEquals("", c.think.toString());
    }

    @Test public void splitsThinkingFromAnswer() {
        Capture c = run("<think>2+2 is 4</think>The answer is 4");
        assertEquals("2+2 is 4", c.think.toString());
        assertEquals("The answer is 4", c.answer.toString());
    }

    @Test public void handlesTagsSplitAcrossChunks() {
        Capture c = run("<thi", "nk>reason", "ing</th", "ink>done");
        assertEquals("reasoning", c.think.toString());
        assertEquals("done", c.answer.toString());
    }

    @Test public void handlesOneCharacterChunks() {
        String text = "<think>ab</think>cd";
        String[] chunks = new String[text.length()];
        for (int i = 0; i < text.length(); i++) chunks[i] = text.substring(i, i + 1);
        Capture c = run(chunks);
        assertEquals("ab", c.think.toString());
        assertEquals("cd", c.answer.toString());
    }

    @Test public void unterminatedThinkStaysThinking() {
        Capture c = run("<think>still going");
        assertEquals("still going", c.think.toString());
        assertEquals("", c.answer.toString());
    }

    @Test public void lonelyAngleBracketIsNotSwallowed() {
        Capture c = run("a < b and c <");
        assertEquals("a < b and c <", c.answer.toString());
    }

    @Test public void hebrewTextPassesThrough() {
        Capture c = run("<think>חושב</think>ירושלים");
        assertEquals("חושב", c.think.toString());
        assertEquals("ירושלים", c.answer.toString());
    }
}
