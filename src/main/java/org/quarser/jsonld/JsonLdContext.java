package org.quarser.jsonld;

import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;

import java.util.Map;
import java.util.Objects;

/**
 * An immutable, fully resolved JSON-LD context: it expands keys, {@code @type} values and
 * {@code @id} values to absolute IRIs. Built by {@link ContextParser}. Supported: simple and
 * object term definitions ({@code @id}, {@code @type} as {@code @id}, {@code @vocab} or a
 * datatype, {@code @prefix}), compact IRIs, {@code @vocab}, {@code @language}, terms mapped to null.
 * Everything else is rejected when the context is parsed (see docs/SUBSET.md).
 */
public final class JsonLdContext {
    /** No context: only absolute IRIs resolve. */
    public static final JsonLdContext NONE = new JsonLdContext(Map.of(), null, null);

    private final Map<String, TermDefinition> terms;
    private final String vocab;
    private final String language;

    private final Map<String, String> aliases;           // term -> keyword, for terms such as "id": "@id"

    JsonLdContext(Map<String, TermDefinition> terms, String vocab, String language) {
        this.terms = terms; this.vocab = vocab; this.language = language;
        Map<String, String> a = new java.util.HashMap<>();
        terms.forEach((k, t) -> { if (t.isAlias()) a.put(k, t.iri()); });
        this.aliases = a.isEmpty() ? Map.of() : a;
    }

    /** The keyword this key stands for ({@code "type"} for {@code @type}), or the key itself. */
    public String keyword(String key) {
        if (aliases.isEmpty()) return key;
        String k = aliases.get(key);
        return k == null ? key : k;
    }

    /** Default language for plain strings, or null. */
    public String defaultLanguage() { return language; }

    /**
     * The definition of a property key; null if the key is mapped to null (drop the property).
     * Keys that are not terms (absolute IRIs, compact IRIs, vocab-relative names) get a synthesised definition.
     */
    public TermDefinition property(String key) {
        TermDefinition t = terms.get(key);
        if (t != null && t.isAlias()) throw new UnsupportedJsonLdException("'" + key + "' is an alias of the keyword " + t.iri() + ", not a property");
        if (t != null) return t.dropped() ? null : t;
        String iri = expand(key, true);
        return iri == null ? null : new TermDefinition(iri, node(iri), null, false);
    }

    /** Expand a value of {@code @type} (terms, compact IRIs and @vocab apply). Null if mapped to null. */
    public String expandVocab(String value) { return expand(value, true); }

    /** Expand a value of {@code @id} (compact and absolute IRIs only; no terms, no @vocab). */
    public String expandDocument(String value) { return expand(value, false); }

    public static Node node(String iri) {
        return iri.startsWith("_:") ? NodeFactory.createBlankNode(iri.substring(2)) : NodeFactory.createURI(iri);
    }

    private String expand(String value, boolean vocabRelative) {
        if (vocabRelative) {
            TermDefinition t = terms.get(value);
            if (t != null) return t.iri();    // null when the term is mapped to null
        }
        int colon = value.indexOf(':');
        if (colon >= 0) {
            String prefix = value.substring(0, colon), suffix = value.substring(colon + 1);
            if (prefix.equals("_") || suffix.startsWith("//")) return value;      // blank node or hierarchical IRI
            TermDefinition pd = terms.get(prefix);
            if (pd != null && !pd.dropped() && pd.prefix()) return pd.iri() + suffix;
            return value;                                                         // some other absolute IRI
        }
        if (vocabRelative && vocab != null) return vocab + value;
        throw new UnsupportedJsonLdException((vocabRelative ? "term or relative IRI '" : "relative IRI '") + value
                + "' (not defined by the context, and no @vocab)");
    }

    @Override public boolean equals(Object o) {
        return o instanceof JsonLdContext c && terms.equals(c.terms)
                && Objects.equals(vocab, c.vocab) && Objects.equals(language, c.language);
    }

    @Override public int hashCode() { return Objects.hash(terms, vocab, language); }
}
