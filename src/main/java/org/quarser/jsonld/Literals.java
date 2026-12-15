package org.quarser.jsonld;

import com.fasterxml.jackson.core.JsonToken;
import org.apache.jena.datatypes.RDFDatatype;
import org.apache.jena.datatypes.TypeMapper;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;

import java.math.BigDecimal;
import java.math.BigInteger;

/** JSON values to RDF literals, following the JSON-LD to RDF rules (kept separate from parsing). */
public final class Literals {
    private static final String XSD = "http://www.w3.org/2001/XMLSchema#";
    private static final BigInteger LIMIT = BigInteger.TEN.pow(21);

    private Literals() {}

    /**
     * @param tok  VALUE_STRING, VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT, VALUE_TRUE or VALUE_FALSE
     * @param text the string, or the integer's decimal digits (strings and integers only)
     * @param d    the value of a VALUE_NUMBER_FLOAT
     * @param b    true if the token is VALUE_TRUE
     * @param type absolute datatype IRI or null
     * @param lang language tag or null
     */
    public static Node of(JsonToken tok, String text, double d, boolean b, String type, String lang) {
        if ("@json".equals(type)) throw new UnsupportedJsonLdException("@json literals");
        if (lang != null && type != null) throw new UnsupportedJsonLdException("@value with both @type and @language");
        if (lang != null && tok != JsonToken.VALUE_STRING) throw new UnsupportedJsonLdException("@language on a non-string @value");
        switch (tok) {
            case VALUE_STRING:
                if (lang != null) return NodeFactory.createLiteralLang(text, lang);
                return type != null ? NodeFactory.createLiteralDT(text, dt(type)) : NodeFactory.createLiteralString(text);
            case VALUE_NUMBER_INT: {
                BigInteger bi = new BigInteger(text);
                return bi.abs().compareTo(LIMIT) < 0 ? number(bi.toString(), true, type)
                                                     : number(canonicalDouble(bi.doubleValue()), false, type);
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

    private static Node number(String lexical, boolean integer, String type) {
        return NodeFactory.createLiteralDT(lexical, dt(type != null ? type : XSD + (integer ? "integer" : "double")));
    }

    private static RDFDatatype dt(String uri) { return TypeMapper.getInstance().getSafeTypeByName(uri); }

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
}
