package com.ollama4school;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.junit.Test;

public class ModelListTest {

    @Test public void parsesNames() {
        String json = "{\"models\":[{\"name\":\"gemma4:e4b\",\"size\":1},{\"name\":\"llama3.2:latest\"}]}";
        assertEquals(Arrays.asList("gemma4:e4b", "llama3.2:latest"), ModelList.parseNames(json));
    }

    @Test public void badJsonGivesEmptyList() {
        assertTrue(ModelList.parseNames("").isEmpty());
        assertTrue(ModelList.parseNames("not json").isEmpty());
        assertTrue(ModelList.parseNames("[]").isEmpty());
        assertTrue(ModelList.parseNames("{\"models\":null}").isEmpty());
        assertTrue(ModelList.parseNames("{\"models\":[1]}").isEmpty());
    }

    @Test public void loadedModelsComeFirstThenAlphabetical() {
        List<Ollama4School.ModelInfo> r = ModelList.rank(
                Collections.singletonList(Arrays.asList("gemma4:26b", "gemma4:e4b", "Llama3.2", "qwen3.5:4b")),
                new HashSet<>(Arrays.asList("qwen3.5:4b")));
        assertEquals("qwen3.5:4b", r.get(0).name);
        assertTrue(r.get(0).loaded);
        assertEquals("gemma4:26b", r.get(1).name);
        assertEquals("gemma4:e4b", r.get(2).name);
        assertEquals("Llama3.2", r.get(3).name);
        assertFalse(r.get(3).loaded);
    }

    @Test public void onlyModelsInstalledEverywhereAreOffered() {
        List<Ollama4School.ModelInfo> r = ModelList.rank(
                Arrays.asList(Arrays.asList("a", "b", "c"), Arrays.asList("c", "b")),
                Collections.<String>emptySet());
        assertEquals(2, r.size());
        assertEquals("b", r.get(0).name);
        assertEquals("c", r.get(1).name);
    }

    @Test public void noServersGivesNoModels() {
        assertTrue(ModelList.rank(Collections.<List<String>>emptyList(), Collections.<String>emptySet()).isEmpty());
    }
}
