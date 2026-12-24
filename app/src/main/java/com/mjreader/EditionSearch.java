package com.mjreader;

import java.text.Normalizer;
import java.util.*;
import static com.mjreader.OpenLibrary.*;
import static com.mjreader.Flibusta.*;

/** Pure matching and grouping. A work is not a download identity. */
final class EditionSearch {
    static final int MAX_QUERIES = 5;
    private static final java.util.regex.Pattern TITLE_YEAR = java.util.regex.Pattern.compile(
            "(?iu)^(.+\\p{L})\\s+((?:19|20)[0-9]{2})(?:-?го| года)?$");
    private static final String[] RUSSIAN_LATIN = {
            "a", "b", "v", "g", "d", "e", "zh", "z", "i", "y", "k", "l", "m", "n", "o", "p",
            "r", "s", "t", "u", "f", "kh", "ts", "ch", "sh", "shch", "", "y", "", "e", "yu", "ya"
    };

    private EditionSearch() {}

    static String language(String raw) {
        String value = raw.strip().toLowerCase(Locale.ROOT).split("[-_]", 2)[0];
        return switch (value) {
            case "rus", "русский", "russian", "рус" -> "ru";
            case "eng", "english", "английский" -> "en";
            case "fra", "fre", "french", "французский" -> "fr";
            case "spa" -> "es";
            case "ger", "deu" -> "de";
            case "dut", "nld" -> "nl";
            default -> value;
        };
    }

    static String isbn(String value) {
        String digits = value.strip().toUpperCase(Locale.ROOT).replaceFirst("^(URN:)?ISBN(-1[03])?:?", "")
                .replaceAll("[\\s-]", "");
        return digits.matches("[0-9]{9}[0-9X]|97[89][0-9]{10}") ? digits : "";
    }

    static List<String> titles(Work work, List<EditionTitle> editions, Locale locale) {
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
                if (language(language).equals(language(edition.language())) && addTitle(titles, edition.title())) break;
            }
        }
        for (var edition : editions) if (language(edition.language()).equals(locale.getLanguage()))
            addTitle(titles, edition.title());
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

    static String normalize(String value) {
        String decomposed = Normalizer.normalize(value.toLowerCase(Locale.ROOT).replace('ё', 'е'), Normalizer.Form.NFD)
                .replaceAll("(?<=\\p{IsLatin})\\p{M}+", "");
        return Normalizer.normalize(decomposed, Normalizer.Form.NFKC)
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").strip();
    }

    // Ignore only known distribution labels. Keep subtitles, volume numbers and adaptations.
    static String catalogTitle(String title) {
        return title.endsWith("]") ? title.replaceFirst("(?iu)\\s+\\[litres(?: с оптимизированной обложкой)?\\]$", "") : title;
    }

    record DatedTitle(String title, int year) {}

    static DatedTitle datedTitle(String query) {
        var match = TITLE_YEAR.matcher(query);
        if (!match.matches()) return null;
        return new DatedTitle(match.group(1), Integer.parseInt(match.group(2)));
    }

    private static List<String> nameSounds(String name) {
        List<String> parts = new ArrayList<>();
        for (String word : normalize(romanizeRussian(name)).split(" ")) {
            if (word.length() < 3) return List.of();
            parts.add(word.replace("ph", "f").replaceFirst("enie$", "ani").replaceFirst("ie$", "i").replace("ey", "ay"));
        }
        Collections.sort(parts);
        return parts;
    }

    // Open Library can list the translation as its own work. Require a linked
    // Russian title, the same publication year and matching full names in both scripts.
    private static boolean sameRecord(Work a, Work b) {
        if (a.year() <= 0 || a.year() != b.year() || !normalize(a.title()).equals(normalize(b.title()))) return false;
        if (!a.authorKey().isEmpty() && a.authorKey().equals(b.authorKey()))
            return normalize(a.originalTitle()).equals(normalize(b.originalTitle()));
        Work local = a.author().matches("[а-яА-ЯёЁ -]+") ? a : b;
        Work foreign = local == a ? b : a;
        return local.title().equals(local.originalTitle()) && translatedName(foreign, local.author(), normalize(local.title()));
    }

    private static boolean translatedName(Work foreign, String author, String title) {
        if (!author.matches("[а-яА-ЯёЁ -]+") || !foreign.author().matches("[a-zA-Z -]+")
                || title.equals(normalize(foreign.originalTitle()))) return false;
        List<String> names = nameSounds(author);
        return names.size() >= 2 && names.equals(nameSounds(foreign.author()))
                && foreign.variants().stream().anyMatch(v -> language(v.language()).equals("ru")
                        && normalize(v.title()).equals(title));
    }

    // One missing or misremembered edge word. Keep identifiers, volume numbers,
    // short titles and author initials intact.
    static List<String> titleFragments(String query) {
        if (!query.strip().matches("[а-яА-ЯёЁ\\s]+")) return List.of();
        List<String> words = List.of(normalize(query).split(" "));
        if (words.size() < 3 || !Collections.disjoint(words, List.of("том", "книга", "часть", "выпуск")))
            return List.of();
        Set<String> phrases = new LinkedHashSet<>();
        for (var part : List.of(words.subList(1, words.size()), words.subList(0, words.size() - 1))) {
            if (part.stream().filter(word -> word.length() >= 3).count() >= 2)
                phrases.add(String.join(" ", part));
        }
        return List.copyOf(phrases);
    }

    static boolean containsPhrase(String normalizedTitle, String phrase) {
        return (" " + normalizedTitle + " ").contains(" " + phrase + " ");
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
            if (selected[0].isEmpty()) return false;
            return sameName(selected, nameParts(author));
        }

        boolean transliterated(String author) {
            return !latin[0].isEmpty() && sameName(latin, nameParts(romanizeRussian(author)));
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

    static boolean sameAuthor(String a, String b) { return new SetOfNames(a).matches(b); }

    static List<String> names(Person person) {
        List<String> names = new ArrayList<>(person.aliases());
        names.add(0, person.name());
        return names;
    }

    static boolean identifies(Person person, String author) {
        return names(person).stream().anyMatch(name -> sameAuthor(name, author));
    }

    // Remove only words belonging to an author the provider actually supplied.
    static String remainder(String query, String author) {
        List<String> words = new ArrayList<>(List.of(normalize(query).split(" ")));
        if (words.size() < 2 || author.isBlank()) return "";
        List<String> parts = List.of(normalize(author).split(" "));
        boolean matched = words.removeAll(parts);
        return matched && !words.isEmpty() ? String.join(" ", words) : "";
    }

    static final class Edition {
        final String key;
        final Entry entry;
        final Map<String, Acquisition> files = new LinkedHashMap<>();
        private final Map<String, String> facts = new HashMap<>();
        private final Set<String> records = new HashSet<>();

        Edition(Entry entry) {
            this.entry = entry;
            var d = entry.details();
            key = entry.url() + "\n" + d.language() + "\n" + d.issued() + "\n" + d.translator();
            add(entry);
        }
        Edition(Edition original) {
            entry = original.entry;
            key = original.key;
            facts.putAll(original.facts);
            records.addAll(original.records);
            files.putAll(original.files);
        }
        String language() { return facts.getOrDefault("language", ""); }
        String fact(String field) { return facts.getOrDefault(field, ""); }
        private static Map<String,String> facts(Details d) {
            return Map.of("language", EditionSearch.language(d.language()), "publisher", d.publisher(),
                    "year", year(d), "translator", d.translator(), "isbn", isbn(d.identifier()));
        }
        static String fileKey(Acquisition file) {
            String path = bookPath(file.url());
            return file.format() + "\n" + (path.isEmpty() ? file.url() : "https://flibusta.site" + path);
        }
        boolean accepts(Entry other) {
            Details d = other.details();
            String id = isbn(d.identifier());
            if ((id.isEmpty() || !id.equals(fact("isbn")))
                    && (d.recordId().isEmpty() || !records.contains(d.source() + "\n" + d.recordId()))
                    && other.files().stream().noneMatch(file -> files.containsKey(fileKey(file)))) return false;
            for (var pair : facts(d).entrySet()) {
                String old = fact(pair.getKey());
                if (!old.isEmpty() && !pair.getValue().isEmpty() && !normalize(old).equals(normalize(pair.getValue()))) return false;
            }
            return true;
        }
        void add(Entry other) {
            Details d = other.details();
            if (!d.recordId().isEmpty()) records.add(d.source() + "\n" + d.recordId());
            facts(d).forEach((key, value) -> { if (!value.isEmpty()) facts.putIfAbsent(key, value); });
            for (Acquisition file : other.files())
                files.merge(fileKey(file), file, (a, b) -> a.bytes() <= 0 && b.bytes() > 0 ? b : a);
        }
    }

    static String year(Details details) {
        var match = java.util.regex.Pattern.compile("\\b[12][0-9]{3}\\b").matcher(details.issued());
        return match.find() ? match.group() : "";
    }

    static final class Hit {
        Work work;
        final String key;
        final Set<String> titles = new LinkedHashSet<>();
        final Set<String> authors = new LinkedHashSet<>();
        final Set<String> authorKeys = new HashSet<>();
        private final Set<String> observed = new HashSet<>();
        final List<Edition> editions = new ArrayList<>();
        final Set<String> keys = new LinkedHashSet<>();
        long downloads;
        int score;

        Hit(Work work) {
            this.work = work;
            key = work.key().isEmpty() ? normalize(work.title()) + "\n" + normalize(work.author()) : work.key();
            keys.add(key);
            addTitles(work);
        }
        void addTitles(Work item) {
            if (!item.key().isEmpty()) keys.add(item.key());
            if (!item.authorKey().isEmpty()) authorKeys.add(item.authorKey());
            authors.add(item.author());
            titles.add(normalize(item.title()));
            titles.add(normalize(item.originalTitle()));
            for (EditionTitle variant : item.variants()) titles.add(normalize(variant.title()));
            titles.remove("");
        }
        boolean matchesAuthor(String author) {
            return authors.stream().anyMatch(name -> sameAuthor(name, author));
        }
        boolean matches(Person person) {
            if (person == null) return true;
            if (!authorKeys.isEmpty() && person.id().matches("OL[0-9]+A")) return authorKeys.contains(person.id());
            return names(person).stream().anyMatch(this::matchesAuthor);
        }
        boolean accepts(Entry entry) {
            String title = normalize(catalogTitle(entry.title()));
            if (!titles.contains(title)) return false;
            if (entry.author().isBlank() || work.author().isBlank())
                return keys.contains(entry.url()) || editions.stream().anyMatch(edition -> edition.accepts(entry));
            if (matchesAuthor(entry.author())) {
                // An initial must not become a bridge between two conflicting full names.
                if (work.key().isEmpty() && authors.size() == 1)
                    return observed.stream().allMatch(name -> sameAuthor(name, entry.author()));
                return true;
            }
            String isbn = isbn(entry.details().identifier());
            if (!work.key().isEmpty() && translatedName(work, entry.author(), title)) return true;
            // Transliteration is evidence only alongside a linked translated title or exact identifier.
            return (!isbn.isEmpty() && work.identifiers().contains(isbn)
                    || !work.key().isEmpty() && !normalize(work.originalTitle()).equals(title))
                    && new SetOfNames(work.author()).transliterated(entry.author());
        }
        void add(Entry entry) {
            observed.add(entry.author());
            keys.add(entry.url());
            downloads = Math.max(downloads, entry.details().downloads());
            for (Edition edition : editions) if (edition.accepts(entry)) { edition.add(entry); return; }
            editions.add(new Edition(entry));
        }
        int count(String language) {
            int count = 0;
            for (Edition e : editions) if (e.language().equals(language)) count++;
            return count;
        }
        String cover() {
            for (Edition e : editions) if (!e.entry.cover().isBlank()) return e.entry.cover();
            return work.coverUrl();
        }
        String summary() {
            for (Edition e : editions) if (!e.entry.description().isBlank()) return e.entry.description();
            return "";
        }
        boolean weak() { return work.author().isBlank(); }

        boolean related(Entry entry) {
            if (!titles.contains(normalize(catalogTitle(entry.title())))) return false;
            if (entry.author().isBlank() || weak()) return true;
            if (new SetOfNames(work.author()).transliterated(entry.author())) return true;
            Set<String> parts = new HashSet<>(List.of(normalize(work.author()).split(" ")));
            parts.retainAll(List.of(normalize(entry.author()).split(" ")));
            return parts.size() >= 2;
        }
        boolean sameWork(Hit other) {
            if (!work.key().isEmpty() && !other.work.key().isEmpty()) return keys.contains(other.work.key()) || other.keys.contains(work.key());
            if (weak() || other.weak()) {
                for (String key : other.keys) if (key.startsWith("https://") && keys.contains(key)) return true;
                return false;
            }
            return !Collections.disjoint(keys, other.keys);
        }
        private void rank(String query, List<String> fragments, DatedTitle dated) {
            String id = isbn(query);
            if (!id.isEmpty()) {
                boolean exact = editions.stream().anyMatch(e -> id.equals(e.fact("isbn")));
                score = exact ? 6 : work.identifiers().contains(id) ? 5 : 1;
                editions.sort(Comparator.comparing(e -> !id.equals(e.fact("isbn"))));
                return;
            }
            String q = normalize(query);
            if (normalize(work.title()).equals(q) || normalize(work.originalTitle()).equals(q)) score = 5;
            else if (dated != null && titles.contains(normalize(dated.title()))) {
                boolean match = work.year() == dated.year()
                        || editions.stream().anyMatch(e -> Integer.toString(dated.year()).equals(e.fact("year")));
                score = match ? 4 : 3;
            }
            else if (titles.contains(q)) score = 4;
            else if (matchesAuthor(q)) score = 4;
            else {
                score = 1;
                for (String author : authors) {
                    if (titles.contains(remainder(query, author))) { score = 5; break; }
                    if (List.of(normalize(author).split(" ")).contains(q)) score = 4;
                }
                if (score == 1 && titles.stream().anyMatch(t -> t.contains(q))) score = 3;
                if (score == 1 && fragments.stream().anyMatch(f -> titles.stream().anyMatch(t -> containsPhrase(t, f))))
                    score = 2;
            }
        }
    }

    record Index(List<Hit> books, List<Person> people) {}

    static Index group(String query, String language, List<Work> metadata, List<Person> people, List<Entry> entries) {
        var authors = new ArrayList<Person>();
        for (Person person : people) {
            int index = -1;
            for (int i = 0; i < authors.size(); i++) {
                Person old = authors.get(i);
                if (old.id().equals(person.id()) || (old.feed().isEmpty() != person.feed().isEmpty()
                        && (identifies(person, old.name()) || identifies(old, person.name())))) { index = i; break; }
            }
            if (index == -1) authors.add(person);
            else {
                Person old = authors.get(index);
                Set<String> aliases = new LinkedHashSet<>(names(old));
                aliases.addAll(names(person));
                String name = old.name();
                if (language.equals("ru")) name = aliases.stream().filter(n -> n.matches(".*[а-яА-ЯёЁ].*")).findFirst().orElse(name);
                aliases.remove(name);
                authors.set(index, new Person(person.feed().isEmpty() ? person.id() : old.id(), name,
                        List.copyOf(aliases), person.feed().isEmpty() ? old.feed() : person.feed()));
            }
        }
        var books = new ArrayList<Hit>();
        var byTitle = new HashMap<String,List<Hit>>();
        var byKey = new HashMap<String,Hit>();
        for (Work work : metadata) {
            Hit hit = byKey.get(work.key());
            if (hit == null) {
                for (Hit candidate : byTitle.getOrDefault(normalize(work.title()), List.of())) {
                    if (!sameRecord(candidate.work, work)) continue;
                    if (hit != null) { hit = null; break; }
                    hit = candidate;
                }
            }
            if (hit == null) {
                hit = new Hit(work);
                books.add(hit);
            } else hit.addTitles(work);
            byKey.put(work.key(), hit);
            for (Person person : authors) if (person.id().equals(work.authorKey()) || work.authorKey().isEmpty()
                    && identifies(person, work.author())) hit.authors.addAll(names(person));
            for (String title : hit.titles) {
                var candidates = byTitle.computeIfAbsent(title, unused -> new ArrayList<>());
                if (!candidates.contains(hit)) candidates.add(hit);
            }
        }
        for (Entry entry : entries) {
            if (!entry.book() || entry.url().isEmpty() || entry.title().isBlank()) continue;
            String title = normalize(catalogTitle(entry.title()));
            var candidates = byTitle.computeIfAbsent(title, unused -> new ArrayList<>());
            Hit match = null;
            for (Hit hit : candidates) if (hit.accepts(entry)) {
                if (match != null) { match = null; break; }
                match = hit;
            }
            if (match == null) {
                String year = year(entry.details());
                match = new Hit(new Work("", catalogTitle(entry.title()), entry.author(), year.isEmpty() ? 0 : Integer.parseInt(year), 0));
                for (Person person : authors) if (identifies(person, entry.author())) match.authors.addAll(names(person));
                books.add(match);
                candidates.add(match);
            }
            match.add(entry);
        }
        var knownNames = new HashSet<String>();
        for (Person person : authors) for (String name : names(person)) knownNames.add(normalize(name));
        var fragments = titleFragments(query);
        DatedTitle dated = datedTitle(query);
        for (Hit hit : books) {
            hit.rank(query, fragments, dated);
            String name = hit.work.author();
            if (!name.isBlank() && knownNames.add(normalize(name)))
                authors.add(new Person(hit.work.authorKey().isEmpty() ? "name:" + normalize(name) : hit.work.authorKey(), name, List.of(), ""));
            if (language.equals("ru") && !hit.editions.isEmpty()) {
                Work w = hit.work;
                for (Edition edition : hit.editions) if (edition.language().equals("ru")) {
                    hit.work = new Work(w.key(), catalogTitle(edition.entry.title()), edition.entry.author(), w.year(), w.cover(), w.originalTitle(),
                            w.authorKey(), w.variants(), w.identifiers());
                    break;
                }
            }
        }
        authors.sort(Comparator.comparing(p -> !identifies(p, query)));
        books.sort(Comparator.comparingInt((Hit hit) -> -hit.score)
                .thenComparing(hit -> hit.count(language) == 0)
                .thenComparing(hit -> hit.editions.isEmpty())
                .thenComparingLong(hit -> -hit.downloads));
        return new Index(books, authors);
    }
}
