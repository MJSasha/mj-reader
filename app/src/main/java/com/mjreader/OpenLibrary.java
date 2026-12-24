package com.mjreader;

import android.content.SharedPreferences;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Bibliographic data only. File availability and downloads belong to OPDS. */
final class OpenLibrary {
    private static final String HOST = "https://openlibrary.org";
    private static final String FIELDS = "key,title,author_name,first_publish_year,cover_i";
    private static final int RESPONSE_LIMIT = 512_000;
    private static final long DAY = 86_400_000L;
    private static final LinkedHashMap<String, Page> searches = new LinkedHashMap<>(16, .75f, true);
    private static final LinkedHashMap<String, List<EditionTitle>> editionTitles = new LinkedHashMap<>(16, .75f, true);
    private static long lastRequest;

    record Page(List<Work> books, List<Person> authors, boolean more, long time) {}
    record Person(String id, String name, List<String> aliases, String feed) {}
    enum Topic {
        ADVENTURE("adventure"), FANTASY("fantasy"), CLASSICS("classics"), MYSTERY("mystery and detective stories");
        final String subject;
        Topic(String subject) { this.subject = subject; }
    }

    record Work(String key, String title, String author, int year, int cover, String originalTitle,
                String authorKey, List<EditionTitle> variants, List<String> identifiers) {
        Work(String key, String title, String author, int year, int cover, String originalTitle) {
            this(key, title, author, year, cover, originalTitle, "", List.of(), List.of());
        }
        Work(String key, String title, String author, int year, int cover) {
            this(key, title, author, year, cover, title);
        }
        String url() { return key.isEmpty() ? "" : HOST + "/works/" + key; }
        String coverUrl() { return cover <= 0 ? "" : "https://covers.openlibrary.org/b/id/" + cover + "-M.jpg?default=false"; }
    }

    record Detail(String description, String subject) {}
    record EditionTitle(String title, String language, String isbn, String publisher, String year) {
        EditionTitle(String title, String language) { this(title, language, "", "", ""); }
    }

    private OpenLibrary() {}

    static Page search(String query, boolean authors, Locale locale, int page) throws Exception {
        String isbn = EditionSearch.isbn(query);
        Uri.Builder uri = authors ? Uri.parse(HOST + "/search/authors.json").buildUpon()
                : searchUri(locale).appendQueryParameter("fields", FIELDS
                    + ",author_key,editions,editions.title,editions.language,editions.isbn");
        String address = uri.appendQueryParameter("q", isbn.isEmpty() ? query : "isbn:" + isbn)
                .appendQueryParameter("limit", "16").appendQueryParameter("page", Integer.toString(page)).toString();
        synchronized (searches) {
            Page cached = searches.get(address);
            if (cached != null && android.os.SystemClock.elapsedRealtime() - cached.time() < 60_000) return cached;
        }
        JSONObject response = get(address);
        JSONArray docs = response.getJSONArray("docs");
        List<Person> people = new ArrayList<>();
        if (authors) for (int i = 0; i < docs.length(); i++) {
            JSONObject row = docs.optJSONObject(i);
            if (row == null) continue;
            String id = clean(row, "key", 64).replaceFirst("^/authors/", "");
            String name = clean(row, "name", 160);
            if (!id.matches("OL[0-9]+A") || name.isEmpty()) continue;
            List<String> aliases = strings(row.optJSONArray("alternate_names"), 40);
            people.add(new Person(id, name, aliases, ""));
        }
        int total = response.optInt("numFound", response.optInt("num_found"));
        Page result = new Page(authors ? List.of() : works(response, locale.getLanguage().equals("ru")),
                List.copyOf(people), docs.length() > 0 && (page - 1) * 16 + docs.length() < total,
                android.os.SystemClock.elapsedRealtime());
        synchronized (searches) {
            searches.put(address, result);
            if (searches.size() > 16) searches.remove(searches.keySet().iterator().next());
        }
        return result;
    }

    private static List<String> strings(JSONArray array, int limit) {
        List<String> values = new ArrayList<>();
        if (array != null) for (int i = 0; i < Math.min(limit, array.length()); i++) {
            String value = array.optString(i, "").strip();
            if (!value.isEmpty() && value.length() <= 160) values.add(value);
        }
        return List.copyOf(values);
    }

    static Locale queryLocale(String query, Locale fallback) {
        return hasCyrillic(query) ? Locale.forLanguageTag("ru") : fallback;
    }

    private static boolean hasCyrillic(String value) {
        return value.codePoints().anyMatch(code -> Character.UnicodeScript.of(code) == Character.UnicodeScript.CYRILLIC);
    }

    static List<Work> recommendations(SharedPreferences prefs, Topic topic, Locale locale) throws Exception {
        String cache = "openlibrary." + topic.name() + "." + locale.getLanguage();
        String saved = prefs.getString(cache, "");
        long age = System.currentTimeMillis() - prefs.getLong(cache + ".time", 0);
        List<Work> previous = cachedWorks(saved);
        if (!previous.isEmpty() && age >= 0 && age < DAY) return previous;
        try {
            String address = searchUri(locale).appendQueryParameter("fields", FIELDS).appendQueryParameter("subject", topic.subject)
                    .appendQueryParameter("sort", "rating").appendQueryParameter("limit", "8").toString();
            JSONObject response = get(address);
            List<Work> result = works(response);
            if (result.isEmpty() && !previous.isEmpty()) return previous;
            if (!result.isEmpty()) prefs.edit().putString(cache, response.toString())
                    .putLong(cache + ".time", System.currentTimeMillis()).apply();
            return result;
        } catch (IOException | JSONException failure) {
            if (!previous.isEmpty()) return previous;
            throw failure;
        }
    }

    static Detail detail(Work work) throws Exception {
        if (work.url().isEmpty()) return new Detail("", "");
        JSONObject item = get(work.url() + ".json");
        Object raw = item.opt("description");
        String description = raw instanceof JSONObject value ? clean(value, "value", 2000)
                : raw instanceof String value ? value.strip() : "";
        JSONArray subjects = item.optJSONArray("subjects");
        return new Detail(description.substring(0, Math.min(2000, description.length())),
                subjects == null ? "" : subjects.optString(0, "").strip());
    }

    static List<EditionTitle> editionTitles(Work work) throws IOException, JSONException {
        if (!work.key().matches("OL[0-9]+W")) return List.of();
        synchronized (editionTitles) {
            List<EditionTitle> cached = editionTitles.get(work.key());
            if (cached != null) return cached;
        }
        List<EditionTitle> titles = parseEditionTitles(get(work.url() + "/editions.json?limit=50"));
        synchronized (editionTitles) {
            editionTitles.put(work.key(), titles);
            if (editionTitles.size() > 16) editionTitles.remove(editionTitles.keySet().iterator().next());
        }
        return titles;
    }

    static List<EditionTitle> parseEditionTitles(JSONObject response) throws JSONException {
        JSONArray entries = response.getJSONArray("entries");
        List<EditionTitle> titles = new ArrayList<>();
        for (int i = 0; i < Math.min(entries.length(), 50); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            String title = clean(entry, "title", 240);
            if (title.isBlank() || title.length() > 200) continue;
            String isbn = "";
            for (String field : List.of("isbn_13", "isbn_10")) {
                for (String number : strings(entry.optJSONArray(field), 5)) {
                    isbn = EditionSearch.isbn(number);
                    if (!isbn.isEmpty()) break;
                }
                if (!isbn.isEmpty()) break;
            }
            String publisher = String.join(", ", strings(entry.optJSONArray("publishers"), 2));
            var date = java.util.regex.Pattern.compile("\\b[12][0-9]{3}\\b").matcher(clean(entry, "publish_date", 120));
            String year = date.find() ? date.group() : "";
            JSONArray languages = entry.optJSONArray("languages");
            if (languages == null || languages.length() == 0) titles.add(new EditionTitle(title, "", isbn, publisher, year));
            else for (int j = 0; j < languages.length(); j++) {
                JSONObject language = languages.optJSONObject(j);
                String key = language == null ? "" : language.optString("key");
                titles.add(new EditionTitle(title, key.matches("/languages/[a-z]{3}") ? key.substring(11) : "",
                        isbn, publisher, year));
            }
        }
        return List.copyOf(titles);
    }

    private static Uri.Builder searchUri(Locale locale) {
        return Uri.parse(HOST + "/search.json").buildUpon()
                .appendQueryParameter("lang", locale.getLanguage());
    }

    private static List<Work> cachedWorks(String saved) {
        if (saved.isEmpty()) return List.of();
        try { return works(new JSONObject(saved)); }
        catch (JSONException invalid) { return List.of(); }
    }

    static List<Work> works(JSONObject value) throws JSONException { return works(value, false); }

    static List<Work> works(JSONObject value, boolean russian) throws JSONException {
        JSONArray docs = value.getJSONArray("docs");
        List<Work> books = new ArrayList<>();
        for (int i = 0; i < Math.min(docs.length(), 20); i++) {
            JSONObject row = docs.optJSONObject(i);
            if (row == null) continue;
            String key = row.optString("key").replaceFirst("^/works/", "");
            String title = clean(row, "title", 240);
            String originalTitle = title;
            JSONObject editions = row.optJSONObject("editions");
            JSONArray matches = editions == null ? null : editions.optJSONArray("docs");
            var variants = new LinkedHashSet<EditionTitle>();
            var identifiers = new LinkedHashSet<String>();
            if (matches != null) for (int j = 0; j < matches.length(); j++) {
                JSONObject edition = matches.optJSONObject(j);
                if (edition == null) continue;
                String local = clean(edition, "title", 240);
                identifiers.addAll(strings(edition.optJSONArray("isbn"), 50));
                if (local.isEmpty()) continue;
                var languages = strings(edition.optJSONArray("language"), 50);
                if (languages.isEmpty()) variants.add(new EditionTitle(local, ""));
                for (String language : languages) {
                    variants.add(new EditionTitle(local, language));
                    if (russian && !hasCyrillic(title) && EditionSearch.language(language).equals("ru")
                            && hasCyrillic(local)) title = local;
                }
            }
            if (!key.matches("OL[0-9]+W") || title.isEmpty()) continue;
            JSONArray authors = row.optJSONArray("author_name");
            String author = String.join(", ", strings(authors, 10));
            JSONArray keys = row.optJSONArray("author_key");
            String authorKey = keys != null && keys.length() == 1 ? keys.optString(0, "") : "";
            books.add(new Work(key, title, author.substring(0, Math.min(160, author.length())),
                    Math.max(0, row.optInt("first_publish_year")), Math.max(0, row.optInt("cover_i")), originalTitle,
                    authorKey.matches("OL[0-9]+A") ? authorKey : "", List.copyOf(variants), List.copyOf(identifiers)));
        }
        return List.copyOf(books);
    }

    private static String clean(JSONObject item, String field, int limit) {
        String value = item.opt(field) instanceof String text ? text.strip() : "";
        return value.substring(0, Math.min(limit, value.length()));
    }

    interface Source { JSONObject read(String address) throws IOException, JSONException; }
    static Source source = OpenLibrary::fetch;

    private static JSONObject get(String address) throws IOException, JSONException {
        return source.read(address);
    }

    private static synchronized void reserveRequest() throws IOException {
        long wait = 1100 - (android.os.SystemClock.elapsedRealtime() - lastRequest);
        if (wait > 0) try { Thread.sleep(wait); }
        catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException();
        }
        if (Thread.currentThread().isInterrupted()) throw new IOException("Request cancelled");
        lastRequest = android.os.SystemClock.elapsedRealtime();
    }

    private static JSONObject fetch(String address) throws IOException, JSONException {
        reserveRequest();
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(6500);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "MJReader (https://github.com/MJSasha/mj-reader)");
        try {
            if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > RESPONSE_LIMIT)
                throw new IOException("Open Library request failed");
            try (var input = connection.getInputStream()) {
                return new JSONObject(new String(Flibusta.read(input, RESPONSE_LIMIT), StandardCharsets.UTF_8));
            }
        } finally { connection.disconnect(); }
    }
}
