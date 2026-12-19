package com.mjreader;

import org.json.JSONException;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

final class EditionSearch {
    private static final int MAX_QUERIES = 5;
    private static final String[] RUSSIAN_LATIN = {
            "a", "b", "v", "g", "d", "e", "zh", "z", "i", "y", "k", "l", "m", "n", "o", "p",
            "r", "s", "t", "u", "f", "kh", "ts", "ch", "sh", "shch", "", "y", "", "e", "yu", "ya"
    };

    record Result(List<String> titles, List<Flibusta.Loaded> pages) {}

    private EditionSearch() {}

    static Result load(OpenLibrary.Work work, String address, List<String> mirrors, Locale locale,
                       BiConsumer<String, Integer> progress) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<Flibusta.Loaded>> requests = new ArrayList<>();
            requests.add(pool.submit(() -> Flibusta.loadMirrors(address, mirrors, progress)));
            List<OpenLibrary.EditionTitle> editions;
            try { editions = OpenLibrary.editionTitles(work); }
            catch (IOException | JSONException unavailable) { editions = List.of(); }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            List<String> titles = titles(work, editions, locale);
            for (String title : titles) {
                if (title.equals(work.title())) continue;
                String translated = Flibusta.searchUrl(mirrors.get(0), title, false);
                requests.add(pool.submit(() -> Flibusta.loadMirrors(translated, mirrors)));
            }

            List<Flibusta.Loaded> pages = new ArrayList<>();
            Exception failure = new IOException("No OPDS response");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            for (Future<Flibusta.Loaded> request : requests) {
                try {
                    Flibusta.Loaded loaded = request.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                    pages.add(matchingPage(loaded, work, titles));
                } catch (ExecutionException | TimeoutException error) {
                    failure = error;
                }
            }
            if (pages.isEmpty()) throw failure;
            return new Result(titles, pages);
        } finally {
            pool.shutdownNow();
        }
    }

    static List<String> titles(OpenLibrary.Work work, List<OpenLibrary.EditionTitle> editions, Locale locale) {
        var titles = new LinkedHashMap<String, String>();
        addTitle(titles, work.title());
        addTitle(titles, work.originalTitle());
        var languages = new HashSet<String>();
        for (var edition : editions) {
            if (!edition.language().isEmpty() && titles.containsKey(normalize(edition.title()))) {
                languages.add(edition.language());
            }
        }
        // Prefer the device language and the main languages of the OPDS catalog.
        String preferred;
        try { preferred = locale.getISO3Language(); }
        catch (MissingResourceException unknown) { preferred = ""; }
        for (String language : List.of(preferred, "rus", "eng")) {
            if (language.isEmpty() || !languages.add(language)) continue;
            for (var edition : editions) {
                if (language.equals(edition.language()) && addTitle(titles, edition.title())) break;
            }
        }
        for (var edition : editions) {
            if (titles.size() >= MAX_QUERIES) break;
            if (languages.add(edition.language())) addTitle(titles, edition.title());
        }
        return List.copyOf(titles.values());
    }

    private static boolean addTitle(LinkedHashMap<String, String> titles, String title) {
        if (titles.size() >= MAX_QUERIES || title.length() > 200) return false;
        String key = normalize(title);
        return !key.isEmpty() && titles.putIfAbsent(key, title) == null;
    }

    static Flibusta.Loaded matchingPage(Flibusta.Loaded loaded, OpenLibrary.Work work, List<String> titles) {
        SetOfNames names = new SetOfNames(work.author());
        List<String> normalized = titles.stream().map(EditionSearch::normalize).collect(Collectors.toList());
        var feed = loaded.feed();
        List<Flibusta.Entry> matches = feed.entries().stream()
                .filter(entry -> entry.book() && !entry.url().isEmpty())
                .filter(entry -> normalized.contains(normalize(entry.title()))
                        || normalized.contains(normalize(entry.title().split("[:：]", 2)[0])))
                .filter(entry -> names.matches(entry.author())).collect(Collectors.toList());
        return new Flibusta.Loaded(new Flibusta.Feed(feed.title(), matches, feed.next()), loaded.url(), loaded.base());
    }

    private static String normalize(String value) {
        String decomposed = Normalizer.normalize(value.toLowerCase(Locale.ROOT).replace('ё', 'е'), Normalizer.Form.NFD)
                .replaceAll("(?<=\\p{IsLatin})\\p{M}+", "");
        return Normalizer.normalize(decomposed, Normalizer.Form.NFKC)
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").strip();
    }

    private static String romanizeRussian(String name) {
        StringBuilder latin = new StringBuilder();
        for (char letter : name.toLowerCase(Locale.ROOT).replace('ё', 'е').toCharArray()) {
            if (letter >= 'а' && letter <= 'я') latin.append(RUSSIAN_LATIN[letter - 'а']);
            else latin.append(letter);
        }
        return latin.toString();
    }

    private static final class SetOfNames {
        private final String[] selected;
        private final String[] latin;

        SetOfNames(String author) {
            selected = nameParts(author);
            latin = nameParts(romanizeRussian(author));
        }

        boolean matches(String author) {
            if (selected[0].isEmpty()) return true;
            return sameName(selected, nameParts(author)) || sameName(latin, nameParts(romanizeRussian(author)));
        }

        private static String[] nameParts(String name) {
            String[] parts = normalize(name).split(" ");
            Arrays.sort(parts);
            return parts;
        }

        private static boolean sameName(String[] expected, String[] actual) {
            if (Arrays.equals(expected, actual)) return true;
            // Allow initials when the other name parts agree, including at least one full word.
            if (expected.length != actual.length || expected.length < 2) return false;
            List<String> remaining = new ArrayList<>(Arrays.asList(actual));
            boolean fullWord = false;
            List<String> unmatched = new ArrayList<>();
            for (String part : expected) {
                if (remaining.remove(part)) fullWord |= part.codePointCount(0, part.length()) > 1;
                else unmatched.add(part);
            }
            if (!fullWord) return false;
            for (String part : unmatched) {
                int match = -1;
                for (int i = 0; i < remaining.size(); i++) {
                    String candidate = remaining.get(i);
                    if (!candidate.isEmpty() && part.codePointAt(0) == candidate.codePointAt(0)
                            && (part.codePointCount(0, part.length()) == 1 || candidate.codePointCount(0, candidate.length()) == 1)) {
                        match = i;
                        break;
                    }
                }
                if (match == -1) return false;
                remaining.remove(match);
            }
            return true;
        }
    }
}
