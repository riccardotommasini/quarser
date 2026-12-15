package org.quarser.parse;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * Streaming JSON-LD to triples, without building a document tree or a graph.
 *
 * Supported subset (anything else throws {@link UnsupportedJsonLdException}): JSON-LD with all
 * IRIs absolute and no {@code @context}, as a top-level array of node objects, a single node
 * object, or an object wrapping {@code @graph}. Nodes may be embedded. Values may be
 * {@code {"@id"}} references, {@code {"@value", "@type"|"@language"}}, or native
 * string/number/boolean. Not supported: {@code @context}, compact IRIs and terms, relative IRIs,
 * {@code @list/@set/@reverse/@nest/@included/@direction/@json}, named graphs.
 *
 * JSON object keys are unordered, so {@code @id} may follow the properties it describes. Triples
 * are emitted immediately when the subject is already known and buffered only until it is.
 * rdf:type triples are emitted when the node object ends, because inside a value object
 * {@code @type} is a datatype, which is only known once the object ends.
 *
 * Duplicates are emitted as often as the document states them (a bag); RDF graphs are sets.
 */
public final class JsonLdTripleReader {
    private static final JsonFactory FACTORY = new JsonFactory();
    private static final Node RDF_TYPE = NodeFactory.createURI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type");
    private static final String XSD = "http://www.w3.org/2001/XMLSchema#";

    private final JsonParser p;
    private final TripleSink sink;
    private long emitted;

    private JsonLdTripleReader(JsonParser p, TripleSink sink) { this.p = p; this.sink = sink; }

    /** Parse the whole stream; returns the number of triples emitted. */
    public static long read(InputStream in, TripleSink sink) throws IOException {
        try (JsonParser parser = FACTORY.createParser(in)) {
            return new JsonLdTripleReader(parser, sink).document();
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
            String key = p.currentName();
            JsonToken vt = p.nextToken();
            switch (key) {
                case "@id" -> {
                    if (vt != JsonToken.VALUE_STRING) throw unsupported("@id must be a string");
                    scan.bind(iriNode(p.getText()));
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
                case "@context" -> throw unsupported("@context (compact terms and IRIs) is not supported");
                default -> {
                    if (key.startsWith("@")) throw unsupported(key);
                    values(scan, predicate(key), vt);
                }
            }
        }
        // current token is END_OBJECT
        if (hasValue) {
            if (hasId || scan.hadProps || graphWrapper) throw unsupported("value object with node members");
            if (types != null) {
                if (types.size() != 1) throw unsupported("value object with several @type");
                valueType = types.get(0);
            }
            return literal(valueTok, valueText, valueDouble, valueBool, valueType, lang);
        }
        if (graphWrapper) {
            if (hasId || scan.hadProps || types != null) throw unsupported("named graph or @graph beside node members");
            return null;
        }
        if (scan.subject == null) scan.bind(NodeFactory.createBlankNode());
        if (types != null) for (String t : types) emit(scan.subject, RDF_TYPE, iriNode(t));
        return scan.subject;
    }

    /** Current token is the first token of a property value. */
    private void values(Scan scan, Node pred, JsonToken vt) throws IOException {
        if (vt == JsonToken.START_ARRAY) {
            while (p.nextToken() != JsonToken.END_ARRAY) one(scan, pred, p.currentToken());
        } else one(scan, pred, vt);
    }

    private void one(Scan scan, Node pred, JsonToken vt) throws IOException {
        switch (vt) {
            case START_OBJECT -> {
                Node o = object(false);
                if (o == null) throw unsupported("@graph as a property value");
                scan.add(pred, o);
            }
            case VALUE_STRING -> scan.add(pred, literal(vt, p.getText(), 0, false, null, null));
            case VALUE_NUMBER_INT -> scan.add(pred, literal(vt, p.getBigIntegerValue().toString(), 0, false, null, null));
            case VALUE_NUMBER_FLOAT -> scan.add(pred, literal(vt, null, p.getDoubleValue(), false, null, null));
            case VALUE_TRUE -> scan.add(pred, literal(vt, null, 0, true, null, null));
            case VALUE_FALSE -> scan.add(pred, literal(vt, null, 0, false, null, null));
            case VALUE_NULL -> { /* null values are dropped by JSON-LD */ }
            case START_ARRAY -> throw unsupported("nested arrays (@list is not supported)");
            default -> throw unsupported("unexpected token " + vt);
        }
    }

    private Node literal(JsonToken tok, String text, double d, boolean b, String type, String lang) {
        if ("@json".equals(type)) throw unsupported("@json literals");
        if (lang != null && type != null) throw unsupported("@value with both @type and @language");
        if (lang != null && tok != JsonToken.VALUE_STRING) throw unsupported("@language on a non-string @value");
        switch (tok) {
            case VALUE_STRING:
                if (lang != null) return NodeFactory.createLiteralLang(text, lang);
                return type != null ? NodeFactory.createLiteralDT(text, dt(type)) : NodeFactory.createLiteralString(text);
            case VALUE_NUMBER_INT: {
                BigInteger bi = new BigInteger(text);
                return bi.abs().compareTo(LIMIT) < 0 ? number(bi.toString(), true, type) : number(canonicalDouble(bi.doubleValue()), false, type);
            }
            case VALUE_NUMBER_FLOAT:
                // JSON-LD: an integral value below 1e21 is an integer even when written 1.0 or 1e3
                return d == Math.rint(d) && Math.abs(d) < 1e21
                        ? number(new BigDecimal(d).toBigInteger().toString(), true, type)
                        : number(canonicalDouble(d), false, type);
            default: // VALUE_TRUE / VALUE_FALSE
                return NodeFactory.createLiteralDT(b ? "true" : "false", dt(type != null ? type : XSD + "boolean"));
        }
    }

    private static final BigInteger LIMIT = BigInteger.TEN.pow(21);

    private static Node number(String lexical, boolean integer, String type) {
        return NodeFactory.createLiteralDT(lexical, dt(type != null ? type : XSD + (integer ? "integer" : "double")));
    }

    private static org.apache.jena.datatypes.RDFDatatype dt(String uri) {
        return org.apache.jena.datatypes.TypeMapper.getInstance().getSafeTypeByName(uri);
    }

    /** XSD canonical double: one digit before the point, at least one after, 'E', exponent (e.g. 1.75E0). */
    static String canonicalDouble(double d) {
        if (d == 0) return (1 / d < 0) ? "-0.0E0" : "0.0E0";
        if (Double.isNaN(d)) return "NaN";
        if (Double.isInfinite(d)) return d > 0 ? "INF" : "-INF";
        BigDecimal bd = new BigDecimal(Double.toString(d)).stripTrailingZeros();
        int exp = bd.precision() - bd.scale() - 1;
        String mant = bd.movePointLeft(exp).toPlainString();
        if (mant.indexOf('.') < 0) mant += ".0";
        return mant + "E" + exp;
    }

    private Node predicate(String key) {
        if (key.indexOf(':') < 0) throw unsupported("term or relative IRI '" + key + "' (no @context support)");
        return key.startsWith("_:") ? NodeFactory.createBlankNode(key.substring(2)) : NodeFactory.createURI(key);
    }

    private Node iriNode(String id) {
        if (id.startsWith("_:")) return NodeFactory.createBlankNode(id.substring(2));
        if (id.indexOf(':') < 0) throw unsupported("relative IRI '" + id + "'");
        return NodeFactory.createURI(id);
    }

    private void emit(Node s, Node pr, Node o) { emitted++; sink.triple(s, pr, o); }

    private UnsupportedJsonLdException unsupported(String what) {
        return new UnsupportedJsonLdException(what + " (at " + p.currentLocation().offsetDescription() + ")");
    }
}
