package org.quarser.bind;

/** A source of bindings for part of a query: one pattern, or a group of patterns evaluated together. */
public interface RelationSource {
    Relation relation();
    int size();
}
