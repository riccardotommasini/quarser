package org.quarser.parse;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.quarser.jsonld.ContextParser;
import org.quarser.jsonld.ContextRegistry;
import org.quarser.jsonld.JsonLdContext;
import org.quarser.jsonld.Literals;
import org.quarser.jsonld.TermDefinition;
import org.quarser.jsonld.UnsupportedJsonLdException;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Streaming JSON-LD to triples, without building a document tree or a graph.
 *
 * <p>Supported subset (anything else throws {@link UnsupportedJsonLdException}; see docs/SUBSET.md):
 * a top-level array of node objects, a single node object, or an object wrapping {@code @graph};
 * embedded nodes; {@code @id}, {@code @type}, {@code @value/@type/@language}, native values; and a
 * context that is either <b>provided</b> to the reader, or appears <b>before any content</b> in the
 * document. A context that appears after content (at the end) is accepted only when a context is
 * provided; it is then checked for equality with the provided one, never used.
 *
 * <p>JSON object keys are unordered, so {@code @id} may follow the properties it describes. Triples
 * are emitted immediately when the subject is already known and buffered only until it is.
 * rdf:type triples are emitted when the node object ends, because inside a value object
 * {@code @type} is a datatype, which is only known once the object ends.
 *
 * <p>Duplicates are emitted as often as the document states them (a bag); RDF graphs are sets.
 */
public final class JsonLdTripleReader {
    private static final JsonFactory FACTORY = new JsonFactory();
    private static final Node RDF_TYPE = NodeFactory.createURI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type");

    private final JsonParser p;
    private final TripleSink sink;
    private final boolean contextProvided;
    private JsonLdContext ctx;
    private final ContextRegistry registry;
    private boolean seenContent;
    private long emitted;
    private final Map<String, TermDefinition> keyCache = new HashMap<>();

    private JsonLdTripleReader(JsonParser p, JsonLdContext ctx, ContextRegistry registry, TripleSink sink) {
        this.p = p; this.ctx = ctx; this.registry = registry; this.sink = sink;
        this.contextProvided = ctx != JsonLdContext.NONE;
    }

    /** Parse a document that needs no context (absolute IRIs), or carries its context first. Returns the triples emitted. */
    public static long read(InputStream in, TripleSink sink) throws IOException {
        return read(in, JsonLdContext.NONE, sink);
    }

    /** Parse with a provided context. Returns the number of triples emitted. */
    public static long read(InputStream in, JsonLdContext context, TripleSink sink) throws IOException {
        return read(in, context, ContextRegistry.EMPTY, sink);
    }

    /** As above; a {@code @context} given as a URL is looked up in {@code registry} instead of being refused. */
    public static long read(InputStream in, JsonLdContext context, ContextRegistry registry, TripleSink sink) throws IOException {
        try (JsonParser parser = FACTORY.createParser(in)) {
            return new JsonLdTripleReader(parser, context, registry, sink).document();
        }
    }

    private long document() throws IOException {
        JsonToken t = p.nextToken();
        if (t == JsonToken.START_ARRAY) nodeArray();
        else if (t == JsonToken.START_OBJECT) graphMember(object(true));
        else throw unsupported("top level must be an array or object, found " + t);
        if (p.nextToken() != null) throw unsupported("content after the top-level value");
        return emitted;
    }

    /** Current token is START_ARRAY of node objects. */
    private void nodeArray() throws IOException {
        while (p.nextToken() != JsonToken.END_ARRAY) {
            if (p.currentToken() != JsonToken.START_OBJECT) throw unsupported("expected a node object, found " + p.currentToken());
            seenContent = true;
            graphMember(object(false));
        }
    }

    private void graphMember(Node n) {
        if (n != null && n.isLiteral()) throw unsupported("a value object cannot be a top-level node");
    }

    /** Per-object state: subject (once known) and triples waiting for it. */
    private final class Scan {
        Node subject;
        List<Node[]> pending;
        boolean hadProps;

        void add(Node pred, Node obj) {
            hadProps = true;
            if (subject != null) emit(subject, pred, obj);
            else { if (pending == null) pending = new ArrayList<>(); pending.add(new Node[]{pred, obj}); }
        }

        void bind(Node s) {
            subject = s;
            if (pending != null) { for (Node[] po : pending) emit(s, po[0], po[1]); pending = null; }
        }
    }

    /**
     * Current token is START_OBJECT; consumes through its END_OBJECT. Returns the node (subject or
     * literal) it denotes, or null for a {@code @graph} wrapper.
     */
    private Node object(boolean top) throws IOException {
        Scan scan = new Scan();
        boolean hasId = false, graphWrapper = false, hasValue = false;
        JsonToken valueTok = null; String valueText = null; double valueDouble = 0; boolean valueBool = false;
        String valueType = null, lang = null;
        List<String> types = null;

        while (p.nextToken() == JsonToken.FIELD_NAME) {
            String key = ctx.keyword(p.currentName());          // "id" -> "@id" when the context says so
            JsonToken vt = p.nextToken();
            if (!key.equals("@context")) seenContent = true;
            switch (key) {
                case "@id" -> {
                    if (vt != JsonToken.VALUE_STRING) throw unsupported("@id must be a string");
                    scan.bind(JsonLdContext.node(ctx.expandDocument(p.getText())));
                    hasId = true;
                }
                case "@type" -> {
                    types = types == null ? new ArrayList<>() : types;
                    if (vt == JsonToken.VALUE_STRING) types.add(p.getText());
                    else if (vt == JsonToken.START_ARRAY) {
                        while (p.nextToken() != JsonToken.END_ARRAY) {
                            if (p.currentToken() != JsonToken.VALUE_STRING) throw unsupported("@type entries must be strings");
                            types.add(p.getText());
                        }
                    } else throw unsupported("@type must be a string or array of strings");
                }
                case "@value" -> {
                    hasValue = true; valueTok = vt;
                    switch (vt) {
                        case VALUE_STRING -> valueText = p.getText();
                        case VALUE_NUMBER_INT -> valueText = p.getBigIntegerValue().toString();
                        case VALUE_NUMBER_FLOAT -> valueDouble = p.getDoubleValue();
                        case VALUE_TRUE -> valueBool = true;
                        case VALUE_FALSE -> valueBool = false;
                        default -> throw unsupported("@value must be a string, number or boolean, found " + vt);
                    }
                }
                case "@language" -> {
                    if (vt != JsonToken.VALUE_STRING) throw unsupported("@language must be a string");
                    lang = p.getText();
                }
                case "@index" -> p.skipChildren();   // carries no RDF triples
                case "@graph" -> {
                    if (!top) throw unsupported("@graph inside an embedded node (named graph)");
                    graphWrapper = true;
                    if (vt == JsonToken.START_ARRAY) nodeArray();
                    else if (vt == JsonToken.START_OBJECT) graphMember(object(false));
                    else throw unsupported("@graph must be an array or object");
                }
                case "@context" -> context(top);
                default -> {
                    if (key.startsWith("@")) throw unsupported("keyword " + key + " is not supported");
                    TermDefinition td = keyCache.computeIfAbsent(key, k -> ctx.property(k));
                    if (td == null) p.skipChildren();       // term mapped to null: drop property and values
                    else values(scan, td, vt);
                }
            }
        }
        // current token is END_OBJECT
        if (hasValue) {
            if (hasId || scan.hadProps || graphWrapper) throw unsupported("value object with node members");
            if (types != null) {
                if (types.size() != 1) throw unsupported("value object with several @type");
                valueType = ctx.expandVocab(types.get(0));
            }
            return Literals.of(valueTok, valueText, valueDouble, valueBool, valueType, lang);
        }
        if (graphWrapper) {
            if (hasId || scan.hadProps || types != null) throw unsupported("named graph or @graph beside node members");
            return null;
        }
        if (scan.subject == null) scan.bind(NodeFactory.createBlankNode());
        if (types != null) for (String t : types) {
            String iri = ctx.expandVocab(t);
            if (iri != null) emit(scan.subject, RDF_TYPE, JsonLdContext.node(iri));
        }
        if (scan.hadProps || types != null) sink.endNode(scan.subject);   // a bare {"@id": ...} reference describes nothing
        return scan.subject;
    }

    /** Current token is the first token of an {@code @context} value; consumes it. */
    private void context(boolean top) throws IOException {
        if (!top) throw unsupported("scoped @context inside a node");
        JsonLdContext inline = ContextParser.parse(p, registry);
        if (contextProvided) {
            if (!inline.equals(ctx)) throw unsupported("inline @context differs from the provided context");
        } else {
            if (seenContent) throw unsupported("@context after content, and no context was provided");
            ctx = inline;
            keyCache.clear();
        }
    }

    /** Current token is the first token of a property value. */
    private void values(Scan scan, TermDefinition td, JsonToken vt) throws IOException {
        if (vt == JsonToken.START_ARRAY) {
            while (p.nextToken() != JsonToken.END_ARRAY) one(scan, td, p.currentToken());
        } else one(scan, td, vt);
    }

    private void one(Scan scan, TermDefinition td, JsonToken vt) throws IOException {
        Node pred = td.predicate();
        switch (vt) {
            case START_OBJECT -> {
                Node o = object(false);
                if (o == null) throw unsupported("@graph as a property value");
                scan.add(pred, o);
            }
            case VALUE_STRING -> {
                String s = p.getText();
                if ("@id".equals(td.type())) scan.add(pred, JsonLdContext.node(ctx.expandDocument(s)));
                else if ("@vocab".equals(td.type())) scan.add(pred, JsonLdContext.node(ctx.expandVocab(s)));
                else scan.add(pred, Literals.of(vt, s, 0, false, datatype(td), td.type() == null ? ctx.defaultLanguage() : null));
            }
            case VALUE_NUMBER_INT -> scan.add(pred, Literals.of(vt, p.getBigIntegerValue().toString(), 0, false, datatype(td), null));
            case VALUE_NUMBER_FLOAT -> scan.add(pred, Literals.of(vt, null, p.getDoubleValue(), false, datatype(td), null));
            case VALUE_TRUE -> scan.add(pred, Literals.of(vt, null, 0, true, datatype(td), null));
            case VALUE_FALSE -> scan.add(pred, Literals.of(vt, null, 0, false, datatype(td), null));
            case VALUE_NULL -> { /* null values are dropped by JSON-LD */ }
            case START_ARRAY -> throw unsupported("nested arrays (@list is not supported)");
            default -> throw unsupported("unexpected token " + vt);
        }
    }

    /** The datatype a term imposes on plain values, or null ({@code @id}/{@code @vocab} coerce strings only). */
    private static String datatype(TermDefinition td) {
        String t = td.type();
        return "@id".equals(t) || "@vocab".equals(t) ? null : t;
    }

    private void emit(Node s, Node pr, Node o) { emitted++; sink.triple(s, pr, o); }

    private UnsupportedJsonLdException unsupported(String what) {
        return new UnsupportedJsonLdException(what + " (at " + p.currentLocation().offsetDescription() + ")");
    }
}
