package org.quarser.quickstart;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.quarser.Result;
import org.quarser.baseline.JenaBaseline;
import org.quarser.engine.PushdownEngine;
import org.quarser.engine.Retention;
import org.quarser.engine.Subjects;
import org.quarser.engine.UnsupportedQueryException;
import org.quarser.jsonld.ContextParser;
import org.quarser.jsonld.JsonLdContext;
import org.quarser.jsonld.UnsupportedJsonLdException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * A guided tour of the library. Run it with {@code scripts/quickstart.sh}.
 *
 * The idea: a SPARQL query is evaluated <b>while</b> the JSON-LD document is parsed. Parsing a
 * document J for a query Q gives the graph G (as much of it as you ask to keep) and the result R of Q.
 */
public final class Quickstart {
    private static final String PREFIXES = "PREFIX ex: <http://example.org/>\n";

    private Quickstart() {}

    public static void main(String[] args) throws IOException {
        run(System.out);
    }

    /** The whole tour, written to {@code out} (separate from {@link #main} so a test can capture it). */
    public static void run(PrintStream out) throws IOException {
        out.println("== 1. Evaluate a query while parsing");
        out.println("Document: four resources, three people who know each other and a company (src/main/resources/quickstart/people.jsonld).");
        Query knows = query("SELECT ?name ?friend { ?p ex:name ?name . ?p ex:knows ?f . ?f ex:name ?friend }");
        out.println("Query:    who knows whom, by name?");
        PushdownEngine.Output o = new PushdownEngine().evaluate(resource("people.jsonld"), knows);
        show(out, "R (the result of Q)", o.result());
        out.println("G (retention NONE) has " + o.graph().size() + " triples: nothing was kept, only the bindings.");

        out.println();
        out.println("== 2. Retention: how much of the graph G to keep");
        Query fof = query("SELECT ?who ?via ?target { ?who ex:knows ?via . ?via ex:knows ?target }");
        for (Retention r : Retention.values()) {
            PushdownEngine.Output x = new PushdownEngine(JsonLdContext.NONE, r).evaluate(resource("people.jsonld"), fof);
            out.println("Retention " + r + ": R has " + x.result().size() + " row(s), G has " + x.graph().size() + " triple(s)");
            if (r == Retention.MATCHED) showGraph(out, x.graph());
        }
        out.println("R is identical in all three. MATCHED keeps every triple that matches some pattern of Q, even one that ends up in no");
        out.println("solution; from those triples alone Q gives R again. ALL keeps the whole document's graph.");

        out.println();
        out.println("== 3. Several queries, one pass over the document");
        List<Query> qs = List.of(
                query("SELECT ?n { ?p a ex:Person . ?p ex:name ?n }"),
                query("SELECT ?n { ?c a ex:Company . ?c ex:name ?n }"),
                query("SELECT ?n ?age { ?p ex:name ?n . ?p ex:age ?age }"));
        PushdownEngine.MultiOutput multi = new PushdownEngine().evaluateAll(resource("people.jsonld"), qs);
        for (int i = 0; i < qs.size(); i++) show(out, "Query " + (i + 1), multi.results().get(i));

        out.println();
        out.println("== 4. Compact JSON-LD with a provided context");
        out.println("people-compact.jsonld uses terms (name, knows) and has no @context; the context is given to the engine.");
        JsonLdContext ctx = ContextParser.fromJson(text("people.context.json"));
        PushdownEngine compact = new PushdownEngine(ctx, Retention.NONE);
        PushdownEngine.Output c = compact.evaluate(resource("people-compact.jsonld"), knows);
        out.println("Same query, same result as the expanded document: " + c.result().equals(o.result()));

        out.println();
        out.println("== 5. Checking against Jena");
        Result jena = new JenaBaseline().run(file(resource("people.jsonld")), knows);
        out.println("Jena (load the whole graph, then query) gives the same result: " + jena.equals(o.result()));

        out.println();
        out.println("== 6. Stop early: ASK and LIMIT");
        out.println("When every query is bounded (ASK, or SELECT with LIMIT) and has its answer, parsing stops; the rest of the document is never read.");
        PushdownEngine.Output ask = new PushdownEngine().evaluate(resource("people.jsonld"), query("ASK { ?p a ex:Person }"));
        show(out, "ASK a person", ask.result());
        out.println("   stopped early: " + ask.stoppedEarly() + ", triples seen: " + ask.triplesSeen() + " of " + o.triplesSeen());
        PushdownEngine.Output lim = new PushdownEngine().evaluate(resource("people.jsonld"),
                query("SELECT ?n { ?p a ex:Person . ?p ex:name ?n } LIMIT 1"));
        show(out, "One person's name (LIMIT 1)", lim.result());
        out.println("   stopped early: " + lim.stoppedEarly() + ", triples seen: " + lim.triplesSeen() + " of " + o.triplesSeen());
        out.println("An unbounded query (section 1) always reads the whole document: stopped early = " + o.stoppedEarly() + ".");

        out.println();
        out.println("== 7. Telling the engine each subject is described once");
        out.println("A flattened document describes every subject in one place, so a star (patterns sharing a subject) can be joined");
        out.println("as soon as that node ends, without keeping the matches. Subjects.UNIQUE_CHECKED does that and verifies the promise.");
        Query star = query("SELECT ?n ?age { ?p ex:name ?n . ?p ex:age ?age }");
        PushdownEngine.Output st = new PushdownEngine(JsonLdContext.NONE, Retention.NONE, Subjects.UNIQUE_CHECKED).evaluate(resource("people.jsonld"), star);
        out.println("Same result as the default engine: " + st.result().equals(multi.results().get(2)));
        String twice = "[{\"@id\": \"http://example.org/a\", \"http://example.org/name\": \"A\"},"
                + " {\"@id\": \"http://example.org/a\", \"http://example.org/age\": 1}]";
        out.println("Subject described twice, default engine: " + new PushdownEngine().evaluate(stream(twice), star).result().size() + " row(s)");
        try {
            new PushdownEngine(JsonLdContext.NONE, Retention.NONE, Subjects.UNIQUE_CHECKED).evaluate(stream(twice), star);
        } catch (IllegalStateException e) { out.println("Subject described twice, UNIQUE_CHECKED: refused (" + e.getMessage().replaceAll(" \\(at .*", "") + ")"); }
        int trusted = new PushdownEngine(JsonLdContext.NONE, Retention.NONE, Subjects.UNIQUE).evaluate(stream(twice), star).result().size();
        out.println("Subject described twice, plain UNIQUE (no check, cheapest): " + trusted + " row(s), a silently wrong answer.");

        out.println();
        out.println("== 8. What it refuses (it never guesses)");
        try {
            new PushdownEngine().run(file(resource("people.jsonld")), query("SELECT * { ?p ex:name ?n OPTIONAL { ?p ex:age ?a } }"));
        } catch (UnsupportedQueryException e) { out.println("Query:    " + e.getMessage()); }
        try {
            String list = "{\"@id\": \"http://example.org/a\", \"http://example.org/p\": {\"@list\": [1, 2]}}";
            new PushdownEngine().evaluate(new ByteArrayInputStream(list.getBytes(StandardCharsets.UTF_8)), query("SELECT * { ?s ?p ?o }"));
        } catch (UnsupportedJsonLdException e) { out.println("Document: " + e.getMessage().replaceAll(" \\(at .*", "")); }
    }

    // ---- helpers ----

    private static Query query(String where) { return QueryFactory.create(PREFIXES + where); }

    private static InputStream resource(String name) {
        InputStream in = Quickstart.class.getResourceAsStream("/quickstart/" + name);
        if (in == null) throw new IllegalStateException("missing resource quickstart/" + name);
        return in;
    }

    private static InputStream stream(String json) { return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)); }

    private static String text(String name) throws IOException {
        try (InputStream in = resource(name)) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }
    }

    private static Path file(InputStream in) throws IOException {
        Path f = Files.createTempFile("quickstart", ".jsonld");
        f.toFile().deleteOnExit();
        try (in) { Files.copy(in, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        return f;
    }

    private static String shorten(String s) { return s.replace("http://example.org/", "ex:"); }

    private static void show(PrintStream out, String title, Result r) {
        out.println(title + "  [" + String.join(", ", r.vars()) + "]  " + r.size() + " row(s)");
        for (String row : r.rows()) out.println("   " + shorten(row).replace("\t", "  |  "));
    }

    private static void showGraph(PrintStream out, Graph g) {
        g.find().toList().stream().map(Quickstart::line).sorted().forEach(l -> out.println("   " + l));
    }

    private static String line(Triple t) { return shorten(t.getSubject() + " " + t.getPredicate() + " " + t.getObject()); }
}
