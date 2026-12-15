package org.quarser.jsonld;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Builds a {@link JsonLdContext} from the JSON of a {@code @context} value (an object, or an array
 * of objects applied in order). Anything outside the supported subset throws
 * {@link UnsupportedJsonLdException}: remote contexts (unless a {@link ContextRegistry} provides them), scoped contexts, {@code @container},
 * {@code @reverse}, {@code @base}, {@code @import}, {@code @propagate}, per-term {@code @language}.
 */
public final class ContextParser {
    private ContextParser() {}

    /** Parse a context file: either a bare context object or a document whose only member is {@code @context}. */
    public static JsonLdContext load(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file);
             JsonParser p = new JsonFactory().createParser(in)) {
            p.nextToken();
            Object top = read(p);
            if (top instanceof Map<?, ?> m && m.size() == 1 && m.containsKey("@context")) return build(m.get("@context"));
            return build(top);
        }
    }

    /** Parse a context given as JSON text (a context object, array of objects, or a document holding only {@code @context}). */
    public static JsonLdContext fromJson(String json) throws IOException {
        try (JsonParser p = new JsonFactory().createParser(json)) {
            p.nextToken();
            Object top = read(p);
            if (top instanceof Map<?, ?> m && m.size() == 1 && m.containsKey("@context")) return build(m.get("@context"));
            return build(top);
        }
    }

    /** The parser is positioned on the first token of the context value; consumes the whole value. Remote contexts are refused. */
    public static JsonLdContext parse(JsonParser p) throws IOException { return parse(p, ContextRegistry.EMPTY); }

    /** As {@link #parse(JsonParser)}, but a URL (alone or inside an array) is looked up in {@code registry}. */
    public static JsonLdContext parse(JsonParser p, ContextRegistry registry) throws IOException {
        Object v = read(p);
        if (v instanceof String url && registry.contains(url)) return registry.single(url, () -> build(v, registry));
        return build(v, registry);
    }

    /** Parse a context given as JSON text; URLs in it are looked up in {@code registry}. */
    public static JsonLdContext fromJson(String json, ContextRegistry registry) throws IOException {
        try (JsonParser p = new JsonFactory().createParser(json)) {
            p.nextToken();
            return parse(p, registry);
        }
    }

    /** The context object in a file (bare, or the only member {@code @context}), unresolved, for the registry. */
    static Map<String, Object> loadRaw(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file); JsonParser p = new JsonFactory().createParser(in)) {
            p.nextToken();
            return asContextObject(read(p));
        }
    }

    static Map<String, Object> rawFromJson(String json) throws IOException {
        try (JsonParser p = new JsonFactory().createParser(json)) {
            p.nextToken();
            return asContextObject(read(p));
        }
    }

    private static Map<String, Object> asContextObject(Object top) {
        if (top instanceof Map<?, ?> m && m.size() == 1 && m.containsKey("@context")) top = m.get("@context");
        if (!(top instanceof Map<?, ?> m)) throw new UnsupportedJsonLdException("a registered context must be one context object");
        @SuppressWarnings("unchecked") Map<String, Object> out = (Map<String, Object>) m;
        return out;
    }

    // ---- JSON to plain Java values (contexts are small) ----

    private static Object read(JsonParser p) throws IOException {
        switch (p.currentToken()) {
            case START_OBJECT: {
                Map<String, Object> m = new LinkedHashMap<>();
                while (p.nextToken() == JsonToken.FIELD_NAME) { String k = p.currentName(); p.nextToken(); m.put(k, read(p)); }
                return m;
            }
            case START_ARRAY: {
                List<Object> l = new ArrayList<>();
                while (p.nextToken() != JsonToken.END_ARRAY) l.add(read(p));
                return l;
            }
            case VALUE_STRING: return p.getText();
            case VALUE_NULL: return null;
            case VALUE_TRUE: return Boolean.TRUE;
            case VALUE_FALSE: return Boolean.FALSE;
            default: return p.getNumberValue();
        }
    }

    // ---- build ----

    private static JsonLdContext build(Object ctx) { return build(ctx, ContextRegistry.EMPTY); }

    private static JsonLdContext build(Object ctx, ContextRegistry registry) {
        Map<String, Object> merged = new LinkedHashMap<>();
        List<?> layers = ctx instanceof List<?> l ? l : Collections.singletonList(ctx);
        for (Object layer : layers) {
            if (layer == null) { merged.clear(); continue; }                       // null context resets
            if (layer instanceof String url) {
                Map<String, Object> def = registry.lookup(url);
                if (def == null) throw new UnsupportedJsonLdException("remote @context '" + url + "'" + (registry.isEmpty() ? "" : " (not in the registry)"));
                merged.putAll(def);
                continue;
            }
            if (!(layer instanceof Map<?, ?> m)) throw new UnsupportedJsonLdException("@context must be an object or array of objects");
            for (Map.Entry<?, ?> e : m.entrySet()) merged.put((String) e.getKey(), e.getValue());
        }

        String vocab = null, language = null;
        Map<String, Object> raw = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : merged.entrySet()) {
            String k = e.getKey(); Object v = e.getValue();
            switch (k) {
                case "@vocab" -> vocab = (String) v;           // an IRI, possibly compact; resolved below
                case "@language" -> language = (String) v;
                case "@version", "@protected" -> { /* no effect on expansion */ }
                case "@base", "@import", "@propagate", "@direction", "@type" ->
                        throw new UnsupportedJsonLdException("context entry " + k);
                default -> {
                    if (k.startsWith("@")) throw new UnsupportedJsonLdException("context entry " + k);
                    raw.put(k, v);
                }
            }
        }

        Resolver r = new Resolver(raw, vocab);
        Map<String, TermDefinition> terms = new LinkedHashMap<>();
        for (String name : raw.keySet()) terms.put(name, r.resolve(name));
        String resolvedVocab = vocab == null ? null : r.expandIri(vocab, false);
        return new JsonLdContext(Collections.unmodifiableMap(terms), resolvedVocab, language);
    }

    /** Resolves term definitions on demand, so a term may be defined through a prefix declared later. */
    private static final class Resolver {
        final Map<String, Object> raw; final String vocab;
        final Map<String, TermDefinition> done = new HashMap<>();
        final Set<String> inProgress = new HashSet<>();

        Resolver(Map<String, Object> raw, String vocab) { this.raw = raw; this.vocab = vocab; }

        TermDefinition resolve(String name) {
            TermDefinition d = done.get(name);
            if (d != null) return d;
            if (!inProgress.add(name)) throw new UnsupportedJsonLdException("cyclic term definition for '" + name + "'");
            Object def = raw.get(name);
            String iri = null, type = null; boolean prefix = false;
            if (def == null) {
                d = TermDefinition.DROPPED;
            } else if (def instanceof String s && s.startsWith("@")) {
                d = alias(name, s);
            } else if (def instanceof String s) {
                iri = expandIri(s, true);
                prefix = endsWithGenDelim(iri);                // simple terms act as prefixes only if they end in a gen-delim
            } else if (def instanceof Map<?, ?> m) {
                Object id = m.get("@id");
                if (id instanceof String ids && ids.startsWith("@")) {
                    if (m.size() > 1 && !(m.size() == 2 && m.containsKey("@protected"))) throw new UnsupportedJsonLdException("keyword alias '" + name + "' with further entries");
                    d = alias(name, ids);
                    inProgress.remove(name); done.put(name, d);
                    return d;
                }
                for (Object key : m.keySet()) {
                    if (!Set.of("@id", "@type", "@prefix", "@protected").contains(key))
                        throw new UnsupportedJsonLdException("term definition key " + key + " in '" + name + "'");
                }
                if (id == null) {
                    if (name.contains(":")) iri = expandIri(name, true);
                    else if (vocab != null) iri = expandIri(vocab, false) + name;
                    else throw new UnsupportedJsonLdException("term '" + name + "' has no @id and there is no @vocab");
                } else if (id instanceof String s) iri = expandIri(s, true);
                else throw new UnsupportedJsonLdException("@id of term '" + name + "' must be a string");
                Object t = m.get("@type");
                if (t != null) {
                    if (!(t instanceof String ts)) throw new UnsupportedJsonLdException("@type of term '" + name + "' must be a string");
                    if (ts.equals("@id") || ts.equals("@vocab")) type = ts;
                    else if (ts.startsWith("@")) throw new UnsupportedJsonLdException("@type " + ts + " on term '" + name + "'");
                    else type = expandIri(ts, true);
                }
                prefix = Boolean.TRUE.equals(m.get("@prefix"));
            } else {
                throw new UnsupportedJsonLdException("term definition of '" + name + "' must be a string, object or null");
            }
            if (d == null) d = new TermDefinition(iri, JsonLdContext.node(iri), type, prefix);
            inProgress.remove(name);
            done.put(name, d);
            return d;
        }

        /** A term that stands for a keyword. Only the keywords the reader handles by name can be aliased. */
        private static TermDefinition alias(String name, String keyword) {
            if (!Set.of("@id", "@type", "@graph", "@value", "@language").contains(keyword))
                throw new UnsupportedJsonLdException("term '" + name + "' is an alias of the keyword " + keyword);
            return TermDefinition.alias(keyword);
        }

        /** Expand within the context being built: term-less (IRI) expansion with prefixes; vocab only if vocabRelative. */
        String expandIri(String value, boolean vocabRelative) {
            int colon = value.indexOf(':');
            if (colon >= 0) {
                String prefix = value.substring(0, colon), suffix = value.substring(colon + 1);
                if (prefix.equals("_") || suffix.startsWith("//")) return value;
                if (raw.containsKey(prefix) && raw.get(prefix) != null) {
                    TermDefinition pd = resolve(prefix);
                    if (pd.prefix()) return pd.iri() + suffix;
                }
                return value;
            }
            if (vocabRelative && vocab != null && !raw.containsKey(value)) return expandIri(vocab, false) + value;
            if (vocabRelative && raw.containsKey(value)) return resolve(value).iri();
            throw new UnsupportedJsonLdException("cannot expand '" + value + "' in the context (relative IRI)");
        }

        static boolean endsWithGenDelim(String iri) {
            if (iri == null || iri.isEmpty()) return false;
            return ":/?#[]@".indexOf(iri.charAt(iri.length() - 1)) >= 0;
        }
    }
}
