package org.quarser.jsonld;

import org.apache.jena.graph.Node;

/**
 * An expanded term definition: the property IRI and how plain values of that property are read.
 *
 * @param iri       absolute IRI (or blank-node label with leading "_:") the key expands to
 * @param predicate the same as a ready-made RDF node
 * @param type      null, "@id", "@vocab", or an absolute datatype IRI (type coercion)
 * @param prefix    whether the term may be used as a prefix in compact IRIs ("ex:name")
 */
public record TermDefinition(String iri, Node predicate, String type, boolean prefix) {
    /** Marks a term mapped to null: the property and its values are dropped. */
    static final TermDefinition DROPPED = new TermDefinition(null, null, null, false);

    boolean dropped() { return iri == null; }
}
