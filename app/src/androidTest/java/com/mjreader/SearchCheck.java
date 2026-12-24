package com.mjreader;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import static com.mjreader.EditionSearch.*;

/** Controlled metadata, real Atom/HTTPS transfers and generated book payloads only. */
final class SearchCheck {
    private final Instrumentation test;
    private final Context context;
    private CatalogActivity screen;
    private String origin;
    private final AtomicInteger bodies = new AtomicInteger(), queries = new AtomicInteger();
    private final AtomicInteger attempts = new AtomicInteger();
    private final AtomicInteger originalTitleAttempts = new AtomicInteger();
    private final List<String> shortQueries = new CopyOnWriteArrayList<>();
    private final List<String> volumePages = new CopyOnWriteArrayList<>();
    private final List<String> isbnQueries = new CopyOnWriteArrayList<>();
    private final CountDownLatch slow = new CountDownLatch(1);
    private boolean manual;
    private volatile boolean offline;

    SearchCheck(Instrumentation test) { this.test = test; context = test.getTargetContext(); }

    private static final String META = """
        {"docs":[{"key":"OL99001W","title":"The Goldfinch","author_key":["OL901A"],
        "author_name":["Donna Tartt"],"first_publish_year":2013,"editions":{"docs":[
        {"title":"El jilguero","language":["spa"]},{"title":"Щегол","language":["eng","rus"],"isbn":["9781234567897"]}]}}]}
        """;
    private static final String EMPTY = "{\"docs\":[]}";
    private static final String TWILIGHT = """
        {"docs":[{"key":"OL401W","title":"Twilight","author_key":["OL41A"],"author_name":["Stephenie Meyer"],
            "first_publish_year":2005,"editions":{"docs":[{"title":"Сумерки","language":["rus"]}]}},
            {"key":"OL402W","title":"Сумерки","author_key":["OL42A"],"author_name":["Дмитрий Глуховский"],"first_publish_year":2009},
            {"key":"OL403W","title":"Сумерки","author_key":["OL43A"],"author_name":["Стефани Майер"],"first_publish_year":2005}]}
        """;
    private static final String YESTERYEAR = """
        {"docs":[{"key":"OL501W","title":"Yesteryear","author_key":["OL51A"],"author_name":["Caro Claire Burke"],"first_publish_year":2026},
            {"key":"OL502W","title":"Yesteryear","author_key":["OL52A"],"author_name":["Dorothy Garlock"],"first_publish_year":1995},
            {"key":"OL503W","title":"Yesteryear","author_key":["OL52A"],"author_name":["Dorothy Garlock"],"first_publish_year":1995}]}
        """;
    private static final String AUTHOR = """
        {"docs":[{"key":"OL901A","name":"Donna Tartt","alternate_names":["Донна Тартт"]}]}
        """;

    private JSONObject response(String address) throws IOException, JSONException {
        Uri uri = Uri.parse(address);
        String term = uri.getQueryParameter("q");
        if (address.contains("/OL601W/editions.json")) return new JSONObject("""
            {"entries":[{"title":"Орбита","languages":[{"key":"/languages/rus"}],"isbn_13":["9781234567880"]}]}
            """);
        if (address.contains("/OL501W/editions.json")) return new JSONObject("""
            {"entries":[{"title":"Yesteryear","languages":[{"key":"/languages/eng"}],
              "publishers":["Knopf"],"publish_date":"April 2026","isbn_13":["9780593804216"]},
              {"title":"Yesteryear","languages":[{"key":"/languages/dut"}],"isbn_13":["9789028454057"]}]}
            """);
        if (address.contains("editions.json")) return new JSONObject("{\"entries\":[]}");
        if (term == null) return new JSONObject("{}");
        if (offline || "Сбой".equals(term) || "Частично".equals(term)) throw new IOException("Offline");
        if ("Медленно".equals(term)) {
            try { slow.await(6, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            return new JSONObject(META);
        }
        boolean authors = address.contains("/authors.json");
        if (!authors && term.equalsIgnoreCase("Сумерки")) return new JSONObject(TWILIGHT);
        if (!authors && term.equalsIgnoreCase("Yesteryear")) return new JSONObject(YESTERYEAR);
        if (!authors && term.equals("Орбита")) return new JSONObject("""
            {"docs":[{"key":"OL601W","title":"Орбита","author_name":["Мира Соколова"]}]}
            """);
        if (!authors && term.equals("пять языков любви"))
            return new JSONObject("""
                    {"docs":[{"key":"OL9001W","title":"Пять языков любви / The Five Love Languages","author_name":["Gary Chapman"]},
                    {"key":"OL9002W","title":"Язык и санскрит","author_name":["Иван Иванов"]}]}
                    """);
        if (term.contains("Щегол") || term.contains("Щёгол") || term.contains("Тартт") || term.startsWith("isbn:"))
            return new JSONObject(authors ? AUTHOR : META);
        return new JSONObject(EMPTY);
    }

    private static String entry(String key, String title, String author, String language, String year) {
        return "<entry><id>" + key + "</id><title>" + title + "</title><author><name>" + author
                + "</name></author><dc:language>" + language + "</dc:language><dc:issued>" + year
                + "</dc:issued><dc:publisher>Маяк</dc:publisher><summary>Тестовая история о маяке на орбите и сигналах из далёкого космоса.</summary>"
                + "<link rel='http://opds-spec.org/acquisition' type='application/epub+zip' length='1258291' href='/" + key + ".epub'/>"
                + "<link rel='http://opds-spec.org/acquisition' type='application/fb2+zip' length='861021' href='/" + key + ".fb2'/></entry>";
    }
    private static String feed(String body) {
        return "<feed xmlns='http://www.w3.org/2005/Atom' xmlns:dc='http://purl.org/dc/terms/'>" + body + "</feed>";
    }
    private static String unlabelled(String id, String title, String author) {
        return "<entry><id>urn:opds-club:b:" + id + "</id><title>" + title + "</title><author><name>" + author
                + "</name></author><link rel='http://opds-spec.org/acquisition/open-access' type='application/fb2+zip' href='/b/" + id + "/fb2'/>"
                + "<link rel='http://opds-spec.org/acquisition/open-access' type='application/epub+zip' href='/b/" + id + "/epub'/></entry>";
    }
    private static String rows() {
        return entry("first", "Щегол", "Донна Тартт", "ru", "2015")
                + entry("second", "Щегол", "Тартт Донна", "rus", "2019")
                + entry("weak", "Щегол", "", "", "2016")
                + entry("birds", "Щегол и другие птицы", "Ирина Луговая", "ru", "2022");
    }
    void serve(OutputStream out, String path, byte[] epub, byte[] fb2) throws Exception {
        int code = 200;
        String mime = "application/atom+xml";
        byte[] data;
        if (path.contains("/opds")) {
            Uri uri = Uri.parse(origin + path);
            String term = Objects.toString(uri.getQueryParameter("searchTerm"), "");
            String q = uri.getQueryParameter("q");
            boolean authors = path.contains("searchType=authors");
            String body = "";
            if (path.startsWith("/old/")) Thread.sleep(1600);
            if (term.equals("Сбой") || path.startsWith("/broken/")) code = 404;
            else if (term.equals("Twilight") && originalTitleAttempts.getAndIncrement() == 0) code = 404;
            else if (path.startsWith("/incompatible/opds"))
                body = "<link rel='search' type='application/atom+xml' href='/opds/search?q={searchTerms}'/>";
            else if (path.startsWith("/mixed/opds") && !authors) {
                if ("Yesteryear".equals(term)) body = entry("garlock", "Роковые тайны [Yesteryear - ru]", "Гарлок Дороти", "ru", "1997")
                        + "<link rel='search' type='application/atom+xml' href='https://invalid.test/search?q={searchTerms}'/>";
                if ("Yesteryear".equals(q)) body = unlabelled("31", q, "Caro Claire Burke")
                        + unlabelled("32", q, "Caro Claire Burke") + unlabelled("33", "The Snows of Yesteryear", "Gregor von Rezzori");
            } else if (path.contains("/volume/")) {
                String number = uri.getLastPathSegment();
                volumePages.add(number);
                body = switch (number) {
                    case "2" -> {
                        Thread.sleep(450);
                        yield entry("other", "Летние сумерки", "Мира", "ru", "2003") + "<link rel='next' href='/ru/opds/volume/3'/>";
                    }
                    case "3" -> entry("one", "Сумерки", "Майер Стефани", "ru", "2010")
                            + entry("two", "Сумерки", "Стефани Майер", "ru", "2010")
                            + entry("third", "Сумерки", "Глуховский Дмитрий", "ru", "2007")
                            + "<link rel='next' href='/ru/opds/volume/4'/>";
                    case "4" -> entry("print", "Сумерки [litres с оптимизированной обложкой]", "Майер Стефани", "ru", "2008")
                            + entry("adaptation", "Сумерки [пересказ]", "Майер Стефани", "ru", "2010")
                            + "<link rel='next' href='/ru/opds/volume/3'/>";
                    default -> "";
                };
            } else if (path.contains("/more")) {
                if (attempts.getAndIncrement() == 0) code = 404;
                body = entry("more", "Продолжение", "Ирина Луговая", "ru", "2018")
                        + "<link rel='next' href='/ru/opds/more'/>";
            } else if (path.contains("/verne")) body = entry("novel", "Роман", "Жюль Верн", "ru", "1872");
            else if (path.contains("/author/")) body = rows();
            else if (authors) {
                if (term.equals("Жюль Верн")) body = "<entry><title>Верн, Жюль</title><link type='application/atom+xml' href='/ru/opds/verne'/></entry>";
                if (term.contains("Тартт")) body = "<entry><title>Донна Тартт</title><link type='application/atom+xml' href='/ru/opds/author/1'/></entry>";
            } else if (q != null || Set.of("пять языков любви", "вокруг одни идиоты", "одни идиоты").contains(term)) {
                // HTTP 200 but no entries when the catalog silently ignores searchTerm.
                body = "<link rel='search' type='application/atom+xml' href='/opds/search?q={searchTerms}'/>";
                if (q != null) {
                    shortQueries.add(q);
                    body += switch (q) {
                        case "пять языков любви" -> unlabelled("11", "Пять языков любви", "Гэри Чепмен")
                                + unlabelled("12", "Пять языков любви", "Автор Неизвестен")
                                + unlabelled("13", "Пять языков любви", "Гэри Чепмен");
                        case "одни идиоты" -> unlabelled("21", "Кругом одни идиоты. Если вам так кажется", "Томас Эриксон")
                                + unlabelled("22", "Одни дома", "Ирина Луговая");
                        default -> "";
                    };
                }
            } else {
                queries.incrementAndGet();
                body = switch (term) {
                    case "Сумерки" -> entry("partial", "Другие сумерки", "Мира", "ru", "2000").repeat(20)
                            + "<link rel='next' href='/ru/opds/volume/2'/>";
                    case "Yesteryear" -> entry("garlock", "Роковые тайны [Yesteryear - ru]", "Гарлок Дороти", "ru", "1997");
                    case "9780593804216", "9789028454057" -> {
                        isbnQueries.add(term);
                        yield entry("wrong", "Yesteryear", "Dorothy Garlock", "en", "1995");
                    }
                    case "9781234567880" -> entry("byisbn", "Орбита", "Соколова Мира", "ru", "2020")
                            .replace("</entry>", "<dc:identifier>urn:isbn:9781234567880</dc:identifier></entry>")
                            + entry("conflict", "Орбита", "Соколова Мира", "ru", "2017")
                            .replace("</entry>", "<dc:identifier>urn:isbn:9781234567897</dc:identifier></entry>");
                    case "Щегол", "щегол", "Медленно", "Частично", "9781234567897" -> rows();
                    case "Жюль Верн" -> entry("life", "Жюль Верн", "Иван Иванов", "ru", "2025");
                    case "Тартт" -> entry("bio", "Тартт", "Иван Иванов", "ru", "2021");
                    case "Страницы" -> rows() + "<link rel='next' href='/ru/opds/more'/>";
                    case "Ошибка" -> entry("invalid", term, "Мира", "ru", "2015");
                    case "Оригинал" -> entry("foreign", term, "Жюль Верн", "fr", "1872");
                    case "The Goldfinch" -> entry("en", term, "Donna Tartt", "en", "2013");
                    default -> "";
                };
            }
            if (path.startsWith("/old/")) body = entry("old", "Старый ответ", "Иван", "ru", "2001");
            data = feed(body).getBytes(StandardCharsets.UTF_8);
        } else {
            bodies.incrementAndGet();
            mime = "application/octet-stream";
            data = path.endsWith(".fb2") ? fb2 : epub;
            if (path.contains("invalid")) data = "not a book".getBytes(StandardCharsets.UTF_8);
            if (path.endsWith(".txt")) data = "<!DOCTYPE html><html>Blocked</html>".getBytes(StandardCharsets.UTF_8);
            if (path.contains("large")) {
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 32000001\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                return;
            }
        }
        out.write(("HTTP/1.1 " + code + " Test\r\nContent-Type: " + mime + "\r\nContent-Length: " + data.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        if (path.startsWith("/first.")) {
            int split = data.length / 2;
            out.write(data, 0, split); out.flush(); Thread.sleep(800);
            out.write(data, split, 1); out.flush(); Thread.sleep(manual ? 9500 : 1500);
            out.write(data, split + 1, data.length - split - 1);
        } else out.write(data);
    }

    private void checkMirrorIndexes() throws Exception {
        String absent = origin + "/broken/opds";
        String supplemental = absent + "/search?searchType=books&q=query";
        require(Flibusta.loadMirrors(supplemental, List.of(absent), null, true).feed().entries().isEmpty(),
                "A legacy mirror can lack the optional index without breaking the main results");
        try {
            Flibusta.loadMirrors(supplemental, List.of(absent));
            throw new AssertionError("A required request cannot ignore 404");
        } catch (IOException expected) { }
        String mismatched = origin + "/incompatible/opds";
        String continuation = Flibusta.searchUrl(mismatched, "Щегол", false) + "&pageNumber=3";
        var page = Flibusta.loadMirrors(continuation, List.of(mismatched, origin + "/ru/opds"));
        require(!page.feed().entries().isEmpty() && page.base().endsWith("/ru/opds"),
                "A different mirror's empty q template must not terminate searchTerm pagination");
    }

    private void grouping() throws Exception {
        require(datedTitle("1984") == null && datedTitle("Yesteryear 2026го").year() == 2026,
                "A year can qualify a title but is also a title in its own right");
        var numbered = parse(entry("first", "Метро", "Ирина Иванова", "ru", "2033")
                + entry("second", "Метро 2033", "Дмитрий Глуховский", "ru", "2005"));
        require(group("Метро 2033", "ru", List.of(), List.of(), numbered).books().get(0).work.title().equals("Метро 2033"),
                "Keep literal titles ahead of publication years");
        var originals = OpenLibrary.works(new JSONObject(TWILIGHT), true);
        var translated = parse(entry("rus", "Сумерки", "Майер Стефани", "ru", "2010"));
        require(group("Сумерки", "ru", List.of(originals.get(0)), List.of(), translated).books().size() == 1,
                "A linked Russian title is sufficient even when the duplicate metadata record disappears");
        require(group("Сумерки", "ru", originals, List.of(), List.of()).books().size() == 2,
                "Link the translated work to the local record");
        for (String different : List.of(TWILIGHT.replace("Стефани Майер", "Стефани Майерс"),
                TWILIGHT.replace("Майер\"],\"first_publish_year\":2005", "Майер\"],\"first_publish_year\":2011"),
                TWILIGHT.replace("\"rus\"", "\"eng\""))) {
            var works = OpenLibrary.works(new JSONObject(different), true);
            require(group("Сумерки", "ru", works, List.of(), List.of()).books().size() == 3,
                    "Require matching names, publication year and a confirmed translation");
        }
        require(titleFragments("Война и мир. Том 1").isEmpty() && titleFragments("три слова том").isEmpty()
                && titleFragments("978-1-23456-789-7").isEmpty() && titleFragments("Жюль Верн").isEmpty(),
                "Do not shorten volumes, ISBNs or short queries");
        String modern = unlabelled("11", "Пять языков любви", "Гэри Чепмен");
        var copies = new ArrayList<Flibusta.Entry>();
        copies.addAll(Flibusta.parse(feed(modern).getBytes(StandardCharsets.UTF_8), Flibusta.DEFAULT).entries());
        String legacy = modern.replace("urn:opds-club:b:11", "tag:book:abc").replace("/epub'", "/epub/opds'")
                .replace("/fb2'", "/fb2/opds'").replace("</author>", "</author><dc:language>ru</dc:language>");
        copies.addAll(Flibusta.parse(feed(legacy).getBytes(StandardCharsets.UTF_8), "https://flibusta.is/opds").entries());
        Hit combined = group("пять языков любви", "ru", List.of(), List.of(), copies).books().get(0);
        require(combined.editions.size() == 1 && combined.count("ru") == 1 && combined.editions.get(0).files.size() == 2,
                "Same built-in mirror file with and without /opds must share an edition");
        require(Flibusta.bookPath(origin + "/b/11/epub").isEmpty()
                && Flibusta.bookPath("https://flibusta.site/b/11/epub?version=2").isEmpty(),
                "Do not collapse unrelated origins or explicit file variants");
        var metadata = OpenLibrary.works(new JSONObject(META), true);
        require(metadata.get(0).title().equals("Щегол"), "Second edition and non-first language");
        var records = parse(rows() + rows());
        var three = entry("one", "Искра", "Мира", "ru", "2010") + entry("two", "Искра", "Мира", "ru", "2012")
                + entry("three", "Искра", "Мира", "ru", "2014");
        var pages = new ArrayList<Flibusta.Entry>();
        for (String mirror : Flibusta.MIRRORS.subList(0, 2))
            pages.addAll(Flibusta.parse(feed(three.replace("href='/", "href='https://localhost/")).getBytes(StandardCharsets.UTF_8), mirror).entries());
        var joined = group("Искра", "ru", List.of(), List.of(), pages);
        require(joined.books().size() == 1 && joined.books().get(0).editions.size() == 3
                && joined.books().get(0).editions.stream().mapToInt(e -> e.files.size()).sum() == 6, "Two pages, three editions, six formats");
        String twoFiles = entry("one", "Искра", "Мира", "ru", "2010").replace("</entry>",
                "<link rel='http://opds-spec.org/acquisition' type='application/epub+zip' href='/extra.epub'/></entry>");
        require(parse(twoFiles).get(0).files().size() == 3, "Distinct URLs of the same format");
        var books = group("978-1-23456-789-7", "en", List.of(), List.of(), parse(three.replace("<id>three</id>",
                "<id>three</id><dc:identifier>urn:isbn:9781234567897</dc:identifier>")));
        require(books.books().get(0).editions.get(0).fact("year").equals("2014"), "Exact ISBN first");
        for (String q : List.of("Щегол", "Щёгол", "Тартт Щегол", "Щегол Тартт")) {
            Index index = group(q, "ru", metadata, List.of(), records);
            Hit top = index.books().get(0);
            require(index.books().size() == 3 && top.work.title().equals("Щегол") && top.editions.size() == 2
                    && top.editions.stream().allMatch(e -> e.files.size() == 2)
                    && index.books().stream().filter(Hit::weak).count() == 1, "One work, two editions and an independent anonymous hit");
        }
        StringBuilder titles = new StringBuilder();
        for (String title : List.of("Таинственный остров", "Остров", "Война и мир", "Война и мир. Том 1",
                "Война и мир. Том 2", "Война и мир: пересказ", "Война и мир: сокращённое издание"))
            titles.append(entry("t" + titles.length(), title, "Олдос Хаксли", "ru", "2019"));
        titles.append(entry("his", "Остров", "Виктория Хислоп", "ru", "2010"));
        Index different = group("Остров", "ru", List.of(), List.of(), parse(titles.toString()));
        require(different.books().size() == 8 && different.books().get(0).work.title().equals("Остров")
                && different.books().get(1).work.title().equals("Остров"), "Different authors, volumes and adaptations; exact before popular");
        require(sameAuthor("Л. Н. Толстой", "Толстой Лев Николаевич")
                && !sameAuthor("Лев Толстой", "Лев Николаевич Толстой"), "Initials and missing patronymic");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 51; i++) many.append(entry("x" + i, "Остров", "Олдос Хаксли", "ru", "2012"));
        var entries = parse(many.toString());
        var mirror = parse(many.toString());
        var all = new ArrayList<>(entries); all.addAll(mirror);
        Hit large = group("Остров", "ru", List.of(), List.of(), all).books().get(0);
        require(large.editions.size() == 51 && large.editions.get(50).files.size() == 2, "Files 101 and 102 survive repeated page");
        var split = parse(entry("same", "Остров", "Олдос Хаксли", "en", "2015")
                + entry("same", "Остров", "Олдос Хаксли", "ru", "2015")
                + entry("same", "Остров", "Олдос Хаксли", "ru", "2016"));
        require(group("Остров", "ru", List.of(), List.of(), split).books().get(0).editions.size() == 3,
                "An identical record cannot override incompatible languages and years");
    }
    private List<Flibusta.Entry> parse(String entries) throws Exception {
        return Flibusta.parse(feed(entries).getBytes(StandardCharsets.UTF_8), origin + "/ru/opds").entries();
    }

    void run(String origin, boolean manual, List<String> imported, List<String> jobs) throws Exception {
        this.origin = origin; this.manual = manual;
        var prefs = context.getSharedPreferences("reader", 0);
        var original = OpenLibrary.source;
        prefs.edit().putString("catalog", origin + "/ru/opds").putString("options", "{\"theme\":0}").commit();
        OpenLibrary.source = this::response;
        try {
            grouping();
            screen = (CatalogActivity) test.startActivitySync(new Intent(context, CatalogActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    .putExtra(CatalogActivity.EXTRA_DISCOVERY, true));
            if (manual) {
                java.nio.file.Files.deleteIfExists(new File(context.getFilesDir(), "qa-finish").toPath());
                type("Щегол", false);
                for (int i = 0; i < 300 && !new File(context.getFilesDir(), "qa-finish").exists(); i++) Thread.sleep(1000);
                return;
            }
            onMain(() -> input().setText("Я"));
            Thread.sleep(480);
            require(queries.get() == 0, "One character waits for explicit submission");
            submit(); awaitTag("empty");
            checkMirrorIndexes();
            checkTitleSearch();
            checkEditionSearch();
            changeMirror("/old/opds"); type("Щегол", true);
            Thread.sleep(300);
            changeMirror("/ru/opds");
            await(() -> !session().results.busy() && !session().index.books().isEmpty(), "New catalog");
            Thread.sleep(1700);
            require(session().index.books().stream().noneMatch(hit -> hit.work.title().equals("Старый ответ")), "Old mirror results ignored");
            type("Медленно", false);
            await(() -> session() != null && !session().index.books().isEmpty() && session().results.busy(), "OPDS before metadata");
            type("", false); slow.countDown(); Thread.sleep(300);
            onMain(() -> require(session() == null && tagged("discovery-list") == null, "Late result after clear"));
            type("Пусто", true); awaitTag("empty");
            type("Сбой", true); awaitTag("failure");
            type("Частично", true); awaitTag("failure");
            require(!session().index.books().isEmpty(), "Metadata outage retains OPDS books");
            capture("search-partial");
            type("Страницы", true); awaitTag("more"); tap("more");
            awaitTag("failure"); click("Retry");
            await(() -> !session().results.busy() && !session().results.more() && session().index.books().size() == 4, "Local page retry and next cycle");
            type("Оригинал", true); awaitTag("book:" + origin + "/foreign.epub"); tap("book:" + origin + "/foreign.epub");
            click("Choose edition"); awaitTag("foreign");
            require(tagged("file:" + origin + "/foreign.epub") == null, "No automatic language change");
            click("Show in French"); awaitTag("file:" + origin + "/foreign.epub"); back(); back();
            type("Жюль Верн", true);
            await(() -> !session().results.busy() && session().index.books().size() == 2, "Exact title plus author bibliography");
            click("Authors"); click("Show books");
            awaitTag("book:" + origin + "/novel.epub");
            onMain(() -> require(tagged("book:" + origin + "/life.epub") == null, "Author filter excludes the biography"));
            back(); awaitText("Show books");
            type("Донна Тартт", true);
            await(() -> !session().results.busy() && session().index.books().stream().anyMatch(h -> h.count("ru") > 0), "Follow exact author");
            click("Authors"); click("Show books");
            back(); awaitText("Show books");
            type("Тартт Щегол", true);
            await(() -> !session().results.busy() && session().index.books().stream().anyMatch(h -> h.work.key().equals("OL99001W")
                    && h.count("ru") == 2), "Combined author and title finds the translated work");
            type("978-1-23456-789-7", true);
            await(() -> !session().results.busy() && session().index.books().get(0).work.key().equals("OL99001W"), "ISBN linked work");
            changeMirror("/broken/opds");
            type("Щегол", true);
            awaitTag("book:OL99001W"); tap("book:OL99001W"); click("Choose edition");
            awaitTag("failure");
            require(find(root(), "No editions found") == null, "An edition outage is not an empty list");
            changeMirror("/ru/opds"); awaitTag("file:" + origin + "/first.epub"); back(); back();
            type("", false);
            type("Щегол", false);
            awaitTag("book:OL99001W"); await(() -> !session().results.busy(), "Merged search");
            int before = queries.get();
            submit(); submit(); Thread.sleep(200);
            require(queries.get() == before, "Enter must not restart a submitted query");
            expireMetadata();
            capture("search-results");
            tap("weak"); awaitTag("book:" + origin + "/weak.epub");
            tap("book:OL99001W"); awaitText("Choose edition"); capture("search-detail");
            click("Choose edition"); awaitTag("file:" + origin + "/first.epub");
            capture("search-editions");
            require(bodies.get() == 0, "No file request before choosing a format");
            click("All languages · 3");
            awaitTag("file:" + origin + "/en.epub");
            Instrumentation.ActivityMonitor monitor = test.addMonitor(CatalogActivity.class.getName(), null, false);
            onMain(screen::recreate);
            screen = (CatalogActivity) test.waitForMonitorWithTimeout(monitor, 5000); test.removeMonitor(monitor);
            require(screen != null, "Recreated editions");
            awaitTag("file:" + origin + "/en.epub");
            click("In Russian · 2");
            String target = origin + "/first.epub";
            String legacy = BookDownloads.create(context, new Flibusta.Entry("Legacy", "Author", "", target, "epub", true,
                    List.of(new Flibusta.Acquisition(origin + "/second.fb2", "fb2"))));
            jobs.add(legacy);
            BookDownloads.save(context, BookDownloads.get(context, legacy).put("state", "error"));
            onMain(() -> {
                View epub = tagged("file:" + target);
                require(epub != null && epub.performClick() && epub.performClick(), "Double format tap");
            });
            awaitTag("jobs"); Thread.sleep(1000); capture("search-progress");
            JSONObject job = complete(target); jobs.add(job.getString("id")); imported.add(job.getString("book"));
            require(bodies.get() == 1 && !job.has("alternatives") && "epub".equals(job.optString("downloadFormat"))
                    && new Books(context).list().stream().anyMatch(b -> b.id().equals(job.optString("book")) && b.chapters().size() == 2),
                    "Only the selected EPUB imported, even with a legacy fallback");
            awaitText("Read"); capture("search-ready");
            tap("file:" + origin + "/second.fb2");
            JSONObject fb = complete(origin + "/second.fb2"); jobs.add(fb.getString("id")); imported.add(fb.getString("book"));
            require(bodies.get() == 2 && new Books(context).list().stream().anyMatch(b -> b.id().equals(fb.optString("book"))
                    && b.text().contains("Мира нашла сигнал.")), "Exact zipped FB2");
            String id = fb.optString("book");
            prefs.edit().putBoolean("deleted." + id, true).putInt("anchor." + id, 13).putString("bookmarks." + id, "[{\"anchor\":13,\"quote\":\"Мира\"}]").commit();
            back(); click("Choose edition"); click("Restore");
            require(!prefs.getBoolean("deleted." + id, false) && prefs.getInt("anchor." + id, 0) == 13 && prefs.getString("bookmarks." + id, "").contains("Мира"), "Restore without progress loss");
            prefs.edit().remove("anchor." + id).remove("bookmarks." + id).commit();
            back(); back(); awaitTag("book:" + origin + "/weak.epub");
            prefs.edit().putString("options", "{\"theme\":2}").commit();
            Instrumentation.ActivityMonitor light = test.addMonitor(CatalogActivity.class.getName(), null, false);
            onMain(screen::recreate);
            screen = (CatalogActivity) test.waitForMonitorWithTimeout(light, 5000); test.removeMonitor(light);
            require(screen != null, "Light search restored");
            awaitTag("book:OL99001W"); capture("search-light");
            tap("book:OL99001W"); click("Choose edition"); awaitText("Read"); capture("search-light-ready");
            back(); back(); type("Ошибка", true);
            awaitTag("book:" + origin + "/invalid.epub"); tap("book:" + origin + "/invalid.epub");
            click("Choose edition"); awaitTag("file:" + origin + "/invalid.epub");
            tap("file:" + origin + "/invalid.epub"); awaitText("Other format");
            require(bodies.get() == 3, "Broken EPUB must not select the FB2 automatically");
            click("Retry"); await(() -> bodies.get() == 4, "Retry same URL");
            awaitText("Other format"); click("Other format");
            awaitTag("file:" + origin + "/invalid.fb2");
            require(bodies.get() == 4, "Changing formats must wait for another explicit selection");
            for (String path : List.of("invalid.epub", "html.txt", "large.epub")) {
                var item = new Flibusta.Entry("Test", "", "", origin + "/" + path, path.endsWith("txt") ? "txt" : "epub", true);
                String key = BookDownloads.create(context, item); jobs.add(key);
                onMain(() -> BookDownloadService.command(context, "start", key));
                for (int i = 0; i < 100 && !BookDownloads.get(context, key).optString("state").equals("error"); i++) Thread.sleep(100);
                JSONObject failure = BookDownloads.get(context, key);
                require(failure.optString("error").equals(path.startsWith("large") ? "size" : "file"), "Reject " + path);
            }
        } finally {
            slow.countDown();
            if (screen != null) onMain(screen::finish);
            OpenLibrary.source = original;
        }
    }

    private void checkTitleSearch() throws Exception {
        type("вокруг одни идиоты", true);
        awaitTag("book:" + origin + "/b/21/epub");
        await(() -> !session().results.busy(), "Partial title lookup complete");
        require(shortQueries.equals(List.of("вокруг одни идиоты", "одни идиоты"))
                && session().index.books().size() == 1 && session().index.books().get(0).work.author().equals("Томас Эриксон"),
                "Retry advertised q, then match the adjacent words in the actual title");
        awaitTag("similar");
        tap("book:" + origin + "/b/21/epub"); click("Choose edition");
        awaitTag("file:" + origin + "/b/21/fb2");
        awaitText("Language unknown");
        back(); back();
        onMain(() -> require(input().getText().toString().equals("вокруг одни идиоты"), "Keep original search"));
        type("пять языков любви", true);
        awaitTag("book:" + origin + "/b/11/epub");
        await(() -> !session().results.busy(), "Exact title lookup complete");
        var books = session().index.books();
        require(books.get(0).work.author().equals("Гэри Чепмен") && books.get(0).editions.size() == 2
                && books.stream().filter(Hit::weak).count() == 1, "Two editions first, anonymous and metadata records separate");
        awaitText("Other matches · 2");
        tap("weak"); awaitTag("book:OL9002W");
        tap("book:" + origin + "/b/11/epub"); click("Choose edition");
        awaitTag("file:" + origin + "/b/11/epub");
        awaitTag("file:" + origin + "/b/13/fb2");
        click("In Russian · 0"); awaitTag("foreign");
        click("All languages · 2"); awaitTag("file:" + origin + "/b/11/fb2");
        require(bodies.get() == 0 && shortQueries.size() == 3, "No automatic download or unnecessary fallback query");
        back(); back();
    }

    private void checkEditionSearch() throws Exception {
        type("Сумерки", true);
        tap("book:OL401W"); click("Choose edition");
        await(() -> !session().files.busy() && !session().results.busy() && session().editions.size() == 3,
                "Reach translations on pages three and four after selecting a metadata result");
        require(volumePages.equals(List.of("2", "3", "4")) && !session().files.more(),
                "Reuse in-flight pages and stop on a repeated link");
        require(session().index.books().stream().filter(hit -> hit.work.title().equals("Сумерки")).count() == 2
                && session().index.books().stream().anyMatch(hit -> hit.work.key().equals("OL402W") && hit.count("ru") == 1),
                "Merge linked names across scripts and leave the unrelated work separate");
        awaitTag("file:" + origin + "/one.fb2");
        awaitTag("file:" + origin + "/two.epub");
        awaitTag("file:" + origin + "/print.epub");
        awaitText("Some editions may be missing");
        capture("search-partial-editions");
        click("Retry");
        await(() -> !session().files.busy() && !session().files.error() && session().editions.size() == 3,
                "Retry only the missing edition lookup and keep the three valid files");
        require(originalTitleAttempts.get() == 2 && volumePages.size() == 3, "Successful continuations are not repeated");
        back(); back();
        type("Yesteryear", true);
        awaitTag("book:OL501W");
        await(() -> !session().results.busy(), "Namesake lookup");
        require(session().index.books().stream().filter(hit -> hit.work.title().equals("Yesteryear")).count() == 2,
                "Deduplicate identical metadata without merging Burke and Garlock");
        tap("book:OL501W"); click("Choose edition");
        awaitTag("no-files"); awaitTag("isbn:9780593804216"); awaitText("Knopf · 2026");
        require(session().editions.isEmpty() && session().references.size() == 2
                && session().references.stream().anyMatch(row -> language(row.language()).equals("nl"))
                && isbnQueries.size() == 2 && isbnQueries.containsAll(List.of("9780593804216", "9789028454057")),
                "Show publication facts separately when the catalog contains only a namesake");
        back(); back();
        type("Yesteryear 2026", true);
        await(() -> !session().results.busy() && !session().index.books().isEmpty()
                && session().index.books().get(0).work.key().equals("OL501W") && session().index.books().get(0).score >= 4,
                "Year-qualified lookup prefers the 2026 work and keeps namesakes below it");
        changeMirror("/mixed/opds");
        await(() -> !session().results.busy(), "Wait for the replacement catalog");
        tap("book:OL501W"); click("Choose edition");
        awaitTag("file:" + origin + "/b/31/epub");
        awaitTag("file:" + origin + "/b/32/fb2");
        require(session().editions.size() == 2 && session().selected.count("") == 2
                && session().editions.stream().allMatch(edition -> edition.files.size() == 2 && edition.fact("year").isEmpty()),
                "A nonempty legacy search must not hide newer files or supply an unverified edition year");
        capture("search-mixed-index");
        back(); back();
        changeMirror("/ru/opds");
        type("Орбита", true);
        tap("book:OL601W"); click("Choose edition");
        awaitTag("file:" + origin + "/byisbn.epub");
        require(session().editions.size() == 1 && bodies.get() == 0, "ISBN-only file still needs an explicit format choice");
        back(); back();
    }

    private void expireMetadata() throws Exception {
        var time = CatalogSearch.Lane.class.getDeclaredField("refreshed");
        time.setAccessible(true);
        time.setLong(session().results, android.os.SystemClock.elapsedRealtime() - 301_000);
        var cache = OpenLibrary.class.getDeclaredField("searches");
        cache.setAccessible(true);
        var pages = (Map<?, ?>) cache.get(null);
        synchronized (pages) { pages.clear(); }
        offline = true;
        onMain(session()::refreshIfOld);
        await(() -> !session().results.busy() && session().results.error(), "Refresh during outage");
        require(session().results.stale() && session().index.books().get(0).work.key().equals("OL99001W"),
                "Keep the previous metadata if a refresh fails");
        offline = false;
        onMain(session().results::retry);
        await(() -> !session().results.busy() && !session().results.stale() && !session().results.error(), "Retry stale data");
    }

    private void changeMirror(String path) {
        onMain(() -> {
            try {
                var method = CatalogActivity.class.getDeclaredMethod("selectSource", String.class);
                method.setAccessible(true); method.invoke(screen, origin + path);
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        });
    }
    private JSONObject complete(String url) throws Exception {
        for (int i = 0; i < 120; i++) {
            for (var job : BookDownloads.list(context)) if (job.optString("url").equals(url) && job.optString("state").equals("complete")) return job;
            Thread.sleep(100);
        }
        throw new AssertionError("No completed transfer");
    }
    private CatalogSearch session() {
        try { var f = CatalogActivity.class.getDeclaredField("search"); f.setAccessible(true); return (CatalogSearch) f.get(screen); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private View root() { return screen.getWindow().getDecorView(); }
    private View tagged(String tag) { return root().findViewWithTag(tag); }
    private View find(View v, String label) {
        if (v instanceof TextView text && label.contentEquals(text.getText())) return v;
        if (v instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View hit = find(group.getChildAt(i), label);
            if (hit != null) return hit;
        }
        return null;
    }
    private EditText input() {
        try { var f = CatalogActivity.class.getDeclaredField("input"); f.setAccessible(true); return (EditText) f.get(screen); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private void type(String term, boolean enter) {
        onMain(() -> input().setText(term));
        if (enter) submit();
    }
    private void submit() { onMain(() -> input().onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)); }
    private void back() { onMain(screen::onBackPressed); test.waitForIdleSync(); }
    // Provider replies can rebind a list row between two main-thread callbacks.
    private void tap(String tag) throws Exception {
        await(() -> performClick(tagged(tag)), tag);
        test.waitForIdleSync();
    }
    private void click(String text) throws Exception {
        await(() -> performClick(find(root(), text)), text);
        test.waitForIdleSync();
    }
    private static boolean performClick(View view) {
        return view != null && view.performClick();
    }
    private void awaitText(String text) throws Exception { await(() -> find(root(), text) != null, text); }
    private void awaitTag(String tag) throws Exception { await(() -> tagged(tag) != null, tag); }
    private void onMain(Runnable action) { test.runOnMainSync(action); }
    private void await(BooleanSupplier condition, String reason) throws Exception {
        for (int i = 0; i < 120; i++) {
            boolean[] ok = {false}; onMain(() -> ok[0] = condition.getAsBoolean());
            if (ok[0]) return;
            Thread.sleep(60);
        }
        capture("search-failure");
        throw new AssertionError(reason);
    }
    private void capture(String name) throws Exception {
        Thread.sleep(250);
        try (FileOutputStream output = context.openFileOutput("qa-" + name + ".png", 0)) {
            test.getUiAutomation().takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, output);
        }
    }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
