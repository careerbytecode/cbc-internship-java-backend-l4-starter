import com.sun.net.httpserver.HttpServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/** The 10 reports users sent about the Level 3 app (Reports.java). Each check returns true when the app behaves right.
 *  Run them with  python reports.py  (all) or  python reports.py B3  (one): it compiles app/*.java + this file and runs it.
 *  java -cp build Reports --list  prints id | real bug or not | what the user wrote. */
public class Reports {
    record Report(String id, boolean real, String said, Callable<Boolean> check) {}

    static final String KEY = "report-key-for-tests-only";
    static final HttpClient HTTP = HttpClient.newHttpClient();
    static final Map<String, Object> GOOD = Map.of("product", "cake", "qty", 2L, "stock", 10L);

    static final List<Report> REPORTS = List.of(
        new Report("B1", true, "I typed 2.5 as the quantity and it was accepted as 2", Reports::decimal),
        new Report("B2", true, "A field named <b>x</b> showed bold text on the form page", Reports::page),
        new Report("B3", true, "Our test server had no APP_KEY and a call without a key got 200", Reports::noKey),
        new Report("B4", true, "After 30 calls my key stayed blocked, even an hour later", Reports::window),
        new Report("B5", true, "The count for the label .* gave every row", Reports::pattern),
        new Report("B6", true, "Last answers shows the oldest answers, not the newest", Reports::newest),
        new Report("B7", true, "/metrics says errors but the server never failed", Reports::errors),
        new Report("B8", true, "A crash showed an error with a password in it", Reports::leak),
        new Report("N1", false, "My 31st call in one minute got 429", Reports::limit),
        new Report("N2", false, "I sent 20,000 bytes and got 413", Reports::big));

    /** An empty folder for one report, so old answers never mix in. */
    static String fresh(String name) throws Exception {
        Path p = Path.of("data", "rep-" + name);
        if (Files.exists(p)) try (Stream<Path> w = Files.walk(p)) { for (Path f : w.sorted(Comparator.reverseOrder()).toList()) Files.delete(f); }
        Files.createDirectories(p);
        return p.toString();
    }

    static HttpResponse<String> call(HttpServer s, String method, String path, String body, String key) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + s.getAddress().getPort() + path));
        if (key != null) b.header("X-API-Key", key);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static boolean decimal() {                 // B1: a decimal quantity must be refused, never cut
        Map<String, Object> raw = new LinkedHashMap<>(GOOD); raw.put("qty", 2.5);
        return !Check.validate(raw, Core.FIELDS, new LinkedHashMap<>()).isEmpty();
    }

    static boolean page() throws Exception {   // B2: whatever a user typed (even a field name) shows as text
        HttpServer s = Web.start(0, Auth.hash(KEY), 30, fresh("B2"));
        try { return !call(s, "GET", "/check?product=cake&qty=2&stock=10&%3Cb%3Ex%3C%2Fb%3E=1", null, null).body().contains("<b>x</b>"); }
        finally { s.stop(0); }
    }

    static boolean noKey() throws Exception {  // B3: no APP_KEY set must never mean "no key needed"
        HttpServer s = Web.start(0, Serve.keyHash(""), 30, fresh("B3"));
        try { return call(s, "GET", "/api/recent", null, null).statusCode() == 401; }
        finally { s.stop(0); }
    }

    static boolean window() {                  // B4: 30 calls, the 31st waits, and a minute later the key works again
        Auth.RateLimit rl = new Auth.RateLimit(30, 60_000);
        for (int i = 0; i < 30; i++) if (!rl.allow("k", 0)) return false;
        return !rl.allow("k", 1_000) && rl.allow("k", 61_000);
    }

    static boolean pattern() throws Exception { // B5: a label is plain text, never a pattern
        Store st = new Store(fresh("B5") + "/answers.jsonl");
        st.add(GOOD, Map.of("label", "ship")); st.add(GOOD, Map.of("label", "hold"));
        return st.count(".*") == 0 && st.count("ship") == 1;
    }

    static boolean newest() throws Exception {  // B6: Last answers = the newest first
        Store st = new Store(fresh("B6") + "/answers.jsonl");
        for (int k = 0; k < 3; k++) st.add(GOOD, Map.of("label", "ship"));
        return ((Number) st.recent(1).get(0).get("id")).longValue() == 3;
    }

    static boolean errors() throws Exception {  // B7: only 5xx are server errors
        Obs o = new Obs(fresh("B7") + "/app.log");
        o.record("GET", "/nope", 404, 1.0); o.record("POST", "/api/predict", 400, 1.0);
        return ((Number) o.metrics().get("errors")).longValue() == 0;
    }

    static boolean leak() throws Exception {    // B8: a crash shows a plain message, never the error text
        HttpServer s = Web.start(0, Auth.hash(KEY), 30, fresh("B8"));
        var real = Web.predictor;
        Web.predictor = x -> { throw new RuntimeException("db password hunter2 at /srv/app/data"); };
        try {
            HttpResponse<String> r = call(s, "POST", "/api/predict", Json.str(GOOD), KEY);
            return r.statusCode() == 500 && !r.body().contains("hunter2") && !r.body().contains("RuntimeException");
        } finally { Web.predictor = real; s.stop(0); }
    }

    static boolean limit() throws Exception {   // N1: the 31st call in a minute gets 429 (that is the rule, not a bug)
        HttpServer s = Web.start(0, Auth.hash(KEY), 30, fresh("N1"));
        try {
            List<Integer> got = new ArrayList<>();
            for (int i = 0; i < 31; i++) got.add(call(s, "POST", "/api/predict", Json.str(GOOD), KEY).statusCode());
            return got.get(29) == 200 && got.get(30) == 429;
        } finally { s.stop(0); }
    }

    static boolean big() throws Exception {     // N2: a body over 4,096 bytes gets 413 (that is the rule, not a bug)
        HttpServer s = Web.start(0, Auth.hash(KEY), 30, fresh("N2"));
        try { return call(s, "POST", "/api/predict", "x".repeat(20000), KEY).statusCode() == 413; }
        finally { s.stop(0); }
    }

    public static void main(String[] a) {
        if (a.length == 1 && a[0].equals("--list")) {
            for (Report r : REPORTS) System.out.println(r.id() + " | " + (r.real() ? "real" : "rule") + " | " + r.said());
            System.exit(0);
        }
        List<String> ids = new ArrayList<>(List.of(a));
        if (ids.isEmpty()) for (Report r : REPORTS) ids.add(r.id());
        boolean all = true;
        for (String id : ids) {
            Report r = REPORTS.stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
            if (r == null) { System.out.println("no report " + id); System.exit(2); }
            boolean ok;
            try { ok = r.check().call(); } catch (Exception e) { ok = false; }
            all &= ok;
            System.out.println((ok ? "OK   " : "BUG  ") + id);
        }
        System.exit(all ? 0 : 1);   // the web server threads would keep Java running: stop here
    }
}
