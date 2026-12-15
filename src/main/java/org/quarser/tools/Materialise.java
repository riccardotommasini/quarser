package org.quarser.tools;

import org.apache.jena.rdf.model.*;
import org.apache.jena.reasoner.Reasoner;
import org.apache.jena.reasoner.rulesys.GenericRuleReasoner;
import org.apache.jena.reasoner.rulesys.Rule;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.riot.RDFFormat;
import org.apache.jena.vocabulary.RDF;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Materialise the entailments that the LUBM queries rely on (subclass, subproperty, inverse,
 * transitive, intersection/restriction classes such as Chair) into the data, so that engines
 * without a reasoner return the standard LUBM answers.
 *
 * Uses an explicit forward-chaining rule set (RULES below), not a general OWL reasoner: Jena's
 * OWL micro reasoner does not apply someValuesFrom/intersection definitions such as Student or
 * Chair, so Q6-Q13 stayed wrong or empty. Then keeps only inferred triples that are useful for
 * querying instances: rdf:type with a univ-bench class, or a univ-bench property, with a
 * non-schema subject. Trivial entailments (owl:Thing, rdfs:Resource, reflexive subclass,
 * schema triples) are dropped.
 *
 * usage: Materialise &lt;ontology.owl&gt; &lt;data.nt&gt; &lt;outDir&gt;
 *        writes outDir/dataset.nt (data + kept inferences) and outDir/dataset_flattened.jsonld
 */
public final class Materialise {
    static final String UB = "http://swat.cse.lehigh.edu/onto/univ-bench.owl#";

    /** The entailments univ-bench needs: RDFS (subclass, subproperty, domain, range), inverse,
     *  transitive, and the six classes defined as Person AND (property SOME Class). */
    static final String RULES = String.join("\n",
        "@prefix ub: <" + UB + ">.",
        "@prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>.",
        "@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>.",
        "@prefix owl: <http://www.w3.org/2002/07/owl#>.",
        "[subClass:  (?x rdf:type ?c) (?c rdfs:subClassOf ?d) -> (?x rdf:type ?d)]",
        "[subClassT: (?c rdfs:subClassOf ?d) (?d rdfs:subClassOf ?e) -> (?c rdfs:subClassOf ?e)]",
        "[subProp:   (?x ?p ?y) (?p rdfs:subPropertyOf ?q) -> (?x ?q ?y)]",
        "[subPropT:  (?p rdfs:subPropertyOf ?q) (?q rdfs:subPropertyOf ?r) -> (?p rdfs:subPropertyOf ?r)]",
        "[domain:    (?x ?p ?y) (?p rdfs:domain ?c) -> (?x rdf:type ?c)]",
        "[range:     (?x ?p ?y) (?p rdfs:range ?c) notLiteral(?y) -> (?y rdf:type ?c)]",
        "[inv1:      (?x ?p ?y) (?p owl:inverseOf ?q) -> (?y ?q ?x)]",
        "[inv2:      (?x ?q ?y) (?p owl:inverseOf ?q) -> (?y ?p ?x)]",
        "[trans:     (?p rdf:type owl:TransitiveProperty) (?x ?p ?y) (?y ?p ?z) -> (?x ?p ?z)]",
        "[chair:     (?x rdf:type ub:Person) (?x ub:headOf ?d) (?d rdf:type ub:Department) -> (?x rdf:type ub:Chair)]",
        "[dean:      (?x rdf:type ub:Person) (?x ub:headOf ?d) (?d rdf:type ub:College) -> (?x rdf:type ub:Dean)]",
        "[director:  (?x rdf:type ub:Person) (?x ub:headOf ?d) (?d rdf:type ub:Program) -> (?x rdf:type ub:Director)]",
        "[employee:  (?x rdf:type ub:Person) (?x ub:worksFor ?o) (?o rdf:type ub:Organization) -> (?x rdf:type ub:Employee)]",
        "[student:   (?x rdf:type ub:Person) (?x ub:takesCourse ?c) (?c rdf:type ub:Course) -> (?x rdf:type ub:Student)]",
        "[ta:        (?x rdf:type ub:Person) (?x ub:teachingAssistantOf ?c) (?c rdf:type ub:Course) -> (?x rdf:type ub:TeachingAssistant)]");

    private Materialise() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 3) { System.err.println("usage: Materialise <ontology.owl> <data.nt> <outDir>"); System.exit(2); }
        Model onto = ModelFactory.createDefaultModel();
        RDFDataMgr.read(onto, Path.of(args[0]).toUri().toString(), Lang.RDFXML);
        Model data = ModelFactory.createDefaultModel();
        RDFDataMgr.read(data, Path.of(args[1]).toUri().toString(), Lang.NTRIPLES);
        long base = data.size();

        GenericRuleReasoner gr = new GenericRuleReasoner(Rule.parseRules(RULES));
        gr.setMode(GenericRuleReasoner.FORWARD_RETE);
        Reasoner r = gr.bindSchema(onto);
        InfModel inf = ModelFactory.createInfModel(r, data);

        Model out = ModelFactory.createDefaultModel();
        out.add(data);
        long kept = 0;
        StmtIterator it = inf.listStatements();
        while (it.hasNext()) {
            Statement s = it.next();
            if (data.contains(s) || !s.getSubject().isURIResource()) continue;
            if (s.getSubject().getURI().startsWith(UB)) continue;              // schema subject
            Property p = s.getPredicate();
            boolean ok = p.equals(RDF.type)
                    ? s.getObject().isURIResource() && s.getObject().asResource().getURI().startsWith(UB)
                    : p.getURI().startsWith(UB);
            if (ok && !out.contains(s)) { out.add(s); kept++; }
        }
        System.out.println("base " + base + " triples, kept " + kept + " inferred, total " + out.size());

        Path dir = Path.of(args[2]);
        Files.createDirectories(dir);
        write(out, dir.resolve("dataset.nt"), RDFFormat.NTRIPLES);
        write(out, dir.resolve("dataset_flattened.jsonld"), RDFFormat.JSONLD11_FLAT);
    }

    private static void write(Model m, Path f, RDFFormat fmt) throws IOException {
        try (OutputStream os = Files.newOutputStream(f)) { RDFDataMgr.write(os, m, fmt); }
        System.out.println("wrote " + f + " (" + Files.size(f) + " bytes)");
    }
}
