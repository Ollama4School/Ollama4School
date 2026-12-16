package com.ollama4school;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Parsing and ranking of the model lists Ollama returns (pure logic, unit tested). */
final class ModelList {

    private ModelList() { }

    /** Model names from an /api/tags or /api/ps response; empty if the JSON is not as expected. */
    static List<String> parseNames(String json) {
        List<String> names = new ArrayList<>();
        try {
            JsonElement root = JsonParser.parseString(json);
            JsonArray models = root.isJsonObject() ? root.getAsJsonObject().getAsJsonArray("models") : null;
            if (models == null) return names;
            for (JsonElement m : models) {
                JsonObject o = m.getAsJsonObject();
                if (o.has("name")) names.add(o.get("name").getAsString());
            }
        } catch (RuntimeException ignored) {
            names.clear();
        }
        return names;
    }

    /**
     * Models every PC has installed (a request may land on any PC, so a model missing on one of
     * them would fail there), loaded ones first, each group alphabetical.
     */
    static List<Ollama4School.ModelInfo> rank(List<List<String>> installedPerServer, Set<String> loaded) {
        Set<String> common = null;
        for (List<String> installed : installedPerServer) {
            if (common == null) common = new LinkedHashSet<>(installed);
            else common.retainAll(installed);
        }
        List<Ollama4School.ModelInfo> out = new ArrayList<>();
        if (common == null) return out;
        for (String name : common) out.add(new Ollama4School.ModelInfo(name, loaded.contains(name)));
        Collections.sort(out, new Comparator<Ollama4School.ModelInfo>() {
            @Override public int compare(Ollama4School.ModelInfo a, Ollama4School.ModelInfo b) {
                if (a.loaded != b.loaded) return a.loaded ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }
}
