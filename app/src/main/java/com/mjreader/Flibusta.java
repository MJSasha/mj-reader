package com.mjreader;

import android.text.Html;
import org.w3c.dom.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** OPDS 1.x reader. Only explicit acquisition links become downloadable books. */
final class Flibusta {
    static final String DEFAULT = "https://flibusta.site/opds";
    static final int BOOK_LIMIT = 32_000_000;
    static final List<String> MIRRORS = Arrays.asList(DEFAULT, "https://flibusta.is/opds", "https://www.flibusta.site/opds");
    record Details(String language, String publisher, String issued, String identifier, List<String> genres, String size, long downloads,
                   String source, String recordId, String translator, long bytes) {
        Details(String language, String publisher, String issued, String identifier, List<String> genres, String size, long downloads) {
            this(language, publisher, issued, identifier, genres, size, downloads, "", "", "", -1);
        }
    }
    record Acquisition(String url, String format, long bytes) {
        Acquisition(String url, String format) { this(url, format, -1); }
    }
    record Entry(String title, String author, String summary, String url, String format, boolean book, Details details,
                 List<Acquisition> alternatives, String cover) {
        Entry(String title, String author, String summary, String url, String format, boolean book, Details details,
              List<Acquisition> alternatives) {
            this(title, author, summary, url, format, book, details, alternatives, "");
        }
        Entry(String title, String author, String summary, String url, String format, boolean book) {
            this(title, author, summary, url, format, book, List.of());
        }
        Entry(String title, String author, String summary, String url, String format, boolean book, List<Acquisition> alternatives) {
            this(title, author, summary, url, format, book, new Details("", "", "", "", List.of(), "", -1), alternatives);
        }
        Entry(String title, String author, String summary, String url, String format, boolean book, Details details) {
            this(title, author, summary, url, format, book, details, List.of());
        }
        List<Acquisition> files() {
            List<Acquisition> files = new ArrayList<>();
            if (!format.isEmpty() && !url.isEmpty()) files.add(new Acquisition(url, format, details.bytes()));
            files.addAll(alternatives);
            return files;
        }
        Entry only(Acquisition file) {
            return new Entry(title, author, summary, file.url(), file.format(), true, details, List.of(), cover);
        }
        String description() {
            return summary.replaceAll("(?im)^[ \\t]*(?:Формат|Format|Язык|Language|Размер|Size|Скачиваний|Скачано|Downloads|Download count)[ \\t]*:[^\\r\\n]*(?:\\r?\\n|$)", "").trim();
        }
    }
    enum SearchParameter { UNSPECIFIED, SEARCH_TERM, Q }
    record Feed(String title, List<Entry> entries, String next, SearchParameter searchParameter) {}
    record Loaded(Feed feed, String url, String base) {}
    static Loaded loadMirrors(String requested, List<String> bases) throws Exception { return loadMirrors(requested, bases, null); }
    private record Attempt(Loaded loaded, String base, Exception error) {}
    private static final Map<String, Cached> cache = new LinkedHashMap<>();
    private record Cached(Feed feed, long expires) {}
    static Loaded loadSearch(String address, List<String> bases,
            java.util.function.BiConsumer<String, Integer> progress) throws Exception {
        URL request = https(address);
        String query = request.getQuery();
        if (!request.getPath().endsWith("/opds/search") || query == null
                || !query.matches("searchType=books&searchTerm=[^&]+"))
            return loadMirrors(address, bases, progress);

        String authorAddress = address.substring(0, address.indexOf('?')) + "?searchType=authors"
                + query.substring("searchType=books".length());
        ExecutorService worker = Executors.newSingleThreadExecutor();
        Future<Loaded> authors = worker.submit(() -> loadMirrors(authorAddress, bases));
        try {
            Loaded books = null;
            IOException bookFailure = null;
            try { books = loadMirrors(address, bases, progress); }
            catch (IOException failure) { bookFailure = failure; }
            if (books != null && !books.feed().entries().isEmpty()) return books;
            try {
                Loaded matches = authors.get();
                if (!matches.feed().entries().isEmpty()) return matches;
            } catch (ExecutionException ignored) { }
            if (bookFailure != null) throw bookFailure;
            return books;
        } finally {
            authors.cancel(true);
            worker.shutdownNow();
        }
    }
    static Loaded loadMirrors(String requested, List<String> bases, java.util.function.BiConsumer<String, Integer> progress) throws Exception {
        return loadMirrors(requested, bases, progress, false);
    }

    // Some built-in mirrors serve two indexes. A legacy-only host can return
    // 404 for the optional second index. Let all other mirrors finish first.
    static Loaded loadMirrors(String requested, List<String> bases, java.util.function.BiConsumer<String, Integer> progress,
                              boolean optionalIndex) throws Exception {
        URL request = https(requested); int opds = request.getFile().indexOf("/opds");
        if (opds < 0) throw new IOException("Invalid OPDS path");
        String suffix = request.getFile().substring(opds + 5);
        List<String> remaining = new ArrayList<>(new LinkedHashSet<>(bases));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Set<HttpURLConnection> connections = ConcurrentHashMap.newKeySet();
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        ConnectionObserver observer = connection -> {
            connections.add(connection);
            if (closed.get()) { connection.disconnect(); throw new InterruptedIOException(); }
        };
        Exception failure = null; int attempts = 0;
        boolean unsupported = optionalIndex;
        long deadline = android.os.SystemClock.elapsedRealtime() + 20000;
        try {
            for (int round = 0; round < 3 && !remaining.isEmpty(); round++) {
                if (round > 0) Thread.sleep(250L * round);
                CompletionService<Attempt> results = new ExecutorCompletionService<>(pool);
                List<String> retry = new ArrayList<>();
                int next = 0, running = 0;
                long hedge = 0;
                while (next < remaining.size() || running > 0) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now >= deadline) throw new SocketTimeoutException("Catalog time limit");
                    if (next < remaining.size() && running < 2 && (running == 0 || now >= hedge)) {
                        String base = catalog(remaining.get(next++));
                        if (progress != null) progress.accept(https(base).getHost(), ++attempts);
                        results.submit(() -> {
                            try { return new Attempt(loadMirror(base, suffix, observer), base, null); }
                            catch (Exception error) { return new Attempt(null, base, error); }
                        });
                        running++; hedge = now + 600;
                    }
                    Future<Attempt> done = results.poll(100, TimeUnit.MILLISECONDS);
                    if (done == null) continue;
                    running--; Attempt result = done.get();
                    if (result.loaded() != null) return result.loaded();
                    failure = result.error(); if (retryable(failure)) retry.add(result.base());
                    if (!(failure instanceof HttpError http && http.code == 404)) unsupported = false;
                    hedge = 0; // A definite failure needs no head start for the next mirror.
                }
                remaining = retry;
            }
        } finally {
            closed.set(true); pool.shutdownNow();
            for (HttpURLConnection connection : connections) connection.disconnect();
        }
        if (unsupported && failure != null)
            return new Loaded(new Feed("", List.of(), "", SearchParameter.UNSPECIFIED), requested, bases.get(0));
        throw new IOException("Каталог недоступен / Catalog unavailable: " + (failure == null ? "" : failure.getMessage()), failure);
    }
    private static final String BOOK_SEARCH = "/search?searchType=books&searchTerm=";
    private static final String BOOK_INDEX = "/search?searchType=books&q=";

    static String alternateSearch(Loaded loaded) {
        String prefix = loaded.base() + BOOK_SEARCH;
        if (!loaded.url().startsWith(prefix) || loaded.url().indexOf('&', prefix.length()) >= 0) return "";
        if (!MIRRORS.contains(loaded.base()) && loaded.feed().searchParameter() != SearchParameter.Q) return "";
        String suffix = MIRRORS.contains(loaded.base()) ? BOOK_INDEX : "/search?q=";
        return loaded.base() + suffix + loaded.url().substring(prefix.length());
    }

    private static Loaded loadMirror(String base, String suffix, ConnectionObserver observer) throws Exception {
        String url = base + suffix;
        Feed feed = loadCached(url, observer);
        // Some mirrors silently ignore searchTerm and advertise q on the empty
        // response. Keep the configured origin and the encoded term, never follow
        // the template URL or rewrite author searches and pagination links.
        if (feed.entries().isEmpty() && feed.next().isEmpty() && feed.searchParameter() == SearchParameter.Q
                && suffix.startsWith(BOOK_SEARCH)) {
            if (suffix.indexOf('&', BOOK_SEARCH.length()) >= 0)
                throw new IOException("Mirror does not support this OPDS continuation");
            url = base + "/search?q=" + suffix.substring(BOOK_SEARCH.length());
            feed = loadCached(url, observer);
            if (feed.entries().isEmpty() && feed.next().isEmpty() && feed.searchParameter() == SearchParameter.SEARCH_TERM)
                throw new IOException("Inconsistent OPDS search templates");
        }
        return new Loaded(feed, url, base);
    }

    private static Feed loadCached(String url, ConnectionObserver observer) throws Exception {
        synchronized (cache) {
            Cached found = cache.get(url);
            if (found != null && found.expires() > android.os.SystemClock.elapsedRealtime()) return found.feed();
        }
        Feed feed = load(url, observer);
        synchronized (cache) {
            cache.put(url, new Cached(feed, android.os.SystemClock.elapsedRealtime() + 20000));
            while (cache.size() > 8) cache.remove(cache.keySet().iterator().next());
        }
        return feed;
    }
    static boolean retryable(Exception error) {
        return error instanceof SocketTimeoutException || error instanceof SocketException || error instanceof UnknownHostException || error instanceof EOFException || error instanceof java.net.ProtocolException
                || error instanceof HttpError http && (http.code == 408 || http.code == 429 || http.code >= 500);
    }
    static final class HttpError extends IOException {
        final int code;
        HttpError(int code, String host) { super("HTTP " + code + " · " + host); this.code = code; }
    }
    static List<String> mirrors(String last) {
        return mirrors(last, MIRRORS);
    }
    static List<String> mirrors(android.content.SharedPreferences prefs) {
        List<String> configured = new ArrayList<>(MIRRORS);
        for (String value : prefs.getString("catalog.mirrors", "").split("\n")) {
            if (value.trim().isEmpty()) continue;
            try { configured.add(catalog(value)); } catch (IOException ignored) { }
        }
        return mirrors(prefs.getString("catalog.last", ""), configured);
    }
    private static List<String> mirrors(String last, List<String> configured) {
        LinkedHashSet<String> bases = new LinkedHashSet<>();
        if (configured.contains(last)) bases.add(last);
        bases.addAll(configured); return new ArrayList<>(bases);
    }
    static List<String> bookUrls(String address, List<String> mirrors) throws IOException {
        URL original = https(address);
        List<String> urls = new ArrayList<>(); urls.add(address);
        if (flibustaBook(original)) for (String base : mirrors) {
            if (!MIRRORS.contains(base)) continue;
            String alternative = new URL(https(base), original.getFile()).toString();
            if (!urls.contains(alternative)) urls.add(alternative);
        }
        return urls;
    }
    private static boolean flibustaBook(URL url) {
        return MIRRORS.contains("https://" + url.getAuthority().toLowerCase(Locale.ROOT) + "/opds")
                && url.getPath().matches("/b/[0-9]+/(?:epub|fb2|txt)/opds");
    }
    // Only for comparing and labelling records. Never rewrite the selected download URL.
    static String bookPath(String address) {
        for (String base : MIRRORS) {
            String host = base.substring(0, base.length() - "/opds".length());
            if (!address.startsWith(host + "/b/")) continue;
            String path = address.substring(host.length());
            if (path.matches("/b/[0-9]+/(epub|fb2|txt)(/opds)?")) return path.replaceFirst("/opds$", "");
        }
        return "";
    }
    static boolean preferFb2(Acquisition link) throws IOException {
        return link.format().equals("fb2") && flibustaBook(https(link.url()));
    }
    static String catalog(String value) throws IOException {
        URL url = https(value.trim());
        if (url.getQuery() != null || url.getRef() != null) throw new IOException("Нужен адрес OPDS-каталога без параметров / Enter an OPDS catalog URL");
        String normalized = url.toString().replaceAll("/+$", "");
        if (url.getPath().isEmpty() || url.getPath().equals("/")) normalized += "/opds";
        if (!normalized.endsWith("/opds")) throw new IOException("Адрес каталога должен заканчиваться на /opds / Catalog URL must end in /opds");
        return normalized;
    }
    static String searchUrl(String base, String query, boolean authors) throws IOException {
        if (query.trim().isEmpty() || query.length() > 200) throw new IOException("Введите название или автора / Enter a title or author");
        return catalog(base) + "/search?searchType=" + (authors ? "authors" : "books") + "&searchTerm=" + URLEncoder.encode(query.trim(), "UTF-8");
    }
    static Feed load(String url) throws Exception { return load(url, null); }
    private static Feed load(String url, ConnectionObserver observer) throws Exception {
        HttpURLConnection connection = open(url, observer, 8000);
        try (InputStream input = connection.getInputStream()) {
            if (connection.getContentLengthLong() > 4_000_000) throw new IOException("Response too large");
            return parse(read(input, 4_000_000), connection.getURL().toString());
        } finally { connection.disconnect(); }
    }
    static Feed parse(byte[] data, String base) throws Exception {
        Element root = Books.xml(data).getDocumentElement();
        if (!"feed".equals(root.getLocalName()) || !"http://www.w3.org/2005/Atom".equals(root.getNamespaceURI()))
            throw new IOException("Сервер вернул не OPDS-каталог / Server did not return an OPDS catalog");
        List<Entry> entries = new ArrayList<>(); String next = "";
        SearchParameter parameter = SearchParameter.UNSPECIFIED;
        for (Element link : children(root, "link")) {
            String href = link.getAttribute("href");
            if (link.getAttribute("rel").equals("next")) next = feedLink(base, href);
            if (link.getAttribute("rel").equals("search") && href.length() <= 8192) {
                if (href.contains("?q={searchTerms}") || href.contains("&q={searchTerms}")) parameter = SearchParameter.Q;
                if (href.contains("?searchTerm={searchTerms}") || href.contains("&searchTerm={searchTerms}"))
                    parameter = SearchParameter.SEARCH_TERM;
            }
        }
        for (Element node : children(root, "entry")) {
            String title = text(node, "title"), author = "", summary = descriptionText(node, "content");
            if (summary.isEmpty()) summary = descriptionText(node, "summary");
            if (summary.length() > 16000) summary = summary.substring(0, 16000) + "…";
            List<String> names = new ArrayList<>(); for (Element person : children(node, "author")) names.add(text(person, "name"));
            author = String.join(", ", names);
            if (author.equalsIgnoreCase("Автор неизвестен")) author = "";
            // Titles and authors can become navigation state. Ignore pathological metadata.
            if (title.length() > 2048 || author.length() > 2048) continue;
            Map<String, Acquisition> acquisitions = new LinkedHashMap<>();
            String navigation = "", image = "", thumbnail = ""; boolean book = false;
            for (Element link : children(node, "link")) {
                String type = link.getAttribute("type").split(";", 2)[0].trim().toLowerCase(Locale.ROOT), rel = link.getAttribute("rel");
                if (rel.equals("http://opds-spec.org/image/thumbnail") || rel.equals("http://opds-spec.org/thumbnail")) {
                    if (thumbnail.isEmpty()) thumbnail = feedLink(base, link.getAttribute("href"));
                } else if (rel.equals("http://opds-spec.org/image") || rel.equals("http://opds-spec.org/cover")) {
                    if (image.isEmpty()) image = feedLink(base, link.getAttribute("href"));
                } else if (rel.startsWith("http://opds-spec.org/acquisition")) {
                    book = true;
                    // Buying/borrowing links may lead to HTML forms, not a book file.
                    if (!(rel.equals("http://opds-spec.org/acquisition") || rel.equals("http://opds-spec.org/acquisition/open-access"))) continue;
                    String format = switch (type) {
                        case "application/epub+zip" -> "epub";
                        case "application/fb2+zip", "application/fb2+xml", "application/x-fictionbook+xml", "application/x-fictionbook" -> "fb2";
                        case "text/plain" -> "txt";
                        default -> "";
                    };
                    if (format.isEmpty()) continue;
                    String url = feedLink(base, link.getAttribute("href"));
                    long length = -1;
                    try { length = Long.parseLong(link.getAttribute("length")); }
                    catch (NumberFormatException ignored) { }
                    if (!url.isEmpty()) acquisitions.putIfAbsent(format + "\n" + url, new Acquisition(url, format, length));
                } else if (type.equals("application/atom+xml") && navigation.isEmpty() && !rel.equals("alternate") && !rel.equals("related"))
                    navigation = feedLink(base, link.getAttribute("href"));
            }
            List<String> genres = new ArrayList<>();
            for (Element category : children(node, "category")) {
                String label = category.getAttribute("label").trim();
                if (label.isEmpty()) label = category.getAttribute("term").trim();
                if (!label.isEmpty() && !genres.contains(label)) genres.add(label);
            }
            String language = dcText(node, "language");
            if (language.isEmpty()) language = summaryValue(summary, "Язык|Language");
            String issued = dcText(node, "issued");
            long downloads = -1;
            String count = summaryValue(summary, "Скачиваний|Скачано|Downloads|Download count");
            if (count.matches("[0-9 \\u00a0\\u202f]+")) {
                try { downloads = Long.parseLong(count.replaceAll("[ \\u00a0\\u202f]", "")); }
                catch (NumberFormatException ignored) { }
            }
            String translator = summaryValue(summary, "Переводчик|Перевод|Translator|Translated by");
            for (Element contributor : children(node, "contributor")) {
                String role = contributor.getAttribute("role");
                if (role.isEmpty()) role = contributor.getAttributeNS("http://www.idpf.org/2007/opf", "role");
                if (role.equals("trl") || role.equalsIgnoreCase("translator")) translator = text(contributor, "name");
            }
            String source = new URL(base).getAuthority().toLowerCase(Locale.ROOT);
            if (MIRRORS.contains("https://" + source + "/opds")) source = "flibusta.site";
            String identifier = dcText(node, "identifier");
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling())
                if (child instanceof Element field && "identifier".equals(field.getLocalName())
                        && !EditionSearch.isbn(field.getTextContent()).isEmpty()) identifier = field.getTextContent().trim();
            Details details = new Details(language, dcText(node, "publisher"), issued, identifier,
                    List.copyOf(genres), summaryValue(summary, "Размер|Size"), downloads, source, text(node, "id"), translator, -1);
            List<Acquisition> links = new ArrayList<>();
            String cover = thumbnail.isEmpty() ? image : thumbnail;
            for (String format : List.of("epub", "fb2", "txt"))
                for (Acquisition file : acquisitions.values()) if (format.equals(file.format())) links.add(file);
            if (!links.isEmpty()) {
                Acquisition primary = links.remove(0);
                details = new Details(language, details.publisher(), issued, identifier, details.genres(), details.size(),
                        downloads, source, details.recordId(), translator, primary.bytes());
                entries.add(new Entry(title, author, summary, primary.url(), primary.format(), true, details, List.copyOf(links), cover));
            } else if (book) entries.add(new Entry(title, author, summary, "", "", true, details, List.of(), cover));
            else if (!navigation.isEmpty()) entries.add(new Entry(title, author, summary, navigation, "", false, details));
        }
        return new Feed(text(root, "title"), entries, next, parameter);
    }
    private static String dcText(Element node, String local) {
        for (Node n = node.getFirstChild(); n != null; n = n.getNextSibling())
            if (n instanceof Element child && local.equals(child.getLocalName())
                    && ("http://purl.org/dc/terms/".equals(child.getNamespaceURI()) || "http://purl.org/dc/elements/1.1/".equals(child.getNamespaceURI())))
                return child.getTextContent().trim();
        return "";
    }
    private static String descriptionText(Element node, String name) {
        var values = children(node, name);
        if (values.isEmpty()) return "";
        Element value = values.get(0);
        if (!value.getAttribute("type").equals("xhtml")) return Html.fromHtml(value.getTextContent(), Html.FROM_HTML_MODE_LEGACY).toString().trim();
        StringBuilder text = new StringBuilder(); appendDescription(value, text); return text.toString().trim();
    }
    private static void appendDescription(Node node, StringBuilder text) {
        if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) text.append(node.getNodeValue());
        else {
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) appendDescription(child, text);
            if (node instanceof Element element && Set.of("br", "p", "div", "li", "h1", "h2", "h3").contains(element.getLocalName())) text.append('\n');
        }
    }
    private static String summaryValue(String summary, String labels) {
        var match = java.util.regex.Pattern.compile("(?im)^[ \\t]*(?:" + labels + ")[ \\t]*:[ \\t]*([^\\r\\n]+)").matcher(summary);
        return match.find() ? match.group(1).trim() : "";
    }
    static boolean sortByDownloads(List<Entry> entries) {
        if (entries.isEmpty() || !entries.stream().allMatch(Entry::book) || entries.stream().noneMatch(e -> e.details().downloads() >= 0)) return false;
        entries.sort(Comparator.comparingLong((Entry e) -> e.details().downloads()).reversed());
        return true;
    }
    private static List<Element> children(Element element, String local) {
        List<Element> result = new ArrayList<>();
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling())
            if (n instanceof Element child && local.equals(child.getLocalName()) && "http://www.w3.org/2005/Atom".equals(child.getNamespaceURI())) result.add(child);
        return result;
    }
    private static String text(Element element, String name) { var nodes = children(element, name); return nodes.isEmpty() ? "" : nodes.get(0).getTextContent().trim(); }
    private static String feedLink(String base, String href) {
        try { return resolve(base, href); }
        catch (IOException malformedLink) { return ""; }
    }
    static String resolve(String base, String path) throws IOException {
        path = path.trim();
        if (path.isEmpty()) return "";
        if (path.length() > 8192) return "";
        URL source = new URL(base);
        URL target = new URL(source, path.startsWith("?") ? source.getPath() + path : path);
        if (target.getProtocol().equals("http") && target.getUserInfo() == null && target.getHost().equalsIgnoreCase(source.getHost()))
            target = new URL("https", source.getHost(), source.getPort(), target.getFile());
        return https(target.toString()).toString();
    }
    static URL https(String value) throws IOException {
        URL url = new URL(value);
        if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null || url.getHost().isEmpty()) throw new IOException("Нужна HTTPS-ссылка / HTTPS required");
        return url;
    }
    interface ConnectionObserver { void opened(HttpURLConnection connection) throws IOException; }
    static HttpURLConnection open(String address, ConnectionObserver observer) throws IOException {
        return open(address, observer, 15000);
    }
    static HttpURLConnection open(String address, ConnectionObserver observer, int readTimeout) throws IOException {
        for (int redirects = 0; redirects < 6; redirects++) {
            HttpURLConnection connection = (HttpURLConnection) https(address).openConnection();
            connection.setConnectTimeout(4000); connection.setReadTimeout(readTimeout); connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "MJReader/0.8 (Android; OPDS)");
            connection.setRequestProperty("Accept-Encoding", "identity");
            try {
                if (observer != null) observer.opened(connection);
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                boolean requestedRange = connection.getRequestProperty("Range") != null;
                int code = connection.getResponseCode();
                if (code >= 300 && code < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Redirect without location");
                    address = new URL(connection.getURL(), location).toString(); connection.disconnect(); continue;
                }
                if (code != 200 && !(requestedRange && code == 206)) throw new HttpError(code, connection.getURL().getHost());
                return connection;
            } catch (IOException error) { connection.disconnect(); throw error; }
        }
        throw new IOException("Too many redirects");
    }
    static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream(); byte[] buffer = new byte[16384]; int count;
        while ((count = input.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (count > limit - output.size()) throw new IOException("Файл больше 32 МБ / File exceeds size limit");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }
}
