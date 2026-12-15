package org.quarser.jsonld;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Contexts that documents refer to by URL, provided locally so that nothing is fetched while parsing.
 * Exact URLs only: {@code http://schema.org} and {@code https://schema.org/} are different keys, as for a
 * JSON-LD processor that fetches each one, so list every spelling you want to accept.
 * A context referred to by a single URL is built once and shared.
 */
public final class ContextRegistry {
    /** Registers nothing: every remote context is refused. */
    public static final ContextRegistry EMPTY = new ContextRegistry();

    /** The spellings of the schema.org context seen in practice (Common Crawl sample, 2026-12): with and without {@code www}, either scheme, with and without a trailing slash. */
    public static final List<String> SCHEMA_ORG_URLS = List.of(
            "https://schema.org", "http://schema.org", "https://schema.org/", "http://schema.org/",
            "https://www.schema.org", "http://www.schema.org");

    private final Map<String, Map<String, Object>> raw = new HashMap<>();
    private final Map<String, JsonLdContext> built = new ConcurrentHashMap<>();

    /** Provide the context in {@code file} (a context object, or a document holding only {@code @context}) under each URL. */
    public ContextRegistry register(Collection<String> urls, Path file) throws IOException {
        Map<String, Object> def = ContextParser.loadRaw(file);
        for (String u : urls) { raw.put(u, def); built.remove(u); }
        return this;
    }

    public ContextRegistry register(String url, Path file) throws IOException { return register(List.of(url), file); }

    /** Provide a context given as JSON text. */
    public ContextRegistry registerJson(String url, String json) throws IOException {
        raw.put(url, ContextParser.rawFromJson(json));
        built.remove(url);
        return this;
    }

    /** The schema.org context from a local copy, under every spelling in {@link #SCHEMA_ORG_URLS}. */
    public static ContextRegistry schemaOrg(Path file) throws IOException { return new ContextRegistry().register(SCHEMA_ORG_URLS, file); }

    public boolean isEmpty() { return raw.isEmpty(); }
    public boolean contains(String url) { return raw.containsKey(url); }

    /** The definitions registered under the URL, or null. */
    Map<String, Object> lookup(String url) { return raw.get(url); }

    /** The context for a value that is just this URL, built on first use. */
    JsonLdContext single(String url, Supplier<JsonLdContext> build) { return built.computeIfAbsent(url, k -> build.get()); }
}
