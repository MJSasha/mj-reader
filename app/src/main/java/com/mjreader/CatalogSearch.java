package com.mjreader;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static com.mjreader.EditionSearch.*;
import static com.mjreader.Flibusta.*;
import static com.mjreader.OpenLibrary.*;

/** One retained query and one independently pageable work. Only the main thread publishes snapshots. */
final class CatalogSearch {
    private static final int AUTO_PAGES = 3;
    private static final ExecutorService catalog = Executors.newFixedThreadPool(4);
    private static final ExecutorService metadata = Executors.newFixedThreadPool(3);
    private static final ExecutorService matching = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<String> mirrors;
    final String query;
    final Locale locale;
    final Lane results = new Lane();
    Lane files = new Lane();
    Index index = new Index(List.of(), List.of());
    Hit selected;
    List<Edition> editions = List.of();
    List<Hit> others = List.of();
    // Keep page boundaries so a refresh can replace one provider without clearing the other.
    private final Map<String, List<Work>> works = new LinkedHashMap<>();
    private final Map<String, List<Person>> people = new LinkedHashMap<>();
    private final Map<String, List<Entry>> records = new LinkedHashMap<>();
    private final Map<String, List<Entry>> extra = new LinkedHashMap<>();
    private final List<EditionTitle> variants = new ArrayList<>();
    List<EditionTitle> references = List.of();
    private boolean checkedIsbns;
    private final Set<String> requestedTitles = new LinkedHashSet<>();
    private final Set<String> refinements = new HashSet<>();
    private final Map<String, String> following = new HashMap<>();
    private final Map<String, String> alternateIndexes = new HashMap<>();
    private final Set<String> waiting = new HashSet<>();
    private boolean localized;
    private Future<?> grouping;
    private int revision;
    private boolean closed;
    Runnable changed;
    String lastMirror = "";

    CatalogSearch(String query, Locale locale, List<String> mirrors) {
        this.query = query;
        this.locale = OpenLibrary.queryLocale(query, locale);
        this.mirrors = List.copyOf(mirrors);
    }

    void start() {
        if (query.isBlank()) return;
        results.begin();
        String id = isbn(query);
        var titles = new ArrayList<String>();
        titles.add(query);
        titles.addAll(titleFragments(query));
        searchTitle(titles);
        if (!id.isEmpty() && !id.equals(query)) search(results, id, false, null);
        if (query.contains("ё") || query.contains("Ё"))
            search(results, query.replace('ё', 'е').replace('Ё', 'Е'), false, null);
        library(query, false, 1);
        // Keep the literal request too. A number can be part of the book's title.
        DatedTitle dated = datedTitle(query);
        if (dated != null) {
            search(results, dated.title(), false, null);
            library(dated.title(), false, 1);
        }
        if (id.isEmpty() && query.matches("[\\p{L} .’'\\-]+") && query.split("\\s+").length <= 4) {
            search(results, query, true, null);
            library(query, true, 1);
        }
    }

    void refreshIfOld() {
        if (closed || results.busy() || files.busy()) return;
        results.refreshIfOld();
        files.refreshIfOld();
    }

    final class Lane {
        private final Map<String, Future<?>> active = new HashMap<>();
        private final Map<String, Runnable> failed = new LinkedHashMap<>();
        private final Map<String, Runnable> next = new LinkedHashMap<>();
        private final Set<String> done = new HashSet<>();
        private final Map<String, Runnable> refresh = new LinkedHashMap<>();
        private final Set<String> stale = new HashSet<>();
        private long refreshed = SystemClock.elapsedRealtime();
        private long deadline;
        private boolean stopped;
        private final Runnable expire = () -> {
            if (active.isEmpty()) return;
            for (var job : active.values()) job.cancel(true);
            active.clear();
            if (this == results) resumeTitles();
            publish();
        };
        void begin() {
            deadline = SystemClock.elapsedRealtime() + 20_000;
            main.removeCallbacks(expire);
            main.postDelayed(expire, 20_000);
        }
        boolean busy() { return !active.isEmpty() || grouping != null || this == files && !waiting.isEmpty(); }
        boolean error() { return failed.size() > active.size(); }
        boolean more() { return !next.isEmpty(); }
        boolean unavailable() { return done.isEmpty() && error(); }
        boolean stale() { return !stale.isEmpty(); }
        private void refreshIfOld() {
            long now = SystemClock.elapsedRealtime();
            if (now - refreshed < 300_000 || refresh.isEmpty()) return;
            refreshed = now;
            begin();
            for (var key : new ArrayList<>(refresh.keySet())) {
                if (!done.remove(key)) continue;
                stale.add(key);
                refresh.get(key).run();
            }
            publish();
        }
        void retry() {
            if (busy()) return;
            begin();
            new ArrayList<>(failed.values()).forEach(Runnable::run);
            publish();
        }
        void morePages() {
            if (busy()) return;
            begin();
            var requests = new ArrayList<>(next.values());
            next.clear();
            requests.forEach(Runnable::run);
            publish();
        }
        void stop() {
            stopped = true;
            main.removeCallbacks(expire);
            for (var job : active.values()) job.cancel(true);
            active.clear();
        }
        <T> void request(String key, ExecutorService pool, boolean firstPage, Callable<T> load, Consumer<T> accept) {
            if (closed || stopped || done.contains(key) || failed.containsKey(key)) return;
            failed.put(key, () -> {
                failed.remove(key);
                request(key, pool, firstPage, load, accept);
            });
            if (SystemClock.elapsedRealtime() >= deadline) return;
            var job = new FutureTask<>(load) {
                @Override protected void done() {
                    main.post(() -> {
                        if (closed || stopped || !active.remove(key, this)) return;
                        try {
                            T result = get();
                            done.add(key);
                            stale.remove(key);
                            if (firstPage) refresh.put(key, failed.get(key));
                            failed.remove(key);
                            accept.accept(result);
                        } catch (ExecutionException | InterruptedException | CancellationException ignored) {
                            // Keep just this branch for Retry. Successful pages remain usable.
                        }
                        if (Lane.this == results) resumeTitles();
                        rebuild();
                    });
                }
            };
            active.put(key, job);
            pool.execute(job);
        }
    }

    private void library(String term, boolean authors, int page) {
        String key = "ol:" + authors + ":" + term + ":" + page;
        results.request(key, metadata, page == 1, () -> OpenLibrary.search(term, authors, locale, page), response -> {
            works.put(key, response.books());
            people.put(key, response.authors());
            String next = "ol:" + authors + ":" + term + ":" + (page + 1);
            results.next.remove(key);
            if (response.more() && !results.done.contains(next)) results.next.put(key, () -> library(term, authors, page + 1));
        });
    }

    private void search(Lane lane, String term, boolean authors, Person filter) {
        try {
            page(lane, searchUrl(mirrors.get(0), term, authors), authors, filter, 0,
                    lane == files ? List.of(term) : List.of());
        } catch (java.io.IOException invalid) {
            lane.failed.put("address", () -> search(lane, term, authors, filter));
        }
    }

    private void searchTitle(List<String> titles) {
        try {
            page(results, searchUrl(mirrors.get(0), titles.get(0), false), false, null, 0, titles);
        } catch (java.io.IOException invalid) {
            results.failed.put("address", () -> searchTitle(titles));
        }
    }

    private String pageKey(String url) {
        for (String mirror : mirrors) if (url.startsWith(mirror + "/")) return url.substring(mirror.length());
        return url;
    }

    private void page(Lane lane, String address, boolean authors, Person filter, int depth) {
        page(lane, address, authors, filter, depth, List.of());
    }

    private Loaded loadPage(String address, String fragment, boolean optionalIndex) throws Exception {
        List<String> bases = mirrors;
        if (optionalIndex) {
            bases = new ArrayList<>();
            for (String mirror : mirrors) if (MIRRORS.contains(mirror)) bases.add(mirror);
        }
        Loaded loaded = loadMirrors(address, bases, null, optionalIndex);
        if (fragment.isEmpty()) return loaded;
        Feed feed = loaded.feed();
        var matches = new ArrayList<Entry>();
        for (Entry entry : feed.entries())
            if (containsPhrase(normalize(entry.title()), fragment)) matches.add(entry);
        return new Loaded(new Feed(feed.title(), matches, feed.next(), feed.searchParameter()), loaded.url(), loaded.base());
    }

    private void page(Lane lane, String address, boolean authors, Person filter, int depth, List<String> titles) {
        String key = pageKey(address);
        String fragment = lane == files || titles.isEmpty() || titles.get(0).equals(query) ? "" : titles.get(0);
        String expectedIsbn = lane == files && !titles.isEmpty() ? isbn(titles.get(0)) : "";
        boolean optionalIndex = depth == 0 && lane == files && alternateIndexes.containsValue(address)
                && MIRRORS.stream().anyMatch(base -> address.startsWith(base + "/"));
        lane.request(key, catalog, depth == 0, () -> loadPage(address, fragment, optionalIndex), loaded -> {
            List<Person> found = new ArrayList<>();
            List<Entry> books = new ArrayList<>();
            for (Entry entry : loaded.feed().entries()) {
                if (!entry.book()) {
                    if (authors && !entry.title().isBlank()) {
                        String name = entry.title().replaceFirst("\\s*\\(\\d+\\)\\s*$", "").strip();
                        found.add(new Person(entry.url(), name, List.of(), entry.url()));
                    } else if (filter != null && depth == 0 && entry.title().toLowerCase(Locale.ROOT)
                            .matches(".*(все книги|по названию|по алфавиту|all books|by title).*")) {
                        page(lane, entry.url(), false, filter, 1);
                    }
                } else if (!entry.url().isEmpty() && (filter == null || identifies(filter, entry.author()))) {
                    if (!expectedIsbn.isEmpty()) {
                        String actual = isbn(entry.details().identifier());
                        if (!actual.isEmpty() && !actual.equals(expectedIsbn)) continue;
                    }
                    books.add(entry);
                }
            }
            if (!books.isEmpty()) lastMirror = loaded.base();
            (lane == results ? records : extra).put(key, books);
            if (authors) {
                people.put(key, found);
                List<Person> exact = new ArrayList<>();
                for (Person person : found) if (identifies(person, query)) exact.add(person);
                if (exact.size() == 1) follow(exact.get(0));
                // A two-word query may be a surname and a title in either order.
                // Check the name index first, never drop an arbitrary word from a book search.
                if (found.isEmpty() && depth == 0 && loaded.feed().searchParameter() != SearchParameter.Q
                        && query.split("\\s+").length == 2) {
                    for (String word : query.split("\\s+")) if (word.length() >= 3) {
                        try { page(results, searchUrl(mirrors.get(0), word, true), true, null, 1); }
                        catch (java.io.IOException ignored) { }
                    }
                }
            }
            String next = loaded.feed().next();
            if (depth == 0 && !authors && filter == null && next.isEmpty()) {
                String alternate = alternateSearch(loaded);
                if (!alternate.isEmpty()) alternateIndexes.put(key, alternate);
                else alternateIndexes.remove(key);
            }
            if (depth == 0 && books.isEmpty() && next.isEmpty() && titles.size() > 1)
                searchTitle(titles.subList(1, titles.size()));
            String previous = following.put(key, next);
            if (previous != null && !previous.isEmpty()) lane.next.remove(pageKey(previous));
            lane.done.add(pageKey(loaded.url()));
            if (next.isEmpty() || lane.done.contains(pageKey(next))) return;
            Runnable advance = () -> page(lane, next, authors, filter, depth + 1, titles);
            // The title index is alphabetical. A full page of partial matches can
            // precede the actual title. Follow only server-provided continuations.
            boolean primary = lane == results && !titles.isEmpty() && fragment.isEmpty() && query.length() >= 4;
            boolean crowded = primary && (depth > 0 || books.size() >= 16
                    && books.stream().noneMatch(b -> normalize(catalogTitle(b.title())).equals(normalize(query))));
            boolean selectedTitle = lane == files && !titles.isEmpty() && titles.get(0).equalsIgnoreCase(selected.work.title());
            if (depth < AUTO_PAGES && (crowded || selectedTitle) && SystemClock.elapsedRealtime() < lane.deadline)
                advance.run();
            else lane.next.put(pageKey(next), advance);
        });
    }

    private void follow(Person person) {
        if (!person.feed().isEmpty()) page(results, person.feed(), false, person, 0);
    }

    void refine(Person person) {
        results.begin();
        follow(person);
        if (person.feed().isEmpty()) search(results, person.name(), false, person);
        if (person.id().matches("OL[0-9]+A")) library("author_key:" + person.id(), false, 1);
        publish();
    }

    void select(Hit hit) {
        if (selected == hit) return;
        files.stop();
        files = new Lane();
        files.begin();
        selected = hit;
        editions = hit.editions;
        others = List.of();
        extra.clear();
        variants.clear();
        references = List.of();
        checkedIsbns = false;
        requestedTitles.clear(); waiting.clear();
        expand();
        rebuild();
    }

    private void expand() {
        Work work = selected.work;
        if (!work.key().isEmpty()) {
            files.request("translations:" + work.key(), metadata, false, () -> editionTitles(work), titles -> {
                variants.addAll(titles);
                var byIsbn = new LinkedHashMap<String, EditionTitle>();
                for (EditionTitle title : variants) if (!title.isbn().isEmpty()) byIsbn.putIfAbsent(title.isbn(), title);
                var rows = new ArrayList<>(byIsbn.values());
                rows.sort(Comparator.comparing(row -> !language(row.language()).equals(locale.getLanguage())));
                references = List.copyOf(rows);
                searchTitles();
            });
        }
        searchTitles();
    }

    private void searchTitles() {
        List<EditionTitle> candidates = new ArrayList<>(selected.work.variants());
        candidates.addAll(variants);
        for (String title : titles(selected.work, candidates, locale)) {
            if (requestedTitles.size() == MAX_QUERIES || !requestedTitles.add(normalize(title))) continue;
            requestTitle(title);
        }
    }

    private void resumeTitles() {
        for (String title : new ArrayList<>(waiting)) requestTitle(title);
    }

    // A non-empty response may contain only namesakes. Check the second
    // index for this work before falling back to the linked ISBNs.
    private void checkAlternatives() {
        if (!editions.isEmpty() || files.busy() || files.more()) return;
        String title = selected.work.title();
        try {
            String key = pageKey(searchUrl(mirrors.get(0), title.equalsIgnoreCase(query) ? query : title, false));
            String alternate = alternateIndexes.get(key);
            if (alternate != null && !files.done.contains(pageKey(alternate)) && !results.done.contains(pageKey(alternate))
                    && !files.failed.containsKey(pageKey(alternate))) {
                page(files, alternate, false, null, 0, List.of(title));
                return;
            }
        } catch (java.io.IOException invalid) { return; }
        if (checkedIsbns || references.isEmpty()) return;
        checkedIsbns = true;
        int remaining = MAX_QUERIES - requestedTitles.size();
        for (EditionTitle row : references) {
            if (remaining <= 0) break;
            if (row.isbn().equals(isbn(query))) continue;
            search(files, row.isbn(), false, null);
            remaining--;
        }
    }

    // If the same OPDS request is in flight, subscribe to it, including its continuation.
    private void requestTitle(String title) {
        waiting.remove(title);
        try {
            String address = searchUrl(mirrors.get(0), title.equalsIgnoreCase(query) ? query : title, false);
            String key = pageKey(address);
            if (results.active.containsKey(key)) { waiting.add(title); return; }
            if (results.done.contains(key)) {
                Set<String> visited = new HashSet<>();
                while (visited.add(key)) {
                    String next = following.getOrDefault(key, "");
                    if (next.isEmpty()) break;
                    key = pageKey(next);
                    if (results.active.containsKey(key)) { waiting.add(title); return; }
                    if (results.done.contains(key) || files.done.contains(key)) continue;
                    if (selected.count(locale.getLanguage()) == 0 && visited.size() <= AUTO_PAGES)
                        page(files, next, false, null, visited.size(), List.of(title));
                    else files.next.put(key, () -> page(files, next, false, null, 1));
                    break;
                }
                return;
            }
        } catch (java.io.IOException ignored) { }
        search(files, title, false, null);
    }

    private static <T> List<T> snapshot(Map<String, List<T>> pages) {
        var items = new ArrayList<T>();
        for (List<T> page : pages.values()) items.addAll(page);
        return items;
    }

    private void rebuild() {
        int token = ++revision;
        if (grouping != null) grouping.cancel(false);
        var books = snapshot(works);
        var authors = snapshot(people);
        var entries = snapshot(records);
        var additional = snapshot(extra);
        var translated = List.copyOf(variants);
        Hit choice = selected;
        grouping = matching.submit(() -> {
            Index next = group(query, locale.getLanguage(), books, authors, entries);
            Map<String, Person> terms = new LinkedHashMap<>();
            for (Person person : next.people()) {
                if (terms.size() >= 2) break;
                if (identifies(person, query)) continue;
                for (String name : names(person)) {
                    String term = remainder(query, name);
                    if (!term.isEmpty()) {
                        terms.putIfAbsent(term, person);
                        break;
                    }
                }
            }
            Hit match = choice;
            List<Entry> uncertain = new ArrayList<>();
            if (choice != null) {
                for (Hit hit : next.books()) if (hit.sameWork(choice)) { match = hit; break; }
                Hit enriched = new Hit(match.work);
                enriched.keys.addAll(match.keys);
                enriched.authors.addAll(match.authors);
                enriched.authorKeys.addAll(match.authorKeys);
                enriched.titles.addAll(match.titles);
                for (EditionTitle variant : translated) enriched.titles.add(normalize(variant.title()));
                for (Edition edition : match.editions) enriched.editions.add(new Edition(edition));
                for (Entry entry : additional) {
                    if (enriched.accepts(entry)) enriched.add(entry);
                    else if (enriched.related(entry)) uncertain.add(entry);
                }
                match = enriched;
            }
            Hit found = match;
            List<Hit> otherMatches = group(query, locale.getLanguage(), List.of(), authors, uncertain).books();
            main.post(() -> {
                if (closed || token != revision) return;
                grouping = null;
                index = next;
                if (found != null) {
                    boolean linked = !found.work.key().equals(selected.work.key());
                    selected = found;
                    editions = found.editions;
                    others = otherMatches;
                    if (linked) expand();
                    checkAlternatives();
                }
                // One confirmed translation or ISBN title per query, never a request per result.
                if (!localized && !query.isBlank()) for (Hit hit : next.books()) {
                    if (hit.work.key().isEmpty()) continue;
                    if (hit.titles.contains(normalize(query)) || !isbn(query).isEmpty()) {
                        localized = true;
                        if (!normalize(hit.work.title()).equals(normalize(query)))
                            search(results, hit.work.title(), false, null);
                        break;
                    }
                }
                for (var refinement : terms.entrySet()) {
                    if (refinements.size() >= 2) break;
                    if (refinements.add(refinement.getKey()))
                        search(results, refinement.getKey(), false, refinement.getValue());
                }
                publish();
            });
        });
    }

    private void publish() { if (changed != null && !closed) changed.run(); }

    void close() {
        closed = true;
        changed = null;
        results.stop();
        files.stop();
        if (grouping != null) grouping.cancel(false);
    }
}
